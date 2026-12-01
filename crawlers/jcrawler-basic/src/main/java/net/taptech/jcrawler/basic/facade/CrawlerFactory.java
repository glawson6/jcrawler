package net.taptech.jcrawler.basic.facade;

import net.taptech.jcrawler.core.CrawlerScope;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.ServiceLoader;
import java.util.concurrent.CompletableFuture;

/**
 * Runs {@link CrawlRequest}s inside one {@link CrawlerScope} (configuration, storage, events) using the
 * {@link CrawlRunner}s found on the class path.
 */
public final class CrawlerFactory {

    private final CrawlerScope scope;
    private final List<CrawlRunner> runners;

    public CrawlerFactory(CrawlerScope scope) {
        this(scope, discoverRunners());
    }

    public CrawlerFactory(CrawlerScope scope, List<CrawlRunner> runners) {
        this.scope = scope;
        this.runners = List.copyOf(runners);
    }

    public static List<CrawlRunner> discoverRunners() {
        List<CrawlRunner> found = new ArrayList<>();
        ServiceLoader.load(CrawlRunner.class).forEach(found::add);
        ServiceLoader.load(CrawlRunner.class, CrawlerFactory.class.getClassLoader()).forEach(r -> {
            if (found.stream().noneMatch(f -> f.getClass().equals(r.getClass()))) {
                found.add(r);
            }
        });
        return found;
    }

    public CrawlerScope scope() {
        return scope;
    }

    public List<CrawlRunner> runners() {
        return runners;
    }

    public Optional<CrawlRunner> runnerFor(CrawlMode mode) {
        return runners.stream().filter(r -> r.supports(mode)).findFirst();
    }

    public boolean supports(CrawlMode mode) {
        return runnerFor(mode).isPresent();
    }

    public CrawlResult run(CrawlRequest request) {
        CrawlRunner runner = runnerFor(request.mode()).orElseThrow(() -> new IllegalStateException(
                "No crawl runner supports mode " + request.mode() + ". Add the module that provides it to the class path"
                        + (request.mode() == CrawlMode.HTTP ? " (jcrawler-jsoup)." : " (jcrawler-playwright).")));
        return runner.run(request, scope);
    }

    public CompletableFuture<CrawlResult> runAsync(CrawlRequest request) {
        return CompletableFuture.supplyAsync(() -> run(request), scope.virtualExecutor());
    }
}
