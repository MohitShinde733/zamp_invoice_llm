# Production image for Render (and any Docker host).
# Multi-module Maven build (root pom + common + llm_adaptor + invoice_ingestion_service).

FROM maven:3.9.9-eclipse-temurin-17 AS build
WORKDIR /build

# Copy pom files first for better layer caching
COPY pom.xml .
COPY common/pom.xml common/pom.xml
COPY llm_adaptor/pom.xml llm_adaptor/pom.xml
COPY invoice_ingestion_service/pom.xml invoice_ingestion_service/pom.xml

# Pre-fetch dependencies (best effort)
RUN mvn -q -B -DskipTests -pl invoice_ingestion_service -am dependency:go-offline || true

# Copy sources and build
COPY common/src common/src
COPY llm_adaptor/src llm_adaptor/src
COPY invoice_ingestion_service/src invoice_ingestion_service/src
RUN mvn -q -B -DskipTests -pl invoice_ingestion_service -am package \
    && JAR=$(find invoice_ingestion_service/target -maxdepth 1 -type f -name '*.jar' ! -name '*original*' | head -n 1) \
    && cp "$JAR" /build/app.jar

FROM eclipse-temurin:17-jre
WORKDIR /app

RUN apt-get update && apt-get install -y --no-install-recommends \
        curl \
        fontconfig \
        tesseract-ocr \
    && rm -rf /var/lib/apt/lists/* \
    && useradd --system --create-home --uid 10001 app \
    && mkdir -p /app/uploads /app/logs \
    && chown -R app:app /app

COPY --from=build /build/app.jar /app/app.jar
COPY scripts/docker-entrypoint.sh /app/docker-entrypoint.sh
RUN chmod 0755 /app/docker-entrypoint.sh

ENV PORT=8080 \
    APP_STORAGE_BASE_PATH=/app/uploads \
    LOG_PATH=/app/logs \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+UseSerialGC -Djava.awt.headless=true"

USER app
EXPOSE 8080
ENTRYPOINT ["/app/docker-entrypoint.sh"]
