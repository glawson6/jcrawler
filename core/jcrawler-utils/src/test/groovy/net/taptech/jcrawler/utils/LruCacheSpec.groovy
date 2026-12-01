package net.taptech.jcrawler.utils

import spock.lang.Specification

class LruCacheSpec extends Specification {

    def "evicts the least recently used entry"() {
        given:
        LruCache<String, Integer> cache = new LruCache<>(2)

        when:
        cache.put("a", 1)
        cache.put("b", 2)
        cache.get("a")
        cache.put("c", 3)

        then:
        cache.containsKey("a")
        !cache.containsKey("b")
        cache.containsKey("c")
        cache.size() == 2
    }

    def "computeIfAbsent only computes once"() {
        given:
        LruCache<String, String> cache = new LruCache<>(10)
        int calls = 0

        when:
        String first = cache.computeIfAbsent("k") { calls++; "v" }
        String second = cache.computeIfAbsent("k") { calls++; "other" }

        then:
        first == "v"
        second == "v"
        calls == 1
    }

    def "rejects a non-positive size"() {
        when:
        new LruCache<String, String>(0)

        then:
        thrown(IllegalArgumentException)
    }

    def "is safe under concurrent access"() {
        given:
        LruCache<Integer, Integer> cache = new LruCache<>(100)
        List<Thread> threads = (1..8).collect { int t ->
            Thread.ofVirtual().start {
                for (int i = 0; i < 1000; i++) {
                    cache.put(i % 150, i)
                    cache.get(i % 150)
                }
            }
        }

        when:
        threads*.join()

        then:
        cache.size() <= 100
    }
}
