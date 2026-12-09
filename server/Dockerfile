# DeX relay/sync server (plan 032 — pure Rust binary).
# Source checkout: docker build --target runtime -t dex-server -f server/Dockerfile .
# CI-tested binary: docker build --target prebuilt -t dex-server -f server/Dockerfile .

FROM rust:1-bookworm AS builder
WORKDIR /workspace/server/rust
COPY server/rust/Cargo.toml server/rust/Cargo.lock* ./
COPY server/rust/src ./src
RUN cargo build --release --bin dex-server

# Minimal non-root runtime matching CI ubuntu-24.04 glibc ABI (and forward-compatible with bookworm source builds).
FROM ubuntu:24.04 AS runtime-base
RUN apt-get update && apt-get install -y --no-install-recommends ca-certificates curl \
    && rm -rf /var/lib/apt/lists/* \
    && groupadd --system dex && useradd --system --gid dex dex \
    && mkdir -p /var/lib/dex && chown -R dex:dex /var/lib/dex
USER dex
WORKDIR /app
ENV DEX_PORT=8443
ENV DEX_DATA_DIR=/var/lib/dex
EXPOSE 8443
HEALTHCHECK --interval=30s --timeout=5s --retries=3 \
  CMD curl -fsS "http://127.0.0.1:${DEX_PORT}/healthz" >/dev/null || exit 1
ENTRYPOINT ["/app/dex-server"]

# BuildKit skips the builder stage when deploying the CI-tested binary.
FROM runtime-base AS prebuilt
COPY server/rust/target/release/dex-server /app/dex-server

# Default target builds from source for manual VPS checkouts.
FROM runtime-base AS runtime
COPY --from=builder /workspace/server/rust/target/release/dex-server /app/dex-server
