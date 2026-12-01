package net.taptech.jcrawler.request

import net.taptech.jcrawler.SpecScopes
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.errors.StateValidationException
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Specification
import spock.lang.Timeout

/** Ported from test/core/request-list.test.ts. */
@Timeout(30)
class RequestListSpec extends Specification {

    CrawlerScope scope = SpecScopes.memory()

    def cleanup() {
        scope.close()
    }

    static List<RequestSource> sources(String... urls) {
        urls.collect { RequestSource.of(it) }
    }

    def "serves requests in order, deduplicates, and tracks counts"() {
        when:
        RequestList list = RequestList.open(scope, null, sources("https://l.test/1", "https://l.test/2", "https://l.test/1/", "https://l.test/3"))

        then:
        list.getTotalCount() == 3
        list.getPendingCount() == 3
        list.checkReadiness() instanceof Readiness.Ready

        when:
        Request a = list.fetchNextRequest().get()
        Request b = list.fetchNextRequest().get()

        then:
        [a.url(), b.url()] == ["https://l.test/1", "https://l.test/2"]
        list.inProgress() == ["https://l.test/1", "https://l.test/2"] as Set
        list.getHandledCount() == 0
        list.getPendingCount() == 3

        when:
        list.markRequestAsHandled(a)
        list.fetchNextRequest()

        then:
        list.getHandledCount() == 1
        list.fetchNextRequest().isEmpty()
        list.checkReadiness() instanceof Readiness.Waiting

        when:
        list.markRequestAsHandled(b)
        list.markRequestAsHandled(list.requests()[2])

        then:
        list.checkReadiness() instanceof Readiness.Finished
        list.getHandledCount() == 3

        when:
        list.markRequestAsHandled(a)

        then:
        thrown(IllegalStateException)
    }

    def "keepDuplicateUrls keeps duplicates by suffixing the unique key"() {
        when:
        RequestList list = RequestList.open(scope, null, sources("https://d.test/", "https://d.test/"), RequestList.Options.builder().keepDuplicateUrls(true).build())

        then:
        list.getTotalCount() == 2
        list.requests()*.uniqueKey() == ["https://d.test-0", "https://d.test-1"]
    }

    def "state is persisted under the named keys and restored, re-serving in-progress requests first"() {
        given:
        RequestList list = RequestList.open(scope, "mine", sources("https://s.test/1", "https://s.test/2", "https://s.test/3"))
        Request r1 = list.fetchNextRequest().get()
        Request r2 = list.fetchNextRequest().get()
        list.markRequestAsHandled(r1)

        when:
        list.persistState()
        KeyValueStore kvs = KeyValueStore.open(scope, (StorageIdentifier) null)

        then:
        kvs.getValue("CRAWLEE_REQUEST_LIST_STATE_mine").get() == [nextIndex: 2, nextUniqueKey: "https://s.test/3", inProgress: ["https://s.test/2"]]
        kvs.getRecord("CRAWLEE_REQUEST_LIST_REQUESTS_mine").get().contentType().get() == "application/octet-stream"
        list.areRequestsPersisted()

        when: "a restarted process opens the same list with sources that changed order - persisted requests win"
        list.teardown()
        RequestList restored = RequestList.open(scope, "mine", sources("https://other.test/"))

        then:
        restored.getTotalCount() == 3
        restored.fetchNextRequest().get().url() == "https://s.test/2"
        restored.fetchNextRequest().get().url() == "https://s.test/3"
        restored.fetchNextRequest().isEmpty()
        restored.getHandledCount() == 1
    }

    def "an inconsistent persisted state is rejected"() {
        given:
        KeyValueStore.open(scope, (StorageIdentifier) null).setValue("CRAWLEE_REQUEST_LIST_STATE", [nextIndex: 5, nextUniqueKey: null, inProgress: []])

        when:
        RequestList.open(scope, null, sources("https://i.test/1"), RequestList.Options.builder().persistStateKey("CRAWLEE_REQUEST_LIST_STATE").build())

        then:
        thrown(StateValidationException)
    }

    def "inProgress entries at or past nextIndex are dropped with a warning"() {
        given:
        KeyValueStore.open(scope, (StorageIdentifier) null).setValue("CRAWLEE_REQUEST_LIST_STATE_w",
                [nextIndex: 1, nextUniqueKey: "https://w.test/2", inProgress: ["https://w.test/1", "https://w.test/2"]])

        when:
        RequestList list = RequestList.open(scope, "w", sources("https://w.test/1", "https://w.test/2"))

        then:
        list.inProgress() == ["https://w.test/1"] as Set
        list.fetchNextRequest().get().url() == "https://w.test/1"
        list.fetchNextRequest().get().url() == "https://w.test/2"
    }

    def "an explicit initial state is honoured when nothing is persisted"() {
        when:
        RequestList list = RequestList.open(scope, null, sources("https://e.test/1", "https://e.test/2"),
                RequestList.Options.builder().state(new RequestList.RequestListState(1, Optional.of("https://e.test/2"), [])).build())

        then:
        list.fetchNextRequest().get().url() == "https://e.test/2"
    }

    def "sourcesFunction supplies requests after the sources"() {
        when:
        RequestList list = RequestList.open(scope, null, sources("https://f.test/1"),
                RequestList.Options.builder().sourcesFunction({ -> sources("https://f.test/2") }).build())

        then:
        list.requests()*.url() == ["https://f.test/1", "https://f.test/2"]
    }

    def "toTandem reads the list first and then the queue"() {
        given:
        RequestList list = RequestList.open(scope, null, sources("https://t.test/1"))
        RequestQueue queue = RequestQueue.open(scope, "tandem-q")
        queue.addRequest(RequestSource.of("https://t.test/queued"))

        when:
        RequestManager tandem = list.toTandem(queue)

        then:
        tandem.fetchNextRequest().get().url() == "https://t.test/1"
        tandem.fetchNextRequest().get().url() == "https://t.test/queued"
    }
}
