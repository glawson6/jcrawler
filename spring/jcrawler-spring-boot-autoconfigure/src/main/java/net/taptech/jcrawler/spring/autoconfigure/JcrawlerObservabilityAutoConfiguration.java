package net.taptech.jcrawler.spring.autoconfigure;

import io.micrometer.observation.ObservationRegistry;
import net.taptech.jcrawler.basic.instrumentation.CrawlerInstrumentation;
import net.taptech.jcrawler.observability.ObservationCrawlerInstrumentation;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

/**
 * Exposes a {@link CrawlerInstrumentation} backed by the application's {@link ObservationRegistry} when
 * {@code jcrawler-observability} and Micrometer Observation are present. Pass it to crawlers with
 * {@code BasicCrawlerOptions.builder().instrumentation(...)}.
 */
@AutoConfiguration(after = JcrawlerAutoConfiguration.class)
@ConditionalOnClass(name = {"io.micrometer.observation.ObservationRegistry", "net.taptech.jcrawler.observability.ObservationCrawlerInstrumentation"})
public class JcrawlerObservabilityAutoConfiguration {

    @Bean
    @ConditionalOnBean(ObservationRegistry.class)
    @ConditionalOnMissingBean
    public CrawlerInstrumentation crawlerInstrumentation(ObservationRegistry registry) {
        return new ObservationCrawlerInstrumentation(registry);
    }
}
