///usr/bin/env jbang "$0" "$@" ; exit $?
//JAVA 21
//DEPS net.taptech.jcrawler:jcrawler-jsoup:0.1.0-SNAPSHOT
//DEPS net.taptech.jcrawler:jcrawler-playwright:0.1.0-SNAPSHOT
//DEPS net.taptech.jcrawler:jcrawler-http-reactor-netty:0.1.0-SNAPSHOT
//DEPS ch.qos.logback:logback-classic:1.5.18
//REPOS mavenLocal,central,taptech=https://tooling.taptech.net/repository/maven-public/
//FILES logback.xml

import net.taptech.jcrawler.basic.facade.CrawlField;
import net.taptech.jcrawler.basic.facade.CrawlMode;
import net.taptech.jcrawler.basic.facade.CrawlRequest;
import net.taptech.jcrawler.basic.facade.CrawlResult;
import net.taptech.jcrawler.basic.facade.CrawlerFactory;
import net.taptech.jcrawler.config.Configuration;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.core.JcrawlerVersion;
import net.taptech.jcrawler.core.Json;
import net.taptech.jcrawler.storage.Dataset;
import net.taptech.jcrawler.storage.DatasetExportOptions;
import net.taptech.jcrawler.storage.DefaultStorageBackend;
import net.taptech.jcrawler.storage.StorageIdentifier;
import net.taptech.jcrawler.utils.CsvWriter;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * MCP stdio server exposing jcrawler to Claude Desktop / Claude Code as four tools:
 * {@code jcrawler_crawl}, {@code jcrawler_storage_list}, {@code jcrawler_storage_export}, {@code jcrawler_version}.
 *
 * <p>JSON-RPC 2.0 over stdin/stdout, one message per line. Only the handshake methods Claude needs are implemented:
 * {@code initialize}, {@code notifications/initialized} (no reply), {@code ping}, {@code tools/list}, {@code tools/call}.
 * Everything else (crawler logs included) goes to stderr so stdout stays a clean JSON-RPC stream.
 */
public class JcrawlerMcpServer {

    static final ObjectMapper M = new ObjectMapper();
    static final String PROTOCOL = "2024-11-05";
    static final String SERVER_NAME = "jcrawler";
    static final long DEFAULT_MAX_REQUESTS = 20;
    static final long MAX_REQUESTS_CAP = 200;
    static final int OUTPUT_LIMIT_BYTES = 60_000;
    static final Path DEFAULT_STORAGE = Path.of(System.getProperty("user.home"), ".jcrawler", "mcp-storage");
    static final PrintStream ERR = System.err;

    public static void main(String[] args) throws IOException {
        // Anything a library might print to System.out would corrupt the protocol: redirect it to stderr.
        PrintStream out = new PrintStream(new java.io.FileOutputStream(java.io.FileDescriptor.out), true, StandardCharsets.UTF_8);
        System.setOut(ERR);
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        ERR.println("[jcrawler-mcp] ready (jcrawler " + JcrawlerVersion.get() + ")");
        String line;
        while ((line = in.readLine()) != null) {
            if (line.isBlank()) continue;
            try {
                JsonNode req = M.readTree(line);
                JsonNode resp = handle(req);
                if (resp != null) {
                    out.println(M.writeValueAsString(resp));
                }
            } catch (Exception e) {
                ERR.println("[jcrawler-mcp] error: " + e);
                e.printStackTrace(ERR);
            }
        }
    }

    static JsonNode handle(JsonNode req) {
        JsonNode id = req.get("id");
        boolean notification = id == null || id.isNull();
        String method = req.path("method").asText("");
        switch (method) {
            case "initialize": return initialize(id);
            case "notifications/initialized": return null;
            case "ping": return wrap(id, M.createObjectNode());
            case "tools/list": return toolsList(id);
            case "tools/call": return toolsCall(id, req.path("params"));
            default:
                if (notification) return null;
                return error(id, -32601, "Method not found: " + method);
        }
    }

    static JsonNode initialize(JsonNode id) {
        ObjectNode result = M.createObjectNode();
        result.put("protocolVersion", PROTOCOL);
        result.putObject("capabilities").putObject("tools");
        ObjectNode info = result.putObject("serverInfo");
        info.put("name", SERVER_NAME);
        info.put("version", JcrawlerVersion.get());
        return wrap(id, result);
    }

