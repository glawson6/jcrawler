package net.taptech.jcrawler.basic.links

import net.taptech.jcrawler.basic.crawler.SkippedRequestReason
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.request.RequestOptions
import net.taptech.jcrawler.request.RequestSource
import net.taptech.jcrawler.utils.glob.UrlPattern
import net.taptech.jcrawler.utils.url.EnqueueStrategy
import spock.lang.Specification

/** Ported from the addRequests filtering behaviour of test/core/crawlers/basic-crawler.test.ts and enqueue-links tests. */
class LinkFilterPipelineSpec extends Specification {

    List<LinkFilterPipeline.Skipped> skipped = []

    LinkFilterPipeline.Settings settings(EnqueueUrlsOptions options, EnqueueStrategy strategy = EnqueueStrategy.ALL,
                                         Integer maxDepth = null, LinkFilterPipeline.RobotsGate robots = null) {
        new LinkFilterPipeline.Settings(options, strategy, Optional.ofNullable(maxDepth), robots, null, { s -> skipped << s })
    }

    static List<String> urls(Iterable<Request> requests) {
        requests.collect { it.url() }
    }

    def "builds options: relative urls resolve against baseUrl, absolute ones stay untouched, invalid ones are dropped"() {
        given:
        EnqueueUrlsOptions o = EnqueueUrlsOptions.builder().baseUrl("https://example.com/dir/").build()

        expect:
        urls(LinkFilterPipeline.filter([RequestSource.of("page"), RequestSource.of("https://Other.com"), RequestSource.of("::not a url")], settings(o))) ==
                ["https://example.com/dir/page", "https://Other.com"]
        skipped.isEmpty()
    }

    def "label, userData, skipNavigation and sessionId defaults apply; a source's own userData is kept"() {
        given:
        EnqueueUrlsOptions o = EnqueueUrlsOptions.builder().label("detail").userData("k", "v").skipNavigation(true).sessionId("s1").build()
        RequestSource own = RequestSource.of(RequestOptions.builder("https://a.com/own").userData("mine", 1).build())

        when:
        List<Request> out = LinkFilterPipeline.filter([RequestSource.of("https://a.com/x"), own], settings(o)).toList()

        then:
        out[0].userData() == [k: "v", label: "detail"]
        out[0].skipNavigation()
        out[0].sessionId().get() == "s1"
        out[0].enqueueStrategy().get() == EnqueueStrategy.ALL
        out[1].userData() == [mine: 1, label: "detail"]
    }

    def "exclude runs before include; unmatched urls are skipped with FILTERS"() {
        given:
        EnqueueUrlsOptions o = EnqueueUrlsOptions.builder()
                .includeGlobs("https://a.com/**")
                .exclude(UrlPattern.regex("/private/"))
                .build()
        List<RequestSource> sources = ["https://a.com/ok", "https://a.com/private/x", "https://b.com/no"].collect { RequestSource.of(it) }

        expect:
        urls(LinkFilterPipeline.filter(sources, settings(o))) == ["https://a.com/ok"]
        skipped*.reason() == [SkippedRequestReason.FILTERS, SkippedRequestReason.FILTERS]
        skipped*.url() == ["https://a.com/private/x", "https://b.com/no"]
    }

    def "strategy is AND-ed with include patterns when a baseUrl anchors it"() {
        given:
        EnqueueUrlsOptions o = EnqueueUrlsOptions.builder().baseUrl("https://a.com/").includeGlobs("https://**").build()
        List<RequestSource> sources = ["https://a.com/x", "https://sub.a.com/y", "https://b.com/z"].collect { RequestSource.of(it) }

        expect:
        urls(LinkFilterPipeline.filter(sources, settings(o, EnqueueStrategy.SAME_HOSTNAME))) == ["https://a.com/x"]
        urls(LinkFilterPipeline.filter(sources, settings(o, EnqueueStrategy.SAME_DOMAIN))) == ["https://a.com/x", "https://sub.a.com/y"]
        urls(LinkFilterPipeline.filter(sources, settings(o, EnqueueStrategy.ALL))) == ["https://a.com/x", "https://sub.a.com/y", "https://b.com/z"]
    }

