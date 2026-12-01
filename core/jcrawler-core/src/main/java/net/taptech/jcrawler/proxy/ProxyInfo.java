package net.taptech.jcrawler.proxy;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * A resolved proxy.
 *
 * <p>Ported from packages/core/src/proxy-configuration.ts ({@code ProxyInfo}).
 */
public record ProxyInfo(String url, Optional<String> username, Optional<String> password, String hostname, int port, boolean ignoreTlsErrors) {

    public static ProxyInfo parse(String proxyUrl) {
        return parse(proxyUrl, false);
    }

    public static ProxyInfo parse(String proxyUrl, boolean ignoreTlsErrors) {
        URI uri = URI.create(proxyUrl);
        String user = null;
        String pass = null;
        String info = uri.getRawUserInfo();
        if (info != null) {
            int colon = info.indexOf(':');
            user = URLDecoder.decode(colon < 0 ? info : info.substring(0, colon), StandardCharsets.UTF_8);
            pass = colon < 0 ? null : URLDecoder.decode(info.substring(colon + 1), StandardCharsets.UTF_8);
        }
        int port = uri.getPort();
        if (port < 0) {
            port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
        }
        return new ProxyInfo(proxyUrl, Optional.ofNullable(user), Optional.ofNullable(pass), uri.getHost(), port, ignoreTlsErrors);
    }
}
