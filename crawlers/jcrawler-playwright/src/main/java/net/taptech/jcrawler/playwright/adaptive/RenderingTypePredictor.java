package net.taptech.jcrawler.playwright.adaptive;

import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.storage.RecoverableState;
import org.apache.commons.text.similarity.JaroWinklerSimilarity;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Learns which URL shapes render statically from detection results and predicts for new requests. Features are
 * the mean URL similarity (host must match; path segments compared with Jaro-Winkler, above 0.8 counts as a
 * match) to the known static and client-only URLs with the same label; a tiny logistic regression decides.
 *
 * <p>State is persisted under {@code CRAWLEE_RENDERING_TYPE_PREDICTOR_STATE_<id>} in the same JSON shape as
 * Crawlee's ({@code logreg} as ml-logistic-regression JSON, {@code detectionResults} as a list).
 *
 * <p>Ported from packages/playwright-crawler/src/internals/utils/rendering-type-prediction.ts.
 */
public final class RenderingTypePredictor implements RenderingTypePredictorApi {

    public static final String PERSIST_STATE_KEY_PREFIX = "CRAWLEE_RENDERING_TYPE_PREDICTOR_STATE_";
    private static final AtomicInteger NEXT_ID = new AtomicInteger();
    private static final JaroWinklerSimilarity JARO_WINKLER = new JaroWinklerSimilarity();

    private final String id;
    private final double detectionRatio;
    private final RecoverableState<State> state;

    /** {@code detectionResults}: rendering type → label (empty string for none) → list of URL component lists. */
    public static final class State {
        LogisticRegression logreg = new LogisticRegression(1000, 0.05);
        final Map<RenderingType, Map<String, List<List<String>>>> detectionResults = new LinkedHashMap<>();
    }

    public RenderingTypePredictor(double detectionRatio, Optional<String> id, CrawlerScope scope, Optional<String> persistStateKey, boolean persistenceEnabled) {
        this.id = id.orElseGet(() -> String.valueOf(NEXT_ID.getAndIncrement()));
        this.detectionRatio = detectionRatio;
        this.state = RecoverableState.<State>builder()
                .scope(scope)
                .defaultState(State::new)
                .persistStateKey(persistStateKey.orElse(PERSIST_STATE_KEY_PREFIX + this.id))
                .persistenceEnabled(persistenceEnabled)
                .serialize(RenderingTypePredictor::encode)
                .deserialize(RenderingTypePredictor::decode)
                .build();
    }

    public RenderingTypePredictor(double detectionRatio, CrawlerScope scope) {
        this(detectionRatio, Optional.empty(), scope, Optional.empty(), true);
    }

    public String id() {
        return id;
    }

    @Override
    public void initialize() {
        state.initialize();
    }

    @Override
    public void teardown() {
        state.teardown();
    }

    public void persistState() {
        state.persistState();
    }

    @Override
    public synchronized RenderingTypePrediction predict(Request request) {
        State s = state.currentValue();
        if (!s.logreg.isTrained()) {
            return new RenderingTypePrediction(RenderingType.CLIENT_ONLY, 1);
        }
        List<String> components = urlComponents(request.loadedUrl().orElse(request.url()));
        String label = request.label().orElse("");
        double[] features = featureVector(s, components, label);
        int prediction = s.logreg.predict(new double[][]{features})[0];
        double scoreStatic = s.logreg.classifiers().get(0).testScores(new double[][]{features})[0];
        double scoreClient = s.logreg.classifiers().get(1).testScores(new double[][]{features})[0];
        double recommendation = Math.abs(scoreStatic - scoreClient) < 0.1 ? 1 : detectionRatio * Math.max(1, 5 - resultCount(s, label));
        return new RenderingTypePrediction(prediction == 1 ? RenderingType.STATIC : RenderingType.CLIENT_ONLY, recommendation);
    }

    @Override
    public synchronized void storeResult(List<Request> requests, RenderingType renderingType) {
        State s = state.currentValue();
        for (Request r : requests) {
            s.detectionResults.computeIfAbsent(renderingType, k -> new LinkedHashMap<>())
                    .computeIfAbsent(r.label().orElse(""), k -> new ArrayList<>())
                    .add(urlComponents(r.loadedUrl().orElse(r.url())));
        }
        retrain(s);
    }

    private static int resultCount(State s, String label) {
        int n = 0;
        for (Map<String, List<List<String>>> byLabel : s.detectionResults.values()) {
            List<List<String>> l = byLabel.get(label);
            n += l == null ? 0 : l.size();
        }
        return n;
    }

    private static double[] featureVector(State s, List<String> url, String label) {
        return new double[]{meanSimilarity(s, RenderingType.STATIC, url, label), meanSimilarity(s, RenderingType.CLIENT_ONLY, url, label)};
    }

