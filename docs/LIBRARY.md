# Using jcrawler as a library

> **Goal:** add jcrawler to your own Java 21 or Spring Boot project and write a crawler that stores results in a
> Crawlee-compatible `./storage` directory, in well under an hour.

jcrawler is the Java port of [Crawlee](https://crawlee.dev) v4. You get three crawler families behind one
handler API (plain HTTP with jsoup, a Playwright browser, and an adaptive crawler that picks between the two),
persistent request queues, datasets and key-value stores, autoscaling, sessions, proxies, robots.txt and
per-domain pacing, plus a Spring Boot starter. Every snippet below is a real class in `jcrawler-examples/`
and compiles against the current build. For the CLI see [HOWTO.md](HOWTO.md); for internals see
[ARCHITECTURE.md](ARCHITECTURE.md), [THREADING.md](THREADING.md) and [PARITY.md](PARITY.md).

## 1. Coordinates

Artifacts are published to the TapTech Nexus under `net.taptech.jcrawler`, version `0.1.0-SNAPSHOT`
(`./mvnw -o -q install` puts them in `~/.m2` as well).

```xml
<repositories>
    <repository>
        <id>taptech</id>
        <url>https://tooling.taptech.net/repository/maven-public/</url>
    </repository>
</repositories>

<dependencyManagement>
    <dependencies>
        <dependency>
            <groupId>net.taptech.jcrawler</groupId>
            <artifactId>jcrawler-bom</artifactId>
            <version>0.1.0-SNAPSHOT</version>
            <type>pom</type>
            <scope>import</scope>
        </dependency>
    </dependencies>
</dependencyManagement>
```

Then pick the smallest module that covers your needs:

| You want | Dependency | Notes |
|---|---|---|
| HTTP crawling with jsoup (most sites, fastest) | `jcrawler-jsoup` | pulls core, basic and http |
| Browser crawling and the adaptive crawler | `jcrawler-playwright` | includes `jcrawler-jsoup`; needs browsers (`jcrawler install-browsers`) |
| Everything, one line | `jcrawler` (type `pom`) | umbrella |
| Chrome-shaped TLS handshake (optional engine) | `jcrawler-http-reactor-netty` | adds `--engine netty` / `httpEngine("netty")` |
| Spring Boot auto-configuration | `jcrawler-spring-boot-starter` | beans for scope, factory, HTTP client, proxies |
| Micrometer observations and gauges | `jcrawler-observability` | see section 10 |
| Just storage, requests and the HTTP client | `jcrawler-core` | no crawler |

Gradle (Kotlin DSL):

```kotlin
repositories { maven("https://tooling.taptech.net/repository/maven-public/") }
dependencies {
    implementation(platform("net.taptech.jcrawler:jcrawler-bom:0.1.0-SNAPSHOT"))
    implementation("net.taptech.jcrawler:jcrawler-jsoup")
}
```

Library modules are Spring-free and pull no JaiClaw dependency. Logging goes through SLF4J; add a binding
such as `ch.qos.logback:logback-classic`.

## 2. Your first crawler

`JsoupCrawler` fetches pages over HTTP, parses them with jsoup and hands your handler a context with the
document, the request and storage helpers. `enqueueLinks()` follows same-hostname links by default.
(`jcrawler-examples/.../JsoupCrawlerExample.java`)

```java
import net.taptech.jcrawler.basic.links.EnqueueUrlsOptions;
import net.taptech.jcrawler.basic.statistics.FinalStatistics;
import net.taptech.jcrawler.jsoup.JsoupCrawler;

JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder()
        .maxRequestsPerCrawl(10L)
        .requestHandler(ctx -> {
            ctx.pushData(Map.of("url", ctx.request().loadedUrl().orElse(ctx.request().url()),
                                "title", ctx.title()));
            ctx.enqueueLinks(EnqueueUrlsOptions.defaults());
        })
        .build());
FinalStatistics stats = crawler.run(List.of("https://crawlee.dev"));
```

Results land in `./storage/datasets/default/000000001.json`, `000000002.json`, …; the request queue and
crawler state live next to them. The layout is byte-compatible with Crawlee, so `CRAWLEE_STORAGE_DIR`,
`CRAWLEE_PURGE_ON_START=0` (resume) and the other `CRAWLEE_*` variables work unchanged (`JCRAWLER_*` wins
when both are set). Read the data back with `Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items()`.

The context (`JsoupCrawlingContext`) gives you `document()`, `title()`, `select(css)`, `selectFirst(css)`,
`body()`, `response()`, `json()`, `extractLinks()`, `enqueueLinks(options)`, `pushData(...)`, `useState(...)`,
`getKeyValueStore()`, `sendRequest(...)`, `skipRequest(...)`, `extendTimeout(...)`, `log()` and `session()`.

Note the name: `JsoupCrawler.optionsBuilder()` starts the builder; `crawler.options()` returns the options of a
built crawler.

## 3. Routing and link selection

Give requests a label and register one handler per label with `Router`. `EnqueueUrlsOptions` controls which
links are followed: a CSS selector, include/exclude globs or regexes, the strategy
(`ALL`, `SAME_HOSTNAME`, `SAME_DOMAIN`, `SAME_ORIGIN`), a transform that may change or skip a request, user
data, a limit, and per-route timeouts. (`RoutingExample.java`)

```java
Router<JsoupCrawlingContext> router = JsoupCrawler.createRouter();

router.addDefaultHandler(ctx -> ctx.enqueueLinks(EnqueueUrlsOptions.builder()
        .includeGlobs("https://crawlee.dev/js/docs/**").label("CATEGORY").build()));

router.addHandler("CATEGORY", ctx -> ctx.enqueueLinks(EnqueueUrlsOptions.builder()
        .selector("article a")
        .include(UrlPattern.glob("https://crawlee.dev/js/docs/**"), UrlPattern.regex(".*/api/.*"))
        .excludeGlobs("**/changelog")
        .strategy(EnqueueStrategy.SAME_HOSTNAME)
        .label("DETAIL")
        .userData("category", ctx.title())
        .transformRequestFunction(o -> o.url().endsWith(".pdf") ? new Transform.Skip()
                : new Transform.Replace(o.toBuilder().header("X-Source", "jcrawler").build()))
        .limit(200L)
        .build()));

router.addHandler("DETAIL", ctx -> ctx.pushData(Map.of("title", ctx.title(),
        "category", String.valueOf(ctx.request().userData().get("category")))),
        RouteOptions.timeout(Duration.ofSeconds(20)));

new JsoupCrawler(JsoupCrawler.optionsBuilder().requestHandler(router).maxCrawlDepth(2).build())
        .run(List.of("https://crawlee.dev"));
```

`maxCrawlDepth` caps how deep `enqueueLinks` goes; `maxRequestsPerCrawl` caps the whole crawl and shrinks the
number of links each `enqueueLinks` call may add. Skipped links are reported to `onSkippedRequest` with a reason
(`robotsTxt`, `limit`, `filters`, `depth`, `redirect`, `manual`, …).

## 4. Browser crawling

`PlaywrightCrawler` renders pages in Chromium, Firefox or WebKit through Playwright for Java and gives the
handler the live `Page`. Install browsers once with `jcrawler install-browsers` (or let Playwright download
Chromium on first use). (`PlaywrightCrawlerExample.java`, `PlaywrightOptionsExample.java`)

```java
PlaywrightCrawler crawler = new PlaywrightCrawler(PlaywrightCrawler.optionsBuilder()
        .headless(true)
        .maxRequestsPerCrawl(10L)
        .requestHandler(ctx -> {
            ctx.pushData(Map.of("url", ctx.page().url(), "title", ctx.page().title()));
            ctx.enqueueLinks();
        })
        .build());
try {
    crawler.run(List.of("https://crawlee.dev"));
} finally {
    crawler.destroy();          // closes the browsers
}
```

**The one rule:** Playwright for Java is not thread-safe, so jcrawler runs every request handler (and the
navigation hooks) on the worker thread of the browser that owns the page. Inside a handler use `ctx.page()`
freely; from any other thread wrap page calls in `ctx.onBrowserThread(() -> …)`. One browser runs one handler
at a time; concurrency comes from several browsers, which the pool launches on demand. Details in
[THREADING.md](THREADING.md).

Page helpers on `PlaywrightCrawlingContext`: `parseWithJsoup()` (a DOM snapshot with shadow roots expanded and
iframes inlined, parsed by jsoup), `querySelectorAll/One`, `waitForSelector`, `infiniteScroll(options)`,
`enqueueLinksByClickingElements(options)` (collects the URLs that buttons, `window.open` and `pushState`
produce without leaving the page), `saveSnapshot(options)` (JPEG + HTML into the key-value store),
`blockRequests(options)` (Chromium, via CDP), `injectFile`, `injectJQuery`, `listDownloads`,
`handleCloudflareChallenge`.

`PlaywrightLaunchOptions` selects the browser and how it launches:

```java
PlaywrightLaunchOptions.builder()
        .browser(PlaywrightBrowserType.FIREFOX)
        .headless(true)
        .viewport(1366, 768)
        .arg("--lang=en-US")
        .useIncognitoPages(false)        // one persistent context per browser (default) or a context per page
        .ignoreProxyCertificate(true)    // self-signed proxy cert: a loopback forwarder trusts it
        .build()
```

Proxies come from `proxyConfiguration(ProxyConfiguration.of(List.of("http://user:pw@proxy:8000")))` on the
crawler, one proxy per session. To drive a browser you did not launch, pass
`remoteBrowser(PlaywrightRemoteBrowserOptions.cdp("http://127.0.0.1:9222"))` or
`PlaywrightRemoteBrowserOptions.playwright("ws://host:3000/")` instead of a launch context; fingerprints are
not injected into remote browsers.

Hooks: `preNavigationHook(ctx -> …)` runs before `goto` (set `ctx.gotoOptions()`, block requests, add
cookies); `postNavigationHook` runs after it and may replace the response with `ctx.setResponse(...)`.

## 5. Adaptive crawling

`AdaptivePlaywrightCrawler` runs your handler over plain HTTP when it predicts the page renders statically,
in a browser otherwise, and now and then runs both to compare and learn. One handler serves both paths through
the same selector API; `ctx.isBrowserAttempt()` tells you which one you are in, and `ctx.page()` only works in
browser attempts. (`AdaptiveCrawlerExample.java`)

```java
AdaptivePlaywrightCrawler crawler = new AdaptivePlaywrightCrawler(AdaptivePlaywrightCrawler.optionsBuilder()
        .maxRequestsPerCrawl(20L)
        .renderingTypeDetectionRatio(0.2)          // how often a prediction is verified with a browser run
        .requestHandler(ctx -> {
            ctx.pushData(Map.of("title", ctx.parseWithJsoup().title(), "browser", ctx.isBrowserAttempt()));
            ctx.enqueueLinks();
        })
        .build());
crawler.run(List.of("https://crawlee.dev"));
Map<String, Object> ext = crawler.statistics().state().extension;   // httpOnlyRequestHandlerRuns, browserRequestHandlerRuns, renderingTypeMispredictions
```

Each attempt writes into its own storage transaction; only the winning attempt's dataset items, request and
state changes and log lines are kept. `resultChecker((result, request) -> boolean)` rejects an HTTP result and
forces the browser; `resultComparator(...)` decides how detection runs compare (`ResultComparator.full()` also
compares enqueued URLs and key-value changes); `shouldPropagateError((error, ctx) -> boolean)` lets an HTTP
failure fail the request instead of falling back. The predictor persists its model under
`CRAWLEE_RENDERING_TYPE_PREDICTOR_STATE_<id>` in the same JSON as Crawlee.

## 6. Requests, sessions, proxies and politeness

Requests are built with `RequestOptions.builder(url)` (`method`, `payload`, `headers`, `userData`, `label`,
`uniqueKey`, `useExtendedUniqueKey`, `noRetry`, `maxRetries`, `skipNavigation`) and added as
`RequestSource.of(...)` to `crawler.run(sources, enqueueOptions)`, `ctx.addRequests(...)`, or a queue.
`RequestList.open(scope, name, sources)` holds a fixed seed list; pass it as `requestList(...)` and it forms a
tandem with the default queue. (`SessionsAndProxiesExample.java`, `ErrorHandlingExample.java`)

```java
SessionPool pool = new SessionPool(SessionPool.Options.builder()
        .maxPoolSize(20)
        .sessionReuseStrategy(SessionReuseStrategy.ROUND_ROBIN)
        .sessionOptions(Session.Options.builder().maxUsageCount(30).maxErrorScore(2).build())
        .createSessionFunction(options -> new Session(options.toBuilder()
                .proxyInfo(proxies.newProxyInfo(options.id()).orElseThrow()).build()))
        .build(), scope);

JsoupCrawler.optionsBuilder()
        .sessionPool(pool)                          // or .proxyConfiguration(proxies) with the default pool
        .sameDomainDelay(Duration.ofSeconds(2))     // paces each registrable domain; honours 429 Retry-After and robots crawl-delay
        .respectRobotsTxtFile(true)
        .retryOnBlocked(true)                       // Cloudflare / AWS WAF pages retire the session and retry
        .blockedStatusCodes(Set.of(401, 403, 429))
```

Sessions carry a cookie jar and an optional proxy; a `SessionException` (or a blocked status code) retires the
session and retries the request with a fresh one. `proxyConfiguration` and a custom `sessionPool` are mutually
exclusive: with your own pool, assign proxies in `createSessionFunction`. The pool's state is persisted under
`CRAWLEE_SESSION_POOL_STATE_<id>`.

## 7. Timeouts and errors

Every request has a time budget: a navigation window, a handler budget (`requestHandlerTimeout`, default 60 s,
per-route via `RouteOptions.timeout`) and an internal budget. Deadlines are cooperative: framework I/O bounds
itself with the remaining time and a handler that overruns is abandoned, never interrupted (`TimeoutPolicy.INTERRUPT`
is opt-in). `ctx.extendTimeout(Duration)` extends all budgets for a slow page; `ctx.checkCancelled()` is a
cancellation checkpoint for long loops.

Failures follow Crawlee's retry tree (`ErrorHandlingExample.java`):

| Thrown from the handler | Effect |
|---|---|
| any other exception | retried while `retryCount < maxRequestRetries` (or the request's `maxRetries`), then `failedRequestHandler` |
| `RetryRequestException` | retried regardless of the count |
| `NonRetryableException` (or `request.noRetry`) | fails immediately |
| `SessionException` | session retired, request retried with another session |
| `RequestThrottledException` (or a paced 429) | reclaimed to the front, not counted as a retry |
| `CriticalException` | aborts the whole run |
| `ctx.skipRequest("why")` | request settled without failure, its storage writes rolled back, `onSkippedRequest` notified |

`errorHandler((ctx, error) -> …)` runs before each retry, `failedRequestHandler((ctx, error) -> …)` once the
request is given up. Dataset and key-value writes made by a failed attempt are rolled back; successful ones are
committed before the request is marked handled, and `ctx.afterStorageCommit(...)` runs after that commit.

## 8. Storage, state and configuration

`CrawlerScope` bundles configuration, the storage backend, the event manager and executors. Crawlers use
`CrawlerScope.global()` unless you pass `.scope(scope)`; build your own for isolation, tests or a custom
storage directory. (`StorageAndStateExample.java`)

```java
Configuration configuration = Configuration.builder()
        .storageDir(Path.of("./storage-example"))
        .purgeOnStart(false)                              // resume
        .persistStateInterval(Duration.ofSeconds(30))
        .build();
try (CrawlerScope scope = CrawlerScope.builder().name("docs")
        .configuration(configuration)
        .storageBackend(DefaultStorageBackend.create(configuration))   // file system, or memory when persistStorage(false)
        .build()) {

    RequestQueue queue = RequestQueue.open(scope, "docs-queue");
    queue.addRequests(List.of(RequestSource.of("https://crawlee.dev/js/docs/quick-start")), false);

    JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder().scope(scope).requestManager(queue).id("docs")
            .requestHandler(ctx -> {
                Map<String, Object> state = ctx.useState(() -> Map.of("pages", 0L));      // CRAWLEE_STATE_docs
                state.put("pages", ((Number) state.get("pages")).longValue() + 1);
                ctx.pushData(List.of(Map.of("title", ctx.title())), StorageIdentifier.name("titles"));
                ctx.getKeyValueStore().setValue("last-url", ctx.request().url());
            }).build());
    crawler.run();

    Dataset titles = Dataset.open(scope, "titles");
    titles.getData(DatasetDataOptions.builder().limit(10L).build()).items();
    titles.exportToJson("titles-export");                     // into the default key-value store
    KeyValueStore.open(scope, StorageIdentifier.defaultStorage()).getValue("last-url", String.class);
}
```

`Configuration.load()` reads the environment (`CRAWLEE_*`/`JCRAWLER_*`) and `jcrawler.json`/`crawlee.json`;
`Configuration.builder()` sets values programmatically and wins over the environment for the fields you set.
`persistStorage(false)` selects the in-memory backend, which the project's own tests use. Storage writes inside a
handler are transactional (deferred until the request succeeds); `transactionalStorage(false)` writes through.

## 9. The facade: a crawl as data

`CrawlRequest` describes a crawl (start URLs, strategy, globs, limits, fields to extract, mode HTTP / BROWSER /
ADAPTIVE, proxies, timeout, HTTP engine); `Crawl.of(request).run()` or `new CrawlerFactory(scope).run(request)`
executes it with the runner for that mode (discovered through `ServiceLoader`: `jcrawler-jsoup` provides HTTP,
`jcrawler-playwright` provides BROWSER and ADAPTIVE) and returns a `CrawlResult` with the items, statistics,
skip counts and errors. The CLI `crawl` command and the Spring Boot starter are built on it.
(`CrawlFacadeExample.java`, `NettyEngineExample.java`)

```java
CrawlResult result = Crawl.of(CrawlRequest.builder("https://crawlee.dev")
        .maxRequests(10L)
        .fields(Set.of(CrawlField.TITLE, CrawlField.LINKS))
        .includeGlobs(List.of("https://crawlee.dev/js/**"))
        .mode(CrawlMode.HTTP)
        .httpEngine("netty")                       // optional reactor-netty + BoringSSL engine
        .build()).run();
result.items().forEach(item -> System.out.println(item.get("url") + " -> " + item.get("title")));
```

Engines are named through `HttpClientEngine`: `HttpClientEngine.create("jdk")` (built in) or `"netty"` (with
`jcrawler-http-reactor-netty`), usable on any crawler via `.httpClient(...)`. What the netty engine changes
about the TLS fingerprint, and what it cannot change, is measured in [FINGERPRINT.md](FINGERPRINT.md).

## 10. Spring Boot

Add `jcrawler-spring-boot-starter`. The auto-configuration binds `jcrawler.*` properties, layers them over the
`CRAWLEE_*`/`JCRAWLER_*` environment, and defines these beans, all `@ConditionalOnMissingBean`:

| Bean | Type | Notes |
|---|---|---|
| `jcrawlerConfiguration` | `Configuration` | properties merged over env and `jcrawler.json` |
| `jcrawlerStorageBackend` | `StorageBackend` | file system, or memory when `persist-storage=false` |
| `crawlerScope` | `CrawlerScope` | closed on shutdown; pass it to crawlers with `.scope(...)` |
| `jcrawlerHttpClient` | `HttpClient` | engine from `jcrawler.http.engine` |
| `jcrawlerProxyConfiguration` | `ProxyConfiguration` | only when `jcrawler.proxy-urls` is set |
| `crawlerFactory` | `CrawlerFactory` | runs `CrawlRequest`s |
| `playwrightLaunchOptions` | `PlaywrightLaunchOptions` | when Playwright and `jcrawler-playwright` are on the class path |
| `crawlerInstrumentation` | `CrawlerInstrumentation` | when `jcrawler-observability` and an `ObservationRegistry` bean exist |

| Property | Default | Meaning |
|---|---|---|
| `jcrawler.storage-dir` | `./storage` | storage directory |
| `jcrawler.persist-storage` | `true` | file system (`true`) or in-memory backend |
| `jcrawler.purge-on-start` | `true` | purge default storages when a crawler starts |
| `jcrawler.headless` | `true` | browser mode |
| `jcrawler.memory-mbytes` | (auto) | memory budget for autoscaling |
| `jcrawler.persist-state-interval` | `60s` | how often state is persisted |
| `jcrawler.internal-timeout` | (auto) | whole-request timeout floor |
| `jcrawler.verbose-log` | `false` | stack traces in error messages |
| `jcrawler.proxy-urls` | (none) | comma-separated or indexed list |
| `jcrawler.http.engine` | `jdk` | `jdk` or `netty` |
| `jcrawler.http.ignore-tls-errors` | `false` | carried in the properties for your crawlers to apply |

A service that runs crawls on demand (Spring is not on the examples module's class path, so this snippet is
shown here rather than compiled there):

```java
@Service
public class SiteCrawlService {
    private final CrawlerFactory factory;
    private final CrawlerScope scope;

    public SiteCrawlService(CrawlerFactory factory, CrawlerScope scope) {
        this.factory = factory;
        this.scope = scope;
    }

    public CrawlResult titles(String startUrl) {
        return factory.run(CrawlRequest.builder(startUrl).maxRequests(20L).fields(Set.of(CrawlField.TITLE)).build());
    }

    public FinalStatistics custom(String startUrl) {
        JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder().scope(scope)
                .requestHandler(ctx -> ctx.pushData(Map.of("title", ctx.title()))).build());
        return crawler.run(List.of(startUrl));
    }
}
```

Observability: with `jcrawler-observability` on the class path, pass the `CrawlerInstrumentation` bean (or
`new ObservationCrawlerInstrumentation(observationRegistry)`) as `.instrumentation(...)` on any crawler's basic
options to get Micrometer observations named like Crawlee's spans (`crawlee.crawler.run`,
`crawlee.crawler.handleRequest`, `crawlee.crawler.runRequestHandler`, `crawlee.crawler.requestFunctionErrorHandler`,
`crawlee.crawler.handleFailedRequestHandler`, `crawlee.http.makeHttpRequest`, `crawlee.browser.navigate`), tagged
with the request id, URL, method and retry count. `new StatisticsMeterBinder(crawler.statistics()).bindTo(meterRegistry)`
exposes `crawlee.requests.succeeded`, `crawlee.requests.failed`, `crawlee.requests.retries`,
`crawlee.requests.duration.avg`, `crawlee.requests.per_minute` and `crawlee.crawler.runtime` as gauges.

## 11. Testing your crawler

Run the crawler against a local HTTP stub with an in-memory scope; the project's own specs
(`crawlers/jcrawler-jsoup/src/test/groovy/.../JsoupCrawlerSpec.groovy`) use Spock and WireMock:

```groovy
@Shared WireMockServer server = new WireMockServer(WireMockConfiguration.options().dynamicPort().gzipDisabled(true))
CrawlerScope scope

def setupSpec() {
    server.start()
    server.stubFor(get(urlEqualTo("/page/1")).willReturn(ok().withHeader("content-type", "text/html; charset=utf-8")
            .withBody("<html><head><title>Title 1</title></head><body><a href='/page/2'>next</a></body></html>")))
}

def setup() {
    scope = CrawlerScope.builder().name("spec")
            .configuration(Configuration.builder().persistStorage(false).persistStateInterval(Duration.ofHours(1)).build()).build()
}

def cleanup() { scope.close() }

def "collects titles"() {
    given:
    def crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder().scope(scope).maxRequestRetries(0)
            .requestHandler({ ctx -> ctx.pushData([title: ctx.title()]); ctx.enqueueLinks() }).build())
    when:
    def stats = crawler.run(["http://127.0.0.1:${server.port()}/page/1".toString()])
    then:
    stats.requestsSucceeded() == 2
    Dataset.open(scope, StorageIdentifier.defaultStorage()).getData().items()*.title == ["Title 1", "Title 2"]
}
```

The same shape works with JUnit 5 and `org.wiremock:wiremock-standalone`: start a `WireMockServer` in
`@BeforeAll`, build the scope in `@BeforeEach` with `persistStorage(false)`, run the crawler, and read the
dataset through `Dataset.open(scope, StorageIdentifier.defaultStorage())`. Keep `maxRequestRetries(0)` in tests so
failures surface immediately, and `statusMessageLoggingInterval(Duration.ofHours(1))` to keep logs quiet.
Browser tests need installed browsers; the project gates them behind `-Pbrowser-tests`.

## 12. Conventions and gotchas

- Option bags are records with builders that validate on `build()`; invalid combinations (for example
  `proxyConfiguration` plus a custom `sessionPool`, or `minConcurrency` plus a custom `concurrencySystem`) throw
  `IllegalArgumentException` naming the option.
- Library modules never start Spring; Spring appears only in the starter and the CLI.
- No `Thread.interrupt()`: handlers are abandoned on timeout, so prefer framework I/O (which is deadline-bound)
  and call `ctx.checkCancelled()` in long loops.
- Browser handlers run on the browser's worker thread; never block it waiting for another page.
- `JsoupCrawler.optionsBuilder()` builds options; `crawler.options()` reads them.
- `httpEngine("netty")` and `--engine netty` need `jcrawler-http-reactor-netty` on the class path, otherwise the
  engine lookup fails with the list of available engines.
- Storage is Crawlee-compatible, so a crawl started by jcrawler can be resumed by Crawlee and the other way round.
  Purging default storages removes every key of the default key-value store, as Crawlee core does.
- `useState` returns a live map that is persisted on `PERSIST_STATE` events and at shutdown; keep JSON-friendly
  values in it.
