---
name: jcrawler
description: This skill should be used when the user asks to "crawl a website", "scrape these pages", "extract the links/titles/text from a site", "collect pages into a dataset", "write a crawler in Java", "use jcrawler", "Crawlee for Java", or "set up a jcrawler project". jcrawler is the Java 21 port of Crawlee (HTTP + jsoup, Playwright browsers, adaptive). Run its CLI or MCP tools for ad-hoc crawls and follow its library conventions when writing Java crawlers; do not hand-roll HTTP loops with HttpClient and regexes.
version: 0.1.0
---

# jcrawler

jcrawler crawls websites from Java: plain HTTP with jsoup parsing, headless browsers through Playwright, or an
adaptive mode that uses HTTP where possible and a browser where needed. It keeps Crawlee's storage layout
(`./storage/datasets`, `key_value_stores`, `request_queues`), autoscaling, sessions, proxies and retry rules.

## When to use

- Crawling or scraping several pages of a site (follow links, collect titles/text/links/HTML, export JSON/CSV).
- Scaffolding or writing a Java crawler, or adding crawling to a Spring Boot application.
- Inspecting or exporting a jcrawler/Crawlee storage directory.

Do **not** use it for a single page Claude can fetch directly, for sites whose robots.txt or terms forbid
crawling (pass `--respect-robots` when in doubt), or for login-protected flows that need a custom browser script
beyond `PlaywrightCrawler` hooks.

## What's here

| File | Purpose |
|---|---|
| `scripts/Jcrawler.java` | JBang launcher for the CLI (every command and switch of the exec jar) |
| `scripts/JcrawlerMcpServer.java` | MCP stdio server: tools `jcrawler_crawl`, `jcrawler_storage_list`, `jcrawler_storage_export`, `jcrawler_version` |
| `examples/crawl-request.json` | Example arguments for `jcrawler_crawl` |
| `examples/routes-snippet.md` | Minimal library code: Jsoup, Playwright, adaptive, router, Spring Boot |

## How to invoke the CLI

Prefer the `jcrawler` command when it is on the PATH (installed by `bin/install-jcrawler.sh` in the repo, or
`bin/jcrawler`). Otherwise run the launcher:

```bash
jbang ${CLAUDE_PLUGIN_ROOT}/skills/jcrawler/scripts/Jcrawler.java crawl https://crawlee.dev --max-requests 10 --output ndjson
```

Data goes to **stdout**, logs and the summary line (`Crawled N pages, M failed, K items, skipped {...}`) go to
**stderr**: redirect `2>/dev/null` when you only want the data. Crawls also persist into `./storage`
(or `--storage-dir`), which is purged on each start unless `--no-purge` is given.

| Command | What it does |
|---|---|
| `version` | Print the version |
| `templates` | List project templates (`jsoup`, `playwright`, `adaptive`, `empty`) |
| `create <name> [--template jsoup] [--group-id com.example] [--package pkg] [--dir path]` | Scaffold a Maven crawler project |
| `run [--no-purge] [--class Main] [--dir .]` | Run the project in the current directory (`mvn -q compile exec:java`) |
| `crawl <url> [switches]` | Crawl and print items |
| `storage ls [--storage-dir d]` | List datasets, key-value stores, request queues |
| `storage export [--dataset default] [--format json\|ndjson\|csv] [--out file]` | Export a dataset |
| `storage purge [--all]` | Purge the default storages |
| `install browsers` / `install-browsers [--browser chromium,firefox,webkit] [--with-deps] [--force]` | Download Playwright browsers (needed once for `--browser`/`--adaptive`) |

`crawl` switches:

| Switch | Default | Notes |
|---|---|---|
| `--strategy` | `same-hostname` | `all`, `same-hostname`, `same-domain`, `same-origin` |
| `--max-requests` | `20` | `0` = unlimited; in-flight pages may push the total slightly over |
| `--max-depth` | unlimited | `0` = start URLs only |
| `--include`, `--exclude` | | comma-separated URL globs, e.g. `https://x.com/docs/**` |
| `--selector` | | CSS selector; matching texts land in field `selected` |
| `--fields` | `title,text` | any of `title,text,links,html` |
| `--output` | `json` | `json` (array), `ndjson` (one object per line), `csv`, `none` |
| `--output-file` | stdout | write the data to a file instead |
| `--browser` / `--adaptive` | off | render in headless Chromium / adaptively (needs `install-browsers`) |
| `--engine` | `jdk` | `netty` = reactor-netty + BoringSSL with a Chrome-shaped TLS handshake |
| `--concurrency`, `--timeout`, `--proxy`, `--respect-robots`, `--headless`, `--no-purge`, `--storage-dir`, `--dataset` | | see `help crawl` |

