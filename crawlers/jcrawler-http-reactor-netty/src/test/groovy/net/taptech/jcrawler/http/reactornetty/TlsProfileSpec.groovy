package net.taptech.jcrawler.http.reactornetty

import io.netty.handler.ssl.OpenSsl
import spock.lang.Specification

class TlsProfileSpec extends Specification {

    def "BoringSSL is available and the applied profile is Chrome-shaped"() {
        given:
        ReactorNettyHttpClient client = new ReactorNettyHttpClient()

        expect:
        OpenSsl.isAvailable()
        OpenSsl.versionString().contains("BoringSSL")
        client.tlsProfile().provider().contains("BoringSSL")
        client.tlsProfile().chromeShaped()
        client.tlsProfile().cipherSuites() == TlsProfile.CHROME_CIPHERS      // same 15 ciphers, Chrome's order
        client.tlsProfile().groups() == TlsProfile.CHROME_GROUPS || client.tlsProfile().groups() == TlsProfile.CLASSIC_GROUPS
        client.tlsProfile().ocspStapling()
        client.tlsProfile().alpn() == ["h2", "http/1.1"]
        ReactorNettyHttpClient.brotliAvailable()
        client.tlsProfile().certificateCompression()                       // RFC 8879 brotli, decompress-only

        cleanup:
        client.close()
    }

    def "the Chrome profile can be switched off and HTTP/2 disabled"() {
        given:
        ReactorNettyHttpClient client = new ReactorNettyHttpClient(ReactorNettyHttpClient.Options.builder().chromeCipherProfile(false).http2Enabled(false).build())

        expect:
        !client.tlsProfile().chromeShaped()
        client.tlsProfile().groups().isEmpty()
        client.tlsProfile().alpn() == ["http/1.1"]
        client.tlsProfile().cipherSuites().size() > 0

        cleanup:
        client.close()
    }

    def "options validate"() {
        when:
        ReactorNettyHttpClient.Options.builder().maxCachedClients(0).build()

        then:
        thrown(IllegalArgumentException)
    }
}