    def "depth limit skips deeper requests with DEPTH"() {
        given:
        RequestSource deep = RequestSource.of(RequestOptions.builder("https://a.com/deep").crawlDepth(3).build())
        RequestSource ok = RequestSource.of(RequestOptions.builder("https://a.com/ok").crawlDepth(2).build())

        expect:
        urls(LinkFilterPipeline.filter([deep, ok], settings(EnqueueUrlsOptions.defaults(), EnqueueStrategy.ALL, 2))) == ["https://a.com/ok"]
        skipped*.reason() == [SkippedRequestReason.DEPTH]
    }

    def "robots gate runs after the pattern filters and skips with ROBOTS_TXT"() {
        given:
        List<String> asked = []
        LinkFilterPipeline.RobotsGate gate = { url -> asked << url; !url.contains("admin") }
        EnqueueUrlsOptions o = EnqueueUrlsOptions.builder().excludeGlobs("**/skipme").build()
        List<RequestSource> sources = ["https://a.com/admin", "https://a.com/skipme", "https://a.com/ok"].collect { RequestSource.of(it) }

        expect:
        urls(LinkFilterPipeline.filter(sources, settings(o, EnqueueStrategy.ALL, null, gate))) == ["https://a.com/ok"]
        asked == ["https://a.com/admin", "https://a.com/ok"]   // skipme never reached robots
        skipped*.reason() == [SkippedRequestReason.FILTERS, SkippedRequestReason.ROBOTS_TXT] || skipped*.reason() == [SkippedRequestReason.ROBOTS_TXT, SkippedRequestReason.FILTERS]
    }

    def "transform can replace, keep or skip, and has the last word over label"() {
        given:
        RequestTransform t = { RequestOptions opts ->
            if (opts.url().endsWith("/skip")) return Transform.SKIP
            if (opts.url().endsWith("/keep")) return Transform.UNCHANGED
            return Transform.replace(opts.toBuilder().label("transformed").userData("extra", true).build())
        }
        EnqueueUrlsOptions o = EnqueueUrlsOptions.builder().label("orig").transformRequestFunction(t).build()
        List<RequestSource> sources = ["https://a.com/skip", "https://a.com/keep", "https://a.com/change"].collect { RequestSource.of(it) }

        when:
        List<Request> out = LinkFilterPipeline.filter(sources, settings(o)).toList()

        then:
        out*.url() == ["https://a.com/keep", "https://a.com/change"]
        out[0].label().get() == "orig"
        out[1].label().get() == "transformed"
        out[1].userData().extra == true
        skipped*.reason() == [SkippedRequestReason.TRANSFORM]
    }

    def "ready requests keep their identity and hidden state"() {
        given:
        Request r = Request.of(RequestOptions.builder("https://a.com/r").uniqueKey("custom-key").crawlDepth(4).label("L").build())

        when:
        Request out = LinkFilterPipeline.filter([RequestSource.of(r)], settings(EnqueueUrlsOptions.defaults())).toList()[0]

        then:
        out.uniqueKey() == "custom-key"
        out.crawlDepth() == 4
        out.label().get() == "L"
    }

    def "validation failures propagate"() {
        given:
        LinkFilterPipeline.Settings s = new LinkFilterPipeline.Settings(EnqueueUrlsOptions.defaults(), EnqueueStrategy.ALL,
                Optional.empty(), null, { o -> throw new IllegalArgumentException("bad user data") }, null)

        when:
        LinkFilterPipeline.filter([RequestSource.of("https://a.com/")], s).toList()

        then:
        IllegalArgumentException e = thrown()
        e.message == "bad user data"
    }
}
