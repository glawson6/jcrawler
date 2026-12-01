package net.taptech.jcrawler.basic.statistics;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Groups errors by (first non-framework stack frame, error code, error name, generalised message) and counts
 * them. Messages that differ only in dynamic parts are merged into a placeholder form ({@code _} standing for
 * the varying words).
 *
 * <p>Ported from packages/basic-crawler/src/internals/crawlers/error-tracker.ts. In Java the "error code" is the
 * exception class name of the root cause chain element when it is a {@link net.taptech.jcrawler.errors.JCrawlerException}
 * subclass, otherwise {@code "missing error code"}; the "name" is the simple class name.
 */
public final class ErrorTracker {

    public record Options(boolean showErrorCode, boolean showErrorName, boolean showStackTrace, boolean showFullStack,
                          boolean showErrorMessage, boolean showFullMessage) {
        public static Options defaults() {
            return new Options(true, true, true, false, true, false);
        }
    }

    /** Leaf of the grouping tree. */
    public static final class Group {
        private int count;
        private String firstErrorScreenshotUrl;
        private String firstErrorHtmlUrl;

        public int count() { return count; }
        public Optional<String> firstErrorScreenshotUrl() { return Optional.ofNullable(firstErrorScreenshotUrl); }
        public Optional<String> firstErrorHtmlUrl() { return Optional.ofNullable(firstErrorHtmlUrl); }
        public void setSnapshotUrls(String screenshotUrl, String htmlUrl) { firstErrorScreenshotUrl = screenshotUrl; firstErrorHtmlUrl = htmlUrl; }
    }

    private final Options options;
    private final Map<String, Object> result = new LinkedHashMap<>();
    private int total;

    public ErrorTracker() {
        this(Options.defaults());
    }

    public ErrorTracker(Options options) {
        this.options = options;
    }

    /** The grouping tree: nested maps whose leaves are {@link Group}s. Mutated in place as errors arrive. */
    public synchronized Map<String, Object> result() {
        return result;
    }

    public synchronized int total() {
        return total;
    }

    /** Records an error and, recursively, its causes. Returns the leaf group of the error itself. */
    public synchronized Group add(Throwable error) {
        total++;
        Group group = updateGroup(error);
        Throwable cause = error.getCause();
        if (cause != null && cause != error) {
            add(cause);
        }
        return group;
    }

    public synchronized int getUniqueErrorCount() {
        return countLeaves(result);
    }

    private static int countLeaves(Map<String, Object> node) {
        int n = 0;
        for (Object v : node.values()) {
            if (v instanceof Group) {
                n++;
            } else if (v instanceof Map<?, ?> m) {
                @SuppressWarnings("unchecked") Map<String, Object> child = (Map<String, Object>) m;
                n += countLeaves(child);
            }
        }
        return n;
    }

    /** Most frequent error paths (group path from stack to message) with their counts, descending. */
    public synchronized List<Map.Entry<Integer, List<String>>> getMostPopularErrors(int count) {
        List<Map.Entry<Integer, List<String>>> out = new ArrayList<>();
        collect(result, new ArrayList<>(), out);
        out.sort((a, b) -> Integer.compare(b.getKey(), a.getKey()));
        return out.size() > count ? new ArrayList<>(out.subList(0, count)) : out;
    }

    private static void collect(Map<String, Object> node, List<String> path, List<Map.Entry<Integer, List<String>>> out) {
        for (Map.Entry<String, Object> e : node.entrySet()) {
            List<String> p = new ArrayList<>(path);
            p.add(e.getKey());
            if (e.getValue() instanceof Group g) {
                out.add(Map.entry(g.count(), p));
            } else if (e.getValue() instanceof Map<?, ?> m) {
                @SuppressWarnings("unchecked") Map<String, Object> child = (Map<String, Object>) m;
                collect(child, p, out);
            }
        }
    }

