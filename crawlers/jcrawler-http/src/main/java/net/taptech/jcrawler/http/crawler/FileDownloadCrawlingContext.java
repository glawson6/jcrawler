package net.taptech.jcrawler.http.crawler;

import net.taptech.jcrawler.basic.crawler.CrawlingContext;
import net.taptech.jcrawler.http.HttpResponse;
import net.taptech.jcrawler.http.client.ContentType;

import java.io.InputStream;

/**
 * Context of {@link FileDownload}: the response with an unread body. Read it with {@link #stream()} or
 * {@link HttpResponse#bytes()}; the crawler closes it after the handler.
 *
 * <p>Ported from packages/http-crawler/src/internals/file-download.ts ({@code FileDownloadCrawlingContext}).
 */
public interface FileDownloadCrawlingContext extends CrawlingContext {
    HttpResponse response();

    ContentType contentType();

    /** The single-use body stream. */
    default InputStream stream() {
        return response().bodyStream();
    }
}
