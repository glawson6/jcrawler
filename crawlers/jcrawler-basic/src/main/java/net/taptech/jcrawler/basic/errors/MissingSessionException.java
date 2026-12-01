package net.taptech.jcrawler.basic.errors;

import net.taptech.jcrawler.errors.JCrawlerException;

/** The session pool has no usable session (for the given id). Ported from packages/basic-crawler/src/internals/errors.ts. */
public class MissingSessionException extends JCrawlerException {
    public MissingSessionException(String sessionId) {
        super("The current SessionPool instance couldn't find a valid session"
                + (sessionId == null ? "." : " for the following id: " + sessionId + "."));
    }
}
