# __ARTIFACT_ID__

A minimal [jcrawler](https://github.com/taptech/jcrawler) project: `jcrawler-jsoup` on the classpath and a
runnable `Main` class to fill in.

## Run

```bash
sdk env                          # Java 21 via SDKMAN (.sdkmanrc)
mvn -q compile exec:java         # or ./mvnw if you add the Maven wrapper
```

Results of your crawler land in `./storage/datasets/default/`; the layout and the `CRAWLEE_*` environment
variables (`CRAWLEE_STORAGE_DIR`, `CRAWLEE_PURGE_ON_START`, ...) are the same as in Crawlee.

## Docker

```bash
docker build -t __ARTIFACT_ID__ .
docker run --rm -v "$PWD/storage:/data/storage" __ARTIFACT_ID__
```

The image compiles the project into a single runnable `target/app.jar` (`mvn -q -DskipTests package` does the
same locally) and runs it as a non-root user with storage mounted at `/data/storage`.
