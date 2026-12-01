# Threading and cancellation

## Model

- Crawler tasks run on **virtual threads** (`CrawlerScope.virtualExecutor()`); one task per in-flight request.
- Timeouts are **cooperative deadlines**, not interrupts. A `TimeBudget` (`remaining()`, `extend()`) flows through the context; every framework I/O call bounds itself with the remaining budget (HTTP request timeout, body read, Playwright default timeouts, queue waits, `Sleep`). A `CancellationToken` is cancelled when a budget expires or the crawler stops; framework entry points call `checkpoint()` (the port of Crawlee's `tryCancel()`).
- `TaskRunner.run(budget, token, message, body)` submits the body to a virtual thread and waits `Future.get(remaining)`. On expiry it marks the request timed out, cancels the token, throws `RequestTimeoutException` and **abandons** the thread (exactly as Crawlee abandons a promise). The slot is freed; a late return is ignored (`timedOut` checks before commit/markHandled). `TimeoutPolicy.INTERRUPT` (opt-in) additionally interrupts the abandoned thread; it is never applied to browser workers.
- `TaskRunner` and `BrowserWorker` re-bind the ambient `CrawlerScope` and `StorageTransaction` on the thread they hand work to, so `Dataset.open()`-style conveniences and transactional writes keep working inside handlers.
- Per request: `internal` = max(`CRAWLEE_INTERNAL_TIMEOUT`, 2 × handler, 5 min), raised to at least navigation + handler; `navigation` is a window shared by pre-hooks, the request/`goto`, post-hooks and the body read; `handler` is the route timeout or `requestHandlerTimeout`. `ctx.extendTimeout(d)` extends all three and `requestManager.extendRequestProcessingTime`.

## Browsers

Playwright for Java is not thread-safe: all calls on a `Playwright` instance and the objects it created must be serialized. jcrawler gives **each browser its own platform worker thread** (`BrowserWorker`). The pool runs launch, page creation, cookies, fingerprint injection and hooks on it; `PageLease.run(...)` hops there (inline when already on it); the **request handler itself runs on the worker**. Consequences:

- A browser executes one handler at a time; browser-level concurrency equals the number of open browsers. `maxOpenPagesPerBrowser` keeps Crawlee's default (20) for parity, but the pool prefers an idle browser or launches a new one over stacking pages onto a busy browser (a busy browser cannot even create a page). With `maxOpenBrowsers` reached, `newPage` waits until a browser is idle.
- Before the handler runs, the page's default and navigation timeouts are set to the remaining handler budget, so Playwright calls fail when the budget is spent. A handler that overruns is abandoned by `TaskRunner`; its lease is cancelled and the page is closed by the pipeline cleanup once the worker returns.
- `ctx.onBrowserThread(callable)` runs code on the worker from any other thread.

## Locks

One `ReentrantLock` per aggregate (queue, session pool, statistics, pool pick) — never `synchronized` around I/O (virtual-thread pinning). Hammer specs run 100 virtual threads against the queue, session pool and statistics.
