# syntax=docker/dockerfile:1

FROM rust:1-alpine AS build

WORKDIR /build
COPY web-rust/Cargo.toml ./Cargo.toml
COPY web-rust/src ./src
COPY web-rust/tests ./tests

# Enforce zero compiler warnings and pass full unit + OWASP Top 10 test suite before packaging.
ENV RUSTFLAGS="-D warnings"
RUN cargo test --offline \
    && cargo build --release --offline

FROM alpine:latest AS runtime

RUN apk upgrade --no-cache \
    && addgroup -g 10001 -S appgroup \
    && adduser -u 10001 -S -G appgroup -H -s /sbin/nologin appuser

WORKDIR /app

COPY --from=build /build/target/release/web-rust /app/web-rust
COPY web-angular/src/assets/data/verbos_relacionados.tsv /app/data/verbos_relacionados.tsv
COPY formas_verbais_es_gl_completo.txt /app/data/alineaciones_completas.tsv

RUN chown -R root:appgroup /app \
    && chmod -R a-w /app \
    && chmod 550 /app /app/data /app/web-rust \
    && chmod 440 /app/data/verbos_relacionados.tsv /app/data/alineaciones_completas.tsv

ENV HOST="0.0.0.0" \
    PORT="8085" \
    CORPUS_DATA_DIR="/app/data" \
    RATE_LIMIT_PER_MIN="180" \
    ENABLE_HSTS="false"

USER 10001:10001
EXPOSE 8085

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
    CMD ["/app/web-rust", "--healthcheck"]

ENTRYPOINT ["/app/web-rust"]
