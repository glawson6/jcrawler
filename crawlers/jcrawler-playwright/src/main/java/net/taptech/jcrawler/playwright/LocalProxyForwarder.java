package net.taptech.jcrawler.playwright;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/**
 * A tiny anonymizing HTTP proxy on 127.0.0.1 that a browser can use without credentials. Each browser connection
 * (a {@code CONNECT} tunnel or an absolute-URI request) is forwarded to the upstream proxy with the upstream's
 * credentials added as {@code Proxy-Authorization}; an {@code https://} upstream is reached over TLS with
 * certificate checks disabled (the point of {@code ignoreProxyCertificate}). Bytes are piped both ways on
 * virtual threads; one browser request per connection ({@code Proxy-Connection: close}).
 *
 * <p>Ported from packages/browser-pool/src/anonymize-proxy.ts (proxy-chain's anonymizeProxy).
 */
public final class LocalProxyForwarder implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(LocalProxyForwarder.class);
    private static final int MAX_HEAD = 64 * 1024;

    private final URI upstream;
    private final boolean ignoreUpstreamCertificate;
    private final ServerSocket server;
    private final Thread acceptor;
    private final Set<Socket> open = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Optional<String> proxyAuthorization;

    private LocalProxyForwarder(URI upstream, boolean ignoreUpstreamCertificate) throws IOException {
        this.upstream = upstream;
        this.ignoreUpstreamCertificate = ignoreUpstreamCertificate;
        this.proxyAuthorization = basicAuth(upstream);
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        this.acceptor = Thread.ofVirtual().name("jcrawler-proxy-forwarder-" + server.getLocalPort()).start(this::acceptLoop);
    }

    /** Starts a forwarder for {@code upstreamProxyUrl} ({@code http://[user:pass@]host:port} or {@code https://...}). */
    public static LocalProxyForwarder start(String upstreamProxyUrl, boolean ignoreUpstreamCertificate) throws IOException {
        URI u = URI.create(upstreamProxyUrl);
        if (u.getHost() == null) {
            throw new IllegalArgumentException("Invalid proxy URL: " + upstreamProxyUrl);
        }
        return new LocalProxyForwarder(u, ignoreUpstreamCertificate);
    }

    /** The URL the browser should use as its proxy: {@code http://127.0.0.1:<port>}. */
    public String address() {
        return "http://127.0.0.1:" + server.getLocalPort();
    }

    public int port() {
        return server.getLocalPort();
    }

    public URI upstream() {
        return upstream;
    }

    public boolean isClosed() {
        return closed.get();
    }

    static Optional<String> basicAuth(URI upstream) {
        if (upstream.getRawUserInfo() == null) {
            return Optional.empty();
        }
        String[] parts = upstream.getRawUserInfo().split(":", 2);
        String user = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
        String pass = parts.length > 1 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
        return Optional.of("Basic " + Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8)));
    }

    private void acceptLoop() {
        while (!closed.get()) {
            Socket client;
            try {
                client = server.accept();
            } catch (IOException e) {
                if (!closed.get()) {
                    LOG.debug("forwarder accept failed: {}", e.toString());
                }
                return;
            }
            open.add(client);
            Thread.ofVirtual().name("jcrawler-proxy-conn").start(() -> {
                try {
                    handle(client);
                } catch (IOException e) {
                    LOG.debug("forwarder connection failed: {}", e.toString());
                } finally {
                    closeQuietly(client);
                    open.remove(client);
                }
            });
        }
    }

    private void handle(Socket client) throws IOException {
        client.setTcpNoDelay(true);
        InputStream in = client.getInputStream();
        byte[] head = readHead(in);
        if (head == null) {
            return;
        }
        List<String> lines = new ArrayList<>(List.of(new String(head, StandardCharsets.ISO_8859_1).split("\r\n")));
        if (lines.isEmpty() || lines.get(0).isBlank()) {
            return;
        }
        StringBuilder rewritten = new StringBuilder(lines.get(0)).append("\r\n");
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.isEmpty()) {
                continue;
            }
            String lower = line.toLowerCase();
            if (lower.startsWith("proxy-authorization:") || lower.startsWith("proxy-connection:") || lower.startsWith("connection:")) {
                continue;
            }
            rewritten.append(line).append("\r\n");
        }
        proxyAuthorization.ifPresent(a -> rewritten.append("Proxy-Authorization: ").append(a).append("\r\n"));
        rewritten.append("Proxy-Connection: close\r\n\r\n");
        Socket upstreamSocket = connectUpstream();
        open.add(upstreamSocket);
        try {
            OutputStream upOut = upstreamSocket.getOutputStream();
            upOut.write(rewritten.toString().getBytes(StandardCharsets.ISO_8859_1));
            upOut.flush();
            Thread pump = Thread.ofVirtual().start(() -> pipe(upstreamSocket, client));
            pipe(client, upstreamSocket);
            try {
                pump.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        } finally {
            closeQuietly(upstreamSocket);
            open.remove(upstreamSocket);
        }
    }

    private Socket connectUpstream() throws IOException {
        int port = upstream.getPort() > 0 ? upstream.getPort() : ("https".equalsIgnoreCase(upstream.getScheme()) ? 443 : 80);
        Socket plain = new Socket();
        plain.connect(new InetSocketAddress(upstream.getHost(), port), 30_000);
        plain.setTcpNoDelay(true);
        if (!"https".equalsIgnoreCase(upstream.getScheme())) {
            return plain;
        }
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            if (ignoreUpstreamCertificate) {
                context.init(null, new TrustManager[]{new X509TrustManager() {
                    @Override public void checkClientTrusted(X509Certificate[] chain, String authType) { }
                    @Override public void checkServerTrusted(X509Certificate[] chain, String authType) { }
                    @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                }}, null);
            } else {
                context.init(null, null, null);
            }
            SSLSocketFactory factory = context.getSocketFactory();
            SSLSocket tls = (SSLSocket) factory.createSocket(plain, upstream.getHost(), port, true);
            tls.setUseClientMode(true);
            tls.startHandshake();
            return tls;
        } catch (GeneralSecurityException e) {
            closeQuietly(plain);
            throw new IOException("TLS to upstream proxy failed", e);
        }
    }

    private static byte[] readHead(InputStream in) throws IOException {
        byte[] buf = new byte[MAX_HEAD];
        int n = 0;
        while (n < buf.length) {
            int b = in.read();
            if (b < 0) {
                return n == 0 ? null : java.util.Arrays.copyOf(buf, n);
            }
            buf[n++] = (byte) b;
            if (n >= 4 && buf[n - 4] == '\r' && buf[n - 3] == '\n' && buf[n - 2] == '\r' && buf[n - 1] == '\n') {
                return java.util.Arrays.copyOf(buf, n);
            }
        }
        throw new IOException("request head too large");
    }

    private static void pipe(Socket from, Socket to) {
        byte[] buf = new byte[16 * 1024];
        try {
            InputStream in = from.getInputStream();
            OutputStream out = to.getOutputStream();
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
                out.flush();
            }
            try {
                to.shutdownOutput();
            } catch (IOException ignored) {
                // peer gone
            }
        } catch (IOException e) {
            closeQuietly(to);
        }
    }

    private static void closeQuietly(Socket s) {
        try {
            s.close();
        } catch (IOException ignored) {
            // best effort
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                server.close();
            } catch (IOException ignored) {
                // best effort
            }
            for (Socket s : open) {
                closeQuietly(s);
            }
            open.clear();
        }
    }
}
