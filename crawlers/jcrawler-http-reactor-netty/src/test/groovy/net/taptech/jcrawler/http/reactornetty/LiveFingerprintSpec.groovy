package net.taptech.jcrawler.http.reactornetty

import net.taptech.jcrawler.core.Json
import net.taptech.jcrawler.http.HttpRequestSpec
import net.taptech.jcrawler.http.SendOptions
import spock.lang.Requires
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration

/** Live probe of the TLS fingerprint; enabled with -Psmoke-tests (network). */
@Requires({ System.getProperty('jcrawler.smokeTests') == 'true' })
@Timeout(120)
class LiveFingerprintSpec extends Specification {

    def "the JA4 cipher block equals Chrome's"() {
        given:
        ReactorNettyHttpClient client = new ReactorNettyHttpClient()

        when:
        def r = client.send(HttpRequestSpec.builder("https://tls.browserleaks.com/json").header("Accept", "application/json").build(),
                SendOptions.builder().timeout(Duration.ofSeconds(30)).build())
        def json = Json.parseTree(r.text())
        String ja4 = json.get("ja4").asString()

        then:
        r.status() == 200
        ja4.split("_")[1] == "8daaf6152771"

        cleanup:
        client.close()
    }
}
