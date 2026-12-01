package __PACKAGE__;

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.router.Router;
import net.taptech.jcrawler.playwright.PlaywrightCrawler;
import net.taptech.jcrawler.playwright.PlaywrightCrawlingContext;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Request routing: the start page enqueues every crawlee.dev link with the DETAIL label; detail pages read the
 * title from the live page and store it in the default dataset ({@code ./storage/datasets/default/}).
 */
public final class Routes {

    public static final String DETAIL = "DETAIL";

    private Routes() {
    }

    public static Router<PlaywrightCrawlingContext> create() {
        Router<PlaywrightCrawlingContext> router = PlaywrightCrawler.createRouter();

        router.addDefaultHandler(ctx -> {
            ctx.log().info("enqueueing new URLs");
            ctx.enqueueLinks(EnqueueUrlsOptions.builder()
                    .includeGlobs("https://crawlee.dev/**")
                    .label(DETAIL)
                    .build());
        });

        router.addHandler(DETAIL, ctx -> {
            String url = ctx.request().loadedUrl().orElse(ctx.request().url());
            String title = ctx.page().title();              // handlers run on the browser's worker thread
            ctx.log().info("{} (url: {})", title, url);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("url", url);
            item.put("title", title);
            ctx.pushData(item);
        });

        return router;
    }
}
