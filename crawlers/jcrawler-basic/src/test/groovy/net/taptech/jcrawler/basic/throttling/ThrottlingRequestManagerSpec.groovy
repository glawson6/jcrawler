package net.taptech.jcrawler.basic.throttling

import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.request.AddRequestsBatchedOptions
import net.taptech.jcrawler.request.PacingScope
import net.taptech.jcrawler.request.PacingSignal
import net.taptech.jcrawler.request.Readiness
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.request.RequestManager
import net.taptech.jcrawler.request.RequestQueue
import net.taptech.jcrawler.request.RequestSource
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.time.Instant

/** Covers the behaviours of packages/basic-crawler/src/internals/throttling-request-manager.ts (no upstream unit test exists). */
@Timeout(60)
class ThrottlingRequestManagerSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("throttle-spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()

    def cleanup() {
        scope.close()
    }

    RequestQueue inner() {
        RequestQueue.open(scope, StorageIdentifier.name("inner-" + UUID.randomUUID()))
    }

    ThrottlingRequestManager manager(Closure<ThrottlingRequestManager.Options.Builder> tune) {
        ThrottlingRequestManager.Options.Builder b = ThrottlingRequestManager.Options.builder().inner(inner())
        tune.call(b)
        new ThrottlingRequestManager(b.build(), scope)
    }

    static RequestSource src(String url) {
        RequestSource.of(url)
    }

    def "sub-queue aliases encode the id and the domain"() {
        given:
        ThrottlingRequestManager m = manager { it.id("a-b").domains("example.com") }

        expect:
        m.subQueueAlias("example.com") == "throttled-a%2Db-example.com"
        m.subQueueAlias("[::1]") == "throttled-a%2Db-%5B%3A%3A1%5D"
        m.persistStateKey() == "CRAWLEE_THROTTLED_DOMAINS_a-b"
    }

    def "domain keys: hostname vs registrable domain, IPs and localhost stay per host"() {
        given:
        ThrottlingRequestManager byHost = manager { it.domains("WWW.Example.com.") }
        ThrottlingRequestManager byDomain = manager { it.domains("www.example.co.uk").throttleBy(PacingScope.REGISTRABLE_DOMAIN) }

        expect:
        byHost.domainKey("WWW.Example.com.") == "www.example.com"
        byDomain.domainKey("www.example.co.uk") == "example.co.uk"
        byDomain.domainKey("shop.example.co.uk") == "example.co.uk"
        byDomain.domainKey("localhost") == "localhost"
        byDomain.domainKey("127.0.0.1") == "127.0.0.1"
        byDomain.domainKey("[::1]") == "[::1]"
    }

    def "invalid listed hostnames and empty domain lists are rejected"() {
        when:
        manager { it.domains("not a host") }

        then:
        thrown(IllegalArgumentException)

        when:
        ThrottlingRequestManager.Options.builder().domains([]).build()

        then:
        thrown(IllegalArgumentException)
    }

    def "requests are routed by domain: throttled ones into a sub-queue, others into the wrapped manager"() {
        given:
        RequestQueue inner = inner()
        ThrottlingRequestManager m = manager { it.inner(inner).domains("slow.com") }

        when:
        m.addRequest(src("https://slow.com/a"), false)
        m.addRequest(src("https://fast.com/b"), false)
        m.addRequestsBatched([src("https://slow.com/c"), src("https://fast.com/d")], AddRequestsBatchedOptions.defaults())

        then:
        inner.getTotalCount() == 2
        m.getTotalCount() == 4
        m.getPendingCount() == 4
        m.throttledDomains() == ["slow.com"] as Set

        when: "fetching serves the throttled domain first, then the inner manager; handled requests go back where they came from"
        List<String> fetched = (1..4).collect { Request r = m.fetchNextRequest().get(); m.markRequestAsHandled(r); r.url() }

        then:
        fetched.take(2).every { it.startsWith("https://slow.com") }
        fetched.drop(2).every { it.startsWith("https://fast.com") }
        m.getHandledCount() == 4
        m.fetchNextRequest().isEmpty()
        m.checkReadiness() instanceof Readiness.Finished
    }

    def "a 429 backs off from baseDelay; a burst advances the exponent once; Retry-After wins and is capped"() {
        given:
        ThrottlingRequestManager m = manager { it.domains("a.com", "b.com", "c.com").baseDelay(Duration.ofSeconds(2)).maxDelay(Duration.ofSeconds(3)) }
        long now = System.currentTimeMillis()

        when:
        m.recordPacingSignal(new PacingSignal.RateLimited("https://a.com/x", Optional.empty(), Optional.empty()))
        m.recordPacingSignal(new PacingSignal.RateLimited("https://a.com/y", Optional.empty(), Optional.empty()))
        long untilA = m.throttledUntil("https://a.com/").get().toEpochMilli() - now

        then: "second 429 inside the backoff window did not double"
        untilA > 1500 && untilA <= 2100

        when:
        m.recordPacingSignal(new PacingSignal.RateLimited("https://b.com/", Optional.of(Duration.ofMillis(900)), Optional.empty()))
        long untilB = m.throttledUntil("https://b.com/").get().toEpochMilli() - System.currentTimeMillis()

        then:
        untilB > 600 && untilB <= 900

        when:
        m.recordPacingSignal(new PacingSignal.RateLimited("https://c.com/", Optional.of(Duration.ofSeconds(10)), Optional.empty()))
        long untilC = m.throttledUntil("https://c.com/").get().toEpochMilli() - System.currentTimeMillis()

        then: "capped to maxDelay"
        untilC > 2500 && untilC <= 3000

        and: "non-throttled domains are not recorded"
        !m.recordPacingSignal(new PacingSignal.RateLimited("https://other.com/", Optional.empty(), Optional.empty()))
    }

    def "consecutive bursts double, and the exponent decays after a quiet backoff window"() {
        given:
        ThrottlingRequestManager m = manager { it.domains("a.com").baseDelay(Duration.ofMillis(60)).maxDelay(Duration.ofSeconds(60)) }
        String url = "https://a.com/"

        when: "first burst"
        m.recordPacingSignal(new PacingSignal.RateLimited(url, Optional.empty(), Optional.empty()))
        Thread.sleep(70)
        and: "second burst right after the first window (before decay at until + delay)"
        long t2 = System.currentTimeMillis()
        m.recordPacingSignal(new PacingSignal.RateLimited(url, Optional.empty(), Optional.empty()))
        long second = m.throttledUntil(url).get().toEpochMilli() - t2

        then:
        second > 90 && second <= 130   // 60 * 2

        when: "wait past backoffDecaysAt (until + 120ms) and record again"
        Thread.sleep(300)
        long t3 = System.currentTimeMillis()
        m.recordPacingSignal(new PacingSignal.RateLimited(url, Optional.empty(), Optional.empty()))
        long third = m.throttledUntil(url).get().toEpochMilli() - t3

        then: "back to the base delay"
        third > 30 && third <= 70
    }

    def "crawl delay is armed before a fetch and restored when the sub-queue was empty"() {
        given:
        ThrottlingRequestManager m = manager { it.domains("a.com") }
        String url = "https://a.com/"

        expect:
        m.recordPacingSignal(new PacingSignal.MinInterval(url, Duration.ofMillis(400), PacingScope.HOSTNAME))

        when: "nothing to dispatch -> the clock is restored"
        m.fetchNextRequest()

        then:
        m.throttledUntil(url).get().toEpochMilli() == 0
        m.checkReadiness() instanceof Readiness.Finished

        when:
        m.addRequest(src("https://a.com/1"), false)
        m.addRequest(src("https://a.com/2"), false)
        Request first = m.fetchNextRequest().get()
        long armed = m.throttledUntil(url).get().toEpochMilli() - System.currentTimeMillis()

        then:
        first.url() == "https://a.com/1"
        armed > 250 && armed <= 400
        m.fetchNextRequest().isEmpty()

        when:
        Readiness r = m.checkReadiness()

        then:
        r instanceof Readiness.Waiting
        ((Readiness.Waiting) r).readyAt().get().isAfter(Instant.now().minusMillis(1))

        when: "the floor option is a minimum, not an override"
        ThrottlingRequestManager floored = manager { it.domains("a.com").minCrawlDelay(Duration.ofMillis(800)) }
        floored.recordPacingSignal(new PacingSignal.MinInterval(url, Duration.ofMillis(100), PacingScope.HOSTNAME))
        floored.addRequest(src("https://a.com/z"), false)
        floored.fetchNextRequest()
        long flooredArmed = floored.throttledUntil(url).get().toEpochMilli() - System.currentTimeMillis()

        then:
        flooredArmed > 650
    }

    def "a domain rate-limiting every request for longer than maxDomainStall reports Stalled"() {
        given:
        ThrottlingRequestManager m = manager { it.domains("a.com").baseDelay(Duration.ofMillis(20)).maxDomainStall(Duration.ofMillis(120)) }
        m.addRequest(src("https://a.com/1"), false)

        when:
        m.recordPacingSignal(new PacingSignal.RateLimited("https://a.com/", Optional.empty(), Optional.empty()))
        Thread.sleep(160)
        m.recordPacingSignal(new PacingSignal.RateLimited("https://a.com/", Optional.empty(), Optional.empty()))
        Thread.sleep(50)
        Readiness r = m.checkReadiness()

        then:
        r instanceof Readiness.Stalled
        ((Readiness.Stalled) r).reason().contains('"a.com"')
        m.fetchNextRequest().isEmpty()

        when: "progress clears the stall"
        m.purge()

        then:
        m.checkReadiness() instanceof Readiness.Finished
    }

    def "allDomains discovers domains, persists them before the first add, and refuses past maxThrottledDomains"() {
        given:
        ThrottlingRequestManager m = manager { it.id("disc").allDomains().maxThrottledDomains(1) }
        KeyValueStore kvs = KeyValueStore.open(scope, StorageIdentifier.defaultStorage())

        when:
        m.addRequest(src("https://a.com/1"), false)

        then:
        kvs.getValue("CRAWLEE_THROTTLED_DOMAINS_disc").get() == ["a.com"]

        when:
        m.addRequest(src("https://b.com/1"), false)

        then:
        ThrottledDomainLimitException e = thrown()
        e.message.contains('"b.com"')
        e.message.contains("1 domains are already being throttled")

        when: "a batch collects the overflow instead of dropping what fits"
        m.addRequestsBatched([src("https://a.com/2"), src("https://c.com/1"), src("https://d.com/1")], AddRequestsBatchedOptions.defaults())

        then:
        ThrottledDomainLimitException e2 = thrown()
        e2.message.contains("other new domain")
        m.getTotalCount() == 2

        when: "a restarted manager reopens the discovered domains' queues"
        m.teardown()
        ThrottlingRequestManager restarted = manager { it.id("disc").allDomains().maxThrottledDomains(1) }

        then:
        restarted.throttledDomains() == ["a.com"] as Set
    }

    def "the domain list is written before the sub-queue add, so a failing opener leaves it persisted"() {
        given:
        KeyValueStore kvs = KeyValueStore.open(scope, StorageIdentifier.defaultStorage())
        ThrottlingRequestManager m = manager {
            it.id("pre").allDomains().requestManagerOpener({ StorageIdentifier id ->
                if (id.value().contains("fail.com")) throw new IllegalStateException("cannot open")
                RequestQueue.open(scope, id)
            } as java.util.function.Function)
        }

        when:
        m.addRequest(src("https://fail.com/1"), false)

        then:
        thrown(IllegalStateException)
        kvs.getValue("CRAWLEE_THROTTLED_DOMAINS_pre").get() == ["fail.com"]
    }

    def "requests found in the wrapped manager for a held-back domain migrate into its sub-queue"() {
        given:
        RequestQueue inner = inner()
        ThrottlingRequestManager m = manager { it.inner(inner).domains("a.com").baseDelay(Duration.ofMillis(300)) }
        inner.addRequest(src("https://a.com/bypassed"), false)
        inner.addRequest(src("https://other.com/ok"), false)
        m.recordPacingSignal(new PacingSignal.RateLimited("https://a.com/", Optional.empty(), Optional.empty()))

        when:
        Request r = m.fetchNextRequest().get()

        then:
        r.url() == "https://other.com/ok"
        inner.getHandledCount() == 1          // the migrated one is handled in the inner manager
        m.getTotalCount() == 2                // but counted once overall
        m.getHandledCount() == 0

        when:
        m.markRequestAsHandled(r)
        Thread.sleep(350)
        Request migrated = m.fetchNextRequest().get()

        then:
        migrated.url() == "https://a.com/bypassed"
        m.getPendingCount() == 1
    }

    def "pacing signal scopes: narrower is honoured, wider throws, everywhere-floor needs allDomains"() {
        given:
        ThrottlingRequestManager byHost = manager { it.domains("a.com") }
        ThrottlingRequestManager byDomain = manager { it.domains("a.com").throttleBy(PacingScope.REGISTRABLE_DOMAIN) }
        ThrottlingRequestManager all = manager { it.allDomains() }

        expect:
        byDomain.recordPacingSignal(new PacingSignal.MinInterval("https://a.com/", Duration.ofSeconds(1), PacingScope.HOSTNAME))
        byHost.recordPacingSignal(new PacingSignal.RateLimited("https://a.com/", Optional.empty(), Optional.of(PacingScope.HOSTNAME)))
        all.recordPacingSignal(new PacingSignal.MinIntervalEverywhere(Duration.ofSeconds(1), PacingScope.HOSTNAME))

        when:
        byHost.recordPacingSignal(new PacingSignal.RateLimited("https://a.com/", Optional.empty(), Optional.of(PacingScope.REGISTRABLE_DOMAIN)))

        then:
        IllegalArgumentException e1 = thrown()
        e1.message.contains("registrableDomain")

        when:
        byHost.recordPacingSignal(new PacingSignal.MinIntervalEverywhere(Duration.ofSeconds(1), PacingScope.HOSTNAME))

        then:
        IllegalArgumentException e2 = thrown()
        e2.message.contains("a.com")
    }

    def "readiness composes the wrapped manager and the sub-queues"() {
        given:
        RequestQueue inner = inner()
        ThrottlingRequestManager m = manager { it.inner(inner).domains("a.com") }

        expect:
        m.checkReadiness() instanceof Readiness.Finished

        when:
        inner.addRequest(src("https://x.com/"), false)

        then:
        m.checkReadiness() instanceof Readiness.Ready

        when:
        Request x = m.fetchNextRequest().get()
        m.markRequestAsHandled(x)
        m.addRequest(src("https://a.com/1"), false)
        m.recordPacingSignal(new PacingSignal.RateLimited("https://a.com/", Optional.of(Duration.ofSeconds(5)), Optional.empty()))

        then:
        m.checkReadiness() instanceof Readiness.Waiting
        ((Readiness.Waiting) m.checkReadiness()).readyAt().isPresent()

        when: "reclaiming routes back to the right manager; counts stay consistent"
        m.purge()
        m.addRequest(src("https://a.com/2"), false)
        Request a = m.fetchNextRequest().get()
        m.reclaimRequest(a, true)

        then:
        m.getPendingCount() == 1
        m.fetchNextRequest().get().url() == "https://a.com/2"
    }

    def "expected processing time and extensions are forwarded; the wrapped manager stays lazy until needed"() {
        given:
        RequestManager inner = Mock(RequestManager)
        ThrottlingRequestManager m = manager { it.inner(inner).domains("a.com") }

        when:
        m.setExpectedRequestProcessingTime(Duration.ofSeconds(30))

        then:
        0 * inner.setExpectedRequestProcessingTime(_)   // not resolved yet
        m.innerManager().isEmpty()

        when:
        inner.checkReadiness() >> Readiness.FINISHED
        m.checkReadiness()

        then:
        1 * inner.setExpectedRequestProcessingTime(Duration.ofSeconds(30))
        m.innerManager().isPresent()
    }
}
