package net.taptech.jcrawler.browser.pool;

import net.taptech.jcrawler.session.Session;

import java.util.Optional;

/** Options of {@link BrowserPool#newPage}. Ported from {@code BrowserPoolNewPageOptions}. */
public record NewPageOptions(
        Optional<String> id,
        Optional<Session> session,
        Optional<String> proxyUrl,
        Optional<Boolean> ignoreTlsErrors,
        Optional<Object> pageOptions,
        Optional<BrowserPlugin<?, ?, ?, ?>> plugin) {

    public NewPageOptions {
        id = id == null ? Optional.empty() : id;
        session = session == null ? Optional.empty() : session;
        proxyUrl = proxyUrl == null ? Optional.empty() : proxyUrl;
        ignoreTlsErrors = ignoreTlsErrors == null ? Optional.empty() : ignoreTlsErrors;
        pageOptions = pageOptions == null ? Optional.empty() : pageOptions;
        plugin = plugin == null ? Optional.empty() : plugin;
    }

    public static NewPageOptions none() {
        return new NewPageOptions(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    public static NewPageOptions forSession(String id, Session session) {
        return new NewPageOptions(Optional.of(id), Optional.ofNullable(session), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** The proxy URL: explicit, else the session's. */
    public Optional<String> effectiveProxyUrl() {
        return proxyUrl.or(() -> session.flatMap(Session::proxyInfo).map(p -> p.url()));
    }

    public boolean effectiveIgnoreTlsErrors() {
        return ignoreTlsErrors.orElseGet(() -> session.flatMap(Session::proxyInfo).map(p -> p.ignoreTlsErrors()).orElse(false));
    }
}
