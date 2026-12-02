package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.playwright.PlaywrightBrowserType;
import net.taptech.jcrawler.playwright.PlaywrightCrawler;
import net.taptech.jcrawler.playwright.PlaywrightCrawlerOptions;
import net.taptech.jcrawler.playwright.PlaywrightLaunchOptions;
import net.taptech.jcrawler.playwright.PlaywrightRemoteBrowserOptions;
import net.taptech.jcrawler.playwright.utils.BlockRequestsOptions;
import net.taptech.jcrawler.playwright.utils.ClickElementsOptions;
import net.taptech.jcrawler.playwright.utils.InfiniteScrollOptions;
import net.taptech.jcrawler.playwright.utils.SaveSnapshotOptions;
import net.taptech.jcrawler.proxy.ProxyConfiguration;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Browser options and page helpers: Firefox, a proxy with a self-signed certificate, request blocking, infinite
 * scroll, click-to-enqueue, snapshots; plus attaching to a remote browser instead of launching one.
 */
public final class PlaywrightOptionsExample {

    private PlaywrightOptionsExample() {
    }

    public static PlaywrightCrawlerOptions local() {
        return PlaywrightCrawler.optionsBuilder()
                .launchContext(PlaywrightLaunchOptions.builder()
                        .browser(PlaywrightBrowserType.FIREFOX)
                        .headless(true)
                        .ignoreProxyCertificate(true)              // proxy with a self-signed cert: a local forwarder trusts it
                        .viewport(1366, 768)
                        .arg("--lang=en-US")
                        .build())
                .proxyConfiguration(ProxyConfiguration.of(List.of("https://user:pw@proxy.example:8443")))
                .navigationTimeout(Duration.ofSeconds(45))
                .maxRequestsPerCrawl(20L)
                .preNavigationHook(ctx -> ctx.blockRequests(BlockRequestsOptions.extra(".mp4", ".woff2")))
                .requestHandler(ctx -> {
                    ctx.infiniteScroll(InfiniteScrollOptions.builder().timeout(Duration.ofSeconds(10)).build());
                    ctx.pushData(Map.of(
                            "url", ctx.page().url(),                              // page calls run on the browser thread
                            "title", ctx.parseWithJsoup().title(),                // jsoup snapshot incl. shadow DOM and iframes
                            "cards", ctx.querySelectorAll("article").size()));
                    ctx.enqueueLinksByClickingElements(ClickElementsOptions.builder("button.more").label("DETAIL").build());
                    ctx.saveSnapshot(SaveSnapshotOptions.key("page-" + ctx.request().id().orElse("x")));
                    ctx.enqueueLinks();
                })
                .build();
    }

    public static PlaywrightCrawlerOptions remote() {
        return PlaywrightCrawler.optionsBuilder()
                .remoteBrowser(PlaywrightRemoteBrowserOptions.cdp("http://127.0.0.1:9222"))   // or .playwright("ws://host:3000/")
                .requestHandler(ctx -> ctx.pushData(Map.of("title", ctx.page().title())))
                .build();
    }

    public static void main(String[] args) {
        PlaywrightCrawler crawler = new PlaywrightCrawler(local());
        try {
            crawler.run(List.of("https://crawlee.dev"));
        } finally {
            crawler.destroy();                                                            // closes the browsers
        }
        Optional.ofNullable(System.getenv("REMOTE")).ifPresent(r -> new PlaywrightCrawler(remote()).run(List.of("https://crawlee.dev")));
    }
}