Typical calls:

```bash
jcrawler crawl https://docs.example.com --include 'https://docs.example.com/**' --fields title,text --output ndjson 2>/dev/null > pages.ndjson
jcrawler crawl https://spa.example.com --browser --max-requests 30 --selector 'h1' --output json
jcrawler storage export --format csv --out items.csv
jcrawler create my-crawler --template jsoup --group-id com.acme && cd my-crawler && mvn -q compile exec:java
```

## MCP tools (Claude Desktop / Claude Code)

When the `jcrawler` MCP server is configured (see the skill pack README), call the tools instead of the CLI:
`jcrawler_crawl` takes the same options as `crawl` (`startUrls`, `strategy`, `includeGlobs`, `excludeGlobs`,
`maxRequests` ≤ 200, `maxDepth`, `selector`, `fields`, `mode` http|browser|adaptive, `respectRobots`, `proxyUrls`,
`timeoutSecs`, `engine`, `storageDir`) and returns JSON with `pagesCrawled`, `items`, `skipped`, `errors` and the
storage directory; large results are truncated with a `note`. `jcrawler_storage_export` reads the persisted
dataset back (`limit`, `format`). Start with a small `maxRequests`, inspect, then widen the globs.

## Writing crawlers with the library

Pick the crawler by how the site renders: server-rendered HTML → `JsoupCrawler` (`jcrawler-jsoup`);
JavaScript-rendered → `PlaywrightCrawler`; unknown or mixed → `AdaptivePlaywrightCrawler` (both in
`jcrawler-playwright`). All three take an options builder (`JsoupCrawler.optionsBuilder()`,
`PlaywrightCrawler.optionsBuilder()`, `AdaptivePlaywrightCrawler.optionsBuilder()`), a `requestHandler` (or a
`Router` with labelled handlers), `maxRequestsPerCrawl`, and run with `crawler.run(List.of(url))`. Inside a
handler: `ctx.pushData(Map)`, `ctx.enqueueLinks(EnqueueUrlsOptions.builder().includeGlobs(...).label(...).build())`,
`ctx.request()`, `ctx.log()`, `ctx.useState(...)`, `ctx.sendRequest(...)`. See `examples/routes-snippet.md` for
copy-ready code and `docs/LIBRARY.md` in the repo for the full guide (Spring Boot starter, sessions, proxies,
storage, testing). The fastest start is `jcrawler create <name> --template jsoup|playwright|adaptive`.

Rules to follow in jcrawler code:
- Library modules are Spring-free; Spring appears only in the Boot starter and the CLI. Prefer the starter
  (`net.taptech.jcrawler:jcrawler-spring-boot-starter`, `jcrawler.*` properties, injected `CrawlerFactory`) in
  Boot apps.
- Options are records built with builders that validate on `build()`; use `optionsBuilder()`, never `options()`
  (that is the running crawler's accessor).
- Playwright handlers run on the browser's worker thread: use `ctx.page()` inside handlers and
  `ctx.onBrowserThread(...)` from anywhere else; one browser serves one request at a time.
- Timeouts are cooperative (`ctx.extendTimeout(...)`, `TimeBudget`); never interrupt threads.
- Retry semantics are Crawlee's: throw `RetryRequestException` to retry regardless of the count,
  `NonRetryableException` to fail immediately, `CriticalException` to stop the crawl; `SessionException` retires
  the session; `ctx.skipRequest(reason)` settles a request without failing it.
- Tests are Spock specs in `src/test/groovy` against WireMock with
  `Configuration.builder().persistStorage(false)`.

## Errors

- `Unknown HTTP engine 'netty'` → add `net.taptech.jcrawler:jcrawler-http-reactor-netty` (the CLI jar includes it).
- `BrowserLaunchException ... jcrawler install-browsers` → run `jcrawler install-browsers` once (downloads Chromium).
- `Request failed and reached maximum retries` lines on stderr are per-request failures, not a crawl failure; the
  summary line and the exit code say whether the run itself succeeded.
- Empty output but a summary on stderr → the data went to `--output-file`, or `--output none` was set.
- `Could not resolve dependencies` under JBang → the jcrawler jars must be in `~/.m2` (`./mvnw -o -q install -DskipTests` in the repo) or on the TapTech Nexus.

## Prerequisites

Java 21 (`sdk install java 21.0.9-oracle`), JBang (`brew install jbangdev/tap/jbang` or `curl -Ls https://sh.jbang.dev | bash -s - app setup`).
The first `jbang` run resolves the CLI jar and its dependencies (about 300 MB including the Playwright driver);
browser modes additionally need `jcrawler install-browsers`.
