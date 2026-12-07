# jcrawler how-to: using the command line

> **Goal:** from a checkout to your first crawl in under 10 minutes, then know every switch, where the data
> lands, and how to run the same thing in Docker.

jcrawler is a Java 21 port of [Crawlee](https://crawlee.dev) v4. It crawls sites over plain HTTP (jsoup), in a
headless browser (Playwright) or adaptively between the two, stores results in a Crawlee-compatible `./storage`
directory, and ships a Spring Shell command line tool. For using it inside your own Java code see
[LIBRARY.md](LIBRARY.md).

## Pick your path

| If you... | Use | Time to first crawl |
|---|---|---|
| have the repo checked out and Java 21 | `bin/jcrawler` (wrapper around the exec jar) | 2 min after `./mvnw install` |
| want one command on every machine with JBang | `jbang app install` from `jcrawler.java` | 1 min, downloads the jar on first run |
| want nothing installed but Docker | `docker run tooling.taptech.net:5000/jcrawler-cli:latest` (or the locally built `net.taptech.jcrawler/jcrawler-cli`) | 1 min |
| are writing a Java or Spring Boot app | the library, see [LIBRARY.md](LIBRARY.md) | 5 min |
| want Claude to drive crawls | the Claude skill and MCP server in `skill-pack/` | 2 min, see [skill-pack/README.md](../skill-pack/README.md) |

## Prerequisites

- Java 21. With SDKMAN: `sdk install java 21.0.9-oracle` (the repo's `.sdkmanrc` selects it; `sdk env` in the
  repo root activates it).
- Optional: [JBang](https://www.jbang.dev) for the no-build launcher, Docker for the images.
- For `--browser` and `--adaptive` crawls: `jcrawler install-browsers` once (downloads Chromium for the bundled
  Playwright version, roughly 150 MB). Playwright also downloads it on first use if you skip this.

## Build and install

```bash
cd /path/to/jcrawler
export JAVA_HOME=~/.sdkman/candidates/java/21.0.9-oracle; export PATH="$JAVA_HOME/bin:$PATH"
./mvnw -q install -DskipTests          # add -o when the TapTech Nexus is unreachable
bin/jcrawler version                   # jcrawler 0.1.0-SNAPSHOT (Java 21...)
```

The build leaves the runnable jar at `apps/jcrawler-cli/target/jcrawler-cli-0.1.0-SNAPSHOT-exec.jar` and
installs a copy into `~/.m2`. `bin/jcrawler` finds either one (`$JCRAWLER_JAR` overrides; `$JCRAWLER_OPTS` adds
JVM flags). To make the command available everywhere, see [Shell alias and PATH](#shell-alias-and-path).

## Commands

Every example below assumes `jcrawler` is on your PATH; otherwise prefix with `bin/`. Data goes to **stdout**,
logs and the summary go to **stderr**, so output can be piped.

### `version`

```bash
jcrawler version
# jcrawler 0.1.0-SNAPSHOT (Java 21.0.9+7-LTS-338)
```

### `crawl <url>`

Crawls from a start URL, follows links according to a strategy and prints one item per page.

```bash
jcrawler crawl https://crawlee.dev --max-requests 20 --output json > pages.json
jcrawler crawl https://crawlee.dev --include 'https://crawlee.dev/js/**' --fields title,links --output ndjson
jcrawler crawl https://crawlee.dev --selector h1 --fields title --output csv --output-file titles.csv
jcrawler crawl https://crawlee.dev --browser --max-requests 10 --output ndjson      # rendered in Chromium
jcrawler crawl https://crawlee.dev --adaptive --max-requests 10 --output ndjson     # HTTP where possible
jcrawler crawl https://crawlee.dev --engine netty --max-requests 10                 # BoringSSL TLS profile
```

| Switch | Default | Meaning |
|---|---|---|
| `--strategy` | `same-hostname` | `all`, `same-hostname`, `same-domain`, `same-origin` |
| `--max-requests` | `20` | stop after this many requests (`0` = unlimited); in-flight requests still finish |
| `--max-depth` | unlimited | do not follow links deeper than this |
| `--include`, `--exclude` | none | comma-separated URL globs (`https://crawlee.dev/js/**`) |
| `--selector` | none | CSS selector; matching elements' text is collected as `selected` |
| `--fields` | `title,text` | item fields: `title`, `text`, `links`, `html` (plus `url` always) |
| `--output` | `json` | `json` (array), `ndjson` (one object per line), `csv`, `none` |
| `--output-file` | stdout | write the output to a file |
| `--browser` / `--adaptive` | off | render in Playwright / switch between HTTP and browser automatically |
| `--headless` | `true` | run browsers headless (`--headless false` to watch) |
| `--concurrency` | autoscaled | maximum concurrency |
| `--proxy` | none | comma-separated proxy URLs, rotated per session |
| `--respect-robots` | off | honour `robots.txt` |
| `--no-purge` | off | keep existing storage and resume instead of purging on start |
| `--timeout` | defaults | per-request navigation and handler timeout in seconds |
| `--storage-dir` | `./storage` | storage directory (also `CRAWLEE_STORAGE_DIR`) |
| `--dataset` | default | store items in a named dataset |
| `--engine` | `jdk` | HTTP engine: `jdk`, or `netty` (reactor-netty + BoringSSL, see [FINGERPRINT.md](FINGERPRINT.md)) |

The summary on stderr looks like `Crawled 21 pages, 0 failed, 21 items, skipped {limit=1265, filters=882}.`:
`limit` counts links dropped by `--max-requests`, `filters` those dropped by strategy or globs.

### `create <name>` and `templates`

Scaffolds a Maven project from a bundled template, the equivalent of `npx crawlee create`.

```bash
jcrawler templates
# jsoup        JsoupCrawler project (Crawlee's cheerio template): router with a default and a DETAIL handler, Dockerfile
# playwright   PlaywrightCrawler project ...
# adaptive     AdaptivePlaywrightCrawler project ...
# empty        Minimal Maven project ...
jcrawler create my-crawler --template jsoup --group-id com.example
cd my-crawler && mvn -q compile exec:java
```

Options: `--template` (default `jsoup`), `--group-id` (default `com.example`), `--package` (default
`<group-id>.<name>`), `--dir` (default `./<name>`). Each template has a README, a `Dockerfile` and a `Routes`
class with a default and a `DETAIL` handler.

### `run`

Runs the project in the current directory with Maven (`./mvnw` when present, else `mvn`), the equivalent of
`npm start`:

```bash
jcrawler run                 # mvn -q compile exec:java
jcrawler run --no-purge      # sets CRAWLEE_PURGE_ON_START=0 so the previous queue is resumed
jcrawler run --class com.example.Other --dir ../other-project
```

### `storage ls | export | purge`

```bash
jcrawler storage ls
# Storage: /work/storage
# datasets:
#   default                  15 items, modified 2026-12-01T13:10:40.076Z
# key_value_stores:
#   default                  2 keys, ...
# request_queues:
#   default                  15/22 handled, ...
jcrawler storage export --format csv --out items.csv          # --dataset <name>, --format json|ndjson|csv
jcrawler storage purge                                        # default dataset, queue and key-value store
jcrawler storage purge --all                                  # also drops named storages
```

All three accept `--storage-dir`.

### `install-browsers`

```bash
jcrawler install-browsers                       # all Playwright browsers for the bundled version
jcrawler install-browsers --browser chromium    # one browser; --with-deps on Linux installs OS packages
```

Honours `CRAWLEE_SKIP_BROWSER_INSTALL=1` unless `--force` is given.

### Interactive shell

`jcrawler` with no arguments opens the Spring Shell; `help`, `help crawl` and tab completion work there.

## Configuration

jcrawler reads Crawlee's environment variables and its own (`JCRAWLER_*` wins when both are set), then
`jcrawler.json` or `crawlee.json` in the working directory.

| Variable | Default | Effect |
|---|---|---|
| `CRAWLEE_STORAGE_DIR` | `./storage` | where datasets, key-value stores and request queues live |
| `CRAWLEE_PURGE_ON_START` | `1` | purge the default storages when a crawler starts (`0` to resume) |
| `CRAWLEE_PERSIST_STORAGE` | `1` | `0` keeps everything in memory |
| `CRAWLEE_HEADLESS` | `1` | headless browsers |
| `CRAWLEE_MEMORY_MBYTES` | detected | memory budget for autoscaling |
| `CRAWLEE_AVAILABLE_MEMORY_RATIO` | `0.25` | share of system memory the crawler may use |
| `CRAWLEE_INTERNAL_TIMEOUT` | computed | internal per-request timeout, see [THREADING.md](THREADING.md) |
| `CRAWLEE_LOG_LEVEL`, `CRAWLEE_VERBOSE_LOG` | `INFO`, `0` | logging |
| `CRAWLEE_DEFAULT_BROWSER_PATH`, `CRAWLEE_CHROME_EXECUTABLE_PATH` | none | browser executables |
| `CRAWLEE_DISABLE_BROWSER_SANDBOX` | `0` | pass `--no-sandbox` to Chromium (containers running as root) |
| `CRAWLEE_CONTAINERIZED` | detected | container-aware memory probing |

### Storage layout

The layout is byte-compatible with Crawlee v4, so a crawl started with jcrawler can be resumed by Crawlee and
vice versa:

```
storage/
├── datasets/default/__metadata__.json, 000000001.json, 000000002.json, ...
├── key_value_stores/default/__metadata__.json, <KEY>, <KEY>.__metadata__.json, ...
└── request_queues/default/__metadata__.json, <sha256(uniqueKey) 15 hex>.json, ...
```

Crawler state (`CRAWLEE_CRAWLER_STATISTICS_<id>`, `CRAWLEE_SESSION_POOL_STATE_<id>`, `CRAWLEE_STATE_<id>`,
the adaptive predictor's `CRAWLEE_RENDERING_TYPE_PREDICTOR_STATE_<id>`) lives in the default key-value store.
Interrupt a crawl with Ctrl-C, then run it again with `--no-purge` (or `CRAWLEE_PURGE_ON_START=0`) to continue
where it stopped.

## Docker

Two Maven profiles build the same image contract (non-root user, jar at `/opt/jcrawler/jcrawler-cli.jar`,
`WORKDIR /data`, `VOLUME /data`, `ENTRYPOINT ["java","-jar",...]` with no `CMD`, so every CLI switch passes
through):

```bash
./mvnw -q package -pl :jcrawler-cli -Pdocker -DskipTests                                     # slim, Dockerfile
./mvnw -q package -pl :jcrawler-cli -Pdocker -Djcrawler.docker.variant=browser -DskipTests   # Playwright base image
./mvnw -q k8s:build -pl :jcrawler-cli -Pdocker-inline -DskipTests                            # JKube, no Dockerfile
IMG=net.taptech.jcrawler/jcrawler-cli:0.1.0-SNAPSHOT
docker run --rm $IMG version
docker run --rm -v "$PWD/storage:/data/storage" $IMG crawl https://crawlee.dev --max-requests 20 --output ndjson > out.ndjson
docker run --rm -v "$PWD/storage:/data/storage" $IMG-browser crawl https://crawlee.dev --browser --max-requests 10
docker run --rm -it $IMG                                                                     # interactive shell
scripts/docker-smoke.sh                                                                      # builds both paths and diffs their contracts
```

Logs go to the container's stderr, so `docker run ... | head` only sees data. `--output-file` paths resolve under
`/data`.

## Publishing to TapTech (maintainers)

`scripts/deploy-nexus.sh` uploads every module (jars, sources, javadoc, poms, BOM) to the TapTech Nexus
(`maven-snapshots` for `-SNAPSHOT` versions, `maven-releases` otherwise) and pushes the CLI images to
`tooling.taptech.net:5000/jcrawler-cli` (`<version>`, `latest`, plus a date tag for snapshots, and the same with
the `-browser` suffix). Credentials come from 1Password at run time, nothing secret is stored in the repo:

```bash
scripts/deploy-nexus.sh                 # asks for confirmation; both Maven and Docker
scripts/deploy-nexus.sh --skip-docker   # Maven only
scripts/deploy-nexus.sh --skip-maven    # Docker only (images must be built first, see Docker above)
```

The script re-executes itself under `op run --env-file=scripts/deploy-nexus.env.tpl`, which resolves
`op://TapTech-Security/Tooling TapTech Server/{username,credential}` (Nexus) and
`op://taptech-mgmt/registry-push/{username,password}` (registry). Maven reads them through the `${env.*}`
placeholders in `scripts/maven-settings-op.xml`; `docker login` takes the password on stdin and logs out at the
end. Consumers then need only the public repository `https://tooling.taptech.net/repository/maven-public/`
(already in the templates' poms) or `docker pull tooling.taptech.net:5000/jcrawler-cli:latest`.

## Shell alias and PATH

### `bin/jcrawler` (recommended, macOS and Linux)

```bash
bin/install-jcrawler.sh                 # symlinks into ~/.local/bin (or /usr/local/bin when writable), else adds an alias
bin/install-jcrawler.sh --alias-only    # only: alias jcrawler="/path/to/jcrawler/bin/jcrawler" in ~/.zshrc and ~/.bashrc
bin/install-jcrawler.sh --path-only     # only the symlink
bin/install-jcrawler.sh --uninstall
```

Doing it by hand:

```bash
# zsh (macOS default) or bash: one of
echo 'alias jcrawler="/path/to/jcrawler/bin/jcrawler"' >> ~/.zshrc      # or ~/.bashrc on Linux
ln -s /path/to/jcrawler/bin/jcrawler ~/.local/bin/jcrawler               # make sure ~/.local/bin is on PATH
sudo ln -s /path/to/jcrawler/bin/jcrawler /usr/local/bin/jcrawler        # system-wide
```

The wrapper picks Java from `$JAVA_HOME`, then SDKMAN's current candidate, then `java` on PATH, and refuses
anything older than 21. Set `JCRAWLER_OPTS="-Xmx2g"` for JVM flags.

### JBang

```bash
jbang app install --name jcrawler /path/to/jcrawler/jcrawler.java   # creates ~/.jbang/bin/jcrawler
jbang app install jcrawler@/path/to/jcrawler                        # same, via jbang-catalog.json
jbang /path/to/jcrawler/jcrawler.java version                        # one-off
```

The launcher resolves `net.taptech.jcrawler:jcrawler-cli` from `~/.m2` first, then the TapTech Nexus and Maven
Central, so a SNAPSHOT works right after `./mvnw install`.

### Docker alias

```bash
alias jcrawler='docker run --rm -it -v "$PWD/storage:/data/storage" net.taptech.jcrawler/jcrawler-cli:0.1.0-SNAPSHOT'
```

## Claude skill and MCP server

`skill-pack/` contains a Claude Code skill (installable with `skill-pack/install-skill.sh`, which symlinks it
into `~/.claude/skills/jcrawler`) and a JBang MCP server exposing `jcrawler_crawl`, `jcrawler_storage_list`,
`jcrawler_storage_export` and `jcrawler_version` to Claude Desktop. See
[skill-pack/README.md](../skill-pack/README.md).

## Top first-time failures

1. **`Java 21 or newer is required`** from `bin/jcrawler`: `sdk use java 21.0.9-oracle` or set `JAVA_HOME`.
2. **`no CLI jar found`**: run `./mvnw -q install -DskipTests` first, or set `JCRAWLER_JAR`.
3. **Browser crawls fail with `Executable doesn't exist`**: run `jcrawler install-browsers` (Playwright 1.65.1
   needs Chromium build 1255).
4. **Maven cannot reach `tooling.taptech.net`**: build offline with `./mvnw -o ...`; everything needed is cached
   after the first successful build.
5. **JSON output is mixed with log lines**: you redirected stderr into stdout (`2>&1`). Keep them apart or add
   `--output-file`.
6. **`Unknown HTTP engine 'netty'`**: the jar was built before the engine module existed; rebuild with
   `./mvnw -q install -pl :jcrawler,:jcrawler-cli -DskipTests`.
7. **Nothing is crawled on the second run**: the queue was already handled; purge it (`storage purge`) or drop
   `--no-purge`.

## Where to next

- [LIBRARY.md](LIBRARY.md): jcrawler in your own Java or Spring Boot project.
- [ARCHITECTURE.md](ARCHITECTURE.md), [THREADING.md](THREADING.md): how it works, timeouts and browser threads.
- [PARITY.md](PARITY.md): what matches Crawlee and what differs; [FINGERPRINT.md](FINGERPRINT.md): the TLS engines.
