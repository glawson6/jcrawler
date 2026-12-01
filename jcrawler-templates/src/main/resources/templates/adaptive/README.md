# __ARTIFACT_ID__

A [jcrawler](https://github.com/taptech/jcrawler) project built on `AdaptivePlaywrightCrawler`: pages predicted to
render statically are fetched over plain HTTP (jsoup), the rest in a Playwright browser, and occasional detection
runs compare both results so the predictor keeps learning. One handler serves both paths through the same
selector API (`querySelectorOne`, `querySelectorAll`, `parseWithJsoup`, `enqueueLinks`).

## Run

```bash
sdk env
jcrawler install-browsers
mvn -q compile exec:java
mvn -q compile exec:java -Dexec.args="https://example.com"
```

Results land in `./storage/datasets/default/`. The rendering-type predictor persists its model under
`CRAWLEE_RENDERING_TYPE_PREDICTOR_STATE_<id>` in the default key-value store, in the same JSON shape as Crawlee.

## Project layout

- `src/main/java/__PACKAGE_PATH__/Main.java` builds the crawler (`renderingTypeDetectionRatio`, `maxRequestsPerCrawl`).
- `src/main/java/__PACKAGE_PATH__/Routes.java` holds the request handlers; use `ctx.page()` only when
  `ctx.isBrowserAttempt()` is true.

## Docker

```bash
docker build -t __ARTIFACT_ID__ .
docker run --rm -v "$PWD/storage:/data/storage" __ARTIFACT_ID__
```
