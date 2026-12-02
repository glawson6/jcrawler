package net.taptech.jcrawler.playwright

import spock.lang.Specification
import spock.lang.Timeout

import java.nio.charset.StandardCharsets

/** Ported from the behaviour of proxy-chain's anonymizeProxy as used in browser-pool's anonymize-proxy.ts. */
@Timeout(60)
class LocalProxyForwarderSpec extends Specification {

    static String readLine(InputStream input) {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); int c
        while ((c = input.read()) >= 0) { if (c == 10) break; if (c != 13) b.write(c) }
        new String(b.toByteArray(), StandardCharsets.ISO_8859_1)
    }

    def "a CONNECT tunnel is forwarded with the upstream credentials added and bytes flow both ways"() {
        given:
        StubUpstreamProxy upstream = new StubUpstreamProxy()
        LocalProxyForwarder fw = LocalProxyForwarder.start(upstream.url("user:p%40ss"), true)
        Socket client = new Socket("127.0.0.1", fw.port())

        when:
        client.outputStream.write("CONNECT example.com:443 HTTP/1.1\r\nHost: example.com:443\r\nProxy-Connection: keep-alive\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1))
        client.outputStream.flush()
        String status = readLine(client.inputStream)
        while (readLine(client.inputStream)) { }          // end of headers
        client.outputStream.write("hello tunnel".getBytes(StandardCharsets.UTF_8)); client.outputStream.flush()
        byte[] echo = new byte[12]; int read = 0
        while (read < 12) { int n = client.inputStream.read(echo, read, 12 - read); if (n < 0) break; read += n }

        then:
        status == "HTTP/1.1 200 Connection established"
        new String(echo, StandardCharsets.UTF_8) == "hello tunnel"
        upstream.authorizations == ["Basic " + Base64.encoder.encodeToString("user:p@ss".bytes)]
        upstream.requestLines == ["CONNECT example.com:443 HTTP/1.1"]
        fw.address() == "http://127.0.0.1:${fw.port()}"

        cleanup:
        client.close(); fw.close(); upstream.close()
    }

    def "an absolute-URI request is proxied through the upstream; without credentials no header is added; close() stops accepting"() {
        given:
        def site = new StaticSite()
        StubUpstreamProxy upstream = new StubUpstreamProxy()
        LocalProxyForwarder fw = LocalProxyForwarder.start(upstream.url(), false)
        Socket client = new Socket("127.0.0.1", fw.port())

        when:
        client.outputStream.write("GET ${site.url}/a HTTP/1.1\r\nHost: 127.0.0.1\r\nProxy-Authorization: Basic leaked\r\n\r\n".getBytes(StandardCharsets.ISO_8859_1))
        client.outputStream.flush()
        String response = new String(client.inputStream.readAllBytes(), StandardCharsets.ISO_8859_1)

        then:
        response.startsWith("HTTP/1.1 200")
        response.contains("<title>Page A</title>")
        upstream.authorizations == [""]                   // the browser-side header is stripped, no upstream credentials to add

        when:
        fw.close()
        new Socket("127.0.0.1", fw.port())

        then:
        thrown(ConnectException)
        fw.isClosed()

        cleanup:
        client.close(); upstream.close(); site.close()
    }

    def "an invalid upstream url is rejected"() {
        when:
        LocalProxyForwarder.start("not a url", true)

        then:
        thrown(IllegalArgumentException)
    }
}
