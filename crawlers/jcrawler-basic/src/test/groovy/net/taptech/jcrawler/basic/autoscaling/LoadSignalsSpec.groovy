package net.taptech.jcrawler.basic.autoscaling

import spock.lang.Specification

import java.time.Duration
import java.time.Instant

/** Ported from test/core/autoscaling/system-status.test.ts and weighted-avg.test.ts. */
class LoadSignalsSpec extends Specification {

    static LoadSnapshot snap(long millis, boolean overloaded) {
        LoadSnapshot.of(Instant.ofEpochMilli(millis), overloaded)
    }

    def "empty sample is not overloaded and reports the limit ratio"() {
        expect:
        LoadSignals.evaluate([], 0.5) == new LoadSignalInfo(false, 0.5, 0)
    }

    def "single snapshot uses its own value"() {
        expect:
        LoadSignals.evaluate([snap(0, true)], 0.5).isOverloaded()
        !LoadSignals.evaluate([snap(0, false)], 0.5).isOverloaded()
    }

    def "time-weighted average: long overloaded stretch outweighs short idle one"() {
        given:
        List<LoadSnapshot> sample = [snap(0, false), snap(100, false), snap(1000, true), snap(1100, false)]
        // intervals: 100 idle, 900 overloaded, 100 idle -> avg 900/1100 = 0.818

        when:
        LoadSignalInfo info = LoadSignals.evaluate(sample, 0.5)

        then:
        info.isOverloaded()
        info.actualRatio() == 0.818d
    }

    def "zero-length intervals count with weight 1"() {
        expect:
        LoadSignals.evaluate([snap(5, false), snap(5, true)], 0.5).actualRatio() == 1.0d
    }

    def "weighted average helper"() {
        expect:
        LoadSignals.weightedAverage([1, 2, 3] as double[], [1, 1, 2] as double[]) == 2.25d
    }

    def "snapshot store prunes by window and samples relative to the newest snapshot"() {
        given:
        SnapshotStore<LoadSnapshot> store = new SnapshotStore<>()
        store.useSampleWindow(Duration.ofMillis(1000))
        store.push(snap(0, false))
        store.push(snap(700, false))
        store.push(snap(1600, true))   // prunes the snapshot at 0 (older than 1000 ms relative to now)

        expect:
        store.getAll().size() == 2
        store.getSample(Optional.of(Duration.ofMillis(100))).size() == 1
        store.getSample(Optional.of(Duration.ofMillis(2000))).size() == 2
        store.getSample(Optional.empty()).size() == 2
        store.last().get().createdAt().toEpochMilli() == 1600

        when:
        store.clear()

        then:
        store.getAll().isEmpty()
    }

    def "system status combines signals and rejects duplicate names"() {
        given:
        LoadSignal idle = fake("cpuInfo", 0.5, [snap(0, false)])
        LoadSignal busy = fake("custom", 0.5, [snap(0, true)])

        when:
        SystemStatusInfo status = new SystemStatus([idle, busy], null, null).getCurrentStatus()

        then:
        !status.isSystemIdle()
        !status.cpuInfo().isOverloaded()
        status.loadSignalInfo().custom.isOverloaded()
        status.memInfo() == LoadSignalInfo.idle()

        when:
        new SystemStatus([idle, fake("cpuInfo", 0.1, [])], null, null)

        then:
        IllegalArgumentException e = thrown()
        e.message.contains("built-in")
    }

    static LoadSignal fake(String name, double ratio, List<LoadSnapshot> sample) {
        return new LoadSignal() {
            String name() { name }
            double overloadedRatio() { ratio }
            void start(LoadSignalStartContext c) {}
            void stop() {}
            List<LoadSnapshot> getSample(Optional<Duration> w) { sample }
        }
    }
}
