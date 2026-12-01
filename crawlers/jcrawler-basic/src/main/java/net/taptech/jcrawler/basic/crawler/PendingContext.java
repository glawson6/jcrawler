package net.taptech.jcrawler.basic.crawler;

import net.taptech.jcrawler.request.Request;
import net.taptech.jcrawler.session.Session;

import java.util.Optional;

/** The context before the base pipeline has built the real {@link CrawlingContext}. */
public final class PendingContext {

    private final Request request;
    private final RequestTimeouts timeouts;
    private volatile Session session;
    private volatile CrawlingContext built;

    public PendingContext(Request request, RequestTimeouts timeouts) {
        this.request = request;
        this.timeouts = timeouts;
    }

    public Request request() {
        return request;
    }

    public RequestTimeouts timeouts() {
        return timeouts;
    }

    public Optional<Session> session() {
        return Optional.ofNullable(session);
    }

    void setSession(Session session) {
        this.session = session;
    }

    /** The built context, once the base pipeline has run (error handlers receive it when available). */
    public Optional<CrawlingContext> built() {
        return Optional.ofNullable(built);
    }

    void setBuilt(CrawlingContext context) {
        this.built = context;
    }
}
