package net.taptech.jcrawler.basic.autoscaling

import net.taptech.jcrawler.basic.errors.PoolPauseTimeoutException
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.errors.CriticalException
import net.taptech.jcrawler.errors.RequestTimeoutException
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Ported from test/core/autoscaling/autoscaled-pool.test.ts (core loop semantics). */
@Timeout(60)
class AutoscaledPoolSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("pool-spec")
            .configuration(Configuration.builder().persistStorage(false).build()).build()
    ConcurrencySystem system = new ConcurrencySystem(ConcurrencySystem.Options.builder()
            .minConcurrency(1).maxConcurrency(10).desiredConcurrency(10)
            .loadSignals(LoadSignalsOptions.builder().noBuiltins().build()).loggingInterval(null).build(), scope)

    def setup() {
        system.start()
    }

    def cleanup() {
        system.stop()
        scope.close()
    }

    AutoscaledPool.Options.Builder options() {
        AutoscaledPool.Options.builder().governor(system).consumer(new ConcurrencyConsumer("spec")).scope(scope)
                .maybeRunInterval(Duration.ofMillis(20))
    }

    def "runs all tasks concurrently up to desired concurrency and finishes"() {
        given:
        AtomicInteger remaining = new AtomicInteger(30)
        AtomicInteger done = new AtomicInteger()
        AtomicInteger peak = new AtomicInteger()
        AtomicInteger inFlight = new AtomicInteger()
        AutoscaledPool pool = new AutoscaledPool(options()
                .runTask({ id ->
                    int now = inFlight.incrementAndGet(); peak.accumulateAndGet(now, Math::max)
                    Thread.sleep(30)
                    inFlight.decrementAndGet(); done.incrementAndGet()
                })
                .isTaskReady({ -> remaining.getAndDecrement() > 0 })
                .isFinished({ -> remaining.get() <= 0 })
                .build())

        when:
        pool.run()

        then:
        done.get() == 30
        peak.get() > 1
        peak.get() <= 10
        system.currentConcurrency() == 0
    }

    def "isFinished is only consulted when nothing of this pool is in flight"() {
        given:
        AtomicBoolean busy = new AtomicBoolean(false)
        AtomicBoolean violated = new AtomicBoolean(false)
        AtomicInteger tasks = new AtomicInteger(3)
        AutoscaledPool pool = new AutoscaledPool(options()
                .runTask({ id -> busy.set(true); Thread.sleep(60); busy.set(false) })
                .isTaskReady({ -> tasks.getAndDecrement() > 0 })
                .isFinished({ -> if (busy.get()) violated.set(true); tasks.get() <= 0 })
                .build())

        when:
        pool.run()

        then:
        !violated.get()
    }

    def "a failing task rejects run with the original exception; critical errors are not re-logged"() {
        given:
        AutoscaledPool pool = new AutoscaledPool(options()
                .runTask({ id -> throw new CriticalException("boom") })
                .isTaskReady({ -> true })
                .isFinished({ -> false })
                .build())

        when:
        pool.run()

        then:
        CriticalException e = thrown()
        e.message == "boom"
    }

    def "failing isTaskReady and isFinished reject the run"() {
        when:
        new AutoscaledPool(options().runTask({ id -> }).isTaskReady({ -> throw new IllegalStateException("ready?") })
                .isFinished({ -> true }).build()).run()

        then:
        IllegalStateException e1 = thrown()
        e1.message == "ready?"

        when:
        new AutoscaledPool(options().runTask({ id -> }).isTaskReady({ -> false })
                .isFinished({ -> throw new IllegalStateException("finished?") }).build()).run()

        then:
        IllegalStateException e2 = thrown()
        e2.message == "finished?"
    }

    def "run refuses a governor that is not running"() {
        given:
        system.stop()
        AutoscaledPool pool = new AutoscaledPool(options().runTask({ id -> }).isTaskReady({ -> false }).isFinished({ -> true }).build())

        when:
        pool.run()

        then:
        thrown(CriticalException)
    }

    def "abort resolves run while tasks keep running; pause waits for own tasks and can time out"() {
        given:
        CountDownLatch release = new CountDownLatch(1)
        AtomicInteger started = new AtomicInteger()
        AutoscaledPool pool = new AutoscaledPool(options()
                .runTask({ id -> started.incrementAndGet(); release.await(10, TimeUnit.SECONDS) })
                .isTaskReady({ -> started.get() < 2 })
                .isFinished({ -> false })
                .build())
        Thread runner = Thread.startVirtualThread({ pool.run() })

        when:
        waitUntil { started.get() >= 2 }
        pool.pause(Optional.of(Duration.ofMillis(100)))

        then:
        thrown(PoolPauseTimeoutException)

        when:
        pool.abort()
        runner.join(5000)

        then:
        !runner.alive
        pool.ownConcurrency() >= 2

        cleanup:
        release.countDown()
    }

    def "pause then resume continues dispatching"() {
        given:
        AtomicInteger done = new AtomicInteger()
        AtomicInteger total = new AtomicInteger(0)
        AutoscaledPool pool = new AutoscaledPool(options()
                .runTask({ id -> Thread.sleep(10); done.incrementAndGet() })
                .isTaskReady({ -> total.getAndIncrement() < 20 })
                .isFinished({ -> done.get() >= 20 })
                .build())
        Thread runner = Thread.startVirtualThread({ pool.run() })

        when:
        waitUntil { done.get() >= 3 }
        pool.pause(Optional.of(Duration.ofSeconds(5)))
        int atPause = done.get()
        Thread.sleep(100)

        then:
        done.get() == atPause

        when:
        pool.resume()
        runner.join(10000)

        then:
        done.get() == 20
    }

    def "notifyNow shortens the wait for a ready task"() {
        given:
        AtomicBoolean ready = new AtomicBoolean(false)
        AtomicInteger done = new AtomicInteger()
        AutoscaledPool pool = new AutoscaledPool(options().maybeRunInterval(Duration.ofSeconds(5))
                .runTask({ id -> done.incrementAndGet() })
                .isTaskReady({ -> ready.getAndSet(false) })
                .isFinished({ -> done.get() >= 1 })
                .build())
        Thread runner = Thread.startVirtualThread({ pool.run() })

        when:
        Thread.sleep(100)
        ready.set(true)
        long t0 = System.currentTimeMillis()
        pool.notifyNow()
        runner.join(10000)

        then:
        done.get() == 1
        System.currentTimeMillis() - t0 < 3000
    }

    def "task timeout fails the run with a RequestTimeoutException"() {
        given:
        AutoscaledPool pool = new AutoscaledPool(options().taskTimeout(Duration.ofMillis(100))
                .runTask({ id -> Thread.sleep(5000) })
                .isTaskReady({ -> true })
                .isFinished({ -> false })
                .build())

        when:
        pool.run()

        then:
        RequestTimeoutException e = thrown()
        e.message.contains("timed out after 0.1 seconds")
    }

    private static void waitUntil(Closure<Boolean> condition) {
        long deadline = System.currentTimeMillis() + 10000
        while (!condition.call()) {
            if (System.currentTimeMillis() > deadline) throw new AssertionError("condition not met in time")
            Thread.sleep(10)
        }
    }
}
