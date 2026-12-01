package net.taptech.jcrawler.basic.router

import net.taptech.jcrawler.basic.crawler.CrawlingContext
import net.taptech.jcrawler.basic.errors.MissingRouteException
import net.taptech.jcrawler.errors.RequestValidationException
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.request.RequestOptions
import org.slf4j.LoggerFactory
import spock.lang.Specification

import java.time.Duration

/** Ported from test/core/router.test.ts. */
class RouterSpec extends Specification {

    CrawlingContext ctx(String label) {
        Request request = Request.of(RequestOptions.builder("https://example.com/").label(label).build())
        CrawlingContext context = Mock(CrawlingContext)
        context.request() >> request
        context.log() >> LoggerFactory.getLogger("spec")
        return context
    }

    def "dispatches by label, falls back to the default handler, and throws without one"() {
        given:
        Router<CrawlingContext> router = Router.create()
        List<String> calls = []
        router.addHandler("A", { c -> calls << "A" })
        router.addDefaultHandler({ c -> calls << "default" })

        when:
        router.handle(ctx("A"))
        router.handle(ctx("B"))
        router.handle(ctx(null))

        then:
        calls == ["A", "default", "default"]

        when:
        Router<CrawlingContext> noDefault = Router.create()
        noDefault.handle(ctx("X"))

        then:
        MissingRouteException e = thrown()
        e.message.contains("label 'X'")
    }

    def "duplicate routes are rejected"() {
        given:
        Router<CrawlingContext> router = Router.create()
        router.addHandler("A", { c -> })
        router.addDefaultHandler({ c -> })

        when:
        router.addHandler("A", { c -> })

        then:
        thrown(IllegalStateException)

        when:
        router.addDefaultHandler({ c -> })

        then:
        thrown(IllegalStateException)
    }

    def "middlewares run in order before the handler"() {
        given:
        Router<CrawlingContext> router = Router.create()
        List<String> calls = []
        router.use({ c -> calls << "m1" })
        router.use({ c -> calls << "m2" })
        router.addDefaultHandler({ c -> calls << "h" })

        when:
        router.handle(ctx(null))

        then:
        calls == ["m1", "m2", "h"]
    }

    def "per-route timeouts, default fallback and max"() {
        given:
        Router<CrawlingContext> router = Router.create()
        router.addHandler("LIST", { c -> }, RouteOptions.timeout(Duration.ofSeconds(120)))
        router.addHandler("DETAIL", { c -> })
        router.addDefaultHandler({ c -> }, RouteOptions.timeout(Duration.ofSeconds(30)))

        expect:
        router.getTimeout(Optional.of("LIST")).get() == Duration.ofSeconds(120)
        router.getTimeout(Optional.of("DETAIL")).isEmpty()           // own route, no override
        router.getTimeout(Optional.of("UNKNOWN")).get() == Duration.ofSeconds(30)
        router.getTimeout(Optional.empty()).get() == Duration.ofSeconds(30)
        router.getMaxTimeout().get() == Duration.ofSeconds(120)
        Router.create().getMaxTimeout().isEmpty()
    }

    def "schemas validate userData per label, fall back to the default schema, and restore the label"() {
        given:
        Router<CrawlingContext> router = Router.create()
        router.addSchema("P", { label, data -> if (!(data.sku instanceof String)) throw new RequestValidationException(label, ["sku required"]); [sku: data.sku.toUpperCase()] })
        router.addDefaultSchema({ label, data -> [validatedByDefault: true] })
        router.addHandler("P", { c -> })
        router.addHandler("OWN", { c -> })
        router.addDefaultHandler({ c -> })

        when:
        CrawlingContext good = ctx("P")
        good.request().userData().sku = "abc"
        router.handle(good)

        then:
        good.request().userData() == [sku: "ABC", label: "P"]

        when:
        router.handle(ctx("P"))

        then:
        thrown(RequestValidationException)

        when: "a label with its own route does not use the default schema"
        CrawlingContext own = ctx("OWN")
        router.handle(own)

        then:
        own.request().userData() == [label: "OWN"]

        when: "unknown labels fall through to the default schema"
        CrawlingContext other = ctx("OTHER")
        router.handle(other)

        then:
        other.request().userData() == [validatedByDefault: true, label: "OTHER"]
    }
}
