package __PACKAGE__;

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.router.Router;
import net.taptech.jcrawler.playwright.adaptive.AdaptivePlaywrightCrawler;
import net.taptech.jcrawler.playwright.adaptive.AdaptivePlaywrightCrawlingContext;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Request routing shared by the HTTP-only and the browser path: the start page enqueues every crawlee.dev link with
 * the DETAIL label; detail pages store their URL and title in the default dataset.
 */
public final class Routes {

    public static final String DETAIL = "DETAIL";

    private Routes() {
    }

    public static Router<AdaptivePlaywrightCrawlingContext> create() {
        Router<AdaptivePlaywrightCrawlingContext> router = AdaptivePlaywrightCrawler.createRouter();

        router.addDefaultHandler(ctx -> {
            ctx.log().info("enqueueing new URLs");
            ctx.enqueueLinks(EnqueueUrlsOptions.builder()
                    .includeGlobs("https://crawlee.dev/**")
                    .label(DETAIL)
                    .build());
        });

        router.addHandler(DETAIL, ctx -> {
            String url = ctx.request().loadedUrl().orElse(ctx.request().url());
            String title = ctx.parseWithJsoup().title();      // works for both rendering paths
            ctx.log().info("{} (url: {}, browser: {})", title, url, ctx.isBrowserAttempt());

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("url", url);
            item.put("title", title);
            ctx.pushData(item);
        });

        return router;
    }
}
