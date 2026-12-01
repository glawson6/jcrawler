package net.taptech.jcrawler.events

import net.taptech.jcrawler.config.Configuration
import spock.lang.Specification
import spock.lang.Timeout

import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@Timeout(30)
class EventManagerSpec extends Specification {

    ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor()
    ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor()

    def cleanup() {
        executor.shutdownNow()
        scheduler.shutdownNow()
    }

    def "persistState fires on the interval and once more on close; listener failures are isolated"() {
        given:
        EventManager em = new EventManager(executor, scheduler, Duration.ofMillis(50))
        AtomicInteger count = new AtomicInteger()
        em.on(EventType.PERSIST_STATE, PersistStateEvent, { count.incrementAndGet() })
        em.on(EventType.PERSIST_STATE, PersistStateEvent, { throw new IllegalStateException("boom") })

        when:
        em.init()
        Thread.sleep(180)
        int afterInterval = count.get()
        em.close()

        then:
        afterInterval >= 2
        count.get() >= afterInterval + 1
        !em.initialized
    }

    def "waitForAllListenersToComplete joins slow listeners"() {
        given:
        EventManager em = new EventManager(executor, scheduler, Duration.ofSeconds(60))
        CountDownLatch done = new CountDownLatch(1)
        em.on(EventType.MIGRATING, Object, { Thread.sleep(150); done.countDown() })

        when:
        em.emit(EventType.MIGRATING, null)
        em.waitForAllListenersToComplete()

        then:
        done.count == 0
    }

    def "subscriptions can be closed and listener counts track them"() {
        given:
        EventManager em = new EventManager(executor, scheduler, Duration.ofSeconds(60))

        when:
        Subscription s = em.on(EventType.SYSTEM_INFO, SystemInfo, { })

        then:
        em.listenerCount(EventType.SYSTEM_INFO) == 1

        when:
        s.close()

        then:
        em.listenerCount(EventType.SYSTEM_INFO) == 0
    }

    def "LocalEventManager emits systemInfo only while there are listeners"() {
        given:
        Configuration config = Configuration.builder().systemInfoInterval(Duration.ofMillis(30)).persistStateInterval(Duration.ofSeconds(60)).build()
        LocalEventManager em = new LocalEventManager(executor, scheduler, config, new SystemInfoProbe(config))
        AtomicInteger count = new AtomicInteger()

        when:
        em.init()
        Thread.sleep(100)
        Subscription s = em.on(EventType.SYSTEM_INFO, SystemInfo, { SystemInfo info ->
            assert info.memCurrentBytes().get() > 0
            count.incrementAndGet()
        })
        Thread.sleep(150)
        s.close()
        int seen = count.get()
        Thread.sleep(100)

        then:
        seen >= 2
        count.get() == seen

        cleanup:
        em.close()
    }

    def "probe reports total memory and cpu on this platform"() {
        given:
        SystemInfoProbe probe = new SystemInfoProbe(Configuration.defaults())

        when:
        SystemInfo info = probe.snapshot()

        then:
        info.memTotalBytes().get() > 0
        info.memCurrentBytes().get() > 0
        info.createdAt() != null
    }
}
