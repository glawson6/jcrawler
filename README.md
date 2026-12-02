# jcrawler

A Java 21 port of [Crawlee](https://github.com/apify/crawlee) (v4): a web crawling and scraping library
with a single interface for HTTP, jsoup and headless-browser (Playwright) crawling, persistent request
queues, pluggable storage, autoscaling, session and proxy management, and a Spring Shell command-line tool.

Licensed under the Apache License 2.0. See `NOTICE` for attribution.

## Modules

| Artifact (`net.taptech.jcrawler`) | Purpose |
|---|---|
| `jcrawler-utils` | URL/glob helpers, HTML to text, social handles, robots.txt, sitemaps |
| `jcrawler-core` | Request, RequestQueue, Dataset, KeyValueStore, storage backends, configuration, HTTP client |
| `jcrawler-basic` | `BasicCrawler`, router, sessions, autoscaling, statistics |
| `jcrawler-http` | `HttpCrawler`, DOM crawler SPI, file download |
| `jcrawler-jsoup` | `JsoupCrawler` (Cheerio equivalent) |
| `jcrawler-browser` | Browser pool abstractions and `BrowserCrawler` |
| `jcrawler-playwright` | `PlaywrightCrawler`, page utilities, `AdaptivePlaywrightCrawler` |
| `jcrawler-observability` | Micrometer Observation instrumentation |
| `jcrawler` | Umbrella (all of the above) |
| `jcrawler-spring-boot-starter` | Spring Boot auto-configuration |
| `jcrawler-cli` | Spring Shell CLI: `create`, `run`, `crawl`, `install-browsers`, `storage` |

## Documentation

- [docs/HOWTO.md](docs/HOWTO.md): the command line, configuration, storage, Docker, shell aliases.
- [docs/LIBRARY.md](docs/LIBRARY.md): jcrawler as a library in Java and Spring Boot projects.
- [skill-pack/README.md](skill-pack/README.md): the Claude skill and MCP server (Claude Code and Claude Desktop).
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md), [docs/THREADING.md](docs/THREADING.md), [docs/PARITY.md](docs/PARITY.md), [docs/FINGERPRINT.md](docs/FINGERPRINT.md).

## Build

```bash
export JAVA_HOME=/Users/tap/.sdkman/candidates/java/21.0.9-oracle; export PATH="$JAVA_HOME/bin:$PATH"
./mvnw -q install -DskipTests
./mvnw test
```

## Library quick start

```java
JsoupCrawler crawler = new JsoupCrawler(JsoupCrawler.optionsBuilder()
        .maxRequestsPerCrawl(20L)
        .requestHandler(ctx -> {
            ctx.pushData(Map.of("url", ctx.request().url(), "title", ctx.title()));
            ctx.enqueueLinks();                       // same hostname by default
        })
        .build());
crawler.run(List.of("https://crawlee.dev"));       // results in ./storage/datasets/default/
```

Or as data, through the facade used by the CLI and the Spring Boot starter:

```java
CrawlResult result = Crawl.of(CrawlRequest.builder("https://crawlee.dev").maxRequests(20L).build()).run();
```

## CLI

```bash
bin/install-jcrawler.sh          # puts `jcrawler` on your PATH (or adds an alias); see docs/HOWTO.md
jcrawler version
CLI=apps/jcrawler-cli/target/jcrawler-cli-0.1.0-SNAPSHOT-exec.jar
java -jar $CLI version
java -jar $CLI crawl https://crawlee.dev --max-requests 20 --output json      # data on stdout, logs on stderr
java -jar $CLI crawl https://crawlee.dev --include 'https://crawlee.dev/js/**' --fields title,links --output ndjson --output-file out.ndjson
java -jar $CLI create my-crawler --template jsoup --group-id com.example      # then: cd my-crawler && mvn -q compile exec:java
java -jar $CLI storage ls
java -jar $CLI storage export --format csv --out items.csv
java -jar $CLI install-browsers                                               # for --browser / --adaptive crawls
java -jar $CLI crawl https://crawlee.dev --browser --max-requests 10 --output ndjson
java -jar $CLI crawl https://crawlee.dev --adaptive --max-requests 10 --output ndjson
java -jar $CLI                                                                # interactive shell
jbang jcrawler.java version
```

`crawl` switches: `--strategy all|same-hostname|same-domain|same-origin`, `--max-requests`, `--max-depth`, `--include`, `--exclude`,
`--selector`, `--fields title,text,links,html`, `--output json|ndjson|csv|none`, `--output-file`, `--browser`, `--adaptive`,
`--concurrency`, `--proxy`, `--respect-robots`, `--no-purge`, `--headless`, `--timeout`, `--storage-dir`, `--dataset`,
`--engine jdk|netty` (the netty engine uses BoringSSL with a Chrome-shaped TLS handshake, see `docs/FINGERPRINT.md`).

Configuration comes from `CRAWLEE_*` / `JCRAWLER_*` environment variables and `jcrawler.json`/`crawlee.json` in the
working directory, exactly as in Crawlee (storage dir, purge on start, headless, memory, timeouts).

## Spring Boot

Add `net.taptech.jcrawler:jcrawler-spring-boot-starter`; `jcrawler.*` properties (storage-dir, persist-storage,
purge-on-start, headless, proxy-urls, ...) configure beans for `Configuration`, `StorageBackend`, `CrawlerScope`,
`HttpClient`, `ProxyConfiguration` and `CrawlerFactory`.

### Docker

Two build paths produce the same image contract (non-root user, jar at `/opt/jcrawler`, `/data` volume,
`ENTRYPOINT` with no `CMD` so every CLI switch passes through verbatim, logs on stderr):

```bash
./mvnw package -pl :jcrawler-cli -am -Pdocker -DskipTests                                     # Dockerfile, native arch
./mvnw package -pl :jcrawler-cli -am -Pdocker -Djcrawler.docker.variant=browser -DskipTests   # Playwright base image
./mvnw k8s:build -pl :jcrawler-cli -Pdocker-inline -DskipTests                                # JKube, no Dockerfile
docker run --rm -v "$PWD/storage:/data/storage" net.taptech.jcrawler/jcrawler-cli:0.1.0-SNAPSHOT crawl https://crawlee.dev --max-requests 20
```

## Status

Phases 0–6 complete: utils, core, basic, HTTP and jsoup crawlers, browser pool and Playwright crawler with page
utilities, adaptive crawler, CLI, templates (jsoup, playwright, adaptive, empty), Boot starter, Micrometer
observability and Docker images. Browser-backed specs run with `./mvnw test -pl :jcrawler-playwright -Pbrowser-tests`.
The optional reactor-netty + BoringSSL HTTP engine (`jcrawler-http-reactor-netty`) passed its fingerprint gate and is selectable with `--engine netty` or `jcrawler.http.engine=netty`. See `docs/ARCHITECTURE.md`, `docs/THREADING.md`, `docs/PARITY.md` and `CLAUDE.md`.
