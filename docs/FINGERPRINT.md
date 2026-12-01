# TLS fingerprint gate: JDK HttpClient vs reactor-netty + BoringSSL vs Chrome

Measurement experiment, 2026-12-01, macOS arm64, Java 21.0.9 (Oracle), JBang 0.137.0.
Endpoint: `https://tls.browserleaks.com/json` (primary). `https://tools.scrapfly.io/api/fp/ja3` worked for the
JDK client and curl, but closed the connection before responding to every reactor-netty variant (HTTP/2 and
HTTP/1.1, with or without a Chrome User-Agent), so it is used only for the JDK baseline detail fields.

Scripts in this directory: `ProbeA_Jdk.java`, `ProbeB_ReactorNettyBoringSsl.java` (modes `default`, `chrome`,
`chrome-jdk`, `chrome-max`). Raw outputs: `probeA.out`, `probeB-*.out`.

Dependencies actually resolved: `io.projectreactor.netty:reactor-netty-http:1.2.18` (newest 1.2.x; 1.4.0 exists),
`io.netty:netty-tcnative-boringssl-static:2.0.86.Final` + `:osx-aarch_64` (newest 2.0.x). `OpenSsl.versionString()`
reported `BoringSSL`.

## Reference: Chrome

* **Live measurement** (Playwright-bundled Chromium, UA `Chrome/158.0.0.0`, same endpoint, same minute):
  ```
  ja4     t13d1517h2_8daaf6152771_cb7bf5808d99
  ja4_r   t13d1517h2_002f,0035,009c,009d,1301,1302,1303,c013,c014,c02b,c02c,c02f,c030,cca8,cca9_0005,000a,000b,000d,0012,0017,001b,0023,002b,002d,0033,44cd,ca34,fe0d,ff01_0904,0905,0906,0403,0804,0401,0503,0805,0501,0806,0601
  ja4_o   t13d1517h2_acb858a92679_e90b30c3480c
  ja3n    771,4865-4866-4867-49195-49199-49196-49200-52393-52392-49171-49172-156-157-47-53,0-5-10-11-13-16-18-23-27-35-43-45-51-17613-51764-65037-65281,4588-29-23-24,0
  ja3     771,...,65037-0-27-43-10-51-18-5-13-23-45-11-35-51764-65281-16-17613,4588-29-23-24,0   (extension order is randomised per connection)
  akamai  1:65536;2:0;4:6291456;6:262144|15663105|0|m,a,s,p
  ```
