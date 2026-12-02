package net.taptech.jcrawler.http.reactornetty;

import com.aayushatharva.brotli4j.Brotli4jLoader;
import com.aayushatharva.brotli4j.decoder.BrotliInputStream;
import com.aayushatharva.brotli4j.decoder.Decoder;
import com.aayushatharva.brotli4j.decoder.DecoderJNI;
import com.aayushatharva.brotli4j.decoder.DirectDecompress;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.http.HttpMethod;
import io.netty.handler.ssl.ApplicationProtocolConfig;
import io.netty.handler.ssl.ApplicationProtocolNames;
import io.netty.handler.ssl.OpenSsl;
import io.netty.handler.ssl.OpenSslCertificateCompressionAlgorithm;
import io.netty.handler.ssl.OpenSslCertificateCompressionConfig;
import io.netty.handler.ssl.OpenSslContextOption;
import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import io.netty.handler.ssl.SslProvider;
import io.netty.handler.ssl.SupportedCipherSuiteFilter;
import io.netty.handler.ssl.util.InsecureTrustManagerFactory;
import net.taptech.jcrawler.core.CancellationToken;
import net.taptech.jcrawler.http.BodySource;
import net.taptech.jcrawler.http.HttpHeaders;
import net.taptech.jcrawler.http.HttpRequestSpec;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.client.AbstractHttpClient;
import net.taptech.jcrawler.http.client.BrowserHeaderGenerator;
import net.taptech.jcrawler.http.client.FetchOptions;
import net.taptech.jcrawler.proxy.ProxyInfo;
import net.taptech.jcrawler.utils.LruCache;
import org.reactivestreams.Subscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.Disposable;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.HttpProtocol;
import reactor.netty.http.client.HttpClientResponse;
import reactor.netty.resources.ConnectionProvider;
import reactor.netty.transport.ProxyProvider;

import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLException;
import java.io.IOException;
import java.io.InputStream;
import java.io.PushbackInputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

/**
 * Ported from packages/impit-client (TLS/HTTP2 shaping only).
 *
 * <p>An {@code HttpClient} engine on reactor-netty with BoringSSL. Its ClientHello carries Chrome's cipher list and
 * order, Chrome's supported groups (including the X25519MLKEM768 hybrid when the BoringSSL build accepts it), OCSP
 * status_request and ALPN h2/http/1.1; see docs/FINGERPRINT.md for the measurement. Redirects, cookies and
 * fingerprinted headers come from {@link AbstractHttpClient}; bodies stream through a deadline- and
 * cancellation-aware {@link InputStream}, so the Netty event loop is never blocked.
 */
public class ReactorNettyHttpClient extends AbstractHttpClient {

    private static final Logger LOG = LoggerFactory.getLogger(ReactorNettyHttpClient.class);
    private static final Set<String> RESTRICTED_HEADERS = Set.of("connection", "content-length", "expect", "upgrade", "host", "transfer-encoding");
    /** brotli4j with its native library; when it fails to load, {@code br} is neither advertised nor used for certificates. */
    private static final boolean BROTLI_AVAILABLE = loadBrotli();
    private static final int PREFETCH_CHUNKS = 16;

    private final Options options;
    private final BrowserHeaderGenerator headerGenerator;
    private final ConnectionProvider connectionProvider;
    private final LruCache<ClientKey, reactor.netty.http.client.HttpClient> clients;
    private final TlsProfile tlsProfile;
    private final SslContext sslContext;
    private final SslContext insecureSslContext;
    private final AtomicBoolean closed = new AtomicBoolean();

    public ReactorNettyHttpClient() {
        this(Options.builder().build());
    }

    public ReactorNettyHttpClient(Options options) {
        if (!OpenSsl.isAvailable()) {
            throw new IllegalStateException("BoringSSL is not available (io.netty:netty-tcnative-boringssl-static with a classifier for this platform is required)",
                    OpenSsl.unavailabilityCause());
        }
        this.options = options;
        this.headerGenerator = options.headerGenerator();
        this.connectionProvider = ConnectionProvider.builder("jcrawler-netty").maxConnections(500).build();
        this.clients = new LruCache<>(Math.max(1, options.maxCachedClients()));
        Built built = buildSslContexts(options);
        this.tlsProfile = built.profile();
        this.sslContext = built.secure();
        this.insecureSslContext = built.insecure();
    }

