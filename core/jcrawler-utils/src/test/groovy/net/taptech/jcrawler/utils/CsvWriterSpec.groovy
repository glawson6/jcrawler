package net.taptech.jcrawler.utils

import spock.lang.Specification

class CsvWriterSpec extends Specification {

    def "writes a header from the first item and quotes only when needed"() {
        given:
        List<Map<String, Object>> items = [
                [name: "Alice", note: "plain"],
                [name: "Bob, Jr.", note: 'He said "hi"\nthen left'],
        ]

        expect:
        CsvWriter.write(items) == 'name,note\nAlice,plain\n"Bob, Jr.","He said ""hi""\nthen left"\n'
    }

    def "collectAllKeys unions the keys in first-seen order"() {
        expect:
        CsvWriter.write([[a: 1], [b: 2, a: 3]], true) == 'a,b\n1,\n3,2\n'
        CsvWriter.write([[a: 1], [b: 2, a: 3]], false) == 'a\n1\n3\n'
    }

    def "empty input is an empty string"() {
        expect:
        CsvWriter.write([]) == ""
        CsvWriter.write(null) == ""
    }
}
