package __PACKAGE__;

import net.taptech.jcrawler.basic.statistics.FinalStatistics;
import net.taptech.jcrawler.playwright.adaptive.AdaptivePlaywrightCrawler;

import java.util.List;

/**
 * Entry point of __ARTIFACT_ID__: an AdaptivePlaywrightCrawler that uses plain HTTP where it can and a browser
 * where it must. For more information, see https://crawlee.dev/ and the jcrawler README.
 */
public final class Main {

    private Main() {
    }

    public static void main(String[] args) {
        List<String> startUrls = args.length > 0 ? List.of(args) : List.of("https://crawlee.dev");

        AdaptivePlaywrightCrawler crawler = new AdaptivePlaywrightCrawler(AdaptivePlaywrightCrawler.optionsBuilder()
                .requestHandler(Routes.create())
                // Remove this option to scrape the full website.
                .maxRequestsPerCrawl(20L)
                // How often a prediction is verified with a browser run (0..1).
                .renderingTypeDetectionRatio(0.1)
                .build());

        try {
            FinalStatistics stats = crawler.run(startUrls);
            System.out.println("Finished: " + stats.requestsSucceeded() + " succeeded, " + stats.requestsFailed() + " failed; "
                    + "HTTP-only runs: " + crawler.statistics().state().extension.get(AdaptivePlaywrightCrawler.HTTP_ONLY_RUNS)
                    + ", browser runs: " + crawler.statistics().state().extension.get(AdaptivePlaywrightCrawler.BROWSER_RUNS));
        } finally {
            crawler.destroy();
        }
    }
}
