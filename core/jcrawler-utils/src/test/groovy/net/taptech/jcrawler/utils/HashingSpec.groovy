package net.taptech.jcrawler.utils

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import spock.lang.Specification

class HashingSpec extends Specification {

    def "sha256Base64Stripped strips the base64 specials"() {
        given:
        byte[] data = "hello".getBytes(StandardCharsets.UTF_8)
        String expected = Base64.encoder.encodeToString(MessageDigest.getInstance("SHA-256").digest(data))
                .replace("+", "").replace("/", "").replace("=", "")

        expect:
        Hashing.sha256Base64Stripped(data) == expected
        !Hashing.sha256Base64Stripped(data).contains("=")
    }

    def "requestId is 15 alphanumeric characters and deterministic"() {
        expect:
        Hashing.requestId("https://example.com") ==~ /[A-Za-z0-9]{15}/
        Hashing.requestId("https://example.com") == Hashing.requestId("https://example.com")
        Hashing.requestId("https://example.com") != Hashing.requestId("https://example.org")
    }

    def "payloadHash is 8 characters"() {
        expect:
        Hashing.payloadHash("{}".bytes).length() == 8
    }

    def "randomObjectId uses the alphanumeric alphabet"() {
        expect:
        Hashing.randomObjectId(17) ==~ /[A-Za-z0-9]{17}/
        Hashing.randomObjectId(17) != Hashing.randomObjectId(17)
    }
}