    // --- tools/list ---

    static JsonNode toolsList(JsonNode id) {
        ObjectNode result = M.createObjectNode();
        ArrayNode tools = result.putArray("tools");
        tools.add(crawlTool());
        tools.add(storageListTool());
        tools.add(storageExportTool());
        tools.add(versionTool());
        return wrap(id, result);
    }

    static ObjectNode tool(String name, String description) {
        ObjectNode t = M.createObjectNode();
        t.put("name", name);
        t.put("description", description);
        ObjectNode schema = t.putObject("inputSchema");
        schema.put("type", "object");
        schema.putObject("properties");
        return t;
    }

    static ObjectNode prop(ObjectNode tool, String name, String type, String description) {
        ObjectNode p = ((ObjectNode) tool.get("inputSchema").get("properties")).putObject(name);
        p.put("type", type);
        p.put("description", description);
        return p;
    }

    static ObjectNode crawlTool() {
        ObjectNode t = tool("jcrawler_crawl",
                "Crawl a website with jcrawler starting at one or more URLs and return the collected items (url plus the requested fields). "
                + "Follows links according to the strategy and globs, up to maxRequests pages (default 20, max 200). "
                + "mode 'http' fetches pages over HTTP and parses with jsoup (fast); 'browser' renders every page in headless Chromium; "
                + "'adaptive' uses HTTP where it can and the browser where it must. Results are also persisted in the storage directory.");
        prop(t, "startUrls", "array", "Start URLs (absolute http/https).").putObject("items").put("type", "string");
        prop(t, "strategy", "string", "Which links to follow: all, same-hostname (default), same-domain, same-origin.");
        prop(t, "includeGlobs", "array", "URL globs to include, e.g. https://example.com/docs/**.").putObject("items").put("type", "string");
        prop(t, "excludeGlobs", "array", "URL globs to exclude.").putObject("items").put("type", "string");
        prop(t, "maxRequests", "integer", "Stop after this many pages (default 20, capped at 200).");
        prop(t, "maxDepth", "integer", "Do not follow links deeper than this (0 = start URLs only).");
        prop(t, "selector", "string", "CSS selector whose matching elements' text is collected as the 'selected' field.");
        prop(t, "fields", "array", "Item fields: title, text, links, html (default title,text).").putObject("items").put("type", "string");
        prop(t, "mode", "string", "http (default), browser or adaptive.");
        prop(t, "respectRobots", "boolean", "Honour robots.txt (default false).");
        prop(t, "proxyUrls", "array", "Proxy URLs to rotate through.").putObject("items").put("type", "string");
        prop(t, "timeoutSecs", "integer", "Per-request navigation/handler timeout in seconds.");
        prop(t, "engine", "string", "HTTP engine: jdk (default) or netty (BoringSSL, Chrome-shaped TLS).");
        prop(t, "storageDir", "string", "Storage directory for datasets/queues (default ~/.jcrawler/mcp-storage). Purged on start.");
        t.get("inputSchema").withArray("required").add("startUrls");
        return t;
    }

    static ObjectNode storageListTool() {
        ObjectNode t = tool("jcrawler_storage_list", "List the datasets, key-value stores and request queues in a jcrawler storage directory with their counters.");
        prop(t, "storageDir", "string", "Storage directory (default ~/.jcrawler/mcp-storage).");
        return t;
    }

    static ObjectNode storageExportTool() {
        ObjectNode t = tool("jcrawler_storage_export", "Export a dataset from a jcrawler storage directory as JSON or CSV text.");
        prop(t, "storageDir", "string", "Storage directory (default ~/.jcrawler/mcp-storage).");
        prop(t, "dataset", "string", "Dataset id or name (default: the default dataset).");
        prop(t, "format", "string", "json (default) or csv.");
        prop(t, "limit", "integer", "Maximum number of items to return (default 100).");
        return t;
    }

    static ObjectNode versionTool() {
        return tool("jcrawler_version", "Report the jcrawler version this server runs.");
    }

    // --- tools/call ---