    public Options options() {
        return options;
    }

    /** The TLS settings actually applied (after any fallbacks). */
    public TlsProfile tlsProfile() {
        return tlsProfile;
    }

    public int cachedClientCount() {
        return clients.size();
    }

    public static boolean brotliAvailable() {
        return BROTLI_AVAILABLE;
    }

    public static boolean brotliBodyDecodingAvailable() {
        return BROTLI_AVAILABLE;
    }

    private static boolean loadBrotli() {
        try {
            Brotli4jLoader.ensureAvailability();
            return true;
        } catch (Throwable t) {
            LOG.warn("brotli4j native library unavailable; 'br' content encoding and TLS certificate compression are disabled: {}", t.toString());
            return false;
        }
    }

    // --- TLS ---

    private record Built(TlsProfile profile, SslContext secure, SslContext insecure) {
    }

    private static Built buildSslContexts(Options options) {
        List<String> ciphers = options.chromeCipherProfile() ? TlsProfile.CHROME_CIPHERS : List.of();
        List<String> alpn = options.http2Enabled() ? List.of(ApplicationProtocolNames.HTTP_2, ApplicationProtocolNames.HTTP_1_1) : List.of(ApplicationProtocolNames.HTTP_1_1);
        List<List<String>> groupCandidates = options.chromeCipherProfile()
                ? List.of(TlsProfile.CHROME_GROUPS, TlsProfile.CLASSIC_GROUPS, List.of())
                : List.of(List.of());
        boolean wantCompression = options.chromeCipherProfile() && BROTLI_AVAILABLE;
        SSLException last = null;
        for (List<String> groups : groupCandidates) {
            for (boolean compression : wantCompression ? new boolean[]{true, false} : new boolean[]{false}) {
                try {
                    SslContext secure = build(ciphers, groups, options.chromeCipherProfile(), compression, alpn, false);
                    SslContext insecure = build(ciphers, groups, options.chromeCipherProfile(), compression, alpn, true);
                    TlsProfile profile = new TlsProfile("BoringSSL " + OpenSsl.versionString(), new ArrayList<>(secure.cipherSuites()), groups,
                            options.chromeCipherProfile(), compression, alpn, options.chromeCipherProfile());
                    if (!groups.equals(groupCandidates.get(0)) || compression != wantCompression) {
                        LOG.info("TLS profile fell back to groups={} certificateCompression={}", groups, compression);
                    }
                    return new Built(profile, secure, insecure);
                } catch (SSLException | RuntimeException e) {
                    last = e instanceof SSLException s ? s : new SSLException(e);
                    LOG.debug("TLS profile groups={} compression={} rejected: {}", groups, compression, e.toString());
                }
            }
        }
        throw new IllegalStateException("Cannot build a BoringSSL context", last);
    }

    private static SslContext build(List<String> ciphers, List<String> groups, boolean ocsp, boolean compression, List<String> alpn, boolean insecure) throws SSLException {
        SslContextBuilder b = SslContextBuilder.forClient().sslProvider(SslProvider.OPENSSL)
                .applicationProtocolConfig(new ApplicationProtocolConfig(ApplicationProtocolConfig.Protocol.ALPN,
                        ApplicationProtocolConfig.SelectorFailureBehavior.NO_ADVERTISE,
                        ApplicationProtocolConfig.SelectedListenerFailureBehavior.ACCEPT, alpn));
        if (!ciphers.isEmpty()) {
            b.ciphers(ciphers, SupportedCipherSuiteFilter.INSTANCE);
        }
        if (!groups.isEmpty()) {
            b.option(OpenSslContextOption.GROUPS, groups.toArray(String[]::new));
        }
        if (ocsp) {
            b.enableOcsp(true);
        }
        if (compression) {
            b.option(OpenSslContextOption.CERTIFICATE_COMPRESSION_ALGORITHMS, OpenSslCertificateCompressionConfig.newBuilder()
                    .addAlgorithm(new BrotliCertificateDecompressor(), OpenSslCertificateCompressionConfig.AlgorithmMode.Decompress).build());
        }
        if (insecure) {
            b.trustManager(InsecureTrustManagerFactory.INSTANCE);
        }
        return b.build();
    }

