package net.taptech.jcrawler.utils.sitemap;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PushbackInputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.Set;
import java.util.zip.GZIPInputStream;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.taptech.jcrawler.utils.Hashing;
import net.taptech.jcrawler.utils.fetch.FetchOptions;
import net.taptech.jcrawler.utils.fetch.FetchResult;
import net.taptech.jcrawler.utils.url.Urls;

/**
 * Streams the entries of one or more sitemaps, following sitemap indexes breadth-first.
 *
 * <p>Ported from {@code parseSitemap} in {@code packages/utils/src/internals/sitemap.ts}. Supports XML
 * ({@code urlset} and {@code sitemapindex}, namespace-aware for the sitemap protocol namespaces including
 * prefixed elements), plain-text sitemaps, and gzip (detected by magic bytes, content type or extension).
 */
public final class SitemapParser {

    private static final Logger log = LoggerFactory.getLogger(SitemapParser.class);

    /** Namespaces of the sitemap protocol, including Google's legacy ones. */
    static final Set<String> SITEMAP_NAMESPACES = Set.of(
            "http://www.sitemaps.org/schemas/sitemap/0.9",
            "https://www.sitemaps.org/schemas/sitemap/0.9",
            "http://www.google.com/schemas/sitemap/0.9",
            "http://www.google.com/schemas/sitemap/0.84");

    private static final Set<String> CHANGEFREQ = Set.of("always", "hourly", "daily", "weekly", "monthly", "yearly", "never");

    private SitemapParser() {
    }

    /** Lazily parses the sources and everything they reference. */
    public static Iterator<SitemapItem> parse(List<SitemapSource> sources, ParseOptions options) {
        return new SitemapIterator(sources, options == null ? ParseOptions.defaults() : options);
    }

    /** Eagerly collects all entries. */
    public static List<SitemapEntry> parseAll(List<SitemapSource> sources, ParseOptions options) {
        List<SitemapEntry> entries = new ArrayList<>();
        Iterator<SitemapItem> iterator = parse(sources, options);
        while (iterator.hasNext()) {
            SitemapItem item = iterator.next();
            if (item instanceof SitemapItem.Url url) {
                entries.add(url.entry());
            }
        }
        return entries;
    }

    private record QueuedSource(SitemapSource source, int depth) {
    }

    private enum Kind { XML, TXT }

    private static final class SitemapIterator implements Iterator<SitemapItem> {
        private final Deque<QueuedSource> queue = new ArrayDeque<>();
        private final Set<String> visited = new HashSet<>();
        private final Deque<SitemapItem> buffer = new ArrayDeque<>();
        private final ParseOptions options;

        private SitemapIterator(List<SitemapSource> sources, ParseOptions options) {
            this.options = options;
            for (SitemapSource source : sources) {
                queue.add(new QueuedSource(source, 0));
                if (source instanceof SitemapSource.Remote remote) {
                    // Marked when queued, so a sitemap that is both a source and a nested entry is queued once.
                    visited.add(remote.url());
                }
            }
        }

        @Override
        public boolean hasNext() {
            while (buffer.isEmpty() && !queue.isEmpty()) {
                processNext();
            }
            return !buffer.isEmpty();
        }

        @Override
        public SitemapItem next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            return buffer.poll();
        }

        private void processNext() {
            QueuedSource queued = queue.poll();
            if (queued == null || queued.depth() > options.maxDepth()) {
                return;
            }
            SitemapSource source = queued.source();
            Optional<URI> sitemapUrl = Optional.empty();
            String originSitemapUrl;
            List<RawItem> items;

            if (source instanceof SitemapSource.Remote remote) {
                sitemapUrl = Urls.tryParse(remote.url());
                originSitemapUrl = remote.url();
                items = fetchWithRetries(remote.url());
                if (items == null) {
                    return;
                }
            } else {
                SitemapSource.Raw raw = (SitemapSource.Raw) source;
                originSitemapUrl = "raw://" + Hashing.sha256Base64Stripped(raw.content());
                try {
                    Kind kind = raw.contentType().filter(ct -> ct.toLowerCase(Locale.ROOT).startsWith("text/plain"))
                            .map(ct -> Kind.TXT).orElse(Kind.XML);
                    items = parseContent(new ByteArrayInputStream(raw.content().getBytes(StandardCharsets.UTF_8)), kind);
                } catch (IOException | RuntimeException e) {
                    log.warn("Malformed sitemap content: {}", e.toString());
                    return;
                }
            }

            int droppedUrlEntries = 0;
            for (RawItem item : items) {
                if (item.nestedSitemap()) {
                    String nested = item.loc();
                    if (visited.contains(nested)) {
                        continue;
                    }
                    if (!options.nestedSitemapFilter().test(nested)) {
                        log.debug("Skipping sitemap {} due to nestedSitemapFilter.", nested);
                        continue;
                    }
                    if (sitemapUrl.isPresent()) {
                        Urls.FilterResult filter = Urls.filterUrl(nested, sitemapUrl.get().toString(), options.enqueueStrategy());
                        if (!filter.allowed()) {
                            log.warn("Skipping nested sitemap {} (parent {}): {}.", nested, originSitemapUrl, filter.reason().orElse(""));
                            continue;
                        }
                    }
                    visited.add(nested);
                    queue.add(new QueuedSource(new SitemapSource.Remote(nested), queued.depth() + 1));
                    if (options.emitNestedSitemaps()) {
                        buffer.add(new SitemapItem.NestedSitemap(nested));
                    }
                } else {
                    if (sitemapUrl.isPresent()) {
                        Urls.FilterResult filter = Urls.filterUrl(item.loc(), sitemapUrl.get().toString(), options.enqueueStrategy());
                        if (!filter.allowed()) {
                            droppedUrlEntries++;
                            log.debug("Skipping sitemap URL {} (parent {}): {}.", item.loc(), originSitemapUrl, filter.reason().orElse(""));
                            continue;
                        }
                    }
                    buffer.add(new SitemapItem.Url(new SitemapEntry(item.loc(), item.lastmod(), item.changefreq(),
                            item.priority(), originSitemapUrl)));
                }
            }
            if (droppedUrlEntries > 0 && sitemapUrl.isPresent()) {
                log.warn("Skipped {} URL(s) from sitemap {} not matching enqueue strategy '{}' (or using a non-http(s) scheme). "
                        + "Enable debug logs to see each skipped URL.", droppedUrlEntries, originSitemapUrl,
                        options.enqueueStrategy().value());
            }
        }

