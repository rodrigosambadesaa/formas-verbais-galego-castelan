# syntax=docker/dockerfile:1

FROM eclipse-temurin:21-jdk-alpine AS build

# CVE-2026-114938 (Java4Shell) defense-in-depth mitigation during build & test.
ENV JAVA_TOOL_OPTIONS="-XX:-UseBASE64Intrinsics"

WORKDIR /build
COPY web-java/src ./src

RUN mkdir -p /build/classes /build/test-classes \
    && find /build/src/main/java -name '*.java' > /tmp/main-sources.txt \
    && javac --release 21 -Xlint:all -Werror -encoding UTF-8 -d /build/classes @/tmp/main-sources.txt \
    && cp -r /build/src/main/resources/* /build/classes/ \
    && find /build/src/test/java -name '*.java' > /tmp/test-sources.txt \
    && javac --release 21 -Xlint:all -Werror -encoding UTF-8 -cp /build/classes -d /build/test-classes @/tmp/test-sources.txt \
    && java -cp /build/classes:/build/test-classes com.rodrigosambade.formasverbais.web.WebJavaTestSuite \
    && jar --create --file /build/web-java.jar \
        --main-class com.rodrigosambade.formasverbais.web.Main \
        -C /build/classes .

FROM eclipse-temurin:21-jre-alpine AS runtime

# Patch Alpine base OS packages and create dedicated unprivileged runtime user.
RUN apk upgrade --no-cache \
    && addgroup -g 10001 -S appgroup \
    && adduser -u 10001 -S -G appgroup -H -s /sbin/nologin appuser

WORKDIR /app

COPY --from=build /build/web-java.jar /app/web-java.jar
COPY web-angular/src/assets/data/verbos_relacionados.tsv /app/data/verbos_relacionados.tsv
COPY formas_verbais_es_gl_completo.txt /app/data/alineaciones_completas.tsv

RUN chown -R root:appgroup /app \
    && chmod -R a-w /app \
    && chmod 550 /app /app/data \
    && chmod 440 /app/web-java.jar /app/data/verbos_relacionados.tsv /app/data/alineaciones_completas.tsv

ENV JAVA_TOOL_OPTIONS="-XX:-UseBASE64Intrinsics -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom" \
    HOST="0.0.0.0" \
    PORT="8084" \
    CORPUS_DATA_DIR="/app/data" \
    RATE_LIMIT_PER_MIN="180" \
    ENABLE_HSTS="false"

USER 10001:10001
EXPOSE 8084

HEALTHCHECK --interval=30s --timeout=5s --start-period=15s --retries=3 \
    CMD wget -qO- http://127.0.0.1:8084/health >/dev/null || exit 1

ENTRYPOINT ["java", "-jar", "/app/web-java.jar"]
