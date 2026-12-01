package net.taptech.jcrawler.utils.fetch;

import java.io.IOException;
import java.io.InputStream;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.PasswordAuthentication;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.zip.GZIPInputStream;

import net.taptech.jcrawler.utils.url.Urls;

/**
 * Default {@link UrlFetcher} built on {@code java.net.http.HttpClient}. Follows redirects, decodes gzip and
 * caches one client per proxy URL.
 */
public final class JdkUrlFetcher implements UrlFetcher {

    private static final String NO_PROXY = "";

    private final Map<String, HttpClient> clients = new ConcurrentHashMap<>();

    @Override
    public FetchResult fetch(String url, FetchOptions options) throws IOException {
        FetchOptions effective = options == null ? FetchOptions.defaults() : options;
        HttpClient client = clients.computeIfAbsent(effective.proxyUrl().orElse(NO_PROXY), this::createClient);
        URI uri;
        try {
            uri = new URI(Urls.encodeLoosely(url.trim()));
        } catch (URISyntaxException e) {
            throw new IOException("Invalid URL: " + url, e);
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(effective.timeout());
        if ("HEAD".equals(effective.method())) {
            builder.method("HEAD", HttpRequest.BodyPublishers.noBody());
        } else {
            builder.method(effective.method(), HttpRequest.BodyPublishers.noBody());
        }
        for (Map.Entry<String, String> header : effective.headers().entrySet()) {
            builder.header(header.getKey(), header.getValue());
        }
        if (!effective.headers().containsKey("accept-encoding") && !effective.headers().containsKey("Accept-Encoding")) {
            builder.header("Accept-Encoding", "gzip");
        }
        try {
            HttpResponse<InputStream> response = client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
            Map<String, String> headers = new LinkedHashMap<>();
            for (Map.Entry<String, List<String>> entry : response.headers().map().entrySet()) {
                headers.put(entry.getKey(), String.join(", ", entry.getValue()));
            }
            InputStream body = response.body();
            String encoding = response.headers().firstValue("content-encoding").orElse("");
            if (encoding.toLowerCase().contains("gzip")) {
                body = new GZIPInputStream(body);
                headers.remove("content-encoding");
                headers.remove("Content-Encoding");
            }
            return new FetchResult(response.statusCode(), headers, body, response.uri().toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Request interrupted: " + url, e);
        }
    }

    private HttpClient createClient(String proxyUrl) {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL);
        if (!proxyUrl.isEmpty()) {
            URI proxy = URI.create(proxyUrl);
            int port = proxy.getPort() == -1 ? 8080 : proxy.getPort();
            builder.proxy(ProxySelector.of(new InetSocketAddress(proxy.getHost(), port)));
            String userInfo = proxy.getUserInfo();
            if (userInfo != null && userInfo.contains(":")) {
                String user = userInfo.substring(0, userInfo.indexOf(':'));
                String pass = userInfo.substring(userInfo.indexOf(':') + 1);
                builder.authenticator(new Authenticator() {
                    @Override
                    protected PasswordAuthentication getPasswordAuthentication() {
                        return new PasswordAuthentication(user, pass.toCharArray());
                    }
                });
            }
        }
        return builder.build();
    }
}
