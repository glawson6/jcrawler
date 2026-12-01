# jcrawler CLI image.
#
# Build context is the repository root (see the `docker` Maven profile in apps/jcrawler-cli/pom.xml):
#   ./mvnw package -pl :jcrawler-cli -am -Pdocker -DskipTests                                   # slim
#   ./mvnw package -pl :jcrawler-cli -am -Pdocker -Djcrawler.docker.variant=browser -DskipTests # Playwright base
#
# Run with the same switches as the exec jar; every argument goes straight to Spring Shell:
#   docker run --rm -v "$PWD/storage:/data/storage" net.taptech.jcrawler/jcrawler-cli:0.1.0-SNAPSHOT crawl https://crawlee.dev --max-requests 20
#   docker run --rm -it net.taptech.jcrawler/jcrawler-cli:0.1.0-SNAPSHOT            # interactive shell
ARG BASE_IMAGE=eclipse-temurin:21-jre
FROM ${BASE_IMAGE}

ARG CLI_JAR
ARG RUN_USER=jcrawler

# Non-root user. The Playwright base image already ships `pwuser`; the slim image gets `jcrawler`.
RUN if id -u pwuser >/dev/null 2>&1; then echo "using pwuser"; else \
        groupadd -r jcrawler && useradd -r -g jcrawler -m -d /home/jcrawler -s /bin/bash jcrawler; fi && \
    mkdir -p /opt/jcrawler /data/storage && \
    chown -R "$(id -u pwuser >/dev/null 2>&1 && echo pwuser || echo jcrawler)" /opt/jcrawler /data

COPY ${CLI_JAR} /opt/jcrawler/jcrawler-cli.jar

ENV CRAWLEE_STORAGE_DIR=/data/storage \
    CRAWLEE_HEADLESS=1 \
    CRAWLEE_CONTAINERIZED=1 \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"

VOLUME ["/data"]
WORKDIR /data

# RUN_USER is pwuser on the Playwright image, jcrawler otherwise (set by the Maven profile).
USER ${RUN_USER}
ENTRYPOINT ["java", "-jar", "/opt/jcrawler/jcrawler-cli.jar"]
