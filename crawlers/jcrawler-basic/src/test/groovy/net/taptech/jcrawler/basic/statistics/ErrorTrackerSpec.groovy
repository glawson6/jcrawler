package net.taptech.jcrawler.basic.statistics

import net.taptech.jcrawler.errors.SessionException
import spock.lang.Specification

/** Ported from test/core/error-tracker.test.ts. Java has no error codes or free-form stacks, so grouping keys differ in form. */
class ErrorTrackerSpec extends Specification {

    static ErrorTracker tracker(Map opts = [:]) {
        ErrorTracker.Options d = ErrorTracker.Options.defaults()
        new ErrorTracker(new ErrorTracker.Options(
                opts.containsKey("code") ? opts.code : d.showErrorCode(),
                opts.containsKey("name") ? opts.name : d.showErrorName(),
                opts.containsKey("stack") ? opts.stack : d.showStackTrace(),
                opts.containsKey("fullStack") ? opts.fullStack : d.showFullStack(),
                opts.containsKey("message") ? opts.message : d.showErrorMessage(),
                opts.containsKey("fullMessage") ? opts.fullMessage : true))
    }

    /** Errors with an empty stack trace group under "missing stack trace", like Crawlee's stack-less test errors. */
    static Exception noStack(String message) {
        Exception e = new IllegalStateException(message)
        e.setStackTrace(new StackTraceElement[0])
        return e
    }

    static ErrorTracker.Group leaf(ErrorTracker t, String... path) {
        Object node = t.result()
        for (String p : path) {
            assert node instanceof Map && ((Map) node).containsKey(p): "missing $p in ${((Map) node).keySet()}"
            node = ((Map) node)[p]
        }
        return (ErrorTracker.Group) node
    }

    def "groups by stack, code, name and message and counts repeats"() {
        given:
        ErrorTracker t = tracker()

        when:
        t.add(noStack("Invalid URL"))
        t.add(noStack("Invalid URL"))

        then:
        leaf(t, "missing stack trace", "missing error code", "IllegalStateException", "Invalid URL").count() == 2
        t.getUniqueErrorCount() == 1
        t.total() == 2
    }

    def "jcrawler exceptions use their class as the error code"() {
        given:
        ErrorTracker t = tracker()
        SessionException e = new SessionException("blocked")
        e.setStackTrace(new StackTraceElement[0])

        when:
        t.add(e)

        then:
        leaf(t, "missing stack trace", "SessionException", "SessionException", "blocked").count() == 1
    }

    def "parts can be hidden"() {
        given:
        ErrorTracker t = tracker(code: false, name: false, stack: false)

        when:
        t.add(noStack("boom"))

        then:
        leaf(t, "boom").count() == 1
    }

    def "the stack key is the first non-framework frame, or the whole stack when asked"() {
        given:
        ErrorTracker t = tracker()
        Exception e = new IllegalStateException("x")
        e.setStackTrace([
                new StackTraceElement("java.util.ArrayList", "get", "ArrayList.java", 10),
                new StackTraceElement("net.taptech.jcrawler.basic.crawler.BasicCrawler", "run", "BasicCrawler.java", 20),
                new StackTraceElement("com.acme.MyHandler", "handle", "MyHandler.java", 42),
        ] as StackTraceElement[])

        expect:
        t.stackTraceKey(e) == "com.acme.MyHandler.handle(MyHandler.java:42)"
        tracker(fullStack: true).stackTraceKey(e).startsWith("at java.util.ArrayList.get(ArrayList.java:10)\nat ")
    }

    def "messages are shortened to the first line unless showFullMessage"() {
        given:
        ErrorTracker t = tracker(fullMessage: false)

        when:
        t.add(noStack("first line\nsecond line"))

        then:
        leaf(t, "missing stack trace", "missing error code", "IllegalStateException", "first line").count() == 1
    }

    def "causes are tracked too"() {
        given:
        ErrorTracker t = tracker()
        Exception cause = noStack("root")
        Exception e = new RuntimeException("wrapper", cause)
        e.setStackTrace(new StackTraceElement[0])

        when:
        t.add(e)

        then:
        t.total() == 2
        t.getUniqueErrorCount() == 2
    }

    def "dynamic parts of messages are generalised into placeholders"() {
        given:
        ErrorTracker t = tracker()

        when:
        messages.each { t.add(noStack(it)) }

        then:
        leaf(t, "missing stack trace", "missing error code", "IllegalStateException", merged).count() == messages.size()
        t.getUniqueErrorCount() == 1

        where:
        messages                                                                                                                                                   | merged
        ["Expected boolean, got number", "Expected boolean, got string", "Expected boolean, got undefined"]                                                       | "Expected boolean, got _"
        ["Expected `boolean`, got `number`", "Expected `boolean`, got `string`", "Expected `boolean`, got `undefined`"]                                           | "Expected `boolean`, got _"
        ["1 2 3", "4 2 3", "5 2 3"]                                                                                                                                | "_ 2 3"
        ["The weather is sunny today, but the grass is wet.", "The weather is rainy today, but the grass is still dry.", "The weather is wild today, however the grass is yellow."] | "The weather is _ today, _ the grass is _"
        ["Expected `boolean`, got `number`", "Expected `boolean`, got `number`", "Expected `boolean`, got `falsy value`"]                                         | "Expected `boolean`, got _"
    }

    def "messages that would become too general stay separate"() {
        given:
        ErrorTracker t = tracker()

        when:
        t.add(noStack("Expected `boolean`, got `number`"))
        t.add(noStack("Expected `string`, got `null`"))
        t.add(noStack("Unexpected `show` property in `options` object"))
        t.add(noStack("Missing `display` in style"))

        then:
        t.getUniqueErrorCount() == 4
    }

    def "most popular errors are sorted by count and reset clears everything"() {
        given:
        ErrorTracker t = tracker()
        3.times { t.add(noStack("common")) }
        t.add(noStack("rare"))

        when:
        List popular = t.getMostPopularErrors(1)

        then:
        popular.size() == 1
        popular[0].key == 3
        popular[0].value.last() == "common"

        when:
        t.reset()

        then:
        t.total() == 0
        t.result().isEmpty()
    }
}