    /** RFC 8879 certificate decompression (algorithm 2, brotli) through brotli4j. */
    static final class BrotliCertificateDecompressor implements OpenSslCertificateCompressionAlgorithm {
        @Override
        public byte[] compress(SSLEngine engine, byte[] input) {
            throw new UnsupportedOperationException("decompress-only");
        }

        @Override
        public byte[] decompress(SSLEngine engine, int uncompressedLen, byte[] input) {
            try {
                DirectDecompress result = Decoder.decompress(input);
                if (result.getResultStatus() != DecoderJNI.Status.DONE) {
                    throw new IllegalStateException("brotli certificate decompression failed: " + result.getResultStatus());
                }
                byte[] out = result.getDecompressedData();
                if (out.length != uncompressedLen) {
                    throw new IllegalStateException("brotli certificate decompression produced " + out.length + " bytes, expected " + uncompressedLen);
                }
                return out;
            } catch (IOException e) {
                throw new IllegalStateException("brotli certificate decompression failed", e);
            }
        }

        @Override
        public int algorithmId() {
            return 2;
        }
    }

    // --- fetch ---

    @Override
    protected HttpResponse fetch(HttpRequestSpec request, FetchOptions fo) throws IOException {
        if (closed.get()) {
            throw new IOException("ReactorNettyHttpClient is closed");
        }
        CancellationToken cancel = fo.cancel();
        cancel.checkpoint();
        reactor.netty.http.client.HttpClient client = clientFor(fo);
        reactor.netty.http.client.HttpClient perRequest = fo.timeout().map(t -> client.responseTimeout(t.isPositive() ? t : Duration.ofMillis(1))).orElse(client);
        HttpHeaders headers = mergeHeaders(request, fo);
        Optional<Long> deadline = fo.timeout().map(t -> System.nanoTime() + t.toNanos());

        CompletableFuture<HttpClientResponse> head = new CompletableFuture<>();
        BodyBridge bridge = new BodyBridge(cancel, deadline);
        Flux<byte[]> body = perRequest
                .headers(h -> {
                    for (String name : headers.names()) {
                        if (RESTRICTED_HEADERS.contains(name)) {
                            continue;
                        }
                        h.remove(name);
                        for (String value : headers.all(name)) {
                            h.add(name, value);
                        }
                    }
                })
                .request(HttpMethod.valueOf(request.method().name()))
                .uri(request.url().toString())
                .send(publisher(request.body()))
                .responseConnection((res, conn) -> {
                    head.complete(res);
                    return conn.inbound().receive().map(ReactorNettyHttpClient::bytesOf);
                });
        body.subscribe(bridge);
        Runnable abort = () -> {
            IOException cancelled = new IOException("Request cancelled: " + cancel.reason().orElse("cancelled"));
            head.completeExceptionally(cancelled);
            bridge.fail(cancelled);
        };
        cancel.onCancel(abort);
        HttpClientResponse response;
        try {
            response = awaitHead(head, bridge, deadline, cancel, request.url());
        } catch (IOException e) {
            bridge.dispose();
            throw e;
        }
        HttpHeaders responseHeaders = new HttpHeaders();
        for (Map.Entry<String, String> e : response.responseHeaders()) {
            responseHeaders.add(e.getKey(), e.getValue());
        }
        InputStream stream = decode(bridge.asInputStream(), responseHeaders);
        URI finalUrl = resolveFinalUrl(request.url(), response);
        return new HttpResponse(response.status().code(), response.status().reasonPhrase(), responseHeaders, finalUrl, stream);
    }

    private static URI resolveFinalUrl(URI requested, HttpClientResponse response) {
        try {
            String uri = response.resourceUrl();
            if (uri != null && !uri.isBlank()) {
                return URI.create(uri);
            }
        } catch (RuntimeException ignored) {
            // fall back to the requested URL
        }
        return requested;
    }

