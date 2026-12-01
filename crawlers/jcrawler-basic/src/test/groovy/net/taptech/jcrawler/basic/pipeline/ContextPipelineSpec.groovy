package net.taptech.jcrawler.basic.pipeline

import net.taptech.jcrawler.basic.errors.ContextPipelineCleanupException
import net.taptech.jcrawler.basic.errors.ContextPipelineInitializationException
import net.taptech.jcrawler.basic.errors.RequestHandlerException
import spock.lang.Specification

/** Ported from test/core/crawlers/context-pipeline.test.ts. */
class ContextPipelineSpec extends Specification {

    static record Base(String a) {}
    static record WithB(Base base, String b) {}
    static record WithC(WithB prev, String c) {}

    def "middlewares run in order, the consumer sees the final context, cleanups run in reverse"() {
        given:
        List<String> events = []
        ContextPipeline<Base, WithC> pipeline = ContextPipeline.<Base> create()
                .compose({ Base ctx, CleanupRegistrar c -> events << "mw1"; c.register({ e -> events << "cleanup1:${e.isPresent()}" }); new WithB(ctx, "b") })
                .compose({ WithB ctx, CleanupRegistrar c -> events << "mw2"; c.register({ e -> events << "cleanup2:${e.isPresent()}" }); new WithC(ctx, "c") })
        Throwable seen = null

        when:
        pipeline.call(new Base("a"), { WithC ctx -> events << "consumer:${ctx.c()}${ctx.prev().b()}${ctx.prev().base().a()}" }, { e -> seen = e })

        then:
        events == ["mw1", "mw2", "consumer:cba", "cleanup2:false", "cleanup1:false"]
        seen == null
        pipeline.size() == 2
    }

    def "a middleware failure skips the rest and the consumer; onError and cleanups receive the wrapped error"() {
        given:
        List<String> events = []
        ContextPipeline<Base, WithC> pipeline = ContextPipeline.<Base> create()
                .compose({ Base ctx, CleanupRegistrar c -> c.register({ e -> events << "cleanup:" + e.get().class.simpleName }); new WithB(ctx, "b") })
                .compose({ WithB ctx, CleanupRegistrar c -> throw new IllegalStateException("mw failed") })
        Throwable seen = null

        when:
        pipeline.call(new Base("a"), { WithC ctx -> events << "consumer" }, { e -> seen = e })

        then:
        seen instanceof ContextPipelineInitializationException
        seen.cause.message == "mw failed"
        events == ["cleanup:ContextPipelineInitializationException"]
    }

    def "a consumer failure is wrapped as RequestHandlerException"() {
        given:
        ContextPipeline<Base, Base> pipeline = ContextPipeline.<Base> create()
        Throwable seen = null

        when:
        pipeline.call(new Base("a"), { Base ctx -> throw new IllegalArgumentException("handler failed") }, { e -> seen = e })

        then:
        seen instanceof RequestHandlerException
        seen.cause.message == "handler failed"
    }

    def "whatever onError throws propagates, after cleanups ran"() {
        given:
        boolean cleaned = false
        ContextPipeline<Base, Base> pipeline = ContextPipeline.<Base> create()
                .compose({ Base ctx, CleanupRegistrar c -> c.register({ e -> cleaned = true }); ctx })

        when:
        pipeline.call(new Base("a"), { Base ctx -> throw new IllegalStateException("x") }, { e -> throw new RuntimeException("rethrown") })

        then:
        RuntimeException e = thrown()
        e.message == "rethrown"
        cleaned
    }

    def "a failing cleanup is critical"() {
        given:
        ContextPipeline<Base, Base> pipeline = ContextPipeline.<Base> create()
                .compose({ Base ctx, CleanupRegistrar c -> c.register({ e -> throw new IllegalStateException("cleanup boom") }); ctx })

        when:
        pipeline.call(new Base("a"), { Base ctx -> }, { e -> })

        then:
        ContextPipelineCleanupException e = thrown()
        e.cause.message == "cleanup boom"
    }

    def "chain appends another pipeline"() {
        given:
        ContextPipeline<Base, WithB> first = ContextPipeline.<Base> create().compose({ Base ctx, CleanupRegistrar c -> new WithB(ctx, "b") })
        ContextPipeline<WithB, WithC> second = ContextPipeline.<WithB> create().compose({ WithB ctx, CleanupRegistrar c -> new WithC(ctx, "c") })
        String result = null

        when:
        first.chain(second).call(new Base("a"), { WithC ctx -> result = ctx.c() + ctx.prev().b() }, { e -> throw e })

        then:
        result == "cb"
    }
}
