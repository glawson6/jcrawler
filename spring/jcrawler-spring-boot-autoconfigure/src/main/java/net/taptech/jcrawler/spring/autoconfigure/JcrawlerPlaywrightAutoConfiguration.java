package net.taptech.jcrawler.spring.autoconfigure;

import net.taptech.jcrawler.config.Configuration;
import net.taptech.jcrawler.playwright.PlaywrightLaunchOptions;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Provides the default {@link PlaywrightLaunchOptions} (headless from {@code jcrawler.headless} / {@code CRAWLEE_HEADLESS})
 * when Playwright for Java and {@code jcrawler-playwright} are on the class path. Crawlers built with
 * {@code CrawlerFactory} in BROWSER/ADAPTIVE mode pick it up through the facade runners.
 */
@AutoConfiguration(after = JcrawlerAutoConfiguration.class)
@ConditionalOnClass(name = {"com.microsoft.playwright.Playwright", "net.taptech.jcrawler.playwright.PlaywrightCrawler"})
public class JcrawlerPlaywrightAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public PlaywrightLaunchOptions playwrightLaunchOptions(Configuration configuration) {
        return PlaywrightLaunchOptions.builder().headless(configuration.headless()).build();
    }
}
