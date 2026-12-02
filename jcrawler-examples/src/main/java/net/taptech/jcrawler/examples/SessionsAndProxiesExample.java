package net.taptech.jcrawler.examples;

import net.taptech.jcrawler.basic.session.Session;
import net.taptech.jcrawler.basic.session.SessionPool;
import net.taptech.jcrawler.basic.session.SessionReuseStrategy;
import net.taptech.jcrawler.core.CrawlerScope;
import net.taptech.jcrawler.jsoup.JsoupCrawler;
import net.taptech.jcrawler.proxy.ProxyConfiguration;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sessions, proxies and politeness: a rotating proxy list bound to sessions, a bounded session pool, a per-domain
 * delay (which also honours 429 Retry-After and robots.txt crawl-delay), and blocking detection.
 */
public final class SessionsAndProxiesExample {

    private SessionsAndProxiesExample() {
    }

    public static JsoupCrawler build(CrawlerScope scope) {
        ProxyConfiguration proxies = ProxyConfiguration.of(List.of(
                "http://user:pass@proxy-1.example:8000",
                "http://user:pass@proxy-2.example:8000"));

        SessionPool pool = new SessionPool(SessionPool.Options.builder()
                .maxPoolSize(20)
                .sessionReuseStrategy(SessionReuseStrategy.ROUND_ROBIN)
                .sessionOptions(Session.Options.builder().maxUsageCount(30).maxErrorScore(2).build())
                // sessions created by the pool get their proxy here; proxyConfiguration cannot be combined with a custom pool
                .createSessionFunction(options -> new Session(options.toBuilder()
                        .proxyInfo(proxies.newProxyInfo(options.id()).orElseThrow())
                        .build()))
                .build(), scope);

        return new JsoupCrawler(JsoupCrawler.optionsBuilder()
                .scope(scope)
                .sessionPool(pool)
                .sameDomainDelay(Duration.ofSeconds(2))        // paces each registrable domain; 429 + Retry-After are honoured
                .respectRobotsTxtFile(true)
                .retryOnBlocked(true)                           // Cloudflare / AWS WAF pages retire the session and retry
                .blockedStatusCodes(Set.of(401, 403, 429))
                .maxRequestRetries(3)
                .requestHandler(ctx -> {
                    if (ctx.title().contains("Access denied")) {
                        ctx.session().retire();                 // never reuse this identity
                        throw new net.taptech.jcrawler.errors.SessionException("blocked by content");
                    }
                    ctx.pushData(Map.of("url", ctx.request().url(), "proxy", ctx.proxyInfo().map(p -> p.hostname()).orElse("none")));
                })
                .build());
    }

    public static void main(String[] args) {
        try (CrawlerScope scope = CrawlerScope.builder().name("sessions-example").build()) {
            build(scope).run(List.of("https://crawlee.dev"));
        }
    }
}
