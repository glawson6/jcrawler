package __PACKAGE__;

import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.router.Router;
import net.taptech.jcrawler.jsoup.JsoupCrawler;
import net.taptech.jcrawler.jsoup.JsoupCrawlingContext;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Request routing: the start page enqueues every crawlee.dev link with the DETAIL label; detail pages store
 * their URL and title in the default dataset ({@code ./storage/datasets/default/}).
 */
public final class Routes {

    public static final String DETAIL = "DETAIL";

    private Routes() {
    }

    public static Router<JsoupCrawlingContext> create() {
        Router<JsoupCrawlingContext> router = JsoupCrawler.createRouter();

        router.addDefaultHandler(ctx -> {
            ctx.log().info("enqueueing new URLs");
            ctx.enqueueLinks(EnqueueUrlsOptions.builder()
                    .includeGlobs("https://crawlee.dev/**")
                    .label(DETAIL)
                    .build());
        });

        router.addHandler(DETAIL, ctx -> {
            String url = ctx.request().loadedUrl().orElse(ctx.request().url());
            String title = ctx.title();
            ctx.log().info("{} (url: {})", title, url);

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("url", url);
            item.put("title", title);
            ctx.pushData(item);
        });

        return router;
    }
}
