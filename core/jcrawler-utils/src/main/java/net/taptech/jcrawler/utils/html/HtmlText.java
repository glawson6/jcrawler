package net.taptech.jcrawler.utils.html;

import java.util.List;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Comment;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

/**
 * Converts an HTML document to plain text, similar to what Ctrl+A / Ctrl+C in a browser would produce.
 *
 * <p>Ported from {@code packages/utils/src/internals/cheerio.ts} ({@code htmlToText}).
 */
public final class HtmlText {

    // We skip 'noscript' since its content is evaluated as text, not as HTML elements.
    private static final Pattern SKIP_TAGS = Pattern.compile(
            "^(script|style|canvas|svg|noscript|template|iframe|noembed|noframes)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BLOCK_TAGS = Pattern.compile(
            "^(p|h1|h2|h3|h4|h5|h6|ol|ul|li|pre|address|blockquote|dl|dt|dd|div|fieldset|legend|form|table|caption|tr|select|option|hr|article|aside|section|nav|header|footer|main|hgroup|figure|figcaption|details|summary|dialog|menu)$",
            Pattern.CASE_INSENSITIVE);
    // JavaScript's \s also matches NBSP and other Unicode spaces, unlike Java's default \s.
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private HtmlText() {
    }

    public static String htmlToText(String html) {
        if (html == null || html.isEmpty()) {
            return "";
        }
        return htmlToText(Jsoup.parse(html));
    }

    public static String htmlToText(Document document) {
        if (document == null) {
            return "";
        }
        Collector collector = new Collector();
        Element body = document.body();
        Element root = body != null ? body : document;
        collector.process(root.childNodes(), false);
        return collector.build().trim();
    }

    private static final class Collector {
        private final StringBuilder parts = new StringBuilder();
        private char last = '\0';
        private boolean empty = true;

        private void push(String part) {
            if (part == null || part.isEmpty()) {
                return;
            }
            parts.append(part);
            last = part.charAt(part.length() - 1);
            empty = false;
        }

        private void process(List<Node> nodes, boolean inPre) {
            for (Node node : nodes) {
                if (node instanceof TextNode textNode) {
                    String data = textNode.getWholeText();
                    String compressed;
                    if (inPre) {
                        Node parent = textNode.parent();
                        boolean firstInPre = parent instanceof Element parentElement
                                && "pre".equalsIgnoreCase(parentElement.tagName())
                                && !parentElement.childNodes().isEmpty()
                                && parentElement.childNode(0) == textNode;
                        compressed = firstInPre ? data.replaceFirst("^\r?\n", "") : data;
                    } else {
                        compressed = WHITESPACE.matcher(data).replaceAll(" ");
                    }
                    if (!inPre && compressed.startsWith(" ") && (empty || isJsWhitespace(last))) {
                        compressed = compressed.substring(1);
                    }
                    push(compressed);
                } else if (node instanceof Comment) {
                    // skip
                } else if (node instanceof Element element) {
                    String tag = element.tagName();
                    if (SKIP_TAGS.matcher(tag).matches()) {
                        continue;
                    }
                    if ("br".equalsIgnoreCase(tag)) {
                        push("\n");
                    } else if ("td".equalsIgnoreCase(tag) || "th".equalsIgnoreCase(tag)) {
                        process(element.childNodes(), inPre);
                        push("\t");
                    } else {
                        boolean isBlock = BLOCK_TAGS.matcher(tag).matches();
                        if (isBlock && !empty && last != '\n') {
                            push("\n");
                        }
                        process(element.childNodes(), inPre || "pre".equalsIgnoreCase(tag));
                        if (isBlock && last != '\n') {
                            push("\n");
                        }
                    }
                }
            }
        }

        private String build() {
            return parts.toString();
        }

        private static boolean isJsWhitespace(char c) {
            return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\uFEFF';
        }
    }
}
