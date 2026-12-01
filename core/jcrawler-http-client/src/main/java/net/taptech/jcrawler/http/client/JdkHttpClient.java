package net.taptech.jcrawler.http.client;

import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.http.BodySource;
import net.taptech.jcrawler.http.HttpHeaders;
import net.taptech.jcrawler.http.HttpRequestSpec;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.proxy.ProxyInfo;
import net.taptech.jcrawler.utils.LruCache;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.io.InputStream;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;

/**
 * {@link AbstractHttpClient} on {@code java.net.http.HttpClient}: HTTP/2, per-proxy client cache,
 * proxy authentication, optional trust-all TLS, browser-like headers, transparent gzip/deflate decoding
 * and cooperative cancellation through {@code sendAsync} future cancellation.
 *
 * <p>Known limitations: the JDK TLS stack has its own ClientHello fingerprint (no browser impersonation);
 * when {@code ignoreTlsErrors} is set only certificate-chain errors are ignored, hostname verification
 * stays on (the JDK offers no per-client switch); HTTP/2 through a proxy may fall back to HTTP/1.1.
 *
 * <p>Ported from packages/http-client/src/fetch-http-client.ts and the header behaviour of
 * packages/impit-client/src/index.ts.
 */
public class JdkHttpClient extends AbstractHttpClient {

    private static final Logger LOG = LoggerFactory.getLogger(JdkHttpClient.class);
    private static final Set<String> RESTRICTED_HEADERS = Set.of("connection", "content-length", "expect", "upgrade");
    private static final boolean BROTLI_AVAILABLE = detectBrotli();

    static {
        String disabled = System.getProperty("jdk.http.auth.tunneling.disabledSchemes");
        if (disabled == null) {
            // The JDK disables Basic auth over CONNECT tunnels by default; authenticated HTTPS proxies need it.
            System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
        } else if (!disabled.isEmpty()) {
            LOG.warn("jdk.http.auth.tunneling.disabledSchemes is set to '{}'; Basic auth to HTTPS proxies may fail", disabled);
        }
        if (System.getProperty("jdk.httpclient.allowRestrictedHeaders") == null) {
            System.setProperty("jdk.httpclient.allowRestrictedHeaders", "host");
        }
    }

    private final Options options;
    private final java.net.http.HttpClient prebuilt;
    private final LruCache<ClientKey, java.net.http.HttpClient> clients;
    private final BrowserHeaderGenerator headerGenerator;

    public JdkHttpClient() {
        this(Options.builder().build());
    }

    public JdkHttpClient(Options options) {
        this.options = options;
        this.prebuilt = null;
        this.clients = new LruCache<>(Math.max(1, options.clientCacheSize()));
        this.headerGenerator = options.headerGenerator();
    }

    /** Uses an externally built client (proxy/TLS options of the spec are then ignored with a warning). */
    public JdkHttpClient(java.net.http.HttpClient prebuilt) {
        this(prebuilt, Options.builder().build());
    }

    public JdkHttpClient(java.net.http.HttpClient prebuilt, Options options) {
        this.options = options;
        this.prebuilt = prebuilt;
        this.clients = new LruCache<>(1);
        this.headerGenerator = options.headerGenerator();
    }

    public Options options() {
        return options;
    }

    /** Number of engine clients currently cached (one per proxy/TLS combination). */
    public int cachedClientCount() {
        return clients.size();
    }

    public static boolean brotliAvailable() {
        return BROTLI_AVAILABLE;
    }

