package net.taptech.jcrawler.request;

import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.http.HttpRequestSpec;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.SendOptions;
import net.taptech.jcrawler.utils.fetch.FetchOptions;
import net.taptech.jcrawler.utils.fetch.FetchResult;
import net.taptech.jcrawler.utils.fetch.JdkUrlFetcher;
import net.taptech.jcrawler.utils.url.Urls;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Downloads a {@code requestsFromUrl} list and turns it into request options.
 *
 * <p>Ported from packages/utils/src/internals/extract-urls.ts ({@code downloadListOfUrls}) and the
 * {@code fetchRequestsFromUrl} helpers in request-queue.ts / request-list.ts.
 */
public final class UrlListDownloader {

    private UrlListDownloader() {
    }

    public static List<String> downloadListOfUrls(String url, Optional<Pattern> regex, Optional<String> proxyUrl, Optional<HttpClient> httpClient) {
        String text;
        try {
            if (httpClient.isPresent()) {
                HttpResponse response = httpClient.get().send(HttpRequestSpec.builder(url).build(),
                        SendOptions.builder().proxyUrl(proxyUrl.orElse(null)).timeout(Duration.ofSeconds(60)).build());
                text = response.text(StandardCharsets.UTF_8);
            } else {
                FetchOptions options = FetchOptions.get(Duration.ofSeconds(60));
                if (proxyUrl.isPresent()) {
                    options = options.withProxyUrl(proxyUrl.get());
                }
                try (FetchResult result = new JdkUrlFetcher().fetch(url, options)) {
                    if (result.status() >= 400) {
                        throw new IOException("HTTP " + result.status());
                    }
                    text = new String(result.bytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException | RuntimeException e) {
            throw new IllegalStateException("Cannot fetch a request list from " + url + ": " + e, e);
        }
        return Urls.extractUrls(text, regex.orElse(Urls.URL_NO_COMMAS_REGEX));
    }

    /** Expands a {@link RequestSource.FromUrlList} into one option set per extracted URL. */
    public static List<RequestOptions> expand(RequestSource.FromUrlList source, Optional<String> proxyUrl, Optional<HttpClient> httpClient) {
        List<String> urls = downloadListOfUrls(source.requestsFromUrl(), source.regex(), proxyUrl, httpClient);
        List<RequestOptions> out = new ArrayList<>(urls.size());
        for (String u : urls) {
            out.add(source.shared().toBuilder().url(u).build());
        }
        return out;
    }
}
