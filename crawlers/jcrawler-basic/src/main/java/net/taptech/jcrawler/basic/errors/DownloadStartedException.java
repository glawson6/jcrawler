package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.JCrawlerException;

/** A navigation turned into a file download; the session is not penalised. Ported from packages/basic-crawler/src/internals/errors.ts. */
public class DownloadStartedException extends JCrawlerException {
    public DownloadStartedException(String message) {
        super(message);
    }
}
