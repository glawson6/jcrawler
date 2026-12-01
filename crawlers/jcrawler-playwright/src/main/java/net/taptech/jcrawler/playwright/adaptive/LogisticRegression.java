package net.taptech.jcrawler.playwright.adaptive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * One-vs-all logistic regression trained by batch gradient ascent, matching {@code ml-logistic-regression}
 * (mljs) so the persisted JSON ({@code toJson()}/{@code fromJson()}) is interchangeable with Crawlee's predictor state.
 *
 * <p>No intercept term, weights start at zero, {@code numSteps} full passes with {@code learningRate}.
 */
public final class LogisticRegression {

    public static final String NAME = "LogisticRegression";
    static final String TWO_CLASSES_NAME = "LogisticRegressionTwoClasses";

    private final int numSteps;
    private final double learningRate;
    private final List<TwoClasses> classifiers = new ArrayList<>();
    private int numberClasses;

    public LogisticRegression(int numSteps, double learningRate) {
        if (numSteps < 1) throw new IllegalArgumentException("numSteps must be >= 1");
        if (learningRate <= 0) throw new IllegalArgumentException("learningRate must be > 0");
        this.numSteps = numSteps;
        this.learningRate = learningRate;
    }

    public int numSteps() { return numSteps; }
    public double learningRate() { return learningRate; }
    public int numberClasses() { return numberClasses; }
    public List<TwoClasses> classifiers() { return List.copyOf(classifiers); }
    public boolean isTrained() { return !classifiers.isEmpty(); }

    /** {@code x}: rows of features; {@code y}: class index per row (0..n-1). */
    public void train(double[][] x, int[] y) {
        if (x.length != y.length) throw new IllegalArgumentException("x and y must have the same number of rows");
        TreeSet<Integer> classes = new TreeSet<>();
        for (int v : y) {
            classes.add(v);
        }
        numberClasses = classes.size();
        classifiers.clear();
        for (int c = 0; c < numberClasses; c++) {
            double[] target = new double[y.length];
            for (int i = 0; i < y.length; i++) {
                target[i] = y[i] == c ? 1 : 0;
            }
            TwoClasses clf = new TwoClasses(numSteps, learningRate);
            clf.train(x, target);
            classifiers.add(clf);
        }
    }

    /** The class index with the highest one-vs-all score per row. */
    public int[] predict(double[][] x) {
        int[] out = new int[x.length];
        double[][] scores = new double[numberClasses][];
        for (int c = 0; c < numberClasses; c++) {
            scores[c] = classifiers.get(c).testScores(x);
        }
        for (int i = 0; i < x.length; i++) {
            int best = 0;
            for (int c = 1; c < numberClasses; c++) {
                if (scores[c][i] > scores[best][i]) {
                    best = c;
                }
            }
            out[i] = best;
        }
        return out;
    }

    public Map<String, Object> toJson() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", NAME);
        List<Object> cls = new ArrayList<>();
        for (TwoClasses c : classifiers) {
            cls.add(c.toJson());
        }
        m.put("classifiers", cls);
        m.put("numberClasses", numberClasses);
        m.put("numSteps", numSteps);
        m.put("learningRate", learningRate);
        return m;
    }

    @SuppressWarnings("unchecked")
    public static LogisticRegression fromJson(Map<String, Object> json) {
        if (!NAME.equals(json.get("name"))) {
            throw new IllegalArgumentException("invalid model: " + json.get("name"));
        }
        LogisticRegression lr = new LogisticRegression(((Number) json.getOrDefault("numSteps", 1000)).intValue(),
                ((Number) json.getOrDefault("learningRate", 0.05)).doubleValue());
        lr.numberClasses = ((Number) json.getOrDefault("numberClasses", 0)).intValue();
        List<Object> cls = (List<Object>) json.getOrDefault("classifiers", List.of());
        for (Object o : cls) {
            lr.classifiers.add(TwoClasses.fromJson((Map<String, Object>) o));
        }
        return lr;
    }

    /** A binary logistic classifier; weights are a 1×features row vector. */
    public static final class TwoClasses {
        private final int numSteps;
        private final double learningRate;
        private double[] weights;

        TwoClasses(int numSteps, double learningRate) {
            this.numSteps = numSteps;
            this.learningRate = learningRate;
        }

        public double[] weights() {
            return weights == null ? new double[0] : weights.clone();
        }

        void train(double[][] x, double[] target) {
            int features = x.length == 0 ? 0 : x[0].length;
            double[] w = new double[features];
            for (int step = 0; step < numSteps; step++) {
                double[] gradient = new double[features];
                for (int i = 0; i < x.length; i++) {
                    double score = 0;
                    for (int f = 0; f < features; f++) {
                        score += x[i][f] * w[f];
                    }
                    double error = target[i] - sigmoid(score);
                    for (int f = 0; f < features; f++) {
                        gradient[f] += x[i][f] * error;
                    }
                }
                for (int f = 0; f < features; f++) {
                    w[f] += gradient[f] * learningRate;
                }
            }
            weights = w;
        }

        /** Sigmoid of {@code x · w} per row. */
        public double[] testScores(double[][] x) {
            double[] out = new double[x.length];
            for (int i = 0; i < x.length; i++) {
                double score = 0;
                for (int f = 0; f < weights.length && f < x[i].length; f++) {
                    score += x[i][f] * weights[f];
                }
                out[i] = sigmoid(score);
            }
            return out;
        }

        Map<String, Object> toJson() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", TWO_CLASSES_NAME);
            m.put("numSteps", numSteps);
            m.put("learningRate", learningRate);
            Map<String, Object> matrix = new LinkedHashMap<>();
            matrix.put("rows", 1);
            matrix.put("columns", weights == null ? 0 : weights.length);
            List<Object> data = new ArrayList<>();
            List<Double> row = new ArrayList<>();
            if (weights != null) {
                for (double v : weights) {
                    row.add(v);
                }
            }
            data.add(row);
            matrix.put("data", data);
            m.put("weights", matrix);
            return m;
        }

        @SuppressWarnings("unchecked")
        static TwoClasses fromJson(Map<String, Object> json) {
            TwoClasses c = new TwoClasses(((Number) json.getOrDefault("numSteps", 1000)).intValue(), ((Number) json.getOrDefault("learningRate", 0.05)).doubleValue());
            Object weights = json.get("weights");
            if (weights instanceof Map<?, ?> matrix) {
                List<Object> data = (List<Object>) matrix.get("data");
                if (data != null && !data.isEmpty()) {
                    List<Object> row = (List<Object>) data.get(0);
                    c.weights = new double[row.size()];
                    for (int i = 0; i < row.size(); i++) {
                        c.weights[i] = ((Number) row.get(i)).doubleValue();
                    }
                }
            }
            if (c.weights == null) {
                c.weights = new double[0];
            }
            return c;
        }

        static double sigmoid(double z) {
            return 1.0 / (1.0 + Math.exp(-z));
        }
    }
}
