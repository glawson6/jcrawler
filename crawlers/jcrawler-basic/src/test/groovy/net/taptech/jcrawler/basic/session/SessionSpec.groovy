package net.taptech.jcrawler.basic.session

import net.taptech.jcrawler.session.SessionFingerprint
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

/** Ported from test/core/session-pool/session.test.ts. */
class SessionSpec extends Specification {

    def "defaults"() {
        when:
        Session s = new Session()

        then:
        s.id().startsWith("session_")
        s.id().length() == "session_".length() + 10
        s.maxErrorScore() == 3d
        s.errorScoreDecrement() == 0.5d
        s.maxUsageCount() == 50
        s.expiresAt() == s.createdAt().plusSeconds(3000)
        s.usable
        !s.blocked
        !s.retired()
        s.cookieJar() != null
    }

    def "markBad increments, markGood heals, blocked at maxErrorScore"() {
        given:
        Session s = new Session()

        when:
        s.markBad(); s.markBad()

        then:
        s.errorScore() == 2d
        s.usageCount() == 2
        s.usable

        when:
        s.markGood()

        then:
        s.errorScore() == 1.5d
        s.usageCount() == 3

        when:
        s.markBad(); s.markBad()

        then:
        s.blocked
        !s.usable
        s.retired()   // self-retired once unusable
    }

    def "retire is terminal and markGood cannot revive it"() {
        given:
        Session s = new Session()

        when:
        s.retire()
        s.markGood()

        then:
        s.retired()
        s.blocked
        s.errorScore() == 3d
        s.usageCount() == 1
        !s.usable
    }

    def "expiry is anchored to createdAt and max usage retires"() {
        given:
        Instant created = Instant.now().minusSeconds(10)
        Session expired = new Session(Session.Options.builder().createdAt(created).maxAge(Duration.ofSeconds(5)).build())
        Session worn = new Session(Session.Options.builder().maxUsageCount(2).build())

        expect:
        expired.expired
        !expired.usable

        when:
        worn.markGood(); worn.markGood()

        then:
        worn.maxUsageCountReached
        !worn.usable
        worn.retired()
    }

    def "state round trip preserves everything including cookies and fingerprint"() {
        given:
        Session s = new Session(Session.Options.builder().id("s1").userData([k: "v"]).fingerprint(SessionFingerprint.of("chrome", "linux", "desktop")).build())
        s.setCookie("a=1; Path=/", "https://example.com/")
        s.markBad()

        when:
        SessionState state = s.getState()
        Session back = new Session(Session.optionsFrom(state))

        then:
        state.id() == "s1"
        state.errorScore() == 1d
        state.usageCount() == 1
        state.createdAt() ==~ /\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}\.\d{3}Z/
        back.id() == "s1"
        back.errorScore() == 1d
        back.userData() == [k: "v"]
        back.fingerprint().get().browser().get() == "chrome"
        back.getCookieString("https://example.com/x") == "a=1"
        back.expiresAt() == s.expiresAt()
    }

    def "default fingerprints come from the realistic profile list"() {
        expect:
        SessionFingerprints.PROFILES.contains(SessionFingerprints.createDefault())
        SessionFingerprints.PROFILES.contains(SessionFingerprints.createForHost())
        SessionFingerprints.createForHost().device().get() == "desktop"
    }
}