    private static double meanSimilarity(State s, RenderingType type, List<String> url, String label) {
        Map<String, List<List<String>>> byLabel = s.detectionResults.get(type);
        List<List<String>> others = byLabel == null ? null : byLabel.get(label);
        if (others == null || others.isEmpty()) {
            return 0;
        }
        double sum = 0;
        for (List<String> other : others) {
            sum += urlSimilarity(url, other);
        }
        return sum / others.size();
    }

    private static void retrain(State s) {
        List<double[]> x = new ArrayList<>();
        List<Integer> y = new ArrayList<>();
        x.add(new double[]{0, 1});
        y.add(0);
        x.add(new double[]{1, 0});
        y.add(1);
        for (Map.Entry<RenderingType, Map<String, List<List<String>>>> e : s.detectionResults.entrySet()) {
            for (Map.Entry<String, List<List<String>>> byLabel : e.getValue().entrySet()) {
                for (List<String> url : byLabel.getValue()) {
                    x.add(featureVector(s, url, byLabel.getKey()));
                    y.add(e.getKey() == RenderingType.STATIC ? 1 : 0);
                }
            }
        }
        int[] yArr = new int[y.size()];
        for (int i = 0; i < yArr.length; i++) {
            yArr[i] = y.get(i);
        }
        s.logreg.train(x.toArray(new double[0][]), yArr);
    }

    static List<String> urlComponents(String url) {
        URI u = URI.create(url);
        List<String> out = new ArrayList<>();
        out.add(u.getHost() == null ? "" : u.getHost());
        String path = u.getPath() == null ? "" : u.getPath();
        out.addAll(List.of(path.split("/", -1)));
        return out;
    }

    static double urlSimilarity(List<String> a, List<String> b) {
        if (!a.get(0).equals(b.get(0))) {
            return 0;
        }
        int maxLength = Math.max(a.size(), b.size());
        if (maxLength <= 1) {
            return 1;
        }
        double sum = 0;
        for (int i = 1; i < maxLength; i++) {
            String x = i < a.size() ? a.get(i) : "";
            String yv = i < b.size() ? b.get(i) : "";
            sum += JARO_WINKLER.apply(x, yv) > 0.8 ? 1 : 0;
        }
        return sum / (maxLength - 1);
    }

    // --- persistence (Crawlee's shape) ---

    static Object encode(State s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("logreg", s.logreg.toJson());
        List<Object> results = new ArrayList<>();
        for (Map.Entry<RenderingType, Map<String, List<List<String>>>> e : s.detectionResults.entrySet()) {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("renderingType", e.getKey().value());
            List<Object> byLabel = new ArrayList<>();
            for (Map.Entry<String, List<List<String>>> l : e.getValue().entrySet()) {
                Map<String, Object> lm = new LinkedHashMap<>();
                if (!l.getKey().isEmpty()) {
                    lm.put("label", l.getKey());
                }
                lm.put("urlParts", l.getValue());
                byLabel.add(lm);
            }
            entry.put("urlPartsByLabel", byLabel);
            results.add(entry);
        }
        m.put("detectionResults", results);
        return m;
    }

    @SuppressWarnings("unchecked")
    static State decode(Object raw) {
        State s = new State();
        if (!(raw instanceof Map<?, ?> m)) {
            return s;
        }
        Object logreg = m.get("logreg");
        if (logreg instanceof Map<?, ?> lm && !lm.isEmpty()) {
            s.logreg = LogisticRegression.fromJson((Map<String, Object>) lm);
        }
        Object results = m.get("detectionResults");
        if (results instanceof List<?> list) {
            for (Object o : list) {
                Map<String, Object> entry = (Map<String, Object>) o;
                RenderingType type = RenderingType.fromValue(String.valueOf(entry.get("renderingType")));
                Map<String, List<List<String>>> byLabel = s.detectionResults.computeIfAbsent(type, k -> new LinkedHashMap<>());
                for (Object lo : (List<Object>) entry.getOrDefault("urlPartsByLabel", List.of())) {
                    Map<String, Object> lm = (Map<String, Object>) lo;
                    String label = lm.get("label") == null ? "" : String.valueOf(lm.get("label"));
                    List<List<String>> parts = new ArrayList<>();
                    for (Object p : (List<Object>) lm.getOrDefault("urlParts", List.of())) {
                        List<String> comps = new ArrayList<>();
                        for (Object c : (List<Object>) p) {
                            comps.add(String.valueOf(c));
                        }
                        parts.add(comps);
                    }
                    byLabel.computeIfAbsent(label, k -> new ArrayList<>()).addAll(parts);
                }
            }
        }
        return s;
    }
}