    public synchronized void reset() {
        result.clear();
        total = 0;
    }

    /** JSON-shaped copy of the tree: leaves become {@code {count, firstErrorScreenshotUrl?, firstErrorHtmlUrl?}}. */
    public synchronized Map<String, Object> toJsonTree() {
        return toJsonTree(result);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toJsonTree(Map<String, Object> node) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Object> e : node.entrySet()) {
            if (e.getValue() instanceof Group g) {
                Map<String, Object> leaf = new LinkedHashMap<>();
                leaf.put("count", g.count());
                g.firstErrorScreenshotUrl().ifPresent(u -> leaf.put("firstErrorScreenshotUrl", u));
                g.firstErrorHtmlUrl().ifPresent(u -> leaf.put("firstErrorHtmlUrl", u));
                out.put(e.getKey(), leaf);
            } else if (e.getValue() instanceof Map<?, ?> m) {
                out.put(e.getKey(), toJsonTree((Map<String, Object>) m));
            }
        }
        return out;
    }

    // --- grouping ---

    private Group updateGroup(Throwable error) {
        Map<String, Object> node = result;
        if (options.showStackTrace()) {
            node = child(node, stackTraceKey(error));
        }
        if (options.showErrorCode()) {
            node = child(node, errorCode(error));
        }
        if (options.showErrorName()) {
            node = child(node, error.getClass().getSimpleName().isEmpty() ? error.getClass().getName() : error.getClass().getSimpleName());
        }
        Group group;
        if (options.showErrorMessage()) {
            group = messageGroup(node, error);
        } else {
            group = leaf(node, "");
        }
        group.count++;
        return group;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> child(Map<String, Object> node, String key) {
        Object existing = node.get(key);
        if (existing instanceof Map<?, ?> m) {
            return (Map<String, Object>) m;
        }
        Map<String, Object> created = new LinkedHashMap<>();
        node.put(key, created);
        return created;
    }

    private static Group leaf(Map<String, Object> node, String key) {
        Object existing = node.get(key);
        if (existing instanceof Group g) {
            return g;
        }
        Group g = new Group();
        node.put(key, g);
        return g;
    }

    static String errorCode(Throwable error) {
        if (error instanceof net.taptech.jcrawler.errors.JCrawlerException) {
            return error.getClass().getSimpleName();
        }
        return "missing error code";
    }

    /** First stack frame outside the JDK, Groovy/Spock and jcrawler framework packages, as {@code Class.method(File:line)}. */
    String stackTraceKey(Throwable error) {
        StackTraceElement[] stack = error.getStackTrace();
        if (stack == null || stack.length == 0) {
            return "missing stack trace";
        }
        if (options.showFullStack()) {
            StringBuilder sb = new StringBuilder();
            for (StackTraceElement e : stack) {
                if (sb.length() > 0) {
                    sb.append('\n');
                }
                sb.append("at ").append(e);
            }
            return sb.toString();
        }
        for (StackTraceElement e : stack) {
            String cls = e.getClassName();
            if (cls.startsWith("java.") || cls.startsWith("jdk.") || cls.startsWith("sun.")
                    || cls.startsWith("org.codehaus.groovy") || cls.startsWith("groovy.") || cls.startsWith("org.spockframework")
                    || cls.startsWith("net.taptech.jcrawler.basic.") || cls.startsWith("net.taptech.jcrawler.core.")) {
                continue;
            }
            return frame(e);
        }
        return frame(stack[0]);
    }

    private static String frame(StackTraceElement e) {
        return e.getClassName() + "." + e.getMethodName() + "(" + (e.getFileName() == null ? "Unknown" : e.getFileName()) + ":" + e.getLineNumber() + ")";
    }

    private Group messageGroup(Map<String, Object> node, Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isEmpty()) {
            message = "Unknown error message. Received non-error object: " + error;
        }
        if (!options.showFullMessage()) {
            int nl = message.indexOf('\n');
            if (nl >= 0) {
                message = message.substring(0, nl);
            }
        }
        if (!node.containsKey(message)) {
            node.put(message, new Group());
            for (String existing : new ArrayList<>(node.keySet())) {
                if (existing.equals(message) || !(node.get(existing) instanceof Group)) {
                    continue;
                }
                Optional<String> merged = mergeMessages(message, existing, node);
                if (merged.isPresent()) {
                    message = merged.get();
                    break;
                }
            }
        }
        return (Group) node.get(message);
    }

    /** Merges message {@code a} into {@code b} (which may already contain placeholders); empty when too general. */
    static Optional<String> mergeMessages(String a, String b, Map<String, Object> storage) {
        List<String> placeholder = normalizedCalculatePlaceholder(Arrays.asList(a.split(" ")), Arrays.asList(b.split(" ")));
        String joined = String.join(" ", placeholder);
        if (joined.equals("_")) {
            return Optional.empty();
        }
        Group ga = (Group) storage.remove(a);
        Group gb = (Group) storage.remove(b);
        Group merged = new Group();
        merged.count = (ga == null ? 0 : ga.count) + (gb == null ? 0 : gb.count);
        storage.put(joined, merged);
        return Optional.of(joined);
    }

    static List<String> normalizedCalculatePlaceholder(List<String> a, List<String> b) {
        List<String> output = calculatePlaceholder(a, b);
        long underscores = output.stream().filter("_"::equals).count();
        if (output.isEmpty() || (double) underscores / output.size() >= 0.5) {
            return List.of("_");
        }
        return output;
    }

    private record Intersection(int maxStreak, int aStreakIndex, int bStreakIndex) {
    }

    private static Intersection findBiggestWordIntersection(List<String> a, List<String> b) {
        int maxStreak = 0;
        int aStreakIndex = -1;
        int bStreakIndex = -1;
        for (int aIndex = 0; aIndex < a.size(); aIndex++) {
            int bIndex = -1;
            do {
                int aWalk = aIndex;
                bIndex = indexOf(b, a.get(aIndex), bIndex + 1);
                int bWalk = bIndex;
                int streak = 0;
                if (bIndex >= 0) {
                    while (aWalk < a.size() && bWalk < b.size() && b.get(bWalk).equals(a.get(aWalk))) {
                        bWalk++;
                        aWalk++;
                        streak++;
                    }
                }
                if (streak > maxStreak) {
                    maxStreak = streak;
                    aStreakIndex = aIndex;
                    bStreakIndex = bIndex;
                }
            } while (bIndex != -1);
        }
        return new Intersection(maxStreak, aStreakIndex, bStreakIndex);
    }

    private static int indexOf(List<String> list, String value, int from) {
        for (int i = Math.max(0, from); i < list.size(); i++) {
            if (list.get(i).equals(value)) {
                return i;
            }
        }
        return -1;
    }

    static List<String> calculatePlaceholder(List<String> a, List<String> b) {
        Intersection i = findBiggestWordIntersection(a, b);
        if (i.maxStreak() == 0) {
            return List.of("_");
        }
        List<String> leftA = a.subList(0, i.aStreakIndex());
        List<String> leftB = b.subList(0, i.bStreakIndex());
        List<String> rightA = a.subList(i.aStreakIndex() + i.maxStreak(), a.size());
        List<String> rightB = b.subList(i.bStreakIndex() + i.maxStreak(), b.size());
        List<String> out = new ArrayList<>();
        if (!leftA.isEmpty() || !leftB.isEmpty()) {
            out.addAll(calculatePlaceholder(leftA, leftB));
        }
        out.addAll(a.subList(i.aStreakIndex(), i.aStreakIndex() + i.maxStreak()));
        if (!rightA.isEmpty() || !rightB.isEmpty()) {
            out.addAll(calculatePlaceholder(rightA, rightB));
        }
        return out;
    }
}
