package net.taptech.jcrawler.spring.autoconfigure;

import net.taptech.jcrawler.basic.facade.CrawlerFactory;
import net.taptech.jcrawler.config.Configuration;
import net.taptech.jcrawler.config.ConfigurationLoader;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.http.HttpClient;
import net.taptech.jcrawler.http.client.JdkHttpClient;
import net.taptech.jcrawler.proxy.ProxyConfiguration;
import net.taptech.jcrawler.storage.DefaultStorageBackend;
import net.taptech.jcrawler.storage.StorageBackend;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;

import java.nio.file.Path;
import java.util.Map;

/**
 * Wires jcrawler into a Spring Boot application. Every bean is {@code @ConditionalOnMissingBean}, so an
 * application can replace any of them.
 */
@AutoConfiguration
@EnableConfigurationProperties(JcrawlerProperties.class)
public class JcrawlerAutoConfiguration {

    /**
     * Properties explicitly changed from their defaults win; everything else comes from the
     * {@code JCRAWLER_*}/{@code CRAWLEE_*} environment, {@code jcrawler.json} and finally the Crawlee defaults.
     */
    @Bean
    @ConditionalOnMissingBean
    public Configuration jcrawlerConfiguration(JcrawlerProperties properties) {
        return buildConfiguration(properties, System.getenv(), Path.of("").toAbsolutePath());
    }

    static Configuration buildConfiguration(JcrawlerProperties properties, Map<String, String> env, Path workingDir) {
        JcrawlerProperties defaults = JcrawlerProperties.defaults();
        Configuration.Builder explicit = Configuration.builder();
        if (!properties.storageDir().equals(defaults.storageDir())) {
            explicit.storageDir(properties.storageDir());
        }
        if (properties.persistStorage() != defaults.persistStorage()) {
            explicit.persistStorage(properties.persistStorage());
        }
        if (properties.purgeOnStart() != defaults.purgeOnStart()) {
            explicit.purgeOnStart(properties.purgeOnStart());
        }
        if (properties.headless() != defaults.headless()) {
            explicit.headless(properties.headless());
        }
        if (properties.memoryMbytes() != null) {
            explicit.memoryMbytes(properties.memoryMbytes());
        }
        if (!properties.persistStateInterval().equals(defaults.persistStateInterval())) {
            explicit.persistStateInterval(properties.persistStateInterval());
        }
        if (properties.internalTimeout() != null) {
            explicit.internalTimeout(properties.internalTimeout());
        }
        if (properties.verboseLog() != defaults.verboseLog()) {
            explicit.verboseLog(properties.verboseLog());
        }
        return ConfigurationLoader.load(explicit, env, workingDir);
    }

    @Bean(destroyMethod = "teardown")
    @ConditionalOnMissingBean
    public StorageBackend jcrawlerStorageBackend(Configuration configuration) {
        return DefaultStorageBackend.create(configuration);
    }

    /** The scope closes its own event manager on shutdown; the storage backend is torn down by its own bean. */
    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public CrawlerScope crawlerScope(Configuration configuration, StorageBackend storageBackend) {
        return CrawlerScope.builder().name("spring").configuration(configuration).storageBackend(storageBackend).build();
    }

    @Bean(destroyMethod = "close")
    @ConditionalOnMissingBean
    public HttpClient jcrawlerHttpClient(JcrawlerProperties properties) {
        if (!JcrawlerProperties.Http.DEFAULT_ENGINE.equalsIgnoreCase(properties.http().engine())) {
            throw new IllegalStateException("Unsupported jcrawler.http.engine '" + properties.http().engine()
                    + "'. Only 'jdk' is available; the reactor-netty engine is a future module.");
        }
        return new JdkHttpClient();
    }

    @Bean
    @ConditionalOnMissingBean
    @Conditional(ProxyUrlsConfiguredCondition.class)
    public ProxyConfiguration jcrawlerProxyConfiguration(JcrawlerProperties properties) {
        return ProxyConfiguration.of(properties.proxyUrls());
    }

    @Bean
    @ConditionalOnMissingBean
    public CrawlerFactory crawlerFactory(CrawlerScope scope) {
        return new CrawlerFactory(scope);
    }
}
