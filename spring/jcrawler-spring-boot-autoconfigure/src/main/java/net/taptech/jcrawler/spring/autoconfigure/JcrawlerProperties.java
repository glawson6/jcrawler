package net.taptech.jcrawler.spring.autoconfigure;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

/**
 * {@code jcrawler.*} properties. Every value has a default; a property left at its default does not override the
 * {@code JCRAWLER_*} / {@code CRAWLEE_*} environment variables or {@code jcrawler.json}, so the usual Crawlee
 * configuration keeps working inside a Boot application.
 *
 * @param storageDir           where the file-system storage lives ({@code ./storage})
 * @param persistStorage       file-system backend when true, in-memory when false
 * @param purgeOnStart         purge the default storages when the first crawler starts
 * @param headless             run browsers headless
 * @param memoryMbytes         memory budget for autoscaling; {@code null} means auto-detect
 * @param persistStateInterval how often crawlers persist their state
 * @param internalTimeout      the whole-request internal timeout; {@code null} means derive from the handler timeout
 * @param verboseLog           include stack traces in request error messages
 * @param proxyUrls            proxy URLs rotated round-robin; empty means no proxy
 * @param http                 HTTP client settings
 */
@ConfigurationProperties("jcrawler")
public record JcrawlerProperties(
        @DefaultValue("./storage") Path storageDir,
        @DefaultValue("true") boolean persistStorage,
        @DefaultValue("true") boolean purgeOnStart,
        @DefaultValue("true") boolean headless,
        Long memoryMbytes,
        @DefaultValue("60s") Duration persistStateInterval,
        Duration internalTimeout,
        @DefaultValue("false") boolean verboseLog,
        @DefaultValue List<String> proxyUrls,
        @DefaultValue Http http) {

    public static final Path DEFAULT_STORAGE_DIR = Path.of("./storage");
    public static final Duration DEFAULT_PERSIST_STATE_INTERVAL = Duration.ofSeconds(60);

    public JcrawlerProperties {
        storageDir = storageDir == null ? DEFAULT_STORAGE_DIR : storageDir;
        persistStateInterval = persistStateInterval == null ? DEFAULT_PERSIST_STATE_INTERVAL : persistStateInterval;
        proxyUrls = proxyUrls == null ? List.of() : List.copyOf(proxyUrls);
        http = http == null ? Http.defaults() : http;
    }

    /** The defaults, as if no property were set. */
    public static JcrawlerProperties defaults() {
        return new JcrawlerProperties(DEFAULT_STORAGE_DIR, true, true, true, null, DEFAULT_PERSIST_STATE_INTERVAL, null, false, List.of(), Http.defaults());
    }

    /**
     * HTTP client settings.
     *
     * @param engine          the HTTP engine: {@code jdk} (default); {@code netty} once the reactor-netty engine exists
     * @param ignoreTlsErrors accept invalid TLS certificates (applied by crawlers through their options)
     */
    public record Http(@DefaultValue("jdk") String engine, @DefaultValue("false") boolean ignoreTlsErrors) {

        public static final String DEFAULT_ENGINE = "jdk";

        public Http {
            engine = engine == null || engine.isBlank() ? DEFAULT_ENGINE : engine.trim();
        }

        public static Http defaults() {
            return new Http(DEFAULT_ENGINE, false);
        }
    }
}