    private HttpClientResponse awaitHead(CompletableFuture<HttpClientResponse> head, BodyBridge bridge, Optional<Long> deadline, CancellationToken cancel, URI url) throws IOException {
        try {
            if (deadline.isPresent()) {
                long remaining = deadline.get() - System.nanoTime();
                return head.get(Math.max(1, remaining), TimeUnit.NANOSECONDS);
            }
            return head.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted while sending request to " + url, e);
        } catch (TimeoutException e) {
            throw new HttpTimeoutException("request timed out: " + url);
        } catch (ExecutionException e) {
            throw translate(e.getCause(), cancel, url);
        }
    }

    private static IOException translate(Throwable cause, CancellationToken cancel, URI url) {
        if (cause instanceof IOException io) {
            if (isTimeout(io)) {
                HttpTimeoutException te = new HttpTimeoutException("request timed out: " + url);
                te.initCause(io);
                return te;
            }
            return io;
        }
        if (cause != null && isTimeout(cause)) {
            HttpTimeoutException te = new HttpTimeoutException("request timed out: " + url);
            te.initCause(cause);
            return te;
        }
        if (cancel.isCancelled()) {
            return new IOException("Request cancelled: " + cancel.reason().orElse("cancelled"), cause);
        }
        return new IOException("Request to " + url + " failed: " + (cause == null ? "unknown" : cause.toString()), cause);
    }

