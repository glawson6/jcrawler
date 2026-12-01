package net.taptech.jcrawler.utils.html;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import static net.taptech.jcrawler.utils.html.OpenGraphProperty.of;

/**
 * Parses Open Graph {@code <meta property="og:...">} tags.
 *
 * <p>Ported from {@code packages/utils/src/internals/open-graph-parser.ts} ({@code parseOpenGraph}). A property
 * with a single value maps to a String, a repeated one to a List of Strings; a property with children maps to a
 * nested map carrying {@code <outputName>Value} for its own content plus one entry per child.
 */
public final class OpenGraph {

    public static final List<OpenGraphProperty> OPEN_GRAPH_PROPERTIES = List.of(
            of("og:title", "title"),
            of("og:type", "type"),
            of("og:image", "image",
                    of("og:image:url", "url"),
                    of("og:image:secure_url", "secureUrl"),
                    of("og:image:type", "type"),
                    of("og:image:width", "width"),
                    of("og:image:height", "height"),
                    of("og:image:alt", "alt")),
            of("og:url", "url"),
            of("og:audio", "audio",
                    of("og:audio:url", "url"),
                    of("og:audio:secure_url", "secureUrl"),
                    of("og:audio:type", "type")),
            of("og:description", "description"),
            of("og:determiner", "determiner"),
            of("og:locale", "locale",
                    of("og:locale:alternate", "alternate")),
            of("og:site_name", "siteName"),
            of("og:video", "video",
                    of("og:video:url", "url"),
                    of("og:video:secure_url", "secureUrl"),
                    of("og:video:type", "type"),
                    of("og:video:width", "width"),
                    of("og:video:height", "height"),
                    of("og:video:alt", "alt")),
            of("video", "videoInfo",
                    of("video:actor", "actor",
                            of("video:actor:role", "role")),
                    of("video:director", "director"),
                    of("video:writer", "writer"),
                    of("video:duration", "duration"),
                    of("video:release_date", "releaseDate"),
                    of("video:tag", "tag"),
                    of("video:series", "series")),
            of("music", "musicInfo",
                    of("music:duration", "duration"),
                    of("music:album", "album",
                            of("music:album:disc", "disc"),
                            of("music:album:track", "track")),
                    of("music:musician", "musician"),
                    of("music:song", "song",
                            of("music:song:disc", "disc"),
                            of("music:song:track", "track")),
                    of("music:release_date", "releaseDate"),
                    of("music:creator", "creator")),
            of("article", "articleInfo",
                    of("article:published_time", "publishedTime"),
                    of("article:modified_time", "modifiedTime"),
                    of("article:expiration_time", "expirationTime"),
                    of("article:author", "author"),
                    of("article:section", "section"),
                    of("article:tag", "tag")),
            of("book", "bookInfo",
                    of("book:author", "author"),
                    of("book:isbn", "isbn"),
                    of("book:release_date", "releaseDate"),
                    of("book:tag", "tag")),
            of("profile", "profileInfo",
                    of("profile:first_name", "firstName"),
                    of("profile:last_name", "lastName"),
                    of("profile:username", "username"),
                    of("profile:gender", "gender")));

    private OpenGraph() {
    }

    public static Map<String, Object> parse(String html) {
        return parse(html, List.of());
    }

    public static Map<String, Object> parse(String html, List<OpenGraphProperty> additionalProperties) {
        return parse(Jsoup.parse(html == null ? "" : html), additionalProperties);
    }

    public static Map<String, Object> parse(Document document) {
        return parse(document, List.of());
    }

    public static Map<String, Object> parse(Document document, List<OpenGraphProperty> additionalProperties) {
        List<OpenGraphProperty> all = new ArrayList<>();
        if (additionalProperties != null) {
            all.addAll(additionalProperties);
        }
        all.addAll(OPEN_GRAPH_PROPERTIES);
        Map<String, Object> result = new LinkedHashMap<>();
        for (OpenGraphProperty property : all) {
            putIfPresent(result, property.outputName(), parseProperty(property, document));
        }
        return result;
    }

    private static Object parseProperty(OpenGraphProperty property, Document document) {
        List<String> values = new ArrayList<>();
        for (Element element : document.select("meta[property=\"" + property.name().replace("\"", "\\\"") + "\"]")) {
            values.add(element.attr("content"));
        }
        Object content;
        if (values.isEmpty()) {
            content = null;
        } else if (values.size() == 1) {
            content = values.get(0);
        } else {
            content = values;
        }
        if (property.children().isEmpty()) {
            return content;
        }
        Map<String, Object> nested = new LinkedHashMap<>();
        putIfPresent(nested, property.outputName() + "Value", content);
        for (OpenGraphProperty child : property.children()) {
            putIfPresent(nested, child.outputName(), parseProperty(child, document));
        }
        return nested;
    }

    /** Equivalent of {@code optionalSpread}: skips undefined values and empty strings/collections/maps. */
    private static void putIfPresent(Map<String, Object> target, String key, Object value) {
        if (value == null) {
            return;
        }
        if (value instanceof String s && s.isEmpty()) {
            return;
        }
        if (value instanceof List<?> l && l.isEmpty()) {
            return;
        }
        if (value instanceof Map<?, ?> m && m.isEmpty()) {
            return;
        }
        target.put(key, value);
    }
}
