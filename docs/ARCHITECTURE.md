# Architecture

jcrawler is a Java 21 port of Crawlee v4. The module graph mirrors Crawlee's packages; the idioms are Java's.

```
jcrawler-utils ──► jcrawler-core ──► jcrawler-http-client
                        │
                        ▼
                  jcrawler-basic ──► jcrawler-http ──► jcrawler-jsoup
                        │
                        └──► jcrawler-browser ──► jcrawler-playwright (also uses jsoup)

jcrawler (umbrella pom)   jcrawler-templates   spring/{autoconfigure,starter}   apps/jcrawler-cli
```

| Crawlee idiom | jcrawler | Notes |
|---|---|---|
| async/await on the event loop | blocking code on virtual threads, one per crawler task | `CompletableFuture` only in `AddRequestsBatchedResult.waitForAll()` |
| `AsyncLocalStorage` (service locator, transaction, timeout) | `CrawlerScope` passed through the context, bound to a `ThreadLocal` by `TaskRunner` and `BrowserWorker` | no `ScopedValue` (preview), no `InheritableThreadLocal` |
| module-global `serviceLocator` | instance-scoped `CrawlerScope` (configuration, storage backend, event manager, storages, scheduler, virtual executor) with a replaceable `CrawlerScope.global()` | multi-tenant safe |
| `@apify/timeout` nested windows | `TimeBudget` + `CancellationToken` + `TaskRunner` | see THREADING.md |
| option bags validated with zod | records with builders, validation in the compact constructor / `build()` | `IllegalArgumentException` names the field |
| dynamic context extension | typed context interfaces per crawler, `ContextPipeline.compose(...)` wraps the input context (`DelegatingCrawlingContext`) | `DelegatingCrawlingContext.find(ctx, Type)` reaches wrapped members |
| `contextPipelineBuilder` lambda | `BasicCrawler.buildContextPipeline()` override, built lazily on first run | Java cannot capture `this` in a super call |
| error classes | unchecked `JCrawlerException` hierarchy with Crawlee's names | `CriticalException` aborts the run |
| tough-cookie | RFC 6265 `CookieJar` whose JSON matches tough-cookie's | `CRAWLEE_SESSION_POOL_STATE_*` round-trips |
| tldts | bundled public-suffix list | registrable domain for `same-domain` and throttling |
| minimatch | `UrlGlob`, `UrlPattern` sealed {Glob, Regex} | URL globs |
| JSON | Jackson 3 `JsonMapper` per scope, dates as `yyyy-MM-dd'T'HH:mm:ss.SSS'Z'` | storage files are byte-compatible |
| impit (TLS impersonation) | `JdkHttpClient` (HTTP/2, per-proxy client cache) + `BrowserHeaderGenerator`; optional `ReactorNettyHttpClient` (BoringSSL, Chrome cipher order and groups) selected by name through `HttpClientEngine` | measured in docs/FINGERPRINT.md |
| fingerprint-generator / injector | `StaticFingerprintProvider` (curated profiles) + `PlaywrightFingerprintInjector` | cached per session id or proxy URL |
| cheerio | jsoup; `$` becomes `ctx.document()` | `DomParser` SPI is jsoup-typed |

## Request lifecycle (BasicCrawler)

1. `AutoscaledPool` asks `isTaskReady` (request manager readiness, `maxRequestsPerCrawl`, `stop()`), then runs a task on a virtual thread.
2. `fetchNextRequest` (bounded by the internal timeout), statistics `recordRequestStart`.
3. A `DefaultStorageTransaction` is opened; the whole request runs inside `TaskRunner.run(internal budget)`.
4. Base pipeline: robots.txt check → session → `DefaultCrawlingContext`; then the subclass pipeline (`HttpCrawler`: prepare → pre-hooks → request → MIME check → post-hooks → decode → block check; `BrowserCrawler`: page → prepare → pre-hooks → navigate → post-hooks → finalize → block check); then the enqueue-strategy redirect check.
5. Handler under the handler budget → `commit` → `markRequestAsHandled` → `recordRequestSuccess` → `session.markGood()`.
6. On failure: rollback, `skipRequest` settlement, then Crawlee's retry tree in `requestFunctionErrorHandler` (`RequestThrottledException` reclaims to the front without a retry, `CriticalException` aborts, `noRetry`/`NonRetryableException` fail, `RetryRequestException` always retries, else `retryCount < maxRetries`; `errorHandler`; `SessionException` retires the session; `markBad` unless the error absolves the session), `failedRequestHandler` at the end.
7. Pipeline cleanups run LIFO (pages close here), then the pool slot is released.

## Storage

`StorageBackend` SPI (`memory`, `fs`) behind `Dataset`, `KeyValueStore`, `RequestQueue`, cached per scope in `StorageInstanceManager`. Writes inside a request go through the `StorageTransaction` journal (KVS → RQ → Dataset on commit). The `./storage` layout (per-request queue files named by a sha256 prefix with `orderNo`, 9-digit dataset item names, `__metadata__.json` with Crawlee's field order and microsecond `+00:00` timestamps, key-value sidecars with `size`) and the `CRAWLEE_*` state keys match Crawlee 4.0.0-rc.3, verified against a fixture it generated, so a crawl is resumable by either implementation.

## Facade

`net.taptech.jcrawler.basic.facade`: `CrawlRequest` (data) → `CrawlerFactory`/`Crawl` → `CrawlRunner` (ServiceLoader; `HttpCrawlRunner` in jcrawler-jsoup, `BrowserCrawlRunner` in jcrawler-playwright) → `CrawlResult`. The CLI `crawl` command, the Spring Boot starter's `CrawlerFactory` bean and future JaiClaw tools all sit on it.