    private static boolean isTimeout(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) {
            String name = c.getClass().getName();
            if (c instanceof TimeoutException || name.contains("ReadTimeoutException") || name.contains("TimeoutException")) {
                return true;
            }
            if (c instanceof io.netty.channel.ConnectTimeoutException) {
                return true;
            }
        }
        return false;
    }

    private static byte[] bytesOf(ByteBuf buf) {
        return ByteBufUtil.getBytes(buf);
    }

    private static org.reactivestreams.Publisher<? extends ByteBuf> publisher(Optional<BodySource> body) {
        if (body.isEmpty()) {
            return Mono.empty();
        }
        BodySource source = body.get();
        if (source instanceof BodySource.Bytes bytes) {
            return Mono.just(Unpooled.wrappedBuffer(bytes.bytes()));
        }
        return Mono.fromCallable(() -> {
            try (InputStream in = source.open()) {
                return Unpooled.wrappedBuffer(in.readAllBytes());
            }
        });
    }

    private HttpHeaders mergeHeaders(HttpRequestSpec request, FetchOptions fo) {
        HttpHeaders headers = request.headers().copy();
        if (options.generateBrowserHeaders()) {
            HttpHeaders generated = headerGenerator.generate(fo.fingerprint(), request.url(), Optional.empty(), fo.seed(), supportedEncodings());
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
            return merged;
        }
        if (!headers.contains("accept-encoding")) {
            headers.set("accept-encoding", String.join(", ", supportedEncodings()));
        }
        return headers;
    }

    List<String> supportedEncodings() {
        List<String> enc = new ArrayList<>();
        for (String e : options.acceptEncodings()) {
            if (e.equals("br") && !BROTLI_AVAILABLE) {
                continue;
            }
            enc.add(e);
        }
        return enc;
    }

    // --- clients ---

    record ClientKey(Optional<String> proxyUrl, boolean ignoreTlsErrors) {
    }

    private reactor.netty.http.client.HttpClient clientFor(FetchOptions fo) {
        ClientKey key = new ClientKey(fo.proxyUrl(), fo.ignoreTlsErrors());
        return clients.computeIfAbsent(key, this::buildClient);
    }

    private reactor.netty.http.client.HttpClient buildClient(ClientKey key) {
        SslContext ctx = key.ignoreTlsErrors() ? insecureSslContext : sslContext;
        HttpProtocol[] protocols = options.http2Enabled() ? new HttpProtocol[]{HttpProtocol.H2, HttpProtocol.HTTP11} : new HttpProtocol[]{HttpProtocol.HTTP11};
        reactor.netty.http.client.HttpClient client = reactor.netty.http.client.HttpClient.create(connectionProvider)
                .protocol(protocols)
                .followRedirect(false)
                .compress(false)
                .disableRetry(true)
                .option(io.netty.channel.ChannelOption.CONNECT_TIMEOUT_MILLIS, (int) options.connectTimeout().toMillis())
                .secure(spec -> spec.sslContext(ctx));
        if (key.proxyUrl().isPresent()) {
            ProxyInfo proxy = ProxyInfo.parse(key.proxyUrl().get());
            client = client.proxy(spec -> {
                ProxyProvider.Builder b = spec.type(ProxyProvider.Proxy.HTTP).host(proxy.hostname()).port(proxy.port());
                if (proxy.username().isPresent()) {
                    String user = URLDecoder.decode(proxy.username().get(), StandardCharsets.UTF_8);
                    String pass = URLDecoder.decode(proxy.password().orElse(""), StandardCharsets.UTF_8);
                    b.username(user).password(u -> pass);
                }
            });
        }
        return client;
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            clients.clear();
            connectionProvider.disposeLater().block(Duration.ofSeconds(5));
        }
    }

    // --- body bridge ---

    /** Receives body chunks on the event loop and hands them to the caller's thread through a bounded queue. */
    private static final class BodyBridge extends BaseSubscriber<byte[]> {
        private static final Object END = new Object();
        private final LinkedBlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        private final CancellationToken cancel;
        private final Optional<Long> deadline;
        private volatile boolean done;

        BodyBridge(CancellationToken cancel, Optional<Long> deadline) {
            this.cancel = cancel;
            this.deadline = deadline;
        }

        @Override
        protected void hookOnSubscribe(Subscription subscription) {
            request(PREFETCH_CHUNKS);
        }

        @Override
        protected void hookOnNext(byte[] value) {
            queue.add(value);
        }

        @Override
        protected void hookOnComplete() {
            done = true;
            queue.add(END);
        }

        @Override
        protected void hookOnError(Throwable throwable) {
            done = true;
            queue.add(throwable);
        }

        @Override
        protected void hookOnCancel() {
            done = true;
            queue.add(END);
        }

        void fail(IOException error) {
            if (!done) {
                done = true;
                queue.add(error);
                dispose();
            }
        }

        InputStream asInputStream() {
            return new InputStream() {
                private byte[] current;
                private int pos;
                private boolean eof;

                private boolean fill() throws IOException {
                    while (current == null || pos >= current.length) {
                        if (eof) {
                            return false;
                        }
                        cancel.checkpoint();
                        Object next;
                        try {
                            if (deadline.isPresent()) {
                                long remaining = deadline.get() - System.nanoTime();
                                if (remaining <= 0) {
                                    throw timeout();
                                }
                                next = queue.poll(remaining, TimeUnit.NANOSECONDS);
                                if (next == null) {
                                    throw timeout();
                                }
                            } else {
                                next = queue.take();
                            }
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new IOException("Interrupted while reading the response body", e);
                        }
                        if (next == END) {
                            eof = true;
                            return false;
                        }
                        if (next instanceof Throwable t) {
                            eof = true;
                            if (t instanceof IOException io) {
                                throw io;
                            }
                            throw new IOException("Response body failed: " + t, t);
                        }
                        current = (byte[]) next;
                        pos = 0;
                        request(1);
                    }
                    return true;
                }

                private IOException timeout() {
                    dispose();
                    return new HttpTimeoutException("response body timed out");
                }

                @Override
                public int read() throws IOException {
                    if (!fill()) {
                        return -1;
                    }
                    return current[pos++] & 0xff;
                }

                @Override
                public int read(byte[] b, int off, int len) throws IOException {
                    if (len == 0) {
                        return 0;
                    }
                    if (!fill()) {
                        return -1;
                    }
                    int n = Math.min(len, current.length - pos);
                    System.arraycopy(current, pos, b, off, n);
                    pos += n;
                    return n;
                }

                @Override
                public void close() {
                    eof = true;
                    dispose();
                }
            };
        }
    }

    // --- decoding (same behaviour as JdkHttpClient) ---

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
                decoded = new LazyBrotliStream(body);
            }
            default -> {
                return body;
            }
        }
        headers.remove("content-encoding");
        headers.remove("content-length");
        return decoded;
    }

    private static final class LazyGzipStream extends InputStream {
        private final InputStream raw;
        private InputStream delegate;

        LazyGzipStream(InputStream raw) {
            this.raw = raw;
        }

        private InputStream delegate() throws IOException {
            if (delegate == null) {
                PushbackInputStream pb = new PushbackInputStream(raw, 2);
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

        @Override public int read() throws IOException { return delegate().read(); }
        @Override public int read(byte[] b, int off, int len) throws IOException { return delegate().read(b, off, len); }
        @Override public void close() throws IOException { raw.close(); }
    }

    private static final class DeflateStream extends InputStream {
        private final PushbackInputStream raw;
        private InputStream delegate;

        DeflateStream(InputStream raw) {
            this.raw = new PushbackInputStream(raw, 1);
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

        @Override public int read() throws IOException { return delegate().read(); }
        @Override public int read(byte[] b, int off, int len) throws IOException { return delegate().read(b, off, len); }
        @Override public void close() throws IOException { raw.close(); }
    }

    /** Opens the brotli decoder on first read so an empty or never-read body costs nothing. */
    private static final class LazyBrotliStream extends InputStream {
        private final InputStream raw;
        private InputStream delegate;

        LazyBrotliStream(InputStream raw) {
            this.raw = raw;
        }

        private InputStream delegate() throws IOException {
            if (delegate == null) {
                delegate = new BrotliInputStream(raw);
            }
            return delegate;
        }

        @Override public int read() throws IOException { return delegate().read(); }
        @Override public int read(byte[] b, int off, int len) throws IOException { return delegate().read(b, off, len); }
        @Override public void close() throws IOException { raw.close(); }
    }

    /** Engine options. */
    public record Options(
            int maxCachedClients,
            Duration connectTimeout,
            boolean http2Enabled,
            boolean chromeCipherProfile,
            List<String> acceptEncodings,
            BrowserHeaderGenerator headerGenerator,
            boolean generateBrowserHeaders) {

        public Options {
            if (maxCachedClients < 1) throw new IllegalArgumentException("maxCachedClients must be >= 1");
            if (connectTimeout == null || !connectTimeout.isPositive()) throw new IllegalArgumentException("connectTimeout must be > 0");
            acceptEncodings = acceptEncodings == null ? List.of("gzip", "deflate", "br") : List.copyOf(acceptEncodings);
            headerGenerator = headerGenerator == null ? BrowserHeaderGenerator.defaultGenerator() : headerGenerator;
        }

        public static Builder builder() {
            return new Builder();
        }

        public static final class Builder {
            private int maxCachedClients = 10;
            private Duration connectTimeout = Duration.ofSeconds(30);
            private boolean http2Enabled = true;
            private boolean chromeCipherProfile = true;
            private List<String> acceptEncodings = List.of("gzip", "deflate", "br");
            private BrowserHeaderGenerator headerGenerator = BrowserHeaderGenerator.defaultGenerator();
            private boolean generateBrowserHeaders = true;

            public Builder maxCachedClients(int v) { maxCachedClients = v; return this; }
            public Builder connectTimeout(Duration v) { connectTimeout = v; return this; }
            public Builder http2Enabled(boolean v) { http2Enabled = v; return this; }
            public Builder chromeCipherProfile(boolean v) { chromeCipherProfile = v; return this; }
            public Builder acceptEncodings(List<String> v) { acceptEncodings = v; return this; }
            public Builder headerGenerator(BrowserHeaderGenerator v) { headerGenerator = v; return this; }
            public Builder generateBrowserHeaders(boolean v) { generateBrowserHeaders = v; return this; }

            public Options build() {
                return new Options(maxCachedClients, connectTimeout, http2Enabled, chromeCipherProfile, acceptEncodings, headerGenerator, generateBrowserHeaders);
            }
        }
    }
}
