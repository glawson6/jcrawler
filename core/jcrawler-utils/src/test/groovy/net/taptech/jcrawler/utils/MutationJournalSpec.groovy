package net.taptech.jcrawler.utils

import spock.lang.Specification

/** Ported from test/utils/mutation-journal.test.ts. */
class MutationJournalSpec extends Specification {

    def "reverts nested writes, deletions and list adds in reverse order"() {
        given:
        Map<String, Object> target = [count: 0, nested: [keep: 1, drop: 2], list: ["a"]]
        MutationJournal journal = new MutationJournal()
        Map<String, Object> proxy = journal.track(target)

        when:
        proxy.put("count", 1)
        ((Map) proxy.get("nested")).put("keep", 10)
        ((Map) proxy.get("nested")).remove("drop")
        ((List) proxy.get("list")).addAll(["b", "c"])
        proxy.put("added", true)
        journal.revert()

        then:
        target == [count: 0, nested: [keep: 1, drop: 2], list: ["a"]]
    }

    def "undoes list writes positionally, so concurrent adds leave no holes"() {
        given:
        Map<String, Object> state = [visited: []]
        MutationJournal a = new MutationJournal()
        MutationJournal b = new MutationJournal()

        when:
        ((List) a.track(state).get("visited")).add("a")
        ((List) b.track(state).get("visited")).add("b")
        a.revert()

        then:
        state.visited == ["b"]
    }

    def "restores elements dropped by removals and truncation"() {
        given:
        Map<String, Object> target = [list: ["a", "b", "c", "d"]]
        MutationJournal journal = new MutationJournal()
        List<Object> list = (List) journal.track(target).get("list")

        when:
        list.remove(0)
        list.remove(1)
        list.subList(1, list.size()).clear()

        then:
        target.list == ["b"]

        when:
        journal.revert()

        then:
        target.list == ["a", "b", "c", "d"]
    }

    def "a value read through a view and written back is stored unwrapped"() {
        given:
        Map<String, Object> state = [seen: [:], items: [[id: 1], [id: 2]]]

        when:
        for (int i = 0; i < 2000; i++) {
            Map<String, Object> p = new MutationJournal().track(state)
            p.put("seen", p.get("seen") ?: [:])
            p.put("items", ((List) p.get("items")).findAll { true })
        }

        then:
        state.seen instanceof LinkedHashMap
        state.seen.getClass().name == "java.util.LinkedHashMap"
        state.items[0].getClass().name == "java.util.LinkedHashMap"
        state == [seen: [:], items: [[id: 1], [id: 2]]]
    }

    def "undoOnto reconstructs the pre-attempt shape on a copy without touching the original"() {
        given:
        Map<String, Object> target = [count: 0, nested: [keep: 1, drop: 2], list: ["a"], replaced: [x: 1]]
        MutationJournal journal = new MutationJournal()
        Map<String, Object> proxy = journal.track(target)

        when:
        proxy.put("count", 1)
        ((Map) proxy.get("nested")).remove("drop")
        ((List) proxy.get("list")).add("b")
        proxy.put("replaced", [y: 2])
        ((Map) proxy.get("replaced")).put("z", 3)
        Map<String, Object> copy = journal.undoOnto((Map<String, Object>) MutationJournal.deepCopy(target))

        then:
        copy == [count: 0, nested: [keep: 1, drop: 2], list: ["a"], replaced: [x: 1]]
        target == [count: 1, nested: [keep: 1], list: ["a", "b"], replaced: [y: 2, z: 3]]
    }

    def "leaves a property that was written by someone else and reports the conflict"() {
        given:
        Map<String, Object> target = [mine: 0, theirs: 0]
        MutationJournal journal = new MutationJournal()
        Map<String, Object> proxy = journal.track(target)
        List<Object> conflicts = []

        when:
        proxy.put("mine", 1)
        proxy.put("theirs", 1)
        target.put("theirs", 2)
        journal.revert({ key -> conflicts << key } as MutationJournal.ConflictHandler)

        then:
        target == [mine: 0, theirs: 2]
        conflicts == ["theirs"]
    }

    def "stops recording once closed while writes still go through"() {
        given:
        Map<String, Object> target = [value: 0]
        MutationJournal journal = new MutationJournal()
        Map<String, Object> proxy = journal.track(target)

        when:
        proxy.put("value", 1)
        journal.close()
        proxy.put("value", 2)
        journal.revert()

        then:
        target.value == 2
    }
}
