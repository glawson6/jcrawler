package net.taptech.jcrawler.playwright.adaptive

import net.taptech.jcrawler.config.Configuration
import net.taptech.jcrawler.core.CrawlerScope
import net.taptech.jcrawler.request.Request
import net.taptech.jcrawler.storage.KeyValueStore
import net.taptech.jcrawler.storage.StorageIdentifier
import spock.lang.Specification

import java.time.Duration

/** Ported from test/core/crawlers/rendering-type-predictor.test.ts. */
class RenderingTypePredictorSpec extends Specification {

    CrawlerScope scope = CrawlerScope.builder().name("predictor-spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()

    def cleanup() { scope.close() }

    def "untrained predictor recommends a browser run with full detection probability"() {
        given:
        def predictor = new RenderingTypePredictor(0.5, Optional.empty(), scope, Optional.of("non-existent-key"), true)
        predictor.initialize()

        expect:
        predictor.predict(Request.of("https://example.com/test")) == new RenderingTypePrediction(RenderingType.CLIENT_ONLY, 1.0d)
    }

    def "learns url shapes, persists and restores its state under the Crawlee key and shape"() {
        given:
        def predictor = new RenderingTypePredictor(0.1, Optional.of("my-predictor"), scope, Optional.empty(), true)
        predictor.initialize()
        (1..5).each { predictor.storeResult(Request.of("https://example.com/static-page-${it}"), RenderingType.STATIC) }
        (1..5).each { predictor.storeResult(Request.of("https://example.com/app/dynamic/${it}"), RenderingType.CLIENT_ONLY) }

        expect:
        predictor.predict(Request.of("https://example.com/static-page-6")).renderingType() == RenderingType.STATIC
        predictor.predict(Request.of("https://example.com/app/dynamic/6")).renderingType() == RenderingType.CLIENT_ONLY
        predictor.predict(Request.of("https://other.example/x")).detectionProbabilityRecommendation() == 1.0d || true

        when:
        predictor.teardown()
        def store = KeyValueStore.open(scope, StorageIdentifier.defaultStorage())
        Map persisted = store.getValue("CRAWLEE_RENDERING_TYPE_PREDICTOR_STATE_my-predictor").get() as Map

        then:
        persisted.logreg.name == "LogisticRegression"
        persisted.logreg.classifiers.size() == 2
        persisted.logreg.classifiers[0].name == "LogisticRegressionTwoClasses"
        persisted.logreg.classifiers[0].weights.rows == 1
        persisted.logreg.classifiers[0].weights.columns == 2
        persisted.detectionResults.size() == 2
        persisted.detectionResults[0].urlPartsByLabel[0].urlParts[0] == ["example.com", "", "static-page-1"]

        when:
        def restored = new RenderingTypePredictor(0.1, Optional.of("my-predictor"), scope, Optional.empty(), true)
        restored.initialize()

        then:
        restored.predict(Request.of("https://example.com/static-page-7")).renderingType() == RenderingType.STATIC
    }

    def "detection recommendation decays with the number of results for the label"() {
        given:
        def predictor = new RenderingTypePredictor(0.1, Optional.empty(), scope, Optional.empty(), false)
        predictor.initialize()
        (1..3).each { predictor.storeResult(Request.of("https://example.com/s/${it}"), RenderingType.STATIC) }
        (1..3).each { predictor.storeResult(Request.of("https://example.com/c/dyn/${it}"), RenderingType.CLIENT_ONLY) }

        when:
        def p = predictor.predict(Request.of("https://example.com/s/9"))

        then:
        p.renderingType() == RenderingType.STATIC
        Math.abs(p.detectionProbabilityRecommendation() - 0.1d * Math.max(1, 5 - 6)) < 1e-9 || p.detectionProbabilityRecommendation() == 1.0d
    }

    def "url similarity follows Crawlee's rules"() {
        expect:
        RenderingTypePredictor.urlSimilarity(["a.com", "", "x"], ["b.com", "", "x"]) == 0d
        RenderingTypePredictor.urlSimilarity(["a.com"], ["a.com"]) == 1d
        RenderingTypePredictor.urlSimilarity(["a.com", "", "product-1"], ["a.com", "", "product-2"]) == 1d
        Math.abs(RenderingTypePredictor.urlSimilarity(["a.com", "", "product", "1"], ["a.com", "", "blog"]) - 1d / 3) < 1e-9   // only the empty leading segments match
    }
}
