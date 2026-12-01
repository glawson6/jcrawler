# Multi-stage build: compile and shade the project with Maven, then run it on the Playwright image that ships the
# browsers matching Playwright for Java 1.65.1.
# Build:  docker build -t __ARTIFACT_ID__ .
# Run:    docker run --rm -v "$PWD/storage:/data/storage" __ARTIFACT_ID__

FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build
COPY pom.xml ./
RUN mvn -q -B -DskipTests dependency:go-offline || true
COPY src ./src
RUN mvn -q -B -DskipTests package

FROM mcr.microsoft.com/playwright/java:v1.65.1-noble
RUN mkdir -p /opt/app /data/storage && chown -R pwuser:pwuser /opt/app /data
COPY --from=builder /build/target/app.jar /opt/app/app.jar

ENV CRAWLEE_STORAGE_DIR=/data/storage \
    CRAWLEE_HEADLESS=1 \
    CRAWLEE_CONTAINERIZED=1 \
    PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 \
    JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75

USER pwuser
VOLUME /data
WORKDIR /data
ENTRYPOINT ["java", "-jar", "/opt/app/app.jar"]
