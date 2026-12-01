# __ARTIFACT_ID__

A [jcrawler](https://github.com/taptech/jcrawler) project built on `PlaywrightCrawler`: every page is rendered in a
headless browser (Chromium by default) through Playwright for Java, so JavaScript-heavy sites work out of the box.

## Run

```bash
sdk env                                   # Java 21 via SDKMAN (.sdkmanrc)
jcrawler install-browsers                 # once; or let Playwright download Chromium on first start
mvn -q compile exec:java                  # or ./mvnw if you add the Maven wrapper
mvn -q compile exec:java -Dexec.args="https://example.com"
```

Results land in `./storage/datasets/default/`; crawler state and the request queue live next to it. The layout
and the `CRAWLEE_*` environment variables (`CRAWLEE_STORAGE_DIR`, `CRAWLEE_PURGE_ON_START`, `CRAWLEE_HEADLESS`)
are the same as in Crawlee.

## Threading

Playwright for Java is not thread-safe, so jcrawler runs every request handler on the worker thread of the browser
that owns the page: use `ctx.page()` freely inside handlers; from other threads use `ctx.onBrowserThread(...)`.
Each browser handles one request at a time; concurrency comes from several browsers.

## Project layout

- `src/main/java/__PACKAGE_PATH__/Main.java` builds the crawler (start URLs, `maxRequestsPerCrawl`, headless mode).
- `src/main/java/__PACKAGE_PATH__/Routes.java` holds the request handlers, one per request label.

## Docker

```bash
docker build -t __ARTIFACT_ID__ .
docker run --rm -v "$PWD/storage:/data/storage" __ARTIFACT_ID__
```

The runtime image is `mcr.microsoft.com/playwright/java:v1.65.1-noble`, which ships the browsers matching the
bundled Playwright version, and runs as its `pwuser`.