        /** Returns the parsed items, or null when the sitemap could not be loaded. */
        private List<RawItem> fetchWithRetries(String url) {
            int attemptsLeft = options.sitemapRetries() + 1;
            while (attemptsLeft-- > 0) {
                FetchResult response = null;
                try {
                    FetchOptions fetchOptions = FetchOptions.get(options.timeout())
                            .withHeaders(Map.of("accept", "*/*"));
                    if (options.proxyUrl().isPresent()) {
                        fetchOptions = fetchOptions.withProxyUrl(options.proxyUrl().get());
                    }
                    try {
                        response = options.fetcher().fetch(url, fetchOptions);
                    } catch (IOException | RuntimeException e) {
                        response = null;
                    }
                    if (response == null || !response.isSuccess()) {
                        String message = "Failed to fetch sitemap: " + url + ", status code: "
                                + (response == null ? "null" : String.valueOf(response.status()));
                        if (!options.reportNetworkErrors()) {
                            return null;
                        }
                        throw new IOException(message);
                    }
                    return parseResponse(url, response);
                } catch (IOException | RuntimeException e) {
                    log.warn("Malformed sitemap content: {}, {} ({})", url,
                            attemptsLeft == 0 ? "no retries left." : "retrying...", e.toString());
                } finally {
                    if (response != null) {
                        response.close();
                    }
                }
            }
            return null;
        }

