package net.taptech.jcrawler.http.reactornetty

import net.taptech.jcrawler.http.client.HttpClientEngine
import spock.lang.Specification

class HttpClientEngineSpec extends Specification {

    def "the netty engine is discoverable by name next to the jdk one"() {
        expect:
        HttpClientEngine.available()*.name().toSet().containsAll(["jdk", "netty"])
        HttpClientEngine.find("netty").get() instanceof ReactorNettyHttpClientEngine

        when:
        def client = HttpClientEngine.create("NETTY")

        then:
        client instanceof ReactorNettyHttpClient

        cleanup:
        client.close()
    }
}
