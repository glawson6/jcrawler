# CLAUDE.md — jcrawler

Java 21 port of Crawlee v4 (`/Users/tap/dev/workspaces/productivity/scrapers/crawlee`, master `f22c4e724`).
groupId/package `net.taptech.jcrawler`. Apache-2.0 with NOTICE crediting Apify.

## Build & test

```bash
export JAVA_HOME=/Users/tap/.sdkman/candidates/java/21.0.9-oracle; export PATH="$JAVA_HOME/bin:$PATH"
./mvnw -q install -DskipTests          # add -o (offline) when the TapTech Nexus is unreachable
./mvnw test
./mvnw test -pl :jcrawler-core -Dtest=RequestSpec
./mvnw test -pl :jcrawler-playwright -Pbrowser-tests    # needs: jcrawler install-browsers
./mvnw test -Psmoke-tests                                # crawls a real site
```

## Conventions

- Mirror JaiClaw (`/Users/tap/dev/workspaces/openclaw/jaiclaw`): Spring Boot 4.1.3 BOM, Jackson 3
  (`tools.jackson.core:jackson-databind`, annotations from `com.fasterxml.jackson.annotation`), Spock 2.5 on
  Groovy 5, gmavenplus enabled per module, surefire includes `**/*Spec.java`. Never override Boot-managed versions.
- Explicit types (no `var`), records for values, sealed interfaces for closed unions, builders for option bags
  that validate in `build()`. Unchecked exceptions mirroring Crawlee's error names.
- `@Configuration` + `@Bean` over `@Component`, except Spring Shell command classes which are `@Component`
  under `net.taptech.jcrawler.cli` (JaiClaw's working pattern). `@ConfigurationProperties` records get one
  public constructor.
- Library modules are **Spring-free** and have **no JaiClaw dependency**. Spring appears only in
  `spring/*` and `apps/*`. JaiClaw will consume jcrawler later, not the other way round.
- Every ported class carries a Javadoc line `Ported from packages/<pkg>/src/<file>.ts`. Spock specs live in
  `src/test/groovy`, end in `Spec`, and translate the matching Crawlee `test/**` cases where one exists.
- No license headers, no formatter plugin.

## Architecture rules

- Blocking code on virtual threads. **Cooperative deadlines, never interrupts by default**: a `TimeBudget`
  flows through the context, every framework I/O call bounds itself with `remaining()`, HTTP cancels via the
  JDK `sendAsync` future, overrunning handlers are abandoned (as Crawlee does). `TimeoutPolicy.INTERRUPT` is
  opt-in and never applied to Playwright worker threads.
- Playwright for Java is thread-confined: one platform worker thread per browser owns its `Playwright`,
  `Browser` and pages; all page work runs through `PageLease.run(...)`. Never hold the pool lock while
  calling Playwright.
- No static mutable singletons; `CrawlerScope` is instance-scoped with a replaceable global default.
- On-disk storage layout and `CRAWLEE_*` state keys stay byte-compatible with Crawlee (see the plan).
- Env vars: read `CRAWLEE_*` and `JCRAWLER_*` (the latter wins).
- Logs go to stderr in the CLI so `--output json|ndjson|csv` can be piped from stdout.

## Module map

`core/jcrawler-utils`, `core/jcrawler-core`, `crawlers/jcrawler-{basic,http,jsoup,browser,playwright}`,
`jcrawler-observability`, `jcrawler` (umbrella, pom), `jcrawler-templates`, `spring/jcrawler-spring-boot-{autoconfigure,starter}`,
`apps/jcrawler-cli` (Spring Shell, `-exec` jar, Docker via `-Pdocker` / `-Pdocker-inline`), `jcrawler-examples`.

## Launcher and skill

- `bin/jcrawler` is the launcher to use in examples and docs (resolves the exec jar and Java 21); `bin/install-jcrawler.sh` puts it on PATH.
- The Claude skill pack lives in `skill-pack/` (plugin `jcrawler`, skill `jcrawler`, JBang launcher + MCP server scripts); `skill-pack/install-skill.sh` symlinks it into `~/.claude/skills`.
- User docs: `docs/HOWTO.md` (CLI) and `docs/LIBRARY.md` (library); keep commands there in sync with the CLI.

## Build gotchas

- After editing the root `pom.xml` (or an aggregator pom), reinstall the aggregator POMs before building a single
  module with `-pl`: `./mvnw -o -q install -N` in the root, `core/` and `crawlers/`. Otherwise the module's
  transitive dependencies resolve against a stale parent and vanish ("package ... does not exist").
- Delete `<module>/target/test-classes` before a test run when specs were removed; stale compiled Groovy specs
  still run otherwise.
- Tally surefire results from `target/surefire-reports/TEST-*.xml` rather than trusting `-q` output.
- Parallel work: one Maven module per agent; a helper working on a module someone else builds develops in a
  staging directory and copies files in at the end.
- `goto` is a reserved word in Groovy (and Java); don't use it as a parameter name in specs.
- Playwright 1.65.1 wants Chromium build 1255 (`~/Library/Caches/ms-playwright/chromium-1255`); Playwright for Java downloads
  it on first use, `jcrawler install-browsers` does it explicitly.
