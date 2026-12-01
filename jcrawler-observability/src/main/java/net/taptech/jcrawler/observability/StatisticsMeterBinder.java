package net.taptech.jcrawler.observability;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.binder.MeterBinder;
import net.taptech.jcrawler.basic.statistics.CalculatedStatistics;
import net.taptech.jcrawler.basic.statistics.CrawlerStatistics;

/**
 * Exposes a crawler's statistics as gauges: {@code crawlee.requests.succeeded}, {@code crawlee.requests.failed},
 * {@code crawlee.requests.retries}, {@code crawlee.requests.duration.avg} (succeeded, ms),
 * {@code crawlee.requests.per_minute} (succeeded) and {@code crawlee.crawler.runtime} (ms), tagged with the crawler id.
 */
public final class StatisticsMeterBinder implements MeterBinder {

    private final CrawlerStatistics statistics;
    private final Tags tags;

    public StatisticsMeterBinder(CrawlerStatistics statistics) {
        this.statistics = statistics;
        this.tags = Tags.of("crawlee.crawler.id", statistics.id());
    }

    @Override
    public void bindTo(MeterRegistry registry) {
        Gauge.builder("crawlee.requests.succeeded", statistics, s -> s.state().requestsSucceeded).tags(tags).register(registry);
        Gauge.builder("crawlee.requests.failed", statistics, s -> s.state().requestsFailed).tags(tags).register(registry);
        Gauge.builder("crawlee.requests.retries", statistics, s -> s.state().requestsRetries).tags(tags).register(registry);
        Gauge.builder("crawlee.requests.duration.avg", statistics, s -> {
            CalculatedStatistics c = s.calculate();
            return c.requestAvgSucceededDurationMillis().orElse(0L);
        }).baseUnit("milliseconds").tags(tags).register(registry);
        Gauge.builder("crawlee.requests.per_minute", statistics, s -> s.calculate().requestsSucceededPerMinute()).tags(tags).register(registry);
        Gauge.builder("crawlee.crawler.runtime", statistics, s -> s.calculate().crawlerRuntimeMillis()).baseUnit("milliseconds").tags(tags).register(registry);
    }
}