* **Published reference** (FoxIO, https://github.com/FoxIO-LLC/ja4/blob/main/technical_details/JA4.md):
  Chrome `t13d1516h2_8daaf6152771_e5627efa2ab1`. The `a` part moved from 1516 to 1517 because Chrome 158 adds the
  trust_anchors extension (0xca34 = 51764); JA4_b `8daaf6152771` is unchanged and is the stable Chrome marker.
  JA4 counts exclude GREASE but include SNI and ALPN; JA4_c hashes the sorted extension list without SNI/ALPN plus
  the signature algorithms in wire order. JA3 varies for Chrome (extension permutation); JA4 does not.

Chrome-specific signals: GREASE cipher + 2 GREASE extensions, ECH (65037), ALPS at its new code point
(17613, formerly 17513), trust_anchors (51764), SCT (18), compress_certificate (27, brotli), status_request (5),
groups `X25519MLKEM768, X25519, P-256, P-384` with key shares for X25519MLKEM768 and X25519, signature algorithms
led by ML-DSA (0904-0906) and without rsa_pkcs1_sha1 (0201), no padding extension (hello already > 511 bytes).

## Probe A: `java.net.http.HttpClient` (HTTP/2, default SSLContext)

```
user_agent  Java-http-client/21.0.9
ja4         t13d3713h2_db35923f8641_7c76daad20ec
ja4_r       t13d3713h2_002f,0032,0033,0035,0038,0039,003c,003d,0040,0067,006a,006b,009c,009d,009e,009f,00a2,00a3,00ff,1301,1302,1303,c009,c00a,c013,c014,c023,c024,c027,c028,c02b,c02c,c02f,c030,cca8,cca9,ccaa_0005,000a,000b,000d,0011,0017,0023,002b,002d,0032,0033_0403,0503,0603,0807,0808,0804,0805,0806,0809,080a,080b,0401,0501,0601,0402,0303,0301,0302,0203,0201,0202
ja4_o       t13d3713h2_b6853ad800cc_d4ef2e7d6db4
ja3n        771,4866-4865-4867-49196-49195-52393-49200-52392-49199-159-52394-163-158-162-49188-49192-49187-49191-107-106-103-64-49162-49172-49161-49171-57-56-51-50-157-156-61-60-53-47-255,0-5-10-11-13-16-17-23-35-43-45-50-51,29-23-24-25-30-256-257-258-259-260,0
akamai      1:16384;2:0;3:0;4:16777216;5:16384;6:393216|33488897|0|a,m,p,s
scrapfly    supported_versions 772-771 | key_shares 29,23 | psk_kex_modes 1 | 21 signature algs | 37 ciphers incl. DHE/DSS/CBC-SHA256 and SCSV 00ff
```

## Probe B: reactor-netty 1.2.18 + netty-tcnative-boringssl-static 2.0.86 (`SslProvider.OPENSSL`, ALPN h2,http/1.1)

### B1 `default` (Netty default cipher list)
```
ja4     t13d1212h2_0ed44715e6cd_ef7df7f74e48
ja4_r   t13d1212h2_002f,0035,009c,1301,1302,1303,c013,c014,c02b,c02c,c02f,c030_000a,000b,000d,0015,0017,0023,002b,002d,0033,ff01_0403,0804,0401,0503,0805,0501,0806,0601,0201
ja3n    771,4865-4866-4867-49196-49195-49199-49200-49171-49172-156-47-53,0-10-11-13-16-21-23-35-43-45-51-65281,29-23-24-25,0
akamai  3:100;6:8192|00|0|p,s,a,m
```

### B2 `chrome` (task cipher list with OpenSSL names, `SupportedCipherSuiteFilter`)
```
ja4     t13d1712h2_5b57614c22b0_ef7df7f74e48
ja4_ro  ..._1301,1302,1303,c02b,c02f,c02c,c030,cca9,cca8,c009,c013,c00a,c014,009c,009d,002f,0035_...
```
Netty's `SupportedCipherSuiteFilter` only recognises JDK-style names, so it dropped all 12 TLS 1.2 entries
(`ctx.cipherSuites()` had 3 entries) and BoringSSL fell back to its compiled-in default TLS 1.2 list, which is
Chrome's list plus `ECDHE-ECDSA-AES128-SHA` / `ECDHE-ECDSA-AES256-SHA` (c009, c00a). Measurement artefact, not a
BoringSSL limitation; fixed in B3.

### B3 `chrome-jdk` (same 15 ciphers, TLS 1.2 entries as `TLS_ECDHE_..._WITH_...` names)
```
ja4     t13d1512h2_8daaf6152771_ef7df7f74e48
ja4_r   t13d1512h2_002f,0035,009c,009d,1301,1302,1303,c013,c014,c02b,c02c,c02f,c030,cca8,cca9_000a,000b,000d,0015,0017,0023,002b,002d,0033,ff01_0403,0804,0401,0503,0805,0501,0806,0601,0201
ja4_o   t13d1512h2_acb858a92679_660b27e01e73
ja3n    771,4865-4866-4867-49195-49199-49196-49200-52393-52392-49171-49172-156-157-47-53,0-10-11-13-16-21-23-35-43-45-51-65281,29-23-24-25,0
```

### B4 `chrome-max` (B3 + `OpenSslContextOption.GROUPS = X25519MLKEM768,X25519,P-256,P-384`, `enableOcsp(true)`, `CERTIFICATE_COMPRESSION_ALGORITHMS` brotli stub)
```
ja4     t13d1513h2_8daaf6152771_8f7307a7e647
ja4_r   t13d1513h2_002f,0035,009c,009d,1301,1302,1303,c013,c014,c02b,c02c,c02f,c030,cca8,cca9_0005,000a,000b,000d,0017,001b,0023,002b,002d,0033,ff01_0403,0804,0401,0503,0805,0501,0806,0601,0201
ja4_o   t13d1513h2_acb858a92679_a902ccda1c31
ja3n    771,4865-4866-4867-49195-49199-49196-49200-52393-52392-49171-49172-156-157-47-53,0-5-10-11-13-16-23-27-35-43-45-51-65281,4588-29-23-24,0
akamai  3:100;6:8192|00|0|p,s,a,m
```

## Comparison

| Field | Chrome 158 (live) | A: JDK HttpClient | B1: Netty+BoringSSL default | B3: + Chrome ciphers | B4: + groups/OCSP/certcompress |
|---|---|---|---|---|---|
| TLS version offered / negotiated | 1.3 (supported_versions 1.3,1.2) | 1.3 (1.3,1.2) | 1.3 (1.3,1.2) | 1.3 | 1.3 |
| Cipher count (JA4) | 15 | 37 | 12 | **15** | **15** |
| Cipher order = Chrome | - | no (1302 first, DHE/DSS/SCSV) | no (c02c first, Netty order) | **yes** (ja4_o `acb858a92679` identical) | **yes** |
| JA4_b (sorted cipher hash) | `8daaf6152771` | `db35923f8641` | `0ed44715e6cd` | **`8daaf6152771` match** | **match** |
| Extension count (JA4) | 17 | 13 | 12 | 12 | 13 |
| GREASE (cipher + 2 ext) | yes | no | no | no | no |
| Extension order randomised | yes | no | no | no | no |
| SNI 0, ALPN 16, groups 10, ec_point 11, sigalgs 13, EMS 23, ticket 35, versions 43, psk_modes 45, key_share 51 | yes | yes | yes | yes | yes |
| renegotiation_info 65281 | yes | **no** (SCSV 00ff in cipher list instead) | yes | yes | yes |
| status_request 5 | yes | yes | no | no | **yes** |
| SCT 18 | yes | no | no | no | no |
| compress_certificate 27 | yes (brotli) | no | no | no | **yes** (brotli id) |
| ALPS 17613 | yes | no | no | no | no |
| trust_anchors 51764 | yes | no | no | no | no |
| ECH 65037 | yes | no | no | no | no |
| padding 21 | no (hello > 511 B) | no | yes (hello 256-511 B) | yes | no (PQ share makes it large) |
| Extensions Chrome never sends | - | status_request_v2 17, signature_algorithms_cert 50 | none | none | none |
| Supported groups | 4588,29,23,24 | 29,23,24,25,30,256-260 (10) | 29,23,24,25 | 29,23,24,25 | **4588,29,23,24 identical** |
| Key shares | X25519MLKEM768 + X25519 | X25519 + P-256 | X25519 (BoringSSL default) | X25519 | X25519MLKEM768 + X25519 (BoringSSL sends shares for the first two groups; the hello grew past the padding threshold, consistent with a ~1.2 KB MLKEM share) |
| Signature algorithms | 0904,0905,0906,0403,0804,0401,0503,0805,0501,0806,0601 (11) | 21 incl. ed25519/ed448, SHA-1/SHA-224, DSA | 0403,0804,0401,0503,0805,0501,0806,0601,0201 (9) | same 9 | same 9 (Netty exposes no client sigalg setter) |
| ALPN | h2,http/1.1 -> h2 | h2,http/1.1 -> h2 | h2,http/1.1 -> h2 | same | same |
| JA4_c (ext + sigalg hash) | `cb7bf5808d99` | `7c76daad20ec` | `ef7df7f74e48` | `ef7df7f74e48` | `8f7307a7e647` |
| JA4 full | `t13d1517h2_8daaf6152771_cb7bf5808d99` | `t13d3713h2_db35923f8641_7c76daad20ec` | `t13d1212h2_0ed44715e6cd_ef7df7f74e48` | `t13d1512h2_8daaf6152771_ef7df7f74e48` | `t13d1513h2_8daaf6152771_8f7307a7e647` |
| JA4 parts equal to Chrome (t / 13 / d / cipher# / ext# / h2 / b / c) | 8/8 | 4/8 (t,13,d,h2) | 4/8 | **6/8** (+cipher#, +b) | **6/8** |
| HTTP/2 SETTINGS / akamai | `1:65536;2:0;4:6291456;6:262144|15663105|0|m,a,s,p` | `1:16384;2:0;3:0;4:16777216;5:16384;6:393216|33488897|0|a,m,p,s` | `3:100;6:8192|00|0|p,s,a,m` | same as B1 | same as B1 |

Signature algorithms detail: BoringSSL's default verify list is Chrome's list minus the three ML-DSA entries and
plus rsa_pkcs1_sha1 (0201), in the same relative order; the JDK's 21-entry list shares only the first 8 values
and advertises SHA-1/SHA-224/DSA/EdDSA entries Chrome never sends.

## Recommendation

Yes, measurably closer, on exactly the parts the JDK cannot reach. `java.net.http.HttpClient` cannot change its
37-suite cipher list, its DHE/DSS/SCSV ciphers, its status_request_v2 and signature_algorithms_cert extensions,
its 10-group list or its 21 signature algorithms, so its JA4 shares only the trivial `t13d` and `h2` parts with
Chrome and its JA3/JA4/akamai are all textbook "Java" values. reactor-netty with BoringSSL and a JDK-named
Chrome cipher list reproduces Chrome's cipher list in count, content and order (JA4_b `8daaf6152771` and ja4_o
`acb858a92679` both identical), ships renegotiation_info instead of the SCSV, sends no extension Chrome never
sends, and with `OpenSslContextOption.GROUPS`, `enableOcsp(true)` and `CERTIFICATE_COMPRESSION_ALGORITHMS` also
matches Chrome's group list including the X25519MLKEM768 hybrid key share, status_request and compress_certificate,
leaving the sorted extension list 4 entries short of Chrome's (ja3n differs only by 18, 17613, 51764, 65037).
What still cannot be matched through Netty's public API: GREASE values (BoringSSL only emits them when
`SSL_set_grease_enabled` is called; Netty does not expose it), per-connection extension permutation
(`SSL_set_permute_extensions`, likewise unexposed), ECH 65037, ALPS 17613, trust_anchors 51764, SCT 18, the
ML-DSA signature algorithms and dropping rsa_pkcs1_sha1, and the HTTP/2 SETTINGS/WINDOW_UPDATE/priority frame
shape (akamai hash). Because JA4_c hashes the extension set and JA4_a counts it, the JA4 string will therefore
never equal Chrome's without a real impersonation library (curl-impersonate / utls-style patched BoringSSL),
and anti-bot vendors that key on JA4_c or the akamai hash will still see a non-browser. The honest framing for
an optional engine: it removes the loud "Java" tells (cipher list, groups, JDK-only extensions) and gets JA4
from 4/8 to 6/8 parts matched, which helps against JA3/JA4_b blocklists and generic "not a browser TLS stack"
heuristics, but it is not Chrome impersonation and should not be marketed as such.

Scripts and raw outputs are kept beside this file for re-running; total wall time for the probes was about 15 minutes.
