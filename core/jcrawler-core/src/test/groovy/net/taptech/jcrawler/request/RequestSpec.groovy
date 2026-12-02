package net.taptech.jcrawler.request

import net.taptech.jcrawler.core.Json
import net.taptech.jcrawler.utils.url.EnqueueStrategy
import spock.lang.Specification

import java.time.Instant

class RequestSpec extends Specification {

    def "unique key defaults to the normalized url"() {
        expect:
        Request.of("HTTP://Example.com/A/?utm_x=1&b=2&a=1").uniqueKey() == "http://example.com/A?a=1&b=2"
    }

    def "extended unique key encodes method and payload hash"() {
        given:
        Request r = Request.of(RequestOptions.builder("https://example.com/x").method("post").payload("{\"a\":1}").useExtendedUniqueKey(true).build())

        expect:
        r.uniqueKey() ==~ /POST\|[A-Za-z0-9]{8}\|https:\/\/example\.com\/x/
        r.method() == HttpMethod.POST
    }

    def "alwaysEnqueue prefixes a random 17 char id"() {
        expect:
        Request.of(RequestOptions.builder("https://example.com/").alwaysEnqueue(true).build()).uniqueKey() ==~ /[A-Za-z0-9]{17}\|https:\/\/example\.com/
    }

    def "GET with payload and custom key with alwaysEnqueue are rejected"() {
        when:
        RequestOptions.builder("https://example.com").payload("x").build()

        then:
        thrown(IllegalArgumentException)

        when:
        RequestOptions.builder("https://example.com").uniqueKey("k").alwaysEnqueue(true).build()

        then:
        thrown(IllegalArgumentException)
    }

    def "label lives in userData and __crawlee is hidden but persisted"() {
        given:
        Request r = Request.of(RequestOptions.builder("https://example.com/").label("detail").crawlDepth(2).skipNavigation(true).build())

        expect:
        r.label().get() == "detail"
        r.userData().label == "detail"
        !r.userData().containsKey("__crawlee")
        r.crawlDepth() == 2
        r.skipNavigation()

        when:
        StoredRequest stored = r.toStored()

        then:
        stored.userData().__crawlee == [skipNavigation: true, crawlDepth: 2]
        stored.method() == "GET"
        stored.handledAt() == null

        when:
        Request back = Request.fromStored(stored)

        then:
        back.uniqueKey() == r.uniqueKey()
        back.crawlDepth() == 2
        back.skipNavigation()
        !back.userData().containsKey("__crawlee")
    }

    def "empty __crawlee is omitted from the stored form"() {
        expect:
        !Request.of("https://example.com/").toStored().userData().containsKey("__crawlee")
    }

    def "crawlDepth and enqueueStrategy use ??= semantics against existing __crawlee state"() {
        given:
        Map<String, Object> userData = [__crawlee: [crawlDepth: 5, enqueueStrategy: "same-domain", sessionId: "s1"]]

        when:
        Request r = Request.of(RequestOptions.builder("https://example.com/").userData(userData).crawlDepth(1).enqueueStrategy(EnqueueStrategy.ALL).sessionId("s2").build())

        then:
        r.crawlDepth() == 5
        r.enqueueStrategy().get() == EnqueueStrategy.SAME_DOMAIN
        r.sessionId().get() == "s2"   // sessionId overwrites
    }

    def "stored JSON round trip preserves retry state, headers (case-insensitive) and handledAt"() {
        given:
        Request r = Request.of(RequestOptions.builder("https://example.com/").header("Accept", "text/html").build())
        r.retryCount = 2
        r.noRetry = true
        r.loadedUrl = "https://example.com/final"
        r.handledAt = Instant.ofEpochMilli(1700000000123L)
        r.pushErrorMessage(new IllegalStateException("boom"), true)

        when:
        String json = r.toJson()
        Request back = Request.fromJson(json)

        then:
        json.contains('"handledAt":"2023-11-14T22:13:20.123000+00:00"')   // Crawlee v4 native storage timestamp shape
        back.retryCount() == 2
        back.noRetry()
        back.loadedUrl().get() == "https://example.com/final"
        back.handledAt().get() == r.handledAt().get()
        back.errorMessages() == ["boom"]
        back.headers().get("accept") == "text/html"
    }

    def "fromStored tolerates nulls, unknown fields and epoch handledAt"() {
        given:
        String json = '{"url":"https://example.com/","uniqueKey":"k","zzz":1,"errorMessages":[null,"e"],"handledAt":"1700000000123","userData":null}'

        when:
        Request r = Request.fromStored(Json.parse(json, StoredRequest))

        then:
        r.uniqueKey() == "k"
        r.errorMessages() == ["null", "e"]
        r.handledAt().get() == Instant.ofEpochMilli(1700000000123L)
        r.userData().isEmpty()
    }

    def "binary payloads survive persistence via base64 with a marker"() {
        given:
        byte[] bytes = [(byte) 0xff, (byte) 0xfe, 0x01] as byte[]
        Request r = Request.of(RequestOptions.builder("https://example.com/").method(HttpMethod.POST).payload(bytes).build())

        when:
        StoredRequest s = r.toStored()
        Request back = Request.fromStored(s)

        then:
        s.userData().__crawlee.payloadEncoding == "base64"
        back.payload().get() == bytes
    }

    def "pushErrorMessage records a stack trace unless omitted"() {
        given:
        Request r = Request.of("https://example.com/")

        when:
        r.pushErrorMessage(new IllegalStateException("boom"), false)

        then:
        r.errorMessages()[0].startsWith("java.lang.IllegalStateException: boom")
        r.errorMessages()[0].contains("at ")
    }
}
