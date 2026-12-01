package net.taptech.jcrawler.http.client

import spock.lang.Specification

import java.nio.charset.Charset
import java.nio.charset.StandardCharsets

class CharsetsSpec extends Specification {

    static byte[] bytes(String s) {
        s.getBytes(StandardCharsets.ISO_8859_1)
    }

    def "sniffs meta charset and http-equiv declarations within the first 1024 bytes"() {
        expect:
        Charsets.sniffHtml(bytes('<html><head><meta charset="Windows-1250"></head>')).get() == "windows-1250"
        Charsets.sniffHtml(bytes("<meta charset=utf-8>")).get() == "utf-8"
        Charsets.sniffHtml(bytes("<META HTTP-EQUIV='Content-Type' CONTENT='text/html; charset=ISO-8859-2'>")).get() == "iso-8859-2"
        Charsets.sniffHtml(bytes(" " * 1100 + '<meta charset="utf-16">')).empty
        Charsets.sniffHtml(bytes("<html>no charset</html>")).empty
        Charsets.sniffHtml(new byte[0]).empty
    }

    def "resolution precedence"() {
        given:
        ContentType plainHtml = ContentType.of("text/html")
        ContentType headerHtml = ContentTypes.parseHeader("text/html; charset=iso-8859-1").get()
        byte[] sniffable = bytes('<meta charset="windows-1250">')

        expect:
        Charsets.resolve(plainHtml, Optional.empty(), Optional.of("utf-16"), sniffable, true) == Charset.forName("utf-16")
        Charsets.resolve(plainHtml, Optional.of("iso-8859-2"), Optional.empty(), sniffable, true) == Charset.forName("windows-1250")
        Charsets.resolve(plainHtml, Optional.of("iso-8859-2"), Optional.empty(), bytes("<html>"), true) == Charset.forName("iso-8859-2")
        Charsets.resolve(plainHtml, Optional.empty(), Optional.empty(), bytes("<html>"), true) == StandardCharsets.UTF_8
        Charsets.resolve(headerHtml, Optional.of("utf-16"), Optional.empty(), sniffable, true) == StandardCharsets.ISO_8859_1
        Charsets.resolve(ContentType.of("application/json"), Optional.of("utf-16"), Optional.empty(), sniffable, false) == Charset.forName("utf-16")
        Charsets.resolve(ContentType.of("application/json"), Optional.empty(), Optional.empty(), sniffable, false) == StandardCharsets.UTF_8
    }

    def "unsupported charset names fail with Crawlee's message"() {
        when:
        Charsets.resolve(ContentType.of("text/html"), Optional.empty(), Optional.of("no-such-charset"), new byte[0], true)

        then:
        IllegalStateException e = thrown()
        e.message.contains("served with unsupported charset/encoding")
    }
}
