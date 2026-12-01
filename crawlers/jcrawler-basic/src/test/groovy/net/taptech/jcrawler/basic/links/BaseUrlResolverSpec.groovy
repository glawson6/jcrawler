package net.taptech.jcrawler.basic.links

import net.taptech.jcrawler.utils.url.EnqueueStrategy
import spock.lang.Specification

/** Ported from test/core/enqueue-links (resolveBaseUrlForEnqueueLinksFiltering cases). */
class BaseUrlResolverSpec extends Specification {

    def "user base url always wins"() {
        expect:
        BaseUrlResolver.resolve(Optional.of(EnqueueStrategy.ALL), Optional.of("https://user.example/x"), "https://a.com/p", Optional.of("https://b.com/q")) == "https://user.example/x"
    }

    def "strategy decides between original and final origin"() {
        expect:
        BaseUrlResolver.resolve(Optional.ofNullable(strategy), Optional.empty(), original, Optional.ofNullable(finalUrl)) == expected

        where:
        strategy                       | original                 | finalUrl                           | expected
        EnqueueStrategy.ALL            | "https://a.com/p"        | "https://b.com/q"                  | "https://b.com"
        EnqueueStrategy.SAME_DOMAIN    | "https://a.com/p"        | "https://www.a.com/q"              | "https://www.a.com"
        EnqueueStrategy.SAME_DOMAIN    | "https://a.com/p"        | "https://other.com/q"              | "https://a.com"
        EnqueueStrategy.SAME_HOSTNAME  | "https://a.com/p"        | "https://www.a.com/q"              | "https://a.com"
        EnqueueStrategy.SAME_ORIGIN    | "https://a.com:8443/p"   | "https://a.com/q"                  | "https://a.com:8443"
        null                           | "https://a.com/p"        | null                               | "https://a.com"
    }
}
