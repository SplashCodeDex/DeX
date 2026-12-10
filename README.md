# DeX

DeX is a local-first, cross-platform continuity app connecting **Windows, macOS, and Android** with fast HTTP/3 QUIC transfers, LocalSend v2 interoperability, two-way clipboard sync with privacy guards, Handoff, phone notifications & media controls, view-only screen mirroring, Camera Roll / Auto Photo Backup, and optional E2EE cloud relay & sync.

## Architecture & Modules

- **[`composeApp/`](composeApp/)** — Desktop floating glass dock app (**Kotlin + Compose Multiplatform**, Windows & macOS).
- **[`core/`](core/)** — Shared Kotlin Multiplatform modules (`protocol`, `domain`, `data`, `sync`, `network`, `designsystem`) including `hello-caps` negotiation, central `FeatureGate` (`Free` \$0 / `Pro` \$29 one-time), and continuity services.
- **[`DeX/`](DeX/)** — Standalone **Android** companion Gradle project (Play-Store-safe by construction; see [`docs/ROADMAP.md`](docs/ROADMAP.md)).
- **[`native/`](native/)** — Native performance workspace:
  - [`native/dex-quic/`](native/dex-quic/) — Unified Rust `quinn`/`h3`/`rustls` HTTP/3 transport + SHA-256 TOFU pinning (`libdex_quic.so`, `dex_quic.dll`, `libdex_quic.dylib`).
  - [`native/dex-media/`](native/dex-media/) — Rust BLAKE3 hashing, H.264/HEVC NAL framing, adaptive jitter pacer, and zero-copy MP4 muxer.
  - [`native/dex-store/`](native/dex-store/) — Rust AEAD-encrypted WAL & FTS5 search store.
  - [`native/dex-win-bridge/`](native/dex-win-bridge/) — Windows Win32/WinRT native bridge (clipboard privacy, SMTC, rotating BLE beacon, Graphics Capture, Connection Doctor, battery).
  - [`native/dex-mac-bridge/`](native/dex-mac-bridge/) — macOS Swift `.dylib` bridge (`Package.swift`, validated on `macos-14` CI).
- **[`DeXShareTarget/`](DeXShareTarget/)** — Native Rust `windows-rs` Windows MSIX Share Target shim.
- **[`server/rust/`](server/rust/)** — Rust `axum`/`tokio` Cloud Relay, E2EE Offline Mailbox, Punch Rendezvous, Roster Presence, and HLC Sync host (`dex-server`).
- **[`website/`](website/)** — Astro landing, pricing, and download pages aligned with [`docs/ROADMAP.md`](docs/ROADMAP.md).
- **[`docs/`](docs/)** — [`ROADMAP.md`](docs/ROADMAP.md), [`IMPLEMENTATION_PLAN.md`](docs/IMPLEMENTATION_PLAN.md), [`ARCHITECTURE.md`](docs/ARCHITECTURE.md), [`PROTOCOL.md`](docs/PROTOCOL.md), and [`FEATURES.md`](FEATURES.md).

## Desktop & Shared Core

```bash
# Build & run desktop app
sh ./gradlew :composeApp:desktopJar
sh ./gradlew :composeApp:run

# Run shared core & desktop test suites
sh ./gradlew :core:data:desktopTest :core:designsystem:desktopTest :core:network:desktopTest :core:protocol:desktopTest :core:domain:desktopTest :core:sync:desktopTest --console=plain
sh ./gradlew :composeApp:desktopTest --console=plain
sh ./gradlew spotlessCheck --no-configuration-cache --console=plain

# Package desktop installers
sh ./gradlew :composeApp:createDistributable   # runnable app
sh ./gradlew :composeApp:packageMsi            # Windows installer
sh ./gradlew :composeApp:packageDmg            # macOS disk image
```

## Native Rust & Swift Crates

```bash
# Rust workspace (dex-media, dex-store, dex-win-bridge)
(cd native && cargo fmt --check && cargo clippy --workspace --all-targets -- -D warnings && cargo test --workspace)

# Standalone HTTP/3 QUIC engine (desktop + Android lean client)
(cd native/dex-quic && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test && cargo clippy --no-default-features --all-targets -- -D warnings && cargo test --no-default-features)

# Cloud server & Windows Share Target
(cd server/rust && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test)
(cd DeXShareTarget && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test)

# macOS Swift bridge (macOS 13+)
(cd native/dex-mac-bridge && swift build && swift test)
```

## Android App & Play Store Pre-Flight

The Android companion app is a **separate standalone project** in [`DeX/`](DeX/) (requires `ANDROID_HOME` and Android NDK r28+ for `libdex_quic.so` 16 KB page alignment):

```bash
# Build 16 KB-aligned Android libdex_quic.so (requires NDK r28+ & cargo-ndk)
bash scripts/build-android-quic.sh

# Build & test Android app
(cd DeX && sh ./gradlew :app:assembleDebug :app:testDebugUnitTest --console=plain)

# Run Google Play pre-submission audit (banned permissions, 16 KB ELF alignment, disclosures)
bash scripts/play_preflight.sh --apk DeX/app/build/outputs/apk/debug/app-debug.apk
# Or locally without NDK built:
bash scripts/play_preflight.sh --allow-missing-native
```

## Website

```bash
(cd website && npm ci && npm run check && npm run build)
```

## Legacy Implementation

The retired WPF / C# / PowerShell implementation lives (read-only) in [`Archived_Legacy_WPF/`](Archived_Legacy_WPF/) — do not modify, delete, or restore it.
