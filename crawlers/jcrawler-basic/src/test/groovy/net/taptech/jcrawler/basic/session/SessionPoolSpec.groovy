package net.taptech.jcrawler.basic.session

import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.events.EventType
import net.taptech.jcrawler.events.PersistStateEvent
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Specification

import java.time.Duration

/** Ported from test/core/session-pool/session-pool.test.ts. */
class SessionPoolSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("pool-spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()

    def cleanup() {
        scope.close()
    }

    SessionPool pool(Closure<SessionPool.Options.Builder> tune = { it }) {
        SessionPool.Options.Builder b = SessionPool.Options.builder()
        tune.call(b)
        new SessionPool(b.build(), scope)
    }

    def "fills the pool up to maxPoolSize before reusing, never hands out unusable sessions"() {
        given:
        SessionPool p = pool { it.maxPoolSize(3) }

        when:
        List<Session> first = (1..3).collect { p.getPoolSession() }
        Session fourth = p.getPoolSession()

        then:
        first*.id().toSet().size() == 3
        p.usableSessionsCount() == 3
        fourth.id() in first*.id()

        when: "all retired -> retired ones evicted and a new one created"
        first*.retire()
        Session fresh = p.getPoolSession()

        then:
        fresh.usable
        !(fresh.id() in first*.id())
        p.retiredSessionsCount() == 0
        p.usableSessionsCount() == 1
    }

    def "round-robin cycles, use-until-failure sticks to one session until it retires"() {
        given:
        SessionPool rr = pool { it.maxPoolSize(2).sessionReuseStrategy(SessionReuseStrategy.ROUND_ROBIN) }
        SessionPool uuf = pool { it.maxPoolSize(5).sessionReuseStrategy(SessionReuseStrategy.USE_UNTIL_FAILURE) }

        when:
        Session a = rr.getPoolSession(); Session b = rr.getPoolSession()
        List<String> cycle = (1..4).collect { rr.getPoolSession().id() }

        then:
        cycle == [a.id(), b.id(), a.id(), b.id()]

        when:
        Session s1 = uuf.getPoolSession(); Session s2 = uuf.getPoolSession()

        then:
        s1.is(s2)

        when:
        s1.retire()
        Session s3 = uuf.getPoolSession()

        then:
        !s3.is(s1)
        uuf.getPoolSession().is(s3)
    }

    def "sessions get a default fingerprint unless pool options set one; sessionOptions are merged"() {
        given:
        SessionPool p = pool { it.sessionOptions(Session.Options.builder().maxUsageCount(7).build()) }

        when:
        Session s = p.getPoolSession()

        then:
        s.fingerprint().isPresent()
        s.maxUsageCount() == 7
    }

    def "getSession(id), addSession and newSession semantics"() {
        given:
        SessionPool p = pool { it.maxPoolSize(2) }

        when:
        Session added = p.addSession(Session.Options.builder().id("fixed").build())

        then:
        p.getSession("fixed").get().is(added)
        p.getSession("nope").isEmpty()

        when:
        p.addSession(Session.Options.builder().id("fixed").build())

        then:
        thrown(IllegalStateException)

        when: "a retired session with the same id is replaced"
        added.retire()
        Session replaced = p.addSession(Session.Options.builder().id("fixed").build())

        then:
        replaced.usable
        p.getSession("fixed").get().is(replaced)
        p.getSession("fixed").get() != added

        when:
        Session extra = p.newSession(Optional.of(Session.Options.builder().id("n1").build()))

        then:
        extra.id() == "n1"
        p.getState().sessions().size() >= 2
    }

    def "createSessionFunction is honoured"() {
        given:
        SessionPool p = pool { it.createSessionFunction({ Session.Options o -> new Session(o.toBuilder().userData([custom: true]).build()) }) }

        expect:
        p.getPoolSession().userData() == [custom: true]
    }

    def "state persists on PERSIST_STATE and is recreated keeping only usable sessions"() {
        given:
        SessionPool p = pool { it.id("persist").maxPoolSize(3) }
        Session a = p.getPoolSession(); Session b = p.getPoolSession(); Session c = p.getPoolSession()
        a.markBad(); b.retire()

        when:
        scope.eventManager().emit(EventType.PERSIST_STATE, new PersistStateEvent(false))
        scope.eventManager().waitForAllListenersToComplete()
        Map stored = (Map) KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).getValue("CRAWLEE_SESSION_POOL_STATE_persist").get()

        then:
        stored.usableSessionsCount == 2
        stored.retiredSessionsCount == 1
        stored.sessions.size() == 3
        stored.sessions[0].cookieJar.version ==~ /tough-cookie@.*/

        when:
        p.teardown()
        SessionPool restored = pool { it.id("persist").maxPoolSize(3) }

        then:
        restored.usableSessionsCount() == 2
        restored.getSession(a.id()).isPresent()
        restored.getSession(a.id()).get().errorScore() == 1d
        restored.getSession(b.id()).isEmpty()
        restored.getSession(c.id()).isPresent()

        cleanup:
        restored.teardown()
    }

    def "a corrupt record fails loudly instead of silently restoring"() {
        given:
        KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).setValue("CRAWLEE_SESSION_POOL_STATE_bad", [sessions: [[id: "x"]]])
        SessionPool p = pool { it.id("bad") }

        when:
        p.getPoolSession()

        then:
        thrown(IllegalStateException)
    }

    def "reset discards sessions; resetStore refuses while persisting and works after teardown"() {
        given:
        SessionPool p = pool { it.id("reset") }
        p.getPoolSession()

        when:
        p.reset()

        then:
        p.usableSessionsCount() == 0

        when:
        p.getPoolSession()
        p.resetStore()

        then:
        thrown(IllegalStateException)

        when:
        p.teardown()
        p.resetStore()

        then:
        KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).getValue("CRAWLEE_SESSION_POOL_STATE_reset").isEmpty()
    }

    def "pools get unique ids and do not overwrite each other's state"() {
        given:
        SessionPool a = pool(); SessionPool b = pool()

        expect:
        a.id() != b.id()
        a.persistStateKey() != b.persistStateKey()
    }
}
