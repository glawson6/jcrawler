package net.taptech.jcrawler.basic.autoscaling

import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import spock.lang.Specification

import java.time.Duration
import java.time.Instant

/** Ported from test/core/autoscaling/concurrency-system.test.ts (core scaling arithmetic and booking rules). */
class ConcurrencySystemSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("cs-spec")
            .configuration(Configuration.builder().persistStorage(false).build()).build()
    ConcurrencyConsumer consumer = new ConcurrencyConsumer("spec")

    def cleanup() {
        scope.close()
    }

    /** A controllable signal: overloaded or idle for every sample. */
    static class StaticSignal implements LoadSignal {
        volatile boolean overloaded
        String name() { "static" }
        double overloadedRatio() { 0.5 }
        void start(LoadSignalStartContext c) {}
        void stop() {}
        List<LoadSnapshot> getSample(Optional<Duration> w) {
            [LoadSnapshot.of(Instant.now().minusMillis(10), overloaded), LoadSnapshot.of(Instant.now(), overloaded)]
        }
    }

    ConcurrencySystem system(StaticSignal signal, Closure<ConcurrencySystem.Options.Builder> tune = { it }) {
        ConcurrencySystem.Options.Builder b = ConcurrencySystem.Options.builder()
                .loadSignals(LoadSignalsOptions.builder().noBuiltins().custom(signal).build())
                .loggingInterval(null)
        tune.call(b)
        ConcurrencySystem s = new ConcurrencySystem(b.build(), scope)
        s.start()
        return s
    }

    def "desired starts at min, scales up by ceil(5%) only when idle and current >= floor(90% of desired)"() {
        given:
        StaticSignal signal = new StaticSignal()
        ConcurrencySystem s = system(signal, { it.minConcurrency(10).maxConcurrency(100) })

        expect:
        s.desiredConcurrency() == 10

        when: "idle but no tasks running -> current 0 < floor(9) -> no scale up"
        s.autoscale()

        then:
        s.desiredConcurrency() == 10

        when: "9 tasks booked"
        9.times { assert s.tryRegisterTaskStart(consumer, "t$it") }
        s.autoscale()

        then:
        s.desiredConcurrency() == 11   // ceil(10 * 0.05) = 1

        when: "overloaded -> scale down by ceil(11*0.05)=1"
        signal.overloaded = true
        s.autoscale()

        then:
        s.desiredConcurrency() == 10

        when: "never below min"
        s.autoscale()

        then:
        s.desiredConcurrency() == 10

        cleanup:
        s.stop()
    }

    def "setMaxConcurrency below desired clamps desired; min > max resolves to max"() {
        given:
        ConcurrencySystem s = system(new StaticSignal(), { it.minConcurrency(5).maxConcurrency(50).desiredConcurrency(20) })

        when:
        s.setMaxConcurrency(10)

        then:
        s.desiredConcurrency() == 10

        when:
        s.setMinConcurrency(30)

        then:
        s.desiredConcurrency() == 10
        s.minConcurrency() == 30

        cleanup:
        s.stop()
    }

    def "capacity: refused at desired; overloaded system still allows up to min; current 0 always has capacity"() {
        given:
        StaticSignal signal = new StaticSignal()
        ConcurrencySystem s = system(signal, { it.minConcurrency(2).maxConcurrency(10).desiredConcurrency(3) })

        expect:
        s.hasCapacityForTask(consumer)

        when:
        3.times { assert s.tryRegisterTaskStart(consumer, "a$it") }

        then:
        !s.hasCapacityForTask(consumer)
        !s.tryRegisterTaskStart(consumer, "x")
        s.currentConcurrency() == 3

        when:
        3.times { s.registerTaskEnd(consumer, "a$it") }
        signal.overloaded = true

        then:
        s.hasCapacityForTask(consumer)          // current 0 < min
        s.tryRegisterTaskStart(consumer, "b0")
        s.tryRegisterTaskStart(consumer, "b1")
        !s.tryRegisterTaskStart(consumer, "b2") // reached min while overloaded

        cleanup:
        s.stop()
    }

    def "maxTasksPerMinute blocks booking but not the capacity pre-check, and ages per second"() {
        given:
        ConcurrencySystem s = system(new StaticSignal(), { it.minConcurrency(10).maxConcurrency(10).maxTasksPerMinute(2) })

        expect:
        s.tryRegisterTaskStart(consumer, "1")
        s.tryRegisterTaskStart(consumer, "2")
        s.hasCapacityForTask(consumer)
        !s.tryRegisterTaskStart(consumer, "3")

        when: "a whole minute passes"
        60.times { s.shiftTasksPerMinute() }

        then:
        s.tryRegisterTaskStart(consumer, "4")

        cleanup:
        s.stop()
    }

    def "start and stop are idempotent and isRunning reflects the lifecycle"() {
        given:
        ConcurrencySystem s = new ConcurrencySystem(ConcurrencySystem.Options.builder()
                .loadSignals(LoadSignalsOptions.builder().noBuiltins().build()).build(), scope)

        expect:
        !s.running

        when:
        s.start()
        s.start()

        then:
        s.running

        when:
        s.stop()
        s.stop()

        then:
        !s.running
    }

    def "a signal that fails to start unwinds the system"() {
        given:
        LoadSignal broken = new LoadSignal() {
            String name() { "broken" }
            double overloadedRatio() { 0.5 }
            void start(LoadSignalStartContext c) { throw new IllegalStateException("nope") }
            void stop() {}
            List<LoadSnapshot> getSample(Optional<Duration> w) { [] }
        }
        ConcurrencySystem s = new ConcurrencySystem(ConcurrencySystem.Options.builder()
                .loadSignals(LoadSignalsOptions.builder().noBuiltins().custom(broken).build()).build(), scope)

        when:
        s.start()

        then:
        thrown(IllegalStateException)
        !s.running
    }

    def "option validation"() {
        when:
        ConcurrencySystem.Options.builder().minConcurrency(0).build()

        then:
        thrown(IllegalArgumentException)

        when:
        ConcurrencySystem.Options.builder().desiredConcurrencyRatio(1.0).build()

        then:
        thrown(IllegalArgumentException)
    }

    def "built-in signals start and stop against a real scope"() {
        given:
        ConcurrencySystem s = new ConcurrencySystem(ConcurrencySystem.Options.builder().build(), scope)

        when:
        s.start()
        SystemStatusInfo status = s.getCurrentStatus()

        then:
        status.isSystemIdle()
        status.memInfo() != null

        cleanup:
        s.stop()
    }
}
