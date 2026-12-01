/**
 * Optional HTTP engine on reactor-netty + BoringSSL. Its TLS ClientHello carries Chrome's cipher list and order,
 * groups and ALPN, which the JDK client cannot be configured to do; see docs/FINGERPRINT.md for the measurement.
 */
package net.taptech.jcrawler.http.reactornetty;