    static JsonNode toolsCall(JsonNode id, JsonNode params) {
        String name = params.path("name").asText("");
        JsonNode args = params.path("arguments");
        try {
            String text = switch (name) {
                case "jcrawler_crawl" -> crawl(args);
                case "jcrawler_storage_list" -> storageList(args);
                case "jcrawler_storage_export" -> storageExport(args);
                case "jcrawler_version" -> "jcrawler " + JcrawlerVersion.get() + " (Java " + Runtime.version() + ")";
                default -> throw new IllegalArgumentException("Unknown tool: " + name);
            };
            return toolResult(id, text, false);
        } catch (Exception e) {
            ERR.println("[jcrawler-mcp] tool " + name + " failed: " + e);
            return toolResult(id, e.getClass().getSimpleName() + ": " + e.getMessage(), true);
        }
    }

    static String crawl(JsonNode a) {
        List<String> urls = strings(a.get("startUrls"));
        if (urls.isEmpty()) throw new IllegalArgumentException("startUrls is required");
        CrawlRequest.Builder b = CrawlRequest.builder(urls);
        if (a.hasNonNull("strategy")) b.strategy(EnqueueStrategy.fromValue(a.get("strategy").asText()));
        b.includeGlobs(strings(a.get("includeGlobs")));
        b.excludeGlobs(strings(a.get("excludeGlobs")));
        long max = a.hasNonNull("maxRequests") ? a.get("maxRequests").asLong() : DEFAULT_MAX_REQUESTS;
        b.maxRequests(Math.max(1, Math.min(max, MAX_REQUESTS_CAP)));
        if (a.hasNonNull("maxDepth")) b.maxDepth(a.get("maxDepth").asInt());
        if (a.hasNonNull("selector")) b.selector(a.get("selector").asText());
        Set<CrawlField> fields = EnumSet.noneOf(CrawlField.class);
        for (String f : strings(a.get("fields"))) fields.add(CrawlField.parse(f));
        b.fields(fields);
        if (a.hasNonNull("mode")) b.mode(CrawlMode.parse(a.get("mode").asText()));
        if (a.hasNonNull("respectRobots")) b.respectRobots(a.get("respectRobots").asBoolean());
        b.proxyUrls(strings(a.get("proxyUrls")));
        if (a.hasNonNull("timeoutSecs")) b.timeout(Duration.ofSeconds(a.get("timeoutSecs").asLong()));
        if (a.hasNonNull("engine") && !a.get("engine").asText().equalsIgnoreCase("jdk")) b.httpEngine(a.get("engine").asText());
        Path storage = storageDir(a);
        CrawlResult result;
        try (CrawlerScope scope = scope(storage, true)) {
            result = new CrawlerFactory(scope).run(b.build());
        }
        ObjectNode out = M.createObjectNode();
        out.put("pagesCrawled", result.statistics().requestsSucceeded());
        out.put("pagesFailed", result.statistics().requestsFailed());
        out.put("itemCount", result.items().size());
        out.set("skipped", M.valueToTree(result.skipped()));
        out.set("errors", M.valueToTree(result.errors()));
        out.put("storageDir", storage.toAbsolutePath().toString());
        List<Map<String, Object>> items = new ArrayList<>(result.items());
        String rendered = Json.stringify(items);
        if (rendered.length() > OUTPUT_LIMIT_BYTES) {
            List<Map<String, Object>> trimmed = new ArrayList<>();
            int size = 2;
            for (Map<String, Object> item : items) {
                String s = Json.stringify(item);
                if (size + s.length() > OUTPUT_LIMIT_BYTES) break;
                trimmed.add(item);
                size += s.length() + 1;
            }
            items = trimmed;
            out.put("note", "Output truncated to " + items.size() + " of " + result.items().size() + " items (about " + OUTPUT_LIMIT_BYTES / 1000
                    + " KB). Use jcrawler_storage_export with limit/offset, or the CLI, to read the rest from the storage directory.");
        }
        out.set("items", M.valueToTree(items));
        return M.writerWithDefaultPrettyPrinter().writeValueAsString(out);
    }

