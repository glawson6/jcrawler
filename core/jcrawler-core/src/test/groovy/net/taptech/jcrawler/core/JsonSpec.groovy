package net.taptech.jcrawler.core

import spock.lang.Specification

import java.time.Instant

class JsonSpec extends Specification {

    def "pretty printing matches JSON.stringify(value, null, 2)"() {
        given:
        Map<String, Object> m = new LinkedHashMap<>()
        m.a = [1, 2]
        m.b = [c: "d"]
        m.e = []
        m.f = [:]

        expect:
        Json.prettyStringify(m) == '{\n  "a": [\n    1,\n    2\n  ],\n  "b": {\n    "c": "d"\n  },\n  "e": [],\n  "f": {}\n}'
    }

    def "instants serialize as toISOString() with millisecond precision and parse back"() {
        given:
        Instant t = Instant.ofEpochMilli(1700000000123L)

        expect:
        Json.stringify([t: t]) == '{"t":"2023-11-14T22:13:20.123Z"}'
        Json.parse('{"t":"2023-11-14T22:13:20.123Z"}', Holder).t == t
        Json.parse('{"t":1700000000123}', Holder).t == t
    }

    def "lenient mapper accepts comments, trailing commas and single quotes"() {
        expect:
        Json.parseTreeLenient("{a: 1, /* c */ 'b': 2,}").toString() == '{"a":1,"b":2}'
    }

    def "unknown properties are ignored by the strict mapper"() {
        expect:
        Json.parse('{"t":null,"zzz":1}', Holder).t == null
    }

    def "deepCopy produces an independent plain structure"() {
        given:
        Map<String, Object> m = [a: [b: [1, 2]]]

        when:
        Map<String, Object> copy = Json.deepCopy(m)
        copy.a.b.add(3)

        then:
        m.a.b == [1, 2]
        copy.a.b == [1, 2, 3]
    }

    static class Holder {
        public Instant t
    }
}
