# jcrawler library snippets

Coordinates (TapTech Nexus `https://tooling.taptech.net/repository/maven-public/`): `net.taptech.jcrawler:jcrawler-jsoup`
(HTTP only), `net.taptech.jcrawler:jcrawler-playwright` (browsers + adaptive), `net.taptech.jcrawler:jcrawler-spring-boot-starter`.

## HTTP crawler with a router

```java
Router<JsoupCrawlingContext> router = JsoupCrawler.createRouter();
router.addDefaultHandler(ctx -> ctx.enqueueLinks(EnqueueUrlsOptions.builder()
        .includeGlobs("https://crawlee.dev/**").label("DETAIL").build()));
router.addHandler("DETAIL", ctx -> ctx.pushData(Map.of(
        "url", ctx.request().loadedUrl().orElse(ctx.request().url()),
        "title", ctx.title(),
        "h1", ctx.selectFirst("h1") == null ? "" : ctx.selectFirst("h1").text())));

JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder()
        .requestHandler(router)
        .maxRequestsPerCrawl(50L)
        .build());
FinalStatistics stats = crawler.run(List.of("https://crawlee.dev"));
```

## Browser crawler

```java
PlaywrightCrawler crawler = new PlaywrightCrawler(PlaywrightCrawler.optionsBuilder()
        .headless(true)
        .maxRequestsPerCrawl(20L)
        .requestHandler(ctx -> {                       // runs on the browser's worker thread
            String title = ctx.page().title();
            ctx.pushData(Map.of("url", ctx.request().url(), "title", title));
            ctx.enqueueLinks();
        })
        .build());
try { crawler.run(List.of("https://crawlee.dev")); } finally { crawler.destroy(); }
```

## Adaptive crawler (one handler for both paths)

```java
AdaptivePlaywrightCrawler crawler = new AdaptivePlaywrightCrawler(AdaptivePlaywrightCrawler.optionsBuilder()
        .renderingTypeDetectionRatio(0.1)
        .requestHandler(ctx -> {
            ctx.pushData(Map.of("title", ctx.parseWithJsoup().title(), "browser", ctx.isBrowserAttempt()));
            ctx.enqueueLinks();
        })
        .build());
```

## Facade (data in, items out)

```java
CrawlResult result = Crawl.of(CrawlRequest.builder("https://crawlee.dev")
        .maxRequests(10L).fields(Set.of(CrawlField.TITLE, CrawlField.LINKS)).build()).run();
result.items().forEach(System.out::println);
```

## Spring Boot

`application.yml`: `jcrawler.storage-dir: ./storage`, `jcrawler.purge-on-start: true`, `jcrawler.headless: true`,
`jcrawler.proxy-urls: [...]`, `jcrawler.http.engine: jdk|netty`. Inject `CrawlerFactory` (or `CrawlerScope`) and run
`factory.run(CrawlRequest.builder(url).mode(CrawlMode.ADAPTIVE).build())`.
