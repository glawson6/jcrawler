package __PACKAGE__;

import net.taptech.jcrawler.basic.statistics.FinalStatistics;
import net.taptech.jcrawler.playwright.PlaywrightCrawler;

import java.util.List;

/**
 * Entry point of __ARTIFACT_ID__: a PlaywrightCrawler that follows links on crawlee.dev and saves page titles.
 * For more information, see https://crawlee.dev/ and the jcrawler README.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        List<String> startUrls = args.length > 0 ? List.of(args) : List.of("https://crawlee.dev");

        PlaywrightCrawler crawler = new PlaywrightCrawler(PlaywrightCrawler.optionsBuilder()
                // .proxyConfiguration(ProxyConfiguration.of(List.of("http://user:pass@proxy:8000")))
                .requestHandler(Routes.create())
                // Remove this option to scrape the full website.
                .maxRequestsPerCrawl(20L)
                // Set to false (or CRAWLEE_HEADLESS=0) to watch the browser.
                .headless(true)
                .build());

        try {
            FinalStatistics stats = crawler.run(startUrls);
            System.out.println("Finished: " + stats.requestsSucceeded() + " succeeded, " + stats.requestsFailed() + " failed.");
        } finally {
            crawler.destroy();
        }
    }
}
