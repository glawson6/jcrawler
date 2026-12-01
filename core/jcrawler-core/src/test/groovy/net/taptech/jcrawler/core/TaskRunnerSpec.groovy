package net.taptech.jcrawler.core

import net.taptech.jcrawler.errors.RequestTimeoutException
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

@Timeout(30)
class TaskRunnerSpec extends Specification {

    ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()

    def cleanup() {
        executor.shutdownNow()
    }

    def "returns the body result within budget"() {
        given:
        TaskRunner runner = new TaskRunner(executor, TimeoutPolicy.ABANDON)

        expect:
        runner.run(TimeBudget.of(Duration.ofSeconds(5)), CancellationToken.create(), "t", { -> 42 }) == 42
        runner.abandonedTasks() == 0
    }

    def "ABANDON: expiry throws, cancels the token, releases the caller, and never interrupts the body"() {
        given:
        TaskRunner runner = new TaskRunner(executor, TimeoutPolicy.ABANDON)
        CancellationToken token = CancellationToken.create()
        CountDownLatch release = new CountDownLatch(1)
        AtomicBoolean interrupted = new AtomicBoolean(false)
        AtomicBoolean finished = new AtomicBoolean(false)

        when:
        runner.run(TimeBudget.of(Duration.ofMillis(100)), token, "handler timed out", { ->
            try {
                release.await(10, TimeUnit.SECONDS)
            } catch (InterruptedException e) {
                interrupted.set(true)
            }
            finished.set(true)
            "late"
        })

        then:
        RequestTimeoutException e = thrown()
        e.message == "handler timed out"
        token.cancelled
        runner.abandonedTasks() == 1

        when:
        release.countDown()
        waitUntil { finished.get() }

        then:
        !interrupted.get()
        waitUntil { runner.abandonedTasks() == 0 }
    }

    def "INTERRUPT: expiry interrupts the body thread"() {
        given:
        TaskRunner runner = new TaskRunner(executor, TimeoutPolicy.INTERRUPT)
        AtomicBoolean interrupted = new AtomicBoolean(false)

        when:
        runner.run(TimeBudget.of(Duration.ofMillis(100)), CancellationToken.create(), "t", { ->
            try {
                Thread.sleep(10_000)
            } catch (InterruptedException e) {
                interrupted.set(true)
            }
            null
        })

        then:
        thrown(RequestTimeoutException)
        waitUntil { interrupted.get() }
    }

    def "extending the budget from inside the body keeps the wait alive"() {
        given:
        TaskRunner runner = new TaskRunner(executor, TimeoutPolicy.ABANDON)
        TimeBudget budget = TimeBudget.of(Duration.ofMillis(150))

        when:
        String result = runner.run(budget, CancellationToken.create(), "t", { ->
            Thread.sleep(100)
            budget.extend(Duration.ofMillis(400))
            Thread.sleep(200)
            "done"
        })

        then:
        result == "done"
    }

    def "runtime exceptions from the body propagate unwrapped"() {
        given:
        TaskRunner runner = new TaskRunner(executor, TimeoutPolicy.ABANDON)

        when:
        runner.run(TimeBudget.unbounded(), CancellationToken.create(), "t", { -> throw new IllegalStateException("boom") })

        then:
        IllegalStateException e = thrown()
        e.message == "boom"
    }

    def "the current scope is re-bound on the task thread"() {
        given:
        TaskRunner runner = new TaskRunner(executor, TimeoutPolicy.ABANDON)
        CrawlerScope scope = CrawlerScope.builder().name("spec").configuration(
                net.taptech.jcrawler.config.Configuration.builder().persistStorage(false).build()).build()

        when:
        CrawlerScope seen = scope.run({ -> runner.run(TimeBudget.unbounded(), CancellationToken.create(), "t", { -> CrawlerScope.currentOrNull() } as java.util.concurrent.Callable) } as java.util.concurrent.Callable)

        then:
        seen.is(scope)

        cleanup:
        scope.close()
    }

    private static void waitUntil(Closure<Boolean> condition) {
        long deadline = System.currentTimeMillis() + 5000
        while (!condition.call()) {
            if (System.currentTimeMillis() > deadline) {
                throw new AssertionError("condition not met in time")
            }
            Thread.sleep(10)
        }
    }
}