    static String storageList(JsonNode a) throws IOException {
        Path root = storageDir(a);
        if (!Files.isDirectory(root)) return "No storage directory at " + root.toAbsolutePath();
        StringBuilder sb = new StringBuilder("Storage: ").append(root.toAbsolutePath()).append('\n');
        for (String type : List.of("datasets", "key_value_stores", "request_queues")) {
            Path dir = root.resolve(type);
            if (!Files.isDirectory(dir)) continue;
            sb.append(type).append(":\n");
            try (Stream<Path> s = Files.list(dir)) {
                for (Path store : s.filter(Files::isDirectory).sorted().toList()) {
                    Path meta = store.resolve("__metadata__.json");
                    String details = "(no metadata)";
                    if (Files.exists(meta)) {
                        JsonNode m = Json.parseTreeLenient(Files.readString(meta));
                        details = switch (type) {
                            case "datasets" -> m.path("itemCount").asText("?") + " items";
                            case "request_queues" -> m.path("handledRequestCount").asText("?") + "/" + m.path("totalRequestCount").asText("?") + " handled";
                            default -> countFiles(store) + " keys";
                        };
                        details += ", modified " + m.path("modifiedAt").asText("");
                    }
                    sb.append(String.format("  %-24s %s%n", store.getFileName(), details));
                }
            }
        }
        return sb.toString().stripTrailing();
    }

    static String storageExport(JsonNode a) {
        Path storage = storageDir(a);
        String dataset = a.hasNonNull("dataset") ? a.get("dataset").asText() : "default";
        String format = a.hasNonNull("format") ? a.get("format").asText().toLowerCase(Locale.ROOT) : "json";
        int limit = a.hasNonNull("limit") ? a.get("limit").asInt() : 100;
        List<Map<String, Object>> items;
        try (CrawlerScope scope = scope(storage, false)) {
            Dataset ds = "default".equals(dataset) ? Dataset.open(scope, StorageIdentifier.defaultStorage()) : Dataset.open(scope, dataset);
            items = ds.export(DatasetExportOptions.defaults());
        }
        int total = items.size();
        if (items.size() > limit) items = new ArrayList<>(items.subList(0, Math.max(0, limit)));
        String body = switch (format) {
            case "csv" -> items.isEmpty() ? "" : CsvWriter.write(items, true);
            case "json" -> M.writerWithDefaultPrettyPrinter().writeValueAsString(items);
            default -> throw new IllegalArgumentException("format must be json or csv");
        };
        String note = total > items.size() ? "\n\n(" + items.size() + " of " + total + " items shown; raise limit to see more)" : "";
        return body + note;
    }

    // --- helpers ---

    static Path storageDir(JsonNode a) {
        return a != null && a.hasNonNull("storageDir") ? Path.of(a.get("storageDir").asText()).toAbsolutePath() : DEFAULT_STORAGE;
    }

    static CrawlerScope scope(Path storage, boolean purge) {
        Configuration cfg = Configuration.builder().storageDir(storage).persistStorage(true).purgeOnStart(purge).build();
        return CrawlerScope.builder().name("mcp").configuration(cfg).storageBackend(DefaultStorageBackend.create(cfg)).build();
    }

    static List<String> strings(JsonNode node) {
        List<String> out = new ArrayList<>();
        if (node == null || node.isNull()) return out;
        if (node.isArray()) {
            for (JsonNode n : node) out.add(n.asText());
        } else {
            for (String part : node.asText().split(",")) if (!part.isBlank()) out.add(part.trim());
        }
        return out;
    }

    static long countFiles(Path dir) throws IOException {
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(Files::isRegularFile).filter(p -> !p.getFileName().toString().endsWith("__metadata__.json")).count();
        }
    }

    static JsonNode toolResult(JsonNode id, String text, boolean isError) {
        ObjectNode result = M.createObjectNode();
        ObjectNode content = result.putArray("content").addObject();
        content.put("type", "text");
        content.put("text", text);
        result.put("isError", isError);
        return wrap(id, result);
    }

    static JsonNode wrap(JsonNode id, JsonNode result) {
        ObjectNode r = M.createObjectNode();
        r.put("jsonrpc", "2.0");
        r.set("id", id == null ? M.nullNode() : id);
        r.set("result", result);
        return r;
    }

    static JsonNode error(JsonNode id, int code, String message) {
        ObjectNode r = M.createObjectNode();
        r.put("jsonrpc", "2.0");
        r.set("id", id == null ? M.nullNode() : id);
        ObjectNode e = r.putObject("error");
        e.put("code", code);
        e.put("message", message);
        return r;
    }
}
