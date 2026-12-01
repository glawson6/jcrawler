package net.taptech.jcrawler.http.reactornetty;

import java.util.List;

/**
 * What the engine configured on its BoringSSL context, so callers and tests can see which Chrome-shaped settings
 * were applied and which fell back. Values and ordering come from docs/FINGERPRINT.md.
 *
 * <p>Ported from packages/impit-client (TLS/HTTP2 shaping only).
 */
public record TlsProfile(
        String provider,
        List<String> cipherSuites,
        List<String> groups,
        boolean ocspStapling,
        boolean certificateCompression,
        List<String> alpn,
        boolean chromeShaped) {

    /** Chrome's cipher list in Chrome's order, with the JDK names Netty's cipher filter understands. */
    public static final List<String> CHROME_CIPHERS = List.of(
            "TLS_AES_128_GCM_SHA256", "TLS_AES_256_GCM_SHA384", "TLS_CHACHA20_POLY1305_SHA256",
            "TLS_ECDHE_ECDSA_WITH_AES_128_GCM_SHA256", "TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256",
            "TLS_ECDHE_ECDSA_WITH_AES_256_GCM_SHA384", "TLS_ECDHE_RSA_WITH_AES_256_GCM_SHA384",
            "TLS_ECDHE_ECDSA_WITH_CHACHA20_POLY1305_SHA256", "TLS_ECDHE_RSA_WITH_CHACHA20_POLY1305_SHA256",
            "TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA", "TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA",
            "TLS_RSA_WITH_AES_128_GCM_SHA256", "TLS_RSA_WITH_AES_256_GCM_SHA384",
            "TLS_RSA_WITH_AES_128_CBC_SHA", "TLS_RSA_WITH_AES_256_CBC_SHA");

    /** Chrome's supported groups: the X25519MLKEM768 hybrid first, then X25519, P-256, P-384. */
    public static final List<String> CHROME_GROUPS = List.of("X25519MLKEM768", "X25519", "P-256", "P-384");

    /** The same list without the post-quantum hybrid, for BoringSSL builds that reject it. */
    public static final List<String> CLASSIC_GROUPS = List.of("X25519", "P-256", "P-384");

    public TlsProfile {
        cipherSuites = cipherSuites == null ? List.of() : List.copyOf(cipherSuites);
        groups = groups == null ? List.of() : List.copyOf(groups);
        alpn = alpn == null ? List.of() : List.copyOf(alpn);
    }
}
