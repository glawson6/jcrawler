# __ARTIFACT_ID__

A [jcrawler](https://github.com/taptech/jcrawler) project built on `JsoupCrawler`, the Java counterpart of
Crawlee's `CheerioCrawler`: plain HTTP requests, HTML parsed with jsoup, no browser. Use it to bootstrap
scrapers of static or server-rendered sites.

## Run

```bash
sdk env                          # Java 21 via SDKMAN (.sdkmanrc)
mvn -q compile exec:java         # or ./mvnw if you add the Maven wrapper
mvn -q compile exec:java -Dexec.args="https://example.com"   # other start URLs
```

Results land in `./storage/datasets/default/` (one pretty-printed JSON file per item); crawler state goes to
`./storage/key_value_stores/default/` and the request queue to `./storage/request_queues/default/`. The
layout is byte-compatible with Crawlee, and the `CRAWLEE_*` environment variables (`CRAWLEE_STORAGE_DIR`,
`CRAWLEE_PURGE_ON_START`, ...) work the same way. Set `CRAWLEE_PURGE_ON_START=0` to resume an interrupted crawl.

## Project layout

- `src/main/java/__PACKAGE_PATH__/Main.java` builds the crawler (start URLs, `maxRequestsPerCrawl`, proxies).
- `src/main/java/__PACKAGE_PATH__/Routes.java` holds the request handlers, one per request label.

## Docker

```bash
docker build -t __ARTIFACT_ID__ .
docker run --rm -v "$PWD/storage:/data/storage" __ARTIFACT_ID__
```

The image compiles the project into a single runnable `target/app.jar` and runs it as a non-root user with
storage mounted at `/data/storage`. `mvn -q -DskipTests package` produces the same jar locally
(`java -jar target/app.jar`).

## Learn more

- Crawlee guides: https://crawlee.dev/js/docs/guides/cheerio-crawler-guide (the concepts map one to one)
- jcrawler sources and docs: `jcrawler-jsoup`, `jcrawler-basic` modules
