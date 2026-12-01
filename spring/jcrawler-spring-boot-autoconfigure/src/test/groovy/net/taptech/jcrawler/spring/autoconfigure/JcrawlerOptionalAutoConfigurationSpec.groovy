package net.taptech.jcrawler.spring.autoconfigure

import io.micrometer.observation.ObservationRegistry
import net.taptech.jcrawler.basic.instrumentation.CrawlerInstrumentation
import net.taptech.jcrawler.observability.ObservationCrawlerInstrumentation
import net.taptech.jcrawler.playwright.PlaywrightLaunchOptions
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import spock.lang.Specification

class JcrawlerOptionalAutoConfigurationSpec extends Specification {

    ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JcrawlerAutoConfiguration, JcrawlerPlaywrightAutoConfiguration, JcrawlerObservabilityAutoConfiguration))
            .withPropertyValues("jcrawler.persist-storage=false")

    @Configuration
    static class WithRegistry {
        @Bean ObservationRegistry observationRegistry() { ObservationRegistry.create() }
    }

    def "playwright launch options follow the headless setting"() {
        expect:
        runner.withPropertyValues("jcrawler.headless=false").run { ctx ->
            assert ctx.getBean(PlaywrightLaunchOptions).headless().get() == false
        }
    }

    def "crawler instrumentation appears only when an ObservationRegistry bean exists"() {
        expect:
        runner.run { ctx -> assert !ctx.containsBean("crawlerInstrumentation") }
        runner.withUserConfiguration(WithRegistry).run { ctx ->
            assert ctx.getBean(CrawlerInstrumentation) instanceof ObservationCrawlerInstrumentation
        }
    }
}