    @Override
    protected HttpResponse fetch(HttpRequestSpec request, FetchOptions fo) throws IOException {
        java.net.http.HttpClient client = clientFor(fo);
        HttpRequest jdkRequest = toJdkRequest(request, fo);
        CancellationToken cancel = fo.cancel();
        cancel.checkpoint();
        CompletableFuture<java.net.http.HttpResponse<InputStream>> future =
                client.sendAsync(jdkRequest, java.net.http.HttpResponse.BodyHandlers.ofInputStream());
        cancel.onCancel(() -> future.cancel(true));
        java.net.http.HttpResponse<InputStream> resp;
        try {
            resp = future.get();
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while sending request to " + request.url(), e);
        } catch (CancellationException e) {
            throw new IOException("Request cancelled: " + cancel.reason().orElse("cancelled"));
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof HttpTimeoutException te) {
                throw te;
            }
            if (cause instanceof IOException ioe) {
                throw ioe;
            }
            if (cause instanceof CancellationException) {
                throw new IOException("Request cancelled: " + cancel.reason().orElse("cancelled"));
            }
            throw new IOException("Request to " + request.url() + " failed: " + cause, cause);
        }
        Optional<Long> deadline = fo.timeout().map(t -> System.nanoTime() + t.toNanos());
        InputStream body = new DeadlineInputStream(resp.body(), cancel, deadline);
        HttpHeaders headers = HttpHeaders.ofMultimap(resp.headers().map());
        body = decode(body, headers);
        return new HttpResponse(resp.statusCode(), StatusText.of(resp.statusCode()), headers, resp.uri(), body);
    }

    private HttpRequest toJdkRequest(HttpRequestSpec request, FetchOptions fo) {
        HttpRequest.Builder b = HttpRequest.newBuilder(request.url());
        fo.timeout().ifPresent(t -> b.timeout(t.isZero() || t.isNegative() ? Duration.ofMillis(1) : t));
        HttpHeaders headers = request.headers().copy();
        if (options.generateBrowserHeaders()) {
            HttpHeaders generated = headerGenerator.generate(fo.fingerprint(), request.url(), Optional.empty(), fo.seed(), supportedEncodings());
            // Rebuild in browser order: generated headers first (unless overridden), then explicit extras.
            HttpHeaders merged = new HttpHeaders();
            for (String name : generated.names()) {
                if (headers.contains(name)) {
                    for (String v : headers.all(name)) {
                        merged.add(name, v);
                    }
                } else {
                    for (String v : generated.all(name)) {
                        merged.add(name, v);
                    }
                }
            }
            for (String name : headers.names()) {
                if (!merged.contains(name)) {
                    for (String v : headers.all(name)) {
                        merged.add(name, v);
                    }
                }
            }
            headers = merged;
        } else if (!headers.contains("accept-encoding")) {
            headers.set("accept-encoding", String.join(", ", supportedEncodings()));
        }
        for (String name : headers.names()) {
            if (RESTRICTED_HEADERS.contains(name)) {
                continue;
            }
            for (String value : headers.all(name)) {
                b.header(name, value);
            }
        }
        HttpRequest.BodyPublisher publisher = request.body()
                .map(JdkHttpClient::publisher)
                .orElse(HttpRequest.BodyPublishers.noBody());
        b.method(request.method().name(), publisher);
        return b.build();
    }

    private static HttpRequest.BodyPublisher publisher(BodySource body) {
        if (body instanceof BodySource.Bytes bytes) {
            return HttpRequest.BodyPublishers.ofByteArray(bytes.bytes());
        }
        return body.length()
                .map(len -> HttpRequest.BodyPublishers.fromPublisher(HttpRequest.BodyPublishers.ofInputStream(body::open), len))
                .orElseGet(() -> HttpRequest.BodyPublishers.ofInputStream(body::open));
    }

    static List<String> supportedEncodings() {
        List<String> enc = new ArrayList<>(List.of("gzip", "deflate"));
        if (BROTLI_AVAILABLE) {
            enc.add("br");
        }
        return enc;
    }

    private static InputStream decode(InputStream body, HttpHeaders headers) throws IOException {
        Optional<String> encoding = headers.first("content-encoding").map(s -> s.trim().toLowerCase(Locale.ROOT));
        if (encoding.isEmpty() || encoding.get().isEmpty() || encoding.get().equals("identity")) {
            return body;
        }
        InputStream decoded;
        switch (encoding.get()) {
            case "gzip", "x-gzip" -> decoded = new LazyGzipStream(body);
            case "deflate" -> decoded = new DeflateStream(body);
            case "br" -> {
                if (!BROTLI_AVAILABLE) {
                    return body;
                }
                decoded = brotli(body);
            }
            default -> {
                return body;
            }
        }
        headers.remove("content-encoding");
        headers.remove("content-length");
        return decoded;
    }

    private static InputStream brotli(InputStream body) throws IOException {
        try {
            Class<?> cls = Class.forName("org.brotli.dec.BrotliInputStream");
            return (InputStream) cls.getConstructor(InputStream.class).newInstance(body);
        } catch (ReflectiveOperationException e) {
            throw new IOException("Brotli decoder unavailable", e);
        }
    }

    private static boolean detectBrotli() {
        try {
            Class.forName("org.brotli.dec.BrotliInputStream");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    private java.net.http.HttpClient clientFor(FetchOptions fo) {
        if (prebuilt != null) {
            if (fo.proxyUrl().isPresent()) {
                LOG.warn("Ignoring proxy {}: JdkHttpClient was built with a prebuilt java.net.http.HttpClient", fo.proxyUrl().get());
            }
            return prebuilt;
        }
        ClientKey key = new ClientKey(fo.proxyUrl(), fo.ignoreTlsErrors());
        if (!options.cacheClients()) {
            return buildClient(key);
        }
        return clients.computeIfAbsent(key, this::buildClient);
    }

    private java.net.http.HttpClient buildClient(ClientKey key) {
        java.net.http.HttpClient.Builder b = java.net.http.HttpClient.newBuilder()
                .version(options.version())
                .followRedirects(java.net.http.HttpClient.Redirect.NEVER)
                .connectTimeout(options.connectTimeout());
        options.executor().ifPresent(b::executor);
        if (key.proxyUrl().isPresent()) {
            ProxyInfo proxy = ProxyInfo.parse(key.proxyUrl().get());
            b.proxy(ProxySelector.of(new InetSocketAddress(proxy.hostname(), proxy.port())));
            if (proxy.username().isPresent()) {
                String user = proxy.username().get();
                char[] pass = proxy.password().orElse("").toCharArray();
                b.authenticator(new Authenticator() {
                    @Override
                    protected PasswordAuthentication getPasswordAuthentication() {
                        if (getRequestorType() == RequestorType.PROXY) {
                            return new PasswordAuthentication(user, pass);
                        }
                        return null;
                    }
                });
            }
        }
        if (key.ignoreTlsErrors()) {
            b.sslContext(trustAll());
        }
        return b.build();
    }

    private static SSLContext trustAll() {
        try {
            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(null, new TrustManager[] {new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }}, new SecureRandom());
            return ctx;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot create trust-all SSLContext", e);
        }
    }

    record ClientKey(Optional<String> proxyUrl, boolean ignoreTlsErrors) {
    }

    /** Gzip stream that tolerates an empty body (e.g. 204 with content-encoding set). */
    private static final class LazyGzipStream extends InputStream {
        private final InputStream raw;
        private InputStream delegate;

        LazyGzipStream(InputStream raw) {
            this.raw = raw;
        }

        private InputStream delegate() throws IOException {
            if (delegate == null) {
                java.io.PushbackInputStream pb = new java.io.PushbackInputStream(raw, 2);
                int b1 = pb.read();
                if (b1 < 0) {
                    delegate = InputStream.nullInputStream();
                } else {
                    int b2 = pb.read();
                    if (b2 >= 0) {
                        pb.unread(b2);
                    }
                    pb.unread(b1);
                    delegate = (b1 == 0x1f && b2 == 0x8b) ? new GZIPInputStream(pb) : pb;
                }
            }
            return delegate;
        }

        @Override
        public int read() throws IOException {
            return delegate().read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            return delegate().read(b, off, len);
        }

        @Override
        public void close() throws IOException {
            raw.close();
        }
    }

    /** Deflate stream that falls back to raw deflate when the zlib header is missing. */
    private static final class DeflateStream extends InputStream {
        private final java.io.PushbackInputStream raw;
        private InputStream delegate;

        DeflateStream(InputStream raw) {
            this.raw = new java.io.PushbackInputStream(raw, 1);
        }

        private InputStream delegate() throws IOException {
            if (delegate == null) {
                int first = raw.read();
                if (first < 0) {
                    delegate = InputStream.nullInputStream();
                } else {
                    raw.unread(first);
                    boolean zlib = (first & 0x0f) == 8;
                    delegate = new InflaterInputStream(raw, new Inflater(!zlib));
                }
            }
            return delegate;
        }

        @Override
        public int read() throws IOException {
            return delegate().read();
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            try {
                return delegate().read(b, off, len);
            } catch (ZipException e) {
                throw new IOException("Invalid deflate body", e);
            }
        }

        @Override
        public void close() throws IOException {
            raw.close();
        }
    }

    /** Engine options. */
    public record Options(
            Duration connectTimeout,
            java.net.http.HttpClient.Version version,
            boolean cacheClients,
            int clientCacheSize,
            BrowserHeaderGenerator headerGenerator,
            boolean generateBrowserHeaders,
            Optional<Executor> executor) {

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private Duration connectTimeout = Duration.ofSeconds(30);
            private java.net.http.HttpClient.Version version = java.net.http.HttpClient.Version.HTTP_2;
            private boolean cacheClients = true;
            private int clientCacheSize = 10;
            private BrowserHeaderGenerator headerGenerator = BrowserHeaderGenerator.defaultGenerator();
            private boolean generateBrowserHeaders = true;
            private Executor executor;

            public Builder connectTimeout(Duration v) { connectTimeout = v; return this; }
            public Builder version(java.net.http.HttpClient.Version v) { version = v; return this; }
            public Builder cacheClients(boolean v) { cacheClients = v; return this; }
            public Builder clientCacheSize(int v) { clientCacheSize = v; return this; }
            public Builder headerGenerator(BrowserHeaderGenerator v) { headerGenerator = v; return this; }
            public Builder generateBrowserHeaders(boolean v) { generateBrowserHeaders = v; return this; }
            public Builder executor(Executor v) { executor = v; return this; }

            public Options build() {
                return new Options(connectTimeout, version, cacheClients, clientCacheSize, headerGenerator, generateBrowserHeaders, Optional.ofNullable(executor));
            }
        }
    }
}
