package net.taptech.jcrawler.spring.autoconfigure

import net.taptech.jcrawler.basic.facade.CrawlMode
import net.taptech.jcrawler.basic.facade.CrawlerFactory
import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.http.HttpClient
import net.taptech.jcrawler.http.client.JdkHttpClient
import net.taptech.jcrawler.proxy.ProxyConfiguration
import net.taptech.jcrawler.storage.StorageBackend
import net.taptech.jcrawler.storage.memory.MemoryStorageBackend
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import spock.lang.Specification
import spock.lang.TempDir

import java.nio.file.Path
import java.time.Duration

class JcrawlerAutoConfigurationSpec extends Specification {

    @TempDir
    Path tempDir

    ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JcrawlerAutoConfiguration))
            .withPropertyValues("jcrawler.persist-storage=false")

    def "the default context exposes the jcrawler beans and the HTTP crawl runner"() {
        expect:
        runner.run { ctx ->
            assert ctx.getBean(Configuration) != null
            assert ctx.getBean(StorageBackend) instanceof MemoryStorageBackend
            assert ctx.getBean(CrawlerScope).configuration().is(ctx.getBean(Configuration))
            assert ctx.getBean(HttpClient) instanceof JdkHttpClient
            CrawlerFactory factory = ctx.getBean(CrawlerFactory)
            assert factory.scope().is(ctx.getBean(CrawlerScope))
            assert factory.supports(CrawlMode.HTTP)
            assert factory.supports(CrawlMode.BROWSER)   // jcrawler-playwright is on the test class path
            assert !ctx.containsBean("jcrawlerProxyConfiguration")
        }
    }

    def "proxy urls yield a ProxyConfiguration (#form)"() {
        expect:
        runner.withPropertyValues(properties as String[]).run { ctx ->
            ProxyConfiguration proxies = ctx.getBean(ProxyConfiguration)
            assert proxies.newUrl(Optional.empty()).get() == "http://p:8080"
            assert proxies.newUrl(Optional.empty()).get() == "http://q:8080"
        }

        where:
        form      | properties
        "comma"   | ["jcrawler.proxy-urls=http://p:8080,http://q:8080"]
        "indexed" | ["jcrawler.proxy-urls[0]=http://p:8080", "jcrawler.proxy-urls[1]=http://q:8080"]
    }

    def "storage-dir and persist-storage are reflected in the Configuration"() {
        given:
        Path dir = tempDir.resolve("my-storage")

        expect:
        new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(JcrawlerAutoConfiguration))
                .withPropertyValues("jcrawler.storage-dir=${dir}", "jcrawler.persist-storage=false", "jcrawler.purge-on-start=false",
                        "jcrawler.persist-state-interval=5s", "jcrawler.memory-mbytes=512", "jcrawler.verbose-log=true")
                .run { ctx ->
                    Configuration cfg = ctx.getBean(Configuration)
                    assert cfg.storageDir() == dir
                    assert !cfg.persistStorage()
                    assert !cfg.purgeOnStart()
                    assert cfg.persistStateInterval() == Duration.ofSeconds(5)
                    assert cfg.memoryMbytes().get() == 512L
                    assert cfg.verboseLog()
                }
    }

    def "properties left at their defaults do not override the environment; changed ones do"() {
        given:
        Map<String, String> env = [CRAWLEE_STORAGE_DIR: "/tmp/from-env", JCRAWLER_PURGE_ON_START: "0", CRAWLEE_HEADLESS: "false"]

        when:
        Configuration fromDefaults = JcrawlerAutoConfiguration.buildConfiguration(JcrawlerProperties.defaults(), env, tempDir)
        JcrawlerProperties changed = new JcrawlerProperties(Path.of("/explicit"), false, true, true, null, null, null, false, [], null)
        Configuration fromChanged = JcrawlerAutoConfiguration.buildConfiguration(changed, env, tempDir)

        then:
        fromDefaults.storageDir() == Path.of("/tmp/from-env")
        !fromDefaults.purgeOnStart()
        !fromDefaults.headless()
        fromChanged.storageDir() == Path.of("/explicit")
        !fromChanged.persistStorage()
        !fromChanged.purgeOnStart()      // purgeOnStart=true equals the default, so the env still wins
        !fromChanged.headless()
    }

    def "a user-defined CrawlerScope bean wins"() {
        expect:
        runner.withUserConfiguration(UserScope).run { ctx ->
            assert ctx.getBean(CrawlerScope).is(UserScope.SCOPE)
            assert ctx.getBean(CrawlerFactory).scope().is(UserScope.SCOPE)
        }
    }

    def "an unknown http engine fails fast"() {
        expect:
        runner.withPropertyValues("jcrawler.http.engine=netty").run { ctx ->
            assert ctx.startupFailure != null
            assert ctx.startupFailure.toString().contains("Unsupported jcrawler.http.engine 'netty'")
        }
    }

    def "the properties record applies defaults for omitted values"() {
        when:
        JcrawlerProperties p = JcrawlerProperties.defaults()

        then:
        p.storageDir() == Path.of("./storage")
        p.persistStorage()
        p.purgeOnStart()
        p.headless()
        p.memoryMbytes() == null
        p.persistStateInterval() == Duration.ofSeconds(60)
        p.internalTimeout() == null
        !p.verboseLog()
        p.proxyUrls().isEmpty()
        p.http().engine() == "jdk"
        !p.http().ignoreTlsErrors()
    }

    static class UserScope {
        static final CrawlerScope SCOPE = CrawlerScope.builder().name("user")
                .configuration(Configuration.builder().persistStorage(false).build()).build()

        @Bean
        CrawlerScope crawlerScope() { SCOPE }
    }
}