        private List<RawItem> parseResponse(String url, FetchResult response) throws IOException {
            PushbackInputStream in = new PushbackInputStream(response.body(), 2);
            byte[] head = new byte[2];
            int read = in.read(head);
            if (read > 0) {
                in.unread(head, 0, read);
            }
            boolean gzipMagic = read == 2 && (head[0] & 0xff) == 0x1f && (head[1] & 0xff) == 0x8b;
            String contentType = response.contentType().map(ct -> ct.split(";")[0].trim().toLowerCase(Locale.ROOT)).orElse(null);
            String path = Urls.tryParse(url).map(URI::getPath).orElse("");
            // Only the magic bytes decide: a `.gz` name or gzip content type on uncompressed bytes is served as-is.
            boolean gzipped = gzipMagic;
            String typePath = path.toLowerCase(Locale.ROOT).endsWith(".gz") ? path.substring(0, path.length() - 3) : path;
            String effectiveType = gzipMagic ? "application/gzip" : contentType;

            Kind kind;
            if (effectiveType != null && (effectiveType.endsWith("xml") || effectiveType.endsWith("+xml"))) {
                kind = Kind.XML;
            } else if (typePath.toLowerCase(Locale.ROOT).endsWith(".xml")) {
                kind = Kind.XML;
            } else if ("text/plain".equals(effectiveType) || typePath.toLowerCase(Locale.ROOT).endsWith(".txt")) {
                kind = Kind.TXT;
            } else if ("application/gzip".equals(effectiveType) || "application/x-gzip".equals(effectiveType)) {
                // A name like `sitemap.gz` says nothing about what was compressed. Sitemaps are XML unless named otherwise.
                kind = Kind.XML;
            } else {
                throw new IOException("Unsupported sitemap content type (contentType = " + contentType + ", url = " + url + ")");
            }
            InputStream stream = gzipped ? new GZIPInputStream(in) : in;
            return parseContent(stream, kind);
        }
    }

    record RawItem(boolean nestedSitemap, String loc, Optional<String> lastmod, Optional<String> changefreq, Optional<Double> priority) {
        static RawItem nested(String loc) {
            return new RawItem(true, loc, Optional.empty(), Optional.empty(), Optional.empty());
        }
    }

    static List<RawItem> parseContent(InputStream stream, Kind kind) throws IOException {
        if (kind == Kind.TXT) {
            return parseTxt(stream);
        }
        return parseXml(stream);
    }

    private static List<RawItem> parseTxt(InputStream stream) throws IOException {
        List<RawItem> items = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String url = line.strip();
                if (!url.isEmpty()) {
                    items.add(new RawItem(false, url, Optional.empty(), Optional.empty(), Optional.empty()));
                }
            }
        }
        return items;
    }

    private static List<RawItem> parseXml(InputStream stream) throws IOException {
        List<RawItem> items = new ArrayList<>();
        XMLInputFactory factory = XMLInputFactory.newFactory();
        factory.setProperty(XMLInputFactory.SUPPORT_DTD, Boolean.FALSE);
        factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, Boolean.FALSE);
        factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, Boolean.TRUE);
        factory.setProperty(XMLInputFactory.IS_COALESCING, Boolean.TRUE);
        XMLStreamReader reader = null;
        try {
            reader = factory.createXMLStreamReader(stream);
            String rootTag = null;
            String currentTag = null;
            StringBuilder text = new StringBuilder();
            String loc = null;
            Optional<String> lastmod = Optional.empty();
            Optional<String> changefreq = Optional.empty();
            Optional<Double> priority = Optional.empty();

            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.START_ELEMENT) {
                    String name = sitemapTagName(reader);
                    if (rootTag != null && name != null
                            && (name.equals("loc") || name.equals("lastmod") || name.equals("priority") || name.equals("changefreq"))) {
                        currentTag = name;
                        text.setLength(0);
                    }
                    if ("urlset".equals(name)) {
                        rootTag = "urlset";
                    } else if ("sitemapindex".equals(name)) {
                        rootTag = "sitemapindex";
                    }
                } else if (event == XMLStreamConstants.CHARACTERS || event == XMLStreamConstants.CDATA) {
                    if (currentTag != null) {
                        text.append(reader.getText());
                    }
                } else if (event == XMLStreamConstants.END_ELEMENT) {
                    String name = sitemapTagName(reader);
                    if (name != null && currentTag != null
                            && (name.equals("loc") || name.equals("lastmod") || name.equals("priority") || name.equals("changefreq"))) {
                        String value = text.toString().strip();
                        if (!value.isEmpty()) {
                            switch (currentTag) {
                                case "loc":
                                    if ("sitemapindex".equals(rootTag)) {
                                        items.add(RawItem.nested(value));
                                    } else if ("urlset".equals(rootTag)) {
                                        loc = value;
                                    }
                                    break;
                                case "lastmod":
                                    lastmod = parseDate(value);
                                    break;
                                case "priority":
                                    try {
                                        priority = Optional.of(Double.parseDouble(value));
                                    } catch (NumberFormatException ignored) {
                                        priority = Optional.empty();
                                    }
                                    break;
                                case "changefreq":
                                    changefreq = CHANGEFREQ.contains(value) ? Optional.of(value) : Optional.empty();
                                    break;
                                default:
                                    break;
                            }
                        }
                        currentTag = null;
                        text.setLength(0);
                    }
                    if ("url".equals(name)) {
                        if (loc != null) {
                            items.add(new RawItem(false, loc, lastmod, changefreq, priority));
                        }
                        loc = null;
                        lastmod = Optional.empty();
                        changefreq = Optional.empty();
                        priority = Optional.empty();
                    }
                }
            }
        } catch (XMLStreamException e) {
            if (items.isEmpty()) {
                throw new IOException("Malformed sitemap XML: " + e.getMessage(), e);
            }
            // Parsing failed part-way: keep what was parsed, like a streaming parser would.
            log.warn("Malformed sitemap content: {}", e.getMessage());
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (XMLStreamException ignored) {
                    // nothing
                }
            }
            stream.close();
        }
        return items;
    }

    /** The local name of a sitemap-protocol element, or null for an element of another namespace (e.g. image:loc). */
    private static String sitemapTagName(XMLStreamReader reader) {
        String namespace = reader.getNamespaceURI();
        if (namespace == null || namespace.isEmpty() || SITEMAP_NAMESPACES.contains(namespace.strip())) {
            return reader.getLocalName();
        }
        return null;
    }

    private static Optional<String> parseDate(String value) {
        try {
            OffsetDateTime.parse(value);
            return Optional.of(value);
        } catch (DateTimeParseException ignored) {
            // fall through
        }
        try {
            LocalDate.parse(value);
            return Optional.of(value);
        } catch (DateTimeParseException ignored) {
            // fall through
        }
        try {
            java.time.LocalDateTime.parse(value);
            return Optional.of(value);
        } catch (DateTimeParseException ignored) {
            return Optional.empty();
        }
    }
}
