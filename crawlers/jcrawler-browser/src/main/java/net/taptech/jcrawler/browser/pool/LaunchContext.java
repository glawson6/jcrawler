package net.taptech.jcrawler.browser.pool;

import net.taptech.jcrawler.session.Session;

import java.net.URI;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Everything a {@link BrowserPlugin} needs to launch one browser. {@code L} is the library's launch-options type.
 *
 * <p>Ported from packages/browser-pool/src/launch-context.ts.
 */
public final class LaunchContext<L> {

    private final String id;
    private final BrowserPlugin<?, ?, L, ?> plugin;
    private L launchOptions;
    private String proxyUrl;
    private final boolean useIncognitoPages;
    private final Optional<Path> userDataDir;
    private final boolean browserPerProxy;
    private final boolean ignoreProxyCertificate;
    private final boolean remote;
    private volatile Fingerprint fingerprint;
    private volatile Session session;
    private volatile boolean fingerprintInjected;
    private final Map<String, Object> extras = new LinkedHashMap<>();

    public LaunchContext(String id, BrowserPlugin<?, ?, L, ?> plugin, L launchOptions, Optional<String> proxyUrl, boolean useIncognitoPages,
                         Optional<Path> userDataDir, boolean browserPerProxy, boolean ignoreProxyCertificate, boolean remote) {
        this.id = id;
        this.plugin = plugin;
        this.launchOptions = launchOptions;
        setProxyUrl(proxyUrl.orElse(null));
        this.useIncognitoPages = useIncognitoPages;
        this.userDataDir = userDataDir;
        this.browserPerProxy = browserPerProxy;
        this.ignoreProxyCertificate = ignoreProxyCertificate;
        this.remote = remote;
    }

    public String id() { return id; }
    public BrowserPlugin<?, ?, L, ?> plugin() { return plugin; }
    public L launchOptions() { return launchOptions; }
    public void setLaunchOptions(L launchOptions) { this.launchOptions = launchOptions; }
    public boolean useIncognitoPages() { return useIncognitoPages; }
    public Optional<Path> userDataDir() { return userDataDir; }
    public boolean browserPerProxy() { return browserPerProxy; }
    public boolean ignoreProxyCertificate() { return ignoreProxyCertificate; }
    public boolean isRemote() { return remote; }
    public Optional<Fingerprint> fingerprint() { return Optional.ofNullable(fingerprint); }
    public void setFingerprint(Fingerprint fingerprint) { this.fingerprint = fingerprint; }
    public Optional<Session> session() { return Optional.ofNullable(session); }
    public void setSession(Session session) { this.session = session; }
    public boolean fingerprintInjected() { return fingerprintInjected; }
    public void markFingerprintInjected() { this.fingerprintInjected = true; }
    public Map<String, Object> extras() { return extras; }

    public Optional<String> proxyUrl() {
        return Optional.ofNullable(proxyUrl);
    }

    /** Stores the proxy URL as {@code scheme://[user:pass@]host[:port]} (no path, query or fragment). */
    public void setProxyUrl(String url) {
        if (url == null || url.isBlank()) {
            proxyUrl = null;
            return;
        }
        URI u = URI.create(url);
        StringBuilder sb = new StringBuilder(u.getScheme()).append("://");
        if (u.getRawUserInfo() != null) {
            sb.append(u.getRawUserInfo()).append('@');
        }
        sb.append(u.getHost());
        if (u.getPort() > 0) {
            sb.append(':').append(u.getPort());
        }
        proxyUrl = sb.toString();
    }
}
