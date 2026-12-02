# Feature parity with Crawlee v4

| Crawlee feature | jcrawler | Notes |
|---|---|---|
| Request, uniqueKey, extended key, `__crawlee` userData | full | JSON shape identical; `skipNavigation` leaves `loadedUrl` empty instead of throwing |
| RequestQueue / RequestList / Tandem / readiness / pacing | full | `RequestList` instantiates requests eagerly |
| Dataset, KeyValueStore (+codec, auto-saved values) | full | `unwind` not implemented; `getPublicUrl` ⇒ `file://` |
| Memory + file-system backends | full | layout verified against a Crawlee 4.0.0-rc.3 fixture (`core/jcrawler-core/src/test/resources/crawlee-v4-storage`): one `<sha256(uniqueKey) 15 hex>.json` per request with `orderNo`, metadata with `hadMultipleClients`/`forefrontRequestIds`, microsecond `+00:00` timestamps, sidecar `size`; `requestQueueAccess=shared` multi-process locking deferred |
| StorageTransaction | full | thread-bound; re-bound on task/worker threads |
| Configuration env vars + json file | full | plus `JCRAWLER_*` (wins over `CRAWLEE_*`) |
| EventManager, SystemInfo | full | cgroup + JMX |
| ServiceLocator | adapted | instance-scoped `CrawlerScope` |
| ProxyConfiguration | full | tiered proxies not ported |
| BasicCrawler, ContextPipeline, Router | full | route schemas ⇒ `UserDataValidator`; `buildContextPipeline()` override instead of a builder lambda |
| SessionPool / Session | full | |
| Autoscaling | adapted | `eventLoop` signal ⇒ `SchedulerLagLoadSignal` |
| Statistics / ErrorTracker / ErrorSnapshotter | full | |
| enqueueLinks (strategies, include/exclude, transform, limit, depth) | full | |
| ThrottlingRequestManager, SitemapRequestLoader | full | |
| sendRequest | full | |
| HttpCrawler (charset decoding, 429 pacing, blocked codes, retryOnBlocked, MIME check) | full | hooks override the response with `ctx.setResponse(...)`; iconv-only charsets unsupported |
| DOMCrawler SPI, FileDownload | full | `DomParser` is jsoup-typed |
| CheerioCrawler | adapted ⇒ `JsoupCrawler` | `$` ⇒ `document()` |
| IHttpClient / BaseHttpClient | full | |
| impit TLS impersonation | partial | default JDK engine (JA4 4/8 parts match Chrome); optional `jcrawler-http-reactor-netty` engine on BoringSSL matches Chrome's cipher block and groups (JA4 6/8, `--engine netty`), with brotli bodies and brotli certificate compression; GREASE, ECH, ALPS and extension permutation still need a real impersonation library. See docs/FINGERPRINT.md |
| got-scraping | dropped | superseded in v4 |
| header-generator | adapted | 92 static profiles |
| utils (html text, social, robots, sitemaps, globs) | full | |
| OTel | adapted | Micrometer Observation with Crawlee's span names + a statistics meter binder |
| BrowserPool | full | one worker thread per browser; busy browsers are not picked |
| proxy-chain | adapted | Playwright applies proxy credentials itself; `ignoreProxyCertificate` uses a local forwarding proxy (`LocalProxyForwarder`) with a trust-all upstream TLS context, like Crawlee's anonymizer |
| fingerprint-generator / injector | adapted | static profiles + init script |
| BrowserCrawler + PlaywrightCrawler helpers (injectFile/jQuery, blockRequests, parseWithJsoup snapshots, infiniteScroll, saveSnapshot, enqueueLinksByClickingElements, Cloudflare challenge) | full | `compileScript` dropped; remote browsers via `remoteBrowser` (Playwright protocol or CDP) |
| AdaptivePlaywrightCrawler | full | per-attempt transactions, request snapshots instead of a Proxy journal, predictor state in Crawlee's JSON shape (mljs logistic regression) |
| PuppeteerCrawler, StagehandCrawler, camoufox template | dropped | Stagehand-like crawler is planned in JaiClaw |
| CLI create/run/install-browsers | full (Maven templates: jsoup, playwright, adaptive, empty) | plus `crawl` (HTTP, `--browser`, `--adaptive`), `storage ls|export|purge`, `templates` |
| CLI upgrade | dropped | |

## Behavioural deviations worth knowing

- Request queues on disk are per-request files; a legacy single `entries.json` written by early jcrawler builds is still read and migrated on the first flush. Equal `orderNo` ties resolve by file name; `hadMultipleClients` is always written `false`.
- Purging default storages removes every key of the default key-value store, as Crawlee core does; the Apify SDK's `INPUT` exception is not part of Crawlee core and is not ported.
- A browser runs one handler at a time (see THREADING.md); `maxOpenPagesPerBrowser` is inert for throughput.
- Fingerprints are chosen from curated profiles, not generated; `navigator.userAgentData` is derived from the user agent.
- Static `RobotsTxtPolicy.respect()/ignore()`; `JsoupCrawler.optionsBuilder()` (not `options()`, which is the running options accessor).
- Adaptive crawler: `useState` changes of a losing attempt are reverted through a `MutationJournal`, request changes through a snapshot; hooks see `AdaptiveHookContext` with `Optional<Page>`; `transactionalStorage` is always on.
- Playwright `blockRequests` turns Crawlee's substrings into CDP `*pattern*` globs; `injectJQuery` re-injects on `frameNavigated` when `surviveNavigations` is set.
