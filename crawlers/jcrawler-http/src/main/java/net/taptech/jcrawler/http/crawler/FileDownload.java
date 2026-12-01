package net.taptech.jcrawler.http.crawler;

import net.taptech.jcrawler.basic.crawler.BasicCrawler;
import net.taptech.jcrawler.basic.crawler.BasicCrawlerOptions;
import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.basic.crawler.DelegatingCrawlingContext;
import net.taptech.jcrawler.basic.pipeline.CleanupRegistrar;
import net.taptech.jcrawler.basic.pipeline.ContextPipeline;
import net.taptech.jcrawler.http.HttpHeaders;
import net.taptech.jcrawler.http.HttpRequestSpec;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.RedirectMode;
import net.taptech.jcrawler.http.SendOptions;
import net.taptech.jcrawler.http.client.ContentType;
import net.taptech.jcrawler.http.client.ContentTypes;
import net.taptech.jcrawler.request.HttpMethod;
import net.taptech.jcrawler.request.Request;

import java.util.Map;

/**
 * Downloads files: the handler receives the response with its body still streaming, so large files never need to
 * fit in memory. The body is closed (and the download aborted on failure) after the handler.
 *
 * <p>Ported from packages/http-crawler/src/internals/file-download.ts.
 */
public class FileDownload extends BasicCrawler<FileDownloadCrawlingContext> {

    private final boolean ignoreTlsErrors;

    public FileDownload(BasicCrawlerOptions<FileDownloadCrawlingContext> options) {
        this(options, false);
    }

    public FileDownload(BasicCrawlerOptions<FileDownloadCrawlingContext> options, boolean ignoreTlsErrors) {
        super(options);
        this.ignoreTlsErrors = ignoreTlsErrors;
    }

    @Override
    protected ContextPipeline<CrawlingContext, FileDownloadCrawlingContext> buildContextPipeline() {
        return ContextPipeline.<CrawlingContext>create().compose(this::initiateDownload);
    }

    private FileDownloadCrawlingContext initiateDownload(CrawlingContext ctx, CleanupRegistrar cleanups) throws Exception {
        Request request = ctx.request();
        HttpHeaders headers = HttpHeaders.of(request.headers());
        HttpRequestSpec.Builder spec = HttpRequestSpec.builder(request.url()).method(request.method()).headers(headers).redirect(RedirectMode.FOLLOW);
        HttpMethod m = request.method();
        if (m == HttpMethod.POST || m == HttpMethod.PUT || m == HttpMethod.PATCH) {
            spec.body(request.payload().orElse(new byte[0]));
        }
        SendOptions.Builder send = SendOptions.builder().session(ctx.session()).ignoreTlsErrors(ignoreTlsErrors)
                .budget(ctx.budget()).cancel(ctx.cancellation());
        ctx.proxyInfo().ifPresent(p -> send.proxyUrl(p.url()));
        HttpResponse response = httpClient.send(spec.build(), send.build());
        ContentType contentType = ContentTypes.parse(response);
        request.setUrl(response.url().toString());
        request.setLoadedUrl(response.url().toString());
        cleanups.register(error -> response.close());
        return new Context(ctx, response, contentType);
    }

    private static final class Context extends DelegatingCrawlingContext implements FileDownloadCrawlingContext {
        private final HttpResponse response;
        private final ContentType contentType;

        Context(CrawlingContext delegate, HttpResponse response, ContentType contentType) {
            super(delegate);
            this.response = response;
            this.contentType = contentType;
        }

        @Override public HttpResponse response() { return response; }
        @Override public ContentType contentType() { return contentType; }
    }

    /** Convenience for handlers that only need the unused map-based header view. */
    static Map<String, String> headersOf(Request request) {
        return request.headers();
    }
}
