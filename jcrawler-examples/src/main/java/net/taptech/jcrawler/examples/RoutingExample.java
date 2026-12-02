package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.links.Transform;
import net.taptech.jcrawler.basic.router.RouteOptions;
import net.taptech.jcrawler.basic.router.Router;
import net.taptech.jcrawler.jsoup.JsoupCrawler;
import net.taptech.jcrawler.jsoup.JsoupCrawlingContext;
import net.taptech.jcrawler.utils.glob.UrlPattern;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;

import java.time.Duration;
import java.util.List;
import java.util.Map;

/**
 * Routing by label: the start page enqueues category links as CATEGORY and product links as DETAIL; each label has
 * its own handler, timeout and user data. The same pattern works for Playwright and adaptive crawlers.
 */
public final class RoutingExample {

    public static final String CATEGORY = "CATEGORY";
    public static final String DETAIL = "DETAIL";

    private RoutingExample() {
    }

    public static Router<JsoupCrawlingContext> routes() {
        Router<JsoupCrawlingContext> router = JsoupCrawler.createRouter();

        router.addDefaultHandler(ctx -> ctx.enqueueLinks(EnqueueUrlsOptions.builder()
                .includeGlobs("https://crawlee.dev/js/docs/**")
                .label(CATEGORY)
                .build()));

        router.addHandler(CATEGORY, ctx -> ctx.enqueueLinks(EnqueueUrlsOptions.builder()
                .selector("article a")                             // which links to follow
                .include(UrlPattern.glob("https://crawlee.dev/js/docs/**"), UrlPattern.regex(".*/api/.*"))
                .excludeGlobs("**/changelog")
                .strategy(EnqueueStrategy.SAME_HOSTNAME)
                .label(DETAIL)
                .userData("category", ctx.title())                 // carried to the detail request
                .transformRequestFunction(options -> options.url().endsWith(".pdf")
                        ? new Transform.Skip()
                        : new Transform.Replace(options.toBuilder().header("X-Source", "jcrawler").build()))
                .limit(200L)
                .build()));

        router.addHandler(DETAIL, ctx -> ctx.pushData(Map.of(
                "url", ctx.request().loadedUrl().orElse(ctx.request().url()),
                "title", ctx.title(),
                "category", String.valueOf(ctx.request().userData().get("category")))),
                RouteOptions.timeout(Duration.ofSeconds(20)));   // per-route handler timeout

        return router;
    }

    public static void main(String[] args) {
        JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder()
                .requestHandler(routes())
                .maxRequestsPerCrawl(30L)
                .maxCrawlDepth(2)
                .build());
        crawler.run(List.of("https://crawlee.dev"));
    }
}
