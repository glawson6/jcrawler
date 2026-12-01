# Multi-stage build: compile and shade the project with Maven, then run it on a slim JRE.
# Build:  docker build -t __ARTIFACT_ID__ .
# Run:    docker run --rm -v "$PWD/storage:/data/storage" __ARTIFACT_ID__

FROM maven:3.9-eclipse-temurin-21 AS builder
WORKDIR /build

# Resolve dependencies first so source changes reuse the cached layer.
COPY pom.xml ./
RUN mvn -q -B -DskipTests dependency:go-offline || true

COPY src ./src
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre
RUN useradd --system --create-home --uid 10001 crawler \
    && mkdir -p /opt/app /data/storage \
    && chown -R crawler:crawler /opt/app /data

COPY --from=builder /build/target/app.jar /opt/app/app.jar

ENV CRAWLEE_STORAGE_DIR=/data/storage \
    CRAWLEE_CONTAINERIZED=1 \
    JAVA_TOOL_OPTIONS=-XX:MaxRAMPercentage=75

USER crawler
VOLUME /data
WORKDIR /data

# Arguments are passed to Main (start URLs).
ENTRYPOINT ["java", "-jar", "/opt/app/app.jar"]
