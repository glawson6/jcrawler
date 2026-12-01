package net.taptech.jcrawler.cli.commands;

import net.taptech.jcrawler.basic.facade.CrawlField;
import net.taptech.jcrawler.basic.facade.CrawlMode;
import net.taptech.jcrawler.basic.facade.CrawlRequest;
import net.taptech.jcrawler.basic.facade.CrawlResult;
import net.taptech.jcrawler.basic.facade.CrawlerFactory;
import net.taptech.jcrawler.cli.CliSupport;
import net.taptech.jcrawler.cli.CliSupport.OutputFormat;
import net.taptech.jcrawler.config.Configuration;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.utils.url.EnqueueStrategy;
import org.springframework.shell.core.command.annotation.Argument;
import org.springframework.shell.core.command.annotation.Command;
import org.springframework.shell.core.command.annotation.Option;
import org.springframework.stereotype.Component;

import java.io.PrintStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;

/**
 * {@code jcrawler crawl <url> ...}: crawls a site and prints the collected items. Data goes to stdout (or
 * {@code --output-file}); logs and the summary go to stderr so the output can be piped.
 */
@Component
public class CrawlCommand {

    private final PrintStream stdout;
    private final PrintStream stderr;

    public CrawlCommand() {
        this(System.out, System.err);
    }

    CrawlCommand(PrintStream stdout, PrintStream stderr) {
        this.stdout = stdout;
        this.stderr = stderr;
    }

    @Command(name = "crawl", description = "Crawl a website starting at URL and print the collected items")
    public String crawl(
            @Argument(index = 0, description = "Start URL") String url,
            @Option(longName = "strategy", defaultValue = "same-hostname", description = "Link strategy: all, same-hostname, same-domain, same-origin") String strategy,
            @Option(longName = "max-requests", defaultValue = "20", description = "Stop after this many requests (0 = unlimited)") long maxRequests,
            @Option(longName = "max-depth", defaultValue = "-1", description = "Do not follow links deeper than this (-1 = unlimited)") int maxDepth,
            @Option(longName = "include", defaultValue = "", description = "Comma-separated URL globs to include") String include,
            @Option(longName = "exclude", defaultValue = "", description = "Comma-separated URL globs to exclude") String exclude,
            @Option(longName = "selector", defaultValue = "", description = "CSS selector whose matching elements' text is collected as 'selected'") String selector,
            @Option(longName = "fields", defaultValue = "title,text", description = "Comma-separated item fields: title, text, links, html") String fields,
            @Option(longName = "output", defaultValue = "json", description = "Output format: json, ndjson, csv, none") String output,
            @Option(longName = "output-file", defaultValue = "", description = "Write the output to this file instead of stdout") String outputFile,
            @Option(longName = "browser", defaultValue = "false", description = "Render pages in a browser (Playwright)") boolean browser,
            @Option(longName = "adaptive", defaultValue = "false", description = "Switch between HTTP and browser rendering automatically") boolean adaptive,
            @Option(longName = "concurrency", defaultValue = "0", description = "Maximum concurrency (0 = autoscale default)") int concurrency,
            @Option(longName = "proxy", defaultValue = "", description = "Comma-separated proxy URLs") String proxy,
            @Option(longName = "respect-robots", defaultValue = "false", description = "Honour robots.txt") boolean respectRobots,
            @Option(longName = "no-purge", defaultValue = "false", description = "Keep existing storage (resume) instead of purging it on start") boolean noPurge,
            @Option(longName = "headless", defaultValue = "true", description = "Run browsers headless") boolean headless,
            @Option(longName = "timeout", defaultValue = "0", description = "Per-request timeout in seconds (0 = defaults)") long timeoutSecs,
            @Option(longName = "storage-dir", defaultValue = "", description = "Storage directory (default ./storage or CRAWLEE_STORAGE_DIR)") String storageDir,
            @Option(longName = "dataset", defaultValue = "", description = "Store items in this named dataset instead of the default one") String dataset,
            @Option(longName = "engine", defaultValue = "jdk", description = "HTTP engine: jdk, or netty (reactor-netty + BoringSSL, Chrome-shaped TLS)") String engine) {

        CrawlRequest.Builder request = CrawlRequest.builder(url)
                .strategy(EnqueueStrategy.fromValue(strategy))
                .includeGlobs(CliSupport.commaList(include))
                .excludeGlobs(CliSupport.commaList(exclude))
                .respectRobots(respectRobots)
                .headless(headless)
                .proxyUrls(CliSupport.commaList(proxy))
                .mode(adaptive ? CrawlMode.ADAPTIVE : browser ? CrawlMode.BROWSER : CrawlMode.HTTP);
        request.maxRequests(maxRequests > 0 ? maxRequests : null);
        if (maxDepth >= 0) {
            request.maxDepth(maxDepth);
        }
        CliSupport.blankToEmpty(selector).ifPresent(request::selector);
        Set<CrawlField> fieldSet = EnumSet.noneOf(CrawlField.class);
        for (String f : CliSupport.commaList(fields)) {
            fieldSet.add(CrawlField.parse(f));
        }
        request.fields(fieldSet);
        if (concurrency > 0) {
            request.concurrency(concurrency);
        }
        if (timeoutSecs > 0) {
            request.timeout(Duration.ofSeconds(timeoutSecs));
        }
        CliSupport.blankToEmpty(dataset).ifPresent(request::datasetName);
        CliSupport.blankToEmpty(engine).filter(e -> !e.equalsIgnoreCase("jdk")).ifPresent(request::httpEngine);

        OutputFormat format = OutputFormat.parse(output);
        Optional<Path> file = CliSupport.blankToEmpty(outputFile).map(Path::of);
        Configuration configuration = CliSupport.configuration(CliSupport.blankToEmpty(storageDir).map(Path::of), !noPurge, Optional.of(headless));
        CrawlResult result;
        try (CrawlerScope scope = CliSupport.scope(configuration)) {
            result = new CrawlerFactory(scope).run(request.build());
        }
        CliSupport.writeItems(result.items(), format, file, stdout);
        StringBuilder summary = new StringBuilder("Crawled ").append(result.statistics().requestsSucceeded()).append(" pages, ")
                .append(result.statistics().requestsFailed()).append(" failed, ").append(result.items().size()).append(" items");
        if (!result.skipped().isEmpty()) {
            summary.append(", skipped ").append(result.skipped());
        }
        file.ifPresent(f -> summary.append(", written to ").append(f.toAbsolutePath()));
        summary.append('.');
        stderr.println(summary);
        for (String error : result.errors()) {
            stderr.println("  failed: " + error);
        }
        return null;
    }
}
