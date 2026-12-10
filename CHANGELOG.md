# Changelog
## [Unreleased]
### Added
- **[minor] Shared Waves 1–2 continuity core, native Rust workspace, macOS Swift bridge, Rust cloud mailbox/roster & Play Store pre-flight (`core/*`, `native/*`, `server/rust/`, `website/`, `scripts/play_preflight.sh`, `.github/workflows/validate.yml`, `docs/`)**:
  - **Wire Protocol & Capability Negotiation (`core/protocol`)**: Added `hello-caps` negotiation (`Capabilities`, 15 capability flags), typed `ProtocolPayloads`, 18 roadmap `MessageTypes` / `FieldNames` (`clipboard-push` v2, `handoff-open`, `notif-*`, `proximity-state`, `photos-*`, `media-*`, `play-on-phone-*`, extended `telemetry` and `mirror-config`), and `ProtocolGoldenFixtureTest` golden-fixture verification (`22` desktop tests).
  - **Central Policy & Domain Use Cases (`core/domain`)**: Added `FeatureGate` (`FREE` vs `PRO` matching `docs/ROADMAP.md` Section 4), `CapabilityRegistry`, `ConnectionDoctorEngine`, `OfflineQueueEngine` (dual CONTROL/DATA lanes, expiry, file-integrity check), `ClipboardHistoryEngine` / `ClipboardPrivacyPolicy` / `OtpDetector` / `SmartContextChipParser`, `TimelineAggregator`, `HandoffParser` (`http`/`https`/`geo` scheme allowlist), `BatteryAlertEngine`, `NotificationMirrorEngine`, `PhotoBackupPlanner`, and `PlayOnPhoneRouter` (`95` desktop tests).
  - **Data Stores & Native Bridge Facade (`core/data`)**: Added DataStore persistence (`BatteryAlertPrefsStore`, `ClipboardHistoryDataStore`, `DataStoreEntitlementStorage`, `DataStoreOfflineQueueStorage`, `DataStorePhotoBackupIndexStorage`, `HandoffHistoryStore`, `NotificationPrefsStore`), `RotatingBleBeacon` HMAC-SHA256 UUID derivation, and `NativeBridgeBindings` with graceful JVM/Android fallbacks (`49` desktop tests).
  - **Network Services & Trust-Gated Routing (`core/network`)**: Added `BatteryMonitorService`, `ClipboardHubService`, `ConnectionDoctorService`, `HandoffService`, `MediaContinuityService`, `MultiDevicePolicy` (PC-to-PC and Phone-to-Phone parity), `NotificationMirrorService`, `OfflineQueueCoordinator`, `PhotoBackupService`, `PhotoGalleryService`, `MediaStreamRegistry` / `MediaStreamRoutes` (authenticated RFC 9110 byte-range media streaming), and strictly trust-gated Wave 1–2 `/ws` handlers in `WebSocketRoutes.kt` and `MessageHandler.kt`.
  - **Native Rust Workspace & macOS Swift Bridge (`native/`, `.github/workflows/validate.yml`)**: Created the `native/Cargo.toml` workspace (`dex-media` BLAKE3 hashing / H.264+HEVC NAL packetizer & jitter pacer / zero-copy MP4 muxer; `dex-store` AEAD WAL & FTS5 search store; `dex-win-bridge` Win32/WinRT clipboard privacy, SMTC, rotating BLE beacon, Graphics Capture, Connection Doctor, and battery probes — `34` workspace tests), extended `native/dex-quic` with `stream_codec` byte-range and thumbnail/media streaming (`9` default / `5` `--no-default-features` tests), and added the `native/dex-mac-bridge` Swift package (`DexMacBridge` + `DexMacBridgeTests`). Wired `native/` workspace checks, `validate-mac-bridge` (`macos-14`), and `scripts/play_preflight.sh` into `.github/workflows/validate.yml`.
  - **Rust Cloud Server (`server/rust/`)**: Added E2EE offline mailbox queuing (`/mailbox/v1/*`), multi-device roster presence (`/roster/v1/*`), and `ServerEntitlementPolicy` Pro gating (`26` unit + `13` contract tests).
  - **Play Store Pre-Flight & Website Alignment (`scripts/play_preflight.sh`, `website/`, `docs/`)**: Added `scripts/play_preflight.sh` checking merged Android manifests for banned permissions, 64-bit `.so` 16 KB (`0x4000`) ELF alignment, and Notification Access + Photo/Video prominent disclosure strings/references; aligned `website/src/data/site.ts` and landing components with `docs/ROADMAP.md` (`$0` Free vs `$29` one-time Pro, Play-Store-safe messaging); updated `docs/IMPLEMENTATION_PLAN.md` (Phase 0 verified), `docs/PROTOCOL.md`, `docs/ROADMAP.md`, `FEATURES.md`, and `README.md`.

### Removed
- **[minor] Legacy Kotlin `:server` module & ADB clipboard fallback (`fbd04ce`)**: Retired the legacy Kotlin `:server` Gradle module (superseded by `server/rust/`) and unused ADB clipboard fallback, purged unused assets, and downscaled oversized raster images.

### Added
- **[minor] Unified Rust HTTP/3 (QUIC) engine across Android & Desktop with cryptographic SHA-256 certificate pinning and Cronet removal (`native/dex-quic/`, `NativeQuicBridge.kt`, `RustQuicClient.kt`, `DesktopFileSendService.kt`, `RustQuicIntegrationTest.kt`, `DeX/app/.../NativeQuicBridge.kt`, `QuicClient.kt`, `CertificatePinning.kt`, `DeviceManager.kt`, `UploadWorker.kt`, `BatchDownloadWorker.kt`, `FileShareManager.kt`, `PunchSendWorker.kt`, `TcpDownloadService.kt`, `MessageHandler.kt`, `UploadWorkRequestFactory.kt`, `WebSocketClientService.kt`, `ClientEngine.kt`, `MainScreen.kt`, `scripts/build-android-quic.sh`, `validate.yml`)**:
  - **Cryptographic TLS 1.2/1.3 Signature Verification + SHA-256 TOFU Pinning (`native/dex-quic/src/{tls,client,server,jni_bridge}.rs`)**: Replaced `LanAcceptAnyCert` with `PinnedCertVerifier` enforcing full `rustls`/`ring` TLS handshake signature verification and constant-time 32-byte SHA-256 leaf-certificate DER pinning (`ERR_CERT_PIN_MISMATCH = -2`), per-peer `endpoint.connect_with(...)` isolation on pooled endpoints, host pin CRUD JNI bindings, `nativeGetLastError` diagnostics, deterministic UDP socket release in `server::stop_server`, and an optional `server` Cargo feature so Android builds a lean pure-client shared library (`--no-default-features`).
  - **Android Cutover from Cronet to Rust `libdex_quic.so` (16 KB Page-Size Compliant)**: Replaced Google Play Services Cronet (`play-services-cronet`) and the dead `@raw/dex_ca` resource (`dex_ca.der`) with Android's JNI `NativeQuicBridge` + rewritten `QuicClient` sharing ONE unified SHA-256 pin store with `PinnedTrustManager` (and clearing host pins on unpair in `DeviceManager`). Propagated UDP `quicPort` (`48423`) through `UploadWorkRequestFactory`, `UploadWorker`, `TcpDownloadService`, `MessageHandler`, `BatchDownloadWorker`, `WebSocketClientService`, `FileShareManager`, and `PunchSendWorker`. Enforced anti-downgrade guards everywhere: `-2` (`ERR_CERT_PIN_MISMATCH`) is a terminal security error and never falls back to HTTPS or plaintext HTTP `48426`.
  - **Android NDK r28 Build & CI Verification (`scripts/build-android-quic.sh`, `.github/workflows/validate.yml`)**: Added reproducible `arm64-v8a` (2.5 MB) and `x86_64` (2.9 MB) Android builds with automated `readelf` 16 KB (`0x4000`) `PT_LOAD` segment alignment verification and JNI symbol checks wired into `validate-android`.

### Fixed
- **[fix] Full-audit security, deadlock & packaging fixes across `DeXShareTarget`, `server/rust`, Kotlin `:server`, `server/Dockerfile`, and `PackMSIX-Compose.ps1` (`DeXShareTarget/src/{main,lib}.rs`, `server/rust/src/{relay,routes,punch,main}.rs`, `server/rust/tests/contract_tests.rs`, `RelayRoutes.kt`, `PunchRoutes.kt`, `server/Dockerfile`, `PackMSIX-Compose.ps1`)**:
  - **`DeXShareTarget` WinRT STA Deadlock, Cold-Start & MSIX Log Fix**: Switched COM/WinRT init from `COINIT_APARTMENTTHREADED` to `COINIT_MULTITHREADED` (MTA) so blocking `GetStorageItemsAsync().get()` cannot deadlock on a headless thread without a message pump; guarded `GetStorageItemsAsync` with `StandardDataFormats::StorageItems`; added cold-start `DeX.exe` launch + retry (`post_share_target_with_retry`) and `ReportError` on failure; moved error logging out of the read-only MSIX install folder into `%LOCALAPPDATA%\DeX\share-target.log`.
  - **Cloud Relay & Punch Security/Concurrency Fixes (`server/rust/` + Kotlin `:server` parity)**: Fixed unauthenticated `POST /relay/v1/session/{id}/close` session kill (wrong `streamToken` now returns `410` without closing an active session); eliminated cross-tenant punch overwrite by keying `PunchTable` by `(tenant, fingerprint)`; replaced edge-triggered `Notify` with level-triggered `watch::channel(false)` so upload and download streams cannot lose a close wakeup; enabled `X-DeX-Stream-Token` header auth on `GET /relay/v1/session/{id}/data`; added a 60 s background reaper for abandoned relay sessions.
  - **Container ABI & MSIX Manifest Fixes**: Aligned `server/Dockerfile` `runtime-base` to `ubuntu:24.04` to match `server-deploy.yml` CI glibc ABI; fixed `PackMSIX-Compose.ps1` `AppxManifest.xml` encoding to write UTF-8 without BOM (`UTF8Encoding($false)`).
- **[fix] Post-review TLS pinning, native QUIC handle leak, keep-alive/timeout & 16 KB APK packaging hardening (`CertificatePinning.kt`, `WebSocketClientService.kt`, `ClientEngine.kt`, `QuicClient.kt`, `RustQuicClient.kt`, `DeX/app/build.gradle.kts`, `native/dex-quic/src/{client,tls}.rs`, `CertificatePinningTest.kt`)**:
  - **Multi-PC & Re-Pair TLS Pin Isolation (`X509ExtendedTrustManager`)**: Upgraded Android `PinnedTrustManager` from `X509TrustManager` to `X509ExtendedTrustManager` so OkHttp/SSLSocket/SSLEngine handshakes pin strictly by per-connection `peerHost` instead of colliding across multiple PCs sharing the identical `CN=DeX` subject DN; also set `expectedHost` prior to WebSocket connect as defense-in-depth.
  - **HTTPS Cert-Mismatch Anti-Retry Mapping**: Mapped `CertificateException` / `SSLPeerUnverifiedException` in Android `ClientEngine.prepareUpload` and `uploadFile` to `ERR_CERT_PIN_MISMATCH (-2)` so cert mismatches fail fast with the re-pair alert instead of retrying 3× as `-1`.
  - **Rust QUIC Leak, Keep-Alive, Timeout & IPv6 Hardening**: Fixed native `UploadHandle` leaks on `nativeWriteUploadChunk == false` in both Android `QuicClient` and Desktop `RustQuicClient`; added 10 s QUIC keep-alives + 30 s idle timeout + 4 s connect timeout + 10 s stream-open/header timeouts and full `record_error` diagnostics in `native/dex-quic`; aligned IPv6 bracket normalization (`[fe80::1]` → `fe80::1`); explicitly pinned `jniLibs.useLegacyPackaging = false` in `DeX/app/build.gradle.kts`.
- **[fix] Windows Share Target delivery, HTTP/3 QUIC connection pooling, desktop pull QUIC wiring, Cronet hint port order, packaging order & stale payload purge (`ShareRoutes.kt`, `DesktopFileSendService.kt`, `main.kt`, `QuicClient.kt`, `native/dex-quic/src/{client,server,tls}.rs`, `DesktopPullService.kt`, `DesktopPlatformEngine.kt`, `IPlatformEngine.kt`, `MessageHandler.kt`, `PackMSIX-Compose.ps1`, `composeApp/build.gradle.kts`, `release-desktop.yml`)**:
  - **Windows Share Target 422 Fix**: Wired `onLocalShareTargetFiles` from `composeApp/main.kt` into `ShareRoutes.kt` (`/local/share-target`) and added `DesktopFileSendService.sendMixed` so targetless file/folder batches sent by `DeXShareTarget.exe` route to Desktop's target resolver instead of failing with HTTP `422`.
  - **HTTP/3 QUIC Connection Pooling, Restart Cleanup & `/register` Guard**: Replaced per-file QUIC endpoints in `native/dex-quic/src/client.rs` with shared IPv4/IPv6 endpoints and a single-flight `(ip, port)` HTTP/3 connection pool with stream-scoped cancellation and automatic reconnect on peer restart; awaited endpoint teardown in `server::stop_server` so UDP `48423` frees immediately; removed `/api/localsend/v2/register` from the loopback QUIC allowlist so `DeviceRoutes` never records `127.0.0.1` as a peer IP; forwarded `accept-ranges`/`content-range` headers.
  - **Desktop Pull QUIC & Android Cronet Hint Fix**: Wired `IQuicClient` and `quicPort` into `DesktopPullService` (HTTP/3 QUIC first with HTTPS → plain-HTTP `48426` fallback) and fixed the swapped `(port, alternatePort)` arguments in Android `QuicClient.kt`'s `addQuicHint(ip, PcMemory.port, PcMemory.quicPort)`.
  - **Desktop Packaging & Repo Cleanup**: Moved `dex_quic.dll` compilation ahead of `:composeApp:createDistributable` in `PackMSIX-Compose.ps1` so it embeds into `/native/windows-x64/dex_quic.dll`; added `--enable-native-access=ALL-UNNAMED` to `compose.desktop.application.jvmArgs`; aligned `release-desktop.yml` to JDK 25 Temurin and included `DeXShareTarget.exe` in Windows artifacts; purged the 166 MB / 290-file gitignored `MSIX_Compose_Payload/` directory tracked in Git.

### Added
- **[minor] Rust cloud server (`server/rust/`), zero-.NET Windows Share Target (`DeXShareTarget/`), and Desktop HTTP/3 QUIC engine (`native/dex-quic/`, `NativeQuicBridge.kt`, `RustQuicClient.kt`, `RustQuicServer.kt`, `DeXServer.kt`, `DesktopFileSendService.kt`, `NetworkModule.jvm.kt`, `PackMSIX-Compose.ps1`, `server/Dockerfile`, `server/docker-compose.yml`, `server/scripts/deploy.sh`, `server-deploy.yml`, `release-desktop.yml`, `validate.yml`)**:
  - **Rust Cloud Server (`server/rust/` — `dex-server`, 4.1 MB stripped binary, ~3.2 MB idle RSS)**: Implemented the Plan 032 VPS cloud peer in Rust (`axum` + `tokio` + `jsonwebtoken` RS256 Google JWKS verifier) with 1:1 wire parity against `:server` (`GET /healthz`, `POST /sync/v1/exchange` HLC-LWW delta store with 20k per-tenant cap and 5k pagination, `GET /punch/register|resolve` with 5-min TTL + 64 per-tenant / 10k global caps + indistinguishable 404 isolation, and streaming E2EE `/relay/v1/session/...` with 64-frame bounded-memory channels, 2 concurrent sessions/tenant, 2 GiB cap, and immediate drop cleanup). Verified with 18 unit/contract tests (including Kotlin wire-law lockstep checks and RSA-2048 JWKS tests), fail-closed exit code `2` without auth config, and `server/scripts/loadtest.sh` (`10 passed, 0 failed`, ~14.6 MB RSS across 64 MiB concurrent streaming). Cut over `server/Dockerfile`, `server/docker-compose.yml`, `server/scripts/deploy.sh`, and `.github/workflows/server-deploy.yml` while keeping the Kotlin `:server` Gradle module intact for in-process `:core:network:desktopTest` reference.
  - **Rust Windows MSIX Share Target (`DeXShareTarget/`, 336 KB Windows x64 PE binary)**: Replaced the 5,255-line C#/WPF/ASP.NET `DeXShareTarget` project (107 tracked files including dead legacy server/QUIC/bin/obj artifacts) with a zero-.NET native Rust `windows-rs` WinRT executable (`ShareTargetActivatedEventArgs` → `GetStorageItemsAsync` → HTTP/1.1 `POST 127.0.0.1:28425/local/share-target` → `ReportCompleted`, with packaged `DeX.exe` / dev `gradlew.bat` fallback). Updated `PackMSIX-Compose.ps1` and `release-desktop.yml`.
  - **Rust Desktop HTTP/3 (QUIC) Engine (`native/dex-quic/`, `libdex_quic.so` 4.4 MB)**: Built a `quinn` + `h3` + `rustls` native JNI library implementing `IQuicClient` (`RustQuicClient`, wired into `desktopNetworkModule` and preferred with seamless HTTPS fallback in `DesktopFileSendService`) plus an embedded HTTP/3 QUIC listener (`RustQuicServer` on UDP `48423` with `Alt-Svc: h3=":48423"` advertised by `DeXServer` and a strict Plan 021 LAN route allowlist blocking `/local/*` with `403`). Verified end-to-end across real OpenJDK JNI + `keytool` JKS (`384 KiB` upload + `512 KiB` download + `403` loopback block) and Rust H3 integration tests.
- **[minor] Protocol decoding, zero-copy E2EE streaming & network control-plane optimizations (`ProtocolEnvelope.kt`, `RelayCrypto.kt`, `RelayCrypto.jvm.kt`, `RelayCrypto.android.kt`, `DeX/app/.../RelayCrypto.kt`, `WanRelayClient.kt`, `WanDownloadWorker.kt`, `RelayRoutes.kt`, `RelayService.kt`, `ShareRoutes.kt`, `ClientEngine.kt`, `DesktopPullService.kt`, `WebSocketConnectionManager.kt`, `WebSocketRoutes.kt`, `MessageHandler.kt`, `ReceiveStorage.kt`, `DesktopUdpService.kt`, `DesktopClipboardPorts.kt`)**:
  - **Single-Pass `ProtocolEnvelope.decode` & WS Control Plane (`2.0×–2.2×` faster)**: Added `ProtocolEnvelope.decode` returning `DecodedEnvelope(type, data)` in a single JSON parse and migrated `WebSocketRoutes.kt` and `MessageHandler.kt` (`1737.89 ms -> 799.93–863.61 ms` across 50k frames); reused `ThreadLocal` `Mac`/`SecureRandom` for identity challenges, avoided temporary key-set allocations in `WebSocketConnectionManager.broadcastToPaired`, throttled `DexRequestStore.sweepExpired` to 10 s intervals, and reused `ThreadLocal` SHA-256 in `DesktopClipboardPorts.sha256Base64`.
  - **Zero-Copy Framed E2EE Streaming (`1.05×` end-to-end relay test)**: Added `RelayCrypto.sealFrameInto` / `openFrameInto` (`desktopMain`, `androidMain` with zero API 36 nullability warnings, and Android `RelayCrypto` shim), reused preallocated upload/download frame buffers in `WanRelayClient.kt` and Android `WanDownloadWorker.kt`, and tuned `RelayRoutes.kt` `pumpSenderToChannel` (`256 KiB + 1 KiB`) so 256 KiB E2EE chunks pass as single frames.
  - **Hosted Downloads, File I/O & Regex-Free Path Sanitization**: Added lock-free `RelayService.isHosted` and `fileToPush` O(1) `markPulled` index; upgraded `ShareRoutes.respondHostedFile` to a 256 KiB buffer with 1 s throttled `touchHosted` (`1.13×–1.41×` faster on 32 MiB hosted downloads; best `2.10×`) and race-safe `ReceivedFileIndex` eviction; raised `ClientEngine.uploadFile` buffer to 256 KiB and made `ClientEngine.skipFully` lazy; buffered `DesktopPullService` staging writes (64 KiB); replaced regexes in `ReceiveStorage.sanitizeFileName` with single-pass ASCII checks and O(1) Windows reserved-name matching (`2.26×–2.72×` faster); cached multicast addresses, pre-encoded local beacon bytes, and consolidated interface iteration in `DesktopUdpService.kt`.
  - **Regression Tests**: Added tests in `ProtocolGoldenFixtureTest.kt`, `RelayCryptoTest.kt`, `ReceiveStorageTest.kt`, `ShareRoutesTest.kt`, `RelayServiceTest.kt`, and `WebSocketConnectionManagerTest.kt`.

- **[minor] Shared core & desktop data-plane performance optimizations (`RelayCrypto.jvm.kt`, `RelayCrypto.android.kt`, `PunchCrypto.jvm.kt`, `PunchCrypto.android.kt`, `HashUtils.kt`, `HashUtils.android.kt`, `DesktopFileSendService.kt`, `DeX/app/.../HashUtils.kt`, `SyncEngine.kt`, `FileExplorerViewModel.kt`, `FileUiUtils.kt`, `RelayCryptoTest.kt`, `SyncEngineTest.kt`, `FileExplorerViewModelTest.kt`)**:
  - **E2EE Crypto & Hashing Reuse**: Added `ThreadLocal` JCE reuse (`Cipher`, `Mac`, `MessageDigest`, `SecureRandom`, nonce/AAD buffers), single-buffer in-place `RelayCrypto` sealing (`cipher.doFinal` at offset 12), and zero-copy opening (`1.48×` faster on 256 KiB chunks and `2.24×` faster on 4 KiB frames in steady-state JVM benchmarks); replaced per-byte `"%02x".format` allocation chains with lookup-table hex encoding in `HashUtils.sha256` (`7.5×–10.3×` faster on 50k × 128 B inputs) and partial-file hashing, plus lazy 8 KiB discard-buffer allocation in `skipFully` across desktop and Android parity files.
  - **`SyncEngine` Data-Structure & Compaction Speedups**: Replaced `ArrayDeque` linear scans with `LinkedHashMap<Pair<String, String>, SyncRecord>` for O(1) `enqueueDelta` and single-lock O(N) `requeueDrained`, replaced coroutine `sequence` JSON walking with direct recursive `validateElement`, and eliminated the duplicate `HISTORY` full scan in `compact()` (`2 -> 1` loads; `2.8×–3.1×` faster end-to-end sync workload).
  - **In-Memory Desktop File Explorer Search & Filtering**: Decoupled `baseFiles` (disk/thumbnail I/O and 450 ms skeleton pacing) from `displayedFiles` in `FileExplorerViewModel.kt` so `updateSearchQuery` and hiding history items filter strictly in memory without re-entering `isHistoryLoading = true`.
  - **Regression Tests**: Added unit tests covering thread-local cipher reuse and post-AEAD-failure recovery, SHA-256 lowercase vectors, single-pass `compact()`, 500-key `requeueDrained` precedence, negative thumbnail caching, and instant in-memory search filtering.

- **[minor] Server JDK 25 LTS upgrade, sequence-indexed `SyncHostStore`, O(1) `PunchTable` & authenticated stress workload (`server/build.gradle.kts`, `server/Dockerfile`, `server/docker-compose.yml`, `docs/SERVER_DEPLOY.md`, `server-deploy.yml`, `validate.yml`, `core/network/build.gradle.kts`, `Main.kt`, `SyncHostStore.kt`, `SyncRoutes.kt`, `PunchRoutes.kt`, `ServerStressWorkload.kt`, `SyncHostRoutesTest.kt`, `RelayAndPunchRoutesTest.kt`)**:
  - **JDK 25 LTS Upgrade**: Upgraded `:server` (`jvmToolchain(25)`, `--enable-native-access=ALL-UNNAMED`), `server/Dockerfile` (`eclipse-temurin:25-jdk-noble` / `25-jre-noble`, `curl` healthcheck, `--enable-native-access=ALL-UNNAMED`), `server/docker-compose.yml` (`curl` healthcheck), `docs/SERVER_DEPLOY.md`, `server-deploy.yml`, and `validate.yml` (`validate-desktop`) to JDK 25, scoping JDK 25 `TargetJvmVersion` and `javaLauncher` strictly to `:core:network:desktopTest` so `commonMain`, `desktopMain`, `androidMain`, and `validate-android` remain on JVM 17.
  - **Sequence-Indexed `SyncHostStore` & Batch `mergeAll`**: Replaced the per-pull O(N log N) `flatMap`/`filter`/`sortedBy` scan and O(N) tenant count in `SyncHostStore.kt` with per-tenant `TenantState` holding a `ConcurrentSkipListMap<Long, SyncRecord>` (`bySeq`), O(1) `AtomicInteger` record cap (`MAX_RECORDS_PER_TENANT`), and `writeLock`; added `mergeAll` (wired in `SyncRoutes.kt`) and O(log N + K) `tailMap` reads in `snapshotSince` (with an O(1) `since >= current` fast path), cutting median sync workload latency by 10.5% and JFR `snapshotSince` sample share from 2.10% to 0.37%.
  - **O(1) `PunchTable`**: Replaced per-request full-table sweeps and linear tenant scans in `PunchRoutes.kt` with `PunchTable` featuring throttled sweeps (`1_000 ms`), O(1) `tenantCounts`, immediate read-time TTL eviction in `resolve`, and forced expired-entry reclamation before `429` cap rejections.
  - **Dev Fixture Tokens, Stress Workload & Tests**: Extracted `Application.configureDeXServer` and dev-only `parseFixtureTokens` (`DEX_FIXTURE_TOKENS`, strictly gated behind `DEX_FIXTURE_AUTH=1 && DEX_DEV=1` when `DEX_GOOGLE_CLIENT_ID` is blank) in `Main.kt`, added `ServerStressWorkload.kt` (`:server:stressWorkload`) exercising sync/punch/relay over live HTTP, and added unit/concurrency tests in `SyncHostRoutesTest.kt` and `RelayAndPunchRoutesTest.kt`.

- **[minor] Revert dual-lobe rim back to stock single-lobe Kyant highlight (`ModifierUtils.kt`, `LiquidGlassConfig.kt`, `LiquidGlassPanel.kt`, `DeXButton.kt`, `DeXGlareCard.kt`, `FluidOverlaySurface.kt`)**: Deleted `KyantRim.kt` and the 180° dark lobe tokens/passes; moved `Modifier.kyantRim` back into `ModifierUtils.kt` as a thin `drawBackdrop(emptyBackdrop(), effects = {})` wrapper using stock `Highlight` defaults at `-52.82°` (`DefaultGlareAngle`, `LiquidGlassTokens.GlareAngle`, `SheetGlareAngle`). Restored opaque flat `DeXButton` fills (dropping `DefaultFlatFillAlpha`) and placed `kyantRim` after `spotlight` so the rim composites above the spotlight beam.

- **[minor] Purge `shinyGlare`: dark lobe is a second kyant AGSL stroke (`KyantRim.kt`, all rim call sites)**: `shinyGlare`’s linear-gradient twin-lobe is gone. Both rim lobes now run Kyant’s DefaultHighlight AGSL (`pow(abs(dot(grad, angle)), falloff)`) via `Modifier.kyantRim(shape, highlight, darkHighlight)` — vendored shader (Apache-2.0) plus public `RuntimeShader`/`asComposeShader`, because the library keeps the string internal and `HighlightStyle.createShader` needs a sealed cache. Light @ 90° + dark black @ 180° in one node; glass surfaces pass `highlight = { null }` and keep only the dark lobe next to `drawBackdrop`’s highlight slot. Call sites migrated: `DeXButton`, `DeXGlareCard`, `LiquidGlassPanel`, `frostedSurface`, `SettingsPanel`, `QuickLookModal`, `InboundPairingDialog`, `FluidSegmentedPicker`, `LiquidToggle`, `FluidOverlaySurface`. `ShinyGlareNode` deleted.

- **[minor] Dual-lobe rim lighting: light shine rotated to 90°, dark black kyant-style highlight at 180° (`ModifierUtils.kt`, `LiquidGlassConfig.kt`, `LiquidGlassPanel.kt`, `DeXGlareCard.kt`, `DeXButton.kt`)**: The directional rim is no longer a single white twin-lobe at `-52.82°`. Light specular sits on the 90° axis (`DefaultGlareAngle` / `LiquidGlassTokens.GlareAngle` / `SheetGlareAngle` = `90f`); the horizontal 180° axis, which the light lobe does not reach, gets a dark/black highlight (`DefaultDarkGlareAngle = 180f`, `LiquidGlassTokens.DarkGlareAngle`, `HighlightStyle.Default(color = Black, blendMode = SrcOver)` — `Plus` is wrong for black because it adds nothing). `shinyGlare` now draws two independent rims (`drawLight` / `drawDark`, `darkTint` / `darkAngle` / `darkIntensity`); glass surfaces keep the kyant light `Highlight` in the single `highlight` slot and layer the dark 180° lobe outside via `shinyGlare(drawLight = false)` so the two do not compete. `LiquidGlassConfig` gains `darkHighlight` / `dynamicDarkHighlight` and the dark angle tokens. Flat `DeXButton` styles (text/chip/listRow) still get neither lobe; glass styles get dark only from `shinyGlare` plus light from kyant. Knobs: `DefaultDarkGlareIntensity` (0.42) and `DarkGlareAlpha` (0.50). Verified via `:core:designsystem:compileKotlinDesktop`, `:composeApp:compileKotlinDesktop`, `DeXButtonStyleTest` green.

- **[major] Retire the monochrome theme: neutral large areas, chromatic roles (`Color.kt`, `Theme.kt`, `ComponentTokens.kt`, `MessageToast.kt`, `FEATURES.md`)**: Large-area surfaces stay neutral — the light page background becomes the palette's light systemGray6 offwhite `#F2F2F7` (was silver `#DAD9DD`) with white cards on top, and dark keeps its deeper `#111318` so surface cards still separate against it. Everything else gains hue from `DeXColors.kt`: `primary` = Apple system blue (was pure black — checked/selected pills, badges, Info/Progress toast tints and icons are now blue), `secondary` = indigo, `tertiary` = purple, each with a container of the hue at low alpha (14% light / 18% dark — the pattern `errorContainer` already used) and the palette's accessible variant as container ink, so contrast holds without inventing a second family of hexes. Specials: `ToastVariant.Success` badge and tint now use `applePalette().green`, `ToastVariant.Warning` uses `applePalette().orange` (previously red — warning and error finally read as different severities), making `MessageToast` the palette's first direct consumer. Stays neutral on purpose: `DeXButton` defaults (`surfaceVariant`), text/outline seeds, ripples, smoke, and the `LiquidToggle` green ON accent — a switch means "enabled", not "selected", so it must not become blue. `inversePrimary` follows the blue. Stale "monochrome" doc comments updated across `Theme.kt`, `DeXColors.kt`, `ComponentTokens.kt`.

- **[minor] Centralized Apple system colour palette with modular light/dark themes (`DeXColors.kt`)**: New file in `core/designsystem/.../theme/` holding the Apple system colours (mint, teal, cyan, blue, indigo, purple, pink, brown, red, orange, yellow, green and systemGray…systemGray6) — all 72 values as supplied, unchanged — modularised the way they are actually consumed: `AppleTint` pairs a mode's `default` tint with its higher-contrast `accessible` variant, `ApplePalette` is a full set of tints, and `AppleLightPalette` / `AppleDarkPalette` are the two mode modules, so every hex literal appears exactly once in the module that owns it. Resolution is `applePalette()` (composable; routes through `isDeXDarkTheme()`, so hosts rendering a bare `MaterialTheme` — `ShareOverlayWindow`, `ShareTargetActivity` — still fall back to the system setting instead of being stuck light) or `applePalette(darkTheme)` for non-composable contexts such as token defaults. Keeps the file under the same law as `Color.kt`/`ComponentTokens.kt`: no `Color(0x...)` literal at a call site, one edit retunes both platforms. Same-hex dedup and a repo-wide adoption audit follow in the next entry.

- **[minor] Dedup + adoption audit for the shared palette (`Color.kt`, `ComponentTokens.kt`, `DeXColors.kt`)**: `LightError`/`DarkError` now read `AppleLightPalette.red.default` / `AppleDarkPalette.red.default`, and `LiquidToggleTokens.Accent.Light/Dark` read the palette's green — identical hexes to before (`0xFFFF3B30`/`0xFFFF453A`, `0xFF34C759`/`0xFF30D158`), so nothing renders differently; the literals simply exist once now, in `DeXColors.kt`. A repo-wide intersection of every remaining `0x…` literal in the repository against all 72 palette values found no other production duplication — the only four matches are golden expectations inside `Milestone3AdversarialStressTest.kt`, which deliberately hardcodes expected hexes so a palette drift fails the test rather than following it. Remaining non-theme literals were audited and are not Apple accents, so they stay: `DynamicIslandConfig`/`DynamicIslandPlayground` island surface presets (deep slate/indigo/emerald family, deliberately distinct from the palette), the Google-logo quadrants in `MaterialSymbols.kt` (brand artwork), `Spotlight`'s white default tint, and the debug-only `LiquidGlassExperiment`.

- **[minor] Centralized dark-theme resolution and Android adoption of the shared toggle (`Theme.kt`, `LiquidToggle.kt`, `SettingsComponents.kt`)**:
  - **`isDeXDarkTheme()` (`Theme.kt`)**: New single accessor for dark-mode resolution, replacing the per-component `MaterialTheme.colorScheme.background == DarkBackground` test. The desktop app wraps its tree in `DeXTheme`, so its scheme is one of ours and the comparison is exact. The Android app supplies its own Material scheme and never calls `DeXTheme`, which means that bare comparison is silently false forever there — it does not fail, it just renders every dark-aware component permanently in its light palette. A host whose scheme is neither `DarkBackground` nor `LightBackground` therefore falls back to `isSystemInDarkTheme()`. Comparing against both scheme backgrounds rather than a luminance midpoint keeps the decision exact for the surfaces actually shipped.
  - **Android Settings Migration (`SettingsComponents.kt`)**: `SettingsSwitchRow` now renders the design system `LiquidToggle` instead of a raw Material3 `Switch`, so both apps present one toggle. `LiquidToggle` is the only switch in the codebase and the two platforms now share it, which is the arrangement `build.gradle.kts` asks for ("Anything the two apps share visually belongs HERE").
  - **Label Is Not A Hit Target (`SettingsComponents.kt`, `SettingsPanel.kt`)**: The row-level `clickable` is removed on both platforms. The title, subtitle and icon of a settings row are descriptive, not controls: clicking the words "Clipboard Sync" must never flip a setting the user was only reading, and a click that lands beside a switch and does nothing is correctly read as "that isn't a button" rather than as a broken app. The whole 64x28dp track is the gesture target, so the switch itself remains easy to hit without widening the row's target to the whole line. This is a deliberate interaction rule, not an oversight — `SettingsItem` still supports `onClick` for rows that genuinely are rows.
  - **`minSdk` 33 (`DeX/app/build.gradle.kts`)**: Raised from 26. Backdrop's `isRuntimeShaderSupported()` requires API 33 (`TIRAMISU`), and the glass stack is the point of these controls — below 33 every lens, blur and dispersion effect early-returns and the toggle degrades to a plain translucent knob, which is a worse outcome than not supporting those devices at all. `compileSdk`/`targetSdk` were already 37. No `SDK_INT` guard below 33 existed to become dead, so nothing else needed removing.
- **[minor] Backdrop-sampling liquid glass toggle, reusable damped-drag physics & press-reactive glass config (`LiquidToggle.kt`, `DampedDragPhysics.kt`, `LiquidGlassConfig.kt`, `ComponentTokens.kt`, `SettingsPanel.kt`)**:
  - **LiquidToggle (`components/glass/LiquidToggle.kt`)**: New centralized desktop switch. The thumb is a single continuous element that translates, swells, squashes and refracts — never swapped or cross-faded. It samples the track it rides on through a `rememberLayerBackdrop` lens that is squashed vertically at rest and opens under press, so pressing floods the squashed track in beneath the glass instead of frosting it further. Falls back to `emptyBackdrop()` when the host provides no `LocalBackdrop`, so the thumb still refracts its own track instead of collapsing to a flat translucent rectangle.
  - **Full-Track Gesture Target**: The gesture is bound to the entire $64\text{dp}\times28\text{dp}$ track, not just the $40\text{dp}\times24\text{dp}$ thumb. The reference catalog bound input to the pebble alone, which makes a control in a settings list silently eat clicks landing on the track.
  - **DampedDragPhysics (`components/DampedDragPhysics.kt`)**: New reusable physics primitive replacing the catalog-private `DampedDragAnimation` util. Separates the two value springs that most drag-to-scrub controls conflate: a stiff near-critically damped follow spec used per-frame while dragging (overshoot there reads as the control fighting the hand) and an under-damped settle spec used on release and external state change. Drag is distinguished from tap by `touchSlop` rather than non-zero movement, and pre-slop travel is replayed on the frame the threshold is crossed so the thumb never lags the cursor.
  - **Forward-Reference-Free Gesture Contract**: `onDragTarget` and `onDragStopped` are pure decisions that return the next target rather than mutators, so a consumer can be written inline in the same `rememberDampedDragPhysics` call that constructs it. `initialValue` is deliberately excluded from the `remember` keys — keying it rebuilt the instance on every state change, discarding the spring mid-flight and reducing the external-change effect to a permanent no-op.
  - **Press-Responsive Glass Centralization (`LiquidGlassConfig.kt`)**: Added `pressBlurRelief`, `pressRefractionBoost`, `pressLensHeight` and `pressLensAmount` alongside the derived `blurRadiusPx`/`refractionScale`/`pressLensHeightPx`/`pressLensAmountPx` helpers, and the `LiquidGlassPresets.ToggleThumb` preset. The blur-relief and refraction-boost factors were previously inline magic numbers in `LiquidGlassIconButton`; both components now read the same tokens, so optics stay identical across the system.
  - **Token Discipline (`ComponentTokens.kt`)**: `LiquidToggleTokens` carries accent, translucent track, track alpha, border, all four geometry dimensions, border width, track-lens sample scale, press-highlight divisor and velocity-deform constants. No `Color(0x...)` literal enters a composable body, per the rule this file exists to enforce. The unchecked track is translucent rather than opaque precisely so the refraction has something to bend.
  - **Press Lit by the Finger (`LiquidToggle.kt`, `DampedDragPhysics.kt`)**: Wired the thumb into the existing `spotlight` beam and the house `bubbleFluidity` press channel, closing three gaps the reference left open. `Modifier.spotlight` is driven straight off `DampedDragPhysics.pressProgress`, so the beam energy and the tactile swell are literally the same signal rather than two effects racing each other, and the early-out at `lit <= 0.001f` leaves the thumb dark at rest. Photometry is grouped in `LiquidToggleDefaults.spotlight` at intensity `0.20f` / radius `0.55f` because a $40\times24\text{dp}$ target cannot carry the house `0.70`-radius pool at `0.24` intensity without washing out the refraction the beam exists to reveal; `followPointer` is off since the finger is already on a target that is itself moving. The press swell is now anisotropic and time-skewed — X leads at `1.10f` stiffness, Y answers `6-35\text{ms}$ later at `0.85f`, and releases in the same order with an $8\text{ms}$ offset — ported from the `bubbleFluidity` press path, because driving both axes to the same scale in lockstep is what makes a control read as an inflating balloon instead of a soft body being pushed. Added a vertical lean measured from the touch-down point rather than the surface centre, so a small target pressed near an edge starts still and only responds to travel the finger actually makes; it reuses `DynamicFluidityConfig.PULL_FACTOR` so pull strength stays tied to every other fluid surface, and defaults to `0f` in the primitive so a consumer that owns a horizontal axis gains no second competing axis by default.
  - **Minimum Press Window & Velocity-Preserving Release (`DampedDragPhysics.kt`)**: Two further details ported from the house `bubbleFluidity` release path, both of which matter more on a toggle than on a button because a switch is overwhelmingly tapped rather than held. A press is now floored at `minPressMillis = 70L` before it may release, so a quick tap and a long hold land the same bounce instead of tap speed silently changing the feel of the control; and the swell now releases with `initialVelocity` sampled from the scale animatables, so the rebound continues the motion rather than restarting from a dead stop. The swell and `pressProgress` are released together under the same floor, because a consumer driving blur/lens/highlight from `pressProgress` would otherwise clear its glass while the bead was still visibly swollen.
  - **Vertical Lean Lag Fix & Jelly Rub Channel (`DampedDragPhysics.kt`, `LiquidToggle.kt`)**: Two perceptual defects reported against the swelled thumb — the pull trailing the finger, and the missing jelly feel of the quick-action buttons — both traced to gaps against the house `bubbleFluidity` reference. **Lag cause**: the lean was cancelling and relaunching its `Animatable` every pointer frame, which restarts the spring from rest with zero velocity on every frame, so it could never accumulate momentum and visibly trailed the cursor. The chase is now launched per frame without cancelling, letting `Animatable`'s own `MutatorMutex` take over — that takeover carries the running velocity into the new animation, which is precisely why `bubbleFluidity` never cancels its pull. **Jelly cause**: the `elasticity` channel was never ported. Added `stretchX`/`stretchY` animatables driven per frame from the pointer delta, normalised by `rubberBandRadiusPx` and resolved across both axes with the `cos2`/`sin2` of the drag direction (times a 0.35 cross-axis coupling) so a diagonal rub stretches diagonally instead of collapsing onto one axis, exactly as `bubbleFluidity` does. Applied multiplicatively in the thumb's `layerBlock` as `scale * (1 + stretch)`, so the swell, the velocity deform and the rubber band are three independent channels over one scale rather than three fighting writes. `rubberBandRadiusPx` defaults to 0 and is supplied by the composable as half the thumb's shorter side, matching `bubbleFluidity`'s normalisation; `elasticity` and the stretch spec are likewise opt-in, so a control that does not want the channel pays nothing for it.
  - **Elasticity-Derived Release Damping, De-duplicated (`DynamicIslandConfig.kt`, `BubbleFluidity.kt`, `LiquidToggle.kt`)**: The release damping formula was inlined in `bubbleFluidity` and would have been copied a second time by the toggle. Extracted as `releaseDampingRatioFor(elasticity)` taking a raw `Float` — modifier nodes unpack `DynamicFluidityConfig` into scalars and need the same formula — with `DynamicFluidityConfig.releaseDampingRatio()` delegating to it, and both call sites now reading the one function. For the house `elasticity = 0.13f` this yields a release damping of 0.634, replacing the toggle's hand-picked flat `0.44f`: the rebound now matches every other fluid surface instead of being considerably slacker.
  - **Commit Haptic (`LiquidToggle.kt`)**: `HapticFeedbackType.TextHandleMove` — the house mechanical click used across 25 call sites — now fires on commit, but only when the value actually changes, so a drag released back on its own side stays silent. Controllable per call site via `hapticFeedbackType`, null to disable.
  - **Press Clamp for Shader Inputs (`DampedDragPhysics.kt`, `LiquidToggle.kt`)**: The press spring is deliberately under-damped (`dampingRatio = 0.62f`) so the *deformation* overshoots, which is what makes a press feel physical — but that overshoot was also reaching the optics unclamped. With `pressBlurRelief = 1f` the blur is `8dp * (1 - progress)`, so a press overshooting to 1.15 asked the shader for a **negative blur radius**; lens height/amount, rim alpha and inner-shadow alpha likewise ran past 1.0. Added `DampedDragPhysics.opticalPressProgress`, clamped to `0f..1f`, and moved every shader-bound read in the toggle onto it while the scale channel keeps the raw overshoot. Deformation may overshoot; a radius or an alpha may not. The Android navbar highlighter avoids this class of fault structurally rather than by clamping, by making its press-progress spring critically damped (`dampingRatio = 1f, stiffness = 1000f`) so overshoot is impossible — worth knowing that its press therefore feels flatter than the toggle's, which is a deliberate difference.
  - **Motion Language Tied to the House Configs (`LiquidToggle.kt`, `LiquidGlassConfig.kt`)**: The toggle's spring speeds now derive from the existing dynamic-island motion language instead of carrying private numbers. `LiquidToggleDefaults.dragConfig` reads `DynamicFluidityConfig.Default.scalePressSpeed` (288f) for the press swell and `scaleSettleSpeed` (300f) for release, and `DynamicMotionConfig.Default.expandDampingRatio` (0.50f) for the settle damping, so a toggle press takes exactly as long to swell and settle as every other fluid surface in the app. Previously stated as invented `520f`/`340f`/`0.48f`, which had made the toggle the only surface in the codebase with its own private notion of how fast a press should be. `settleStiffness` deliberately remains at 320f: `DynamicMotionConfig.stiffness = 170f` is tuned for a 260dp island expanding on a `Dp` axis and would make a 20dp thumb float, whereas 320f lands roughly a 2x overshoot on the toggle's own travel. Separately, `ToggleThumb` moved from the four legacy scalar shadow fields to a structured `LiquidGlassShadowProperties`, because the legacy `innerShadow` resolver is guarded by `alpha > 0f || radius > 0.dp` and so returns a non-null inner shadow whose alpha is 0 — the precise trap that made this thumb's inner shadow invisible on the first pass, and which the structured resolver's `&&` guard closes.
  - **Reference-Fidelity Optics (`LiquidGlassConfig.kt`)**: Five values are stated rather than inherited from `MasterSpec`, because inheriting them silently changes the thumb. `pressBlurRelief = 1f` (not the icon button's 0.5) so blur runs the reference $8\text{dp}\rightarrow0\text{dp}$ and reaches true clear glass; `depthEffect = true` is a deliberate departure from the reference, which omits the argument and renders a thin shell — true thickens the pebble into a solid bead and gives its edge volume, and it is stated explicitly so a later cleanup cannot silently re-flatten it; `lens` depth is kept but its height and amount stay zero at rest so the pebble is dark until pressed; and the remaining optics are restated against `MasterSpec`'s defaults so they cannot drift. The inner shadow scales radius, offset and alpha together so the offset keeps tracking its growing radius instead of detaching.
  - **Theme-Aware Dark Resolution**: Accent and track resolve from `MaterialTheme.colorScheme.background` rather than `isSystemInDarkTheme()`, matching `FluidSegmentedPicker` and the original `FluidSwitch`. The catalog used `isSystemInDarkTheme`, which desyncs from the rendered theme whenever the user's persisted Light/Dark choice overrides the OS setting in `main.kt`.
  - **Accessibility**: `Role.Switch` semantics with `toggleableState` for ON/OFF plus an explicit `onClick` semantic action and `disabled()`. `ToggleableState` in the resolved Compose version carries state only, so the action is registered separately; declaring it as a semantic action rather than a real `clickable` avoids double-firing against the physics-owned gesture.

- **[minor] Navigation highlighter fixed slot sizing, boundary overhang, spotlight rim & combined backdrop (`LiquidGlassSegmentedControl.kt`, `FluidSegmentedPicker.kt`)**:
  - **Fixed Slot Sizing Parity (No Bulge on Scroll)**: Aligned highlighter dimensions to stay cleanly fixed at 48dp height (`visibleHeight - 8.dp`) inside the 56dp track with 4dp margins, matching the GitHub reference app 1:1. The indicator does not balloon vertically when sliding. Velocity squish/stretch provides subtle organic deformation during movement.
  - **Elastic Boundary Overhang & Magnetic Snap-Back**: Implemented rubber-band overdrag resistance allowing the highlighter to physically slide past boundary slot centers by up to 16dp. Upon release, the highlighter magnetically snaps back to the slot center with the underdamped overshoot spring (`dampingRatio = 0.5f, stiffness = 170f`). Jump-free tracking captures touch offset from touch inception.
  - **Board Rim Spotlight Illumination**: Added an interactive radial spotlight (`BlendMode.Plus`) centered beneath the highlighter on the smoked glass track surface, paired with a specular rim glare stroke (`drawOutline` with 1.25dp Stroke) along the board's pill border near the lens.
  - **CombinedBackdrop Zero Clipping**: Wired Kyant's `rememberCombinedBackdrop(backdrop, localControlBackdrop)` into the highlighter's `LiquidGlassPanel`. Where the highlighter overhangs beyond the navboard boundaries, it samples the outer screen backdrop seamlessly with zero missing pixels or clipping artifacts.
  - **Desktop Parity (`FluidSegmentedPicker.kt`)**: Implemented elastic boundary overdrag (up to 14dp overhang with spring snap-back) and specular track rim outline spotlight on desktop.

### Removed
- **[minor] Superseded `FluidSwitch` component (`FluidSwitch.kt`)**:
  - **Single Source of Truth for the Toggle**: Deleted rather than kept alongside `LiquidToggle`. Two switches in one design system is exactly the fork-and-drift failure the module's own history documents, and nothing referenced `FluidSwitch` outside the desktop settings row it was created for. Its `FluidSwitchTokens` were superseded by `LiquidToggleTokens`, preserving the existing light-mode accent (`0xFF34C759`) exactly so no palette shift was introduced.
- **[minor] Dead glare imports swept from nine desktop components (`BottomDockPanel.kt`, `DeviceListPanel.kt`, `DeviceStatusPanel.kt`, `DragPillHandle.kt`, `FileExplorerPanel.kt`, `InboundPairingDialog.kt`, `PinPairingPanel.kt`, `QuickActionBar.kt`, `QuickLookModal.kt`)**: 16 import lines for `shinyGlare`/`DefaultGlareIntensity` deleted — leftovers from before those surfaces moved onto `DeXButton` and `frostedSurface`, which resolve the glare themselves. Verified repo-wide that every removed import is unreferenced in its file and every remaining glare import has a live call site (`SettingsPanel`, `QuickLookModal`, `InboundPairingDialog`, `HistoryContextMenu`, `DockCardContent`, `FileExplorerPanel` plus the commonMain consumers `DeXButton`, `FluidOverlaySurface`, `FluidSegmentedPicker`). Zero visual change from the sweep itself. (Glare angle tokens were later rotated to 90° with a dark 180° lobe — see the dual-lobe rim entry; this sweep does not touch them.) The two glare tiers (non-sampling `shinyGlare` rim vs backdrop-sampled kyant `Highlight`) remain as documented. Verified via `:composeApp:compileKotlinDesktop` green.

### Fixed
- **[fix] Fix `NullPointerException` on negative thumbnail caching in desktop File Explorer (`FileUiUtils.kt`)**: Replaced `ConcurrentHashMap<String, String?>` in `thumbnailCache` (which threw `NullPointerException` when caching `null` results for unreadable or oversized images in `localFileThumbBase64`) with a synchronized access-order LRU `LinkedHashMap` bounded at `MaxCachedThumbs = 1024`.
- **[fix] Parse unquoted JSON integers in `server/scripts/loadtest.sh` `json_field` (`loadtest.sh`)**: Updated `json_field` to extract both quoted string values and unquoted numeric integers so Phase 5 `/punch/resolve` verification passes (`10 passed, 0 failed`) on numeric `"port"` responses.
- **[fix] Standardize close & dismiss buttons across Android dialogs & interactive playground (`ErrorDialogs.kt`, `DynamicIslandPlayground.kt`)**:
  - **Android Close Button Unification**: Replaced legacy ad-hoc circular `Box` and raw `Icon` implementations with the centralized `DynamicDismissButton` across `PairingRequestDialog` in `ErrorDialogs.kt` (using `DynamicDismissButtonSize.Large`) and `DynamicIslandPlayground.kt` (using 32dp/16dp configuration with theme-aware `DynamicDismissButtonDefaults.colors`).
  - **Tactile Physics & Haptics Parity**: Provided organic `bubbleFluidity` press kinematics and mechanical haptic click feedback (`HapticFeedbackType.TextHandleMove`) consistently across dialog dismiss targets, eliminating remaining custom dismiss boilerplate in `DeX/app`.
- **[fix] Android SAF storage sandbox lifecycle, MediaStore fallback & name sanitization (`SafStorage.kt`, `SafStorageTest.kt`)**:
  - **MediaStore Sandbox IS_PENDING Lifecycle & Visibility**: In `SafStorage.saveUrisToSandbox`, invoked `finishMediaStoreUri(context, mediaUri)` upon successful file copying. Previously, `saveUrisToSandbox` created MediaStore rows with `IS_PENDING = 1` but never cleared the flag, leaving files permanently hidden from other apps, media scanners, and user file explorers. In addition, wrapped output stream writing to delete incomplete/corrupt MediaStore entries via `deleteUri(context, mediaUri)` when stream writing throws or fails.
  - **False Success Prevention on Output Stream Failures**: In both `writeFile` and `saveUrisToSandbox`, checked whether `openOutputStream` returned null instead of relying on discarded `?.use` expressions which previously evaluated to null and fell through to `true`. When output streams cannot be opened, `writeFile` immediately cleans up the created SAF document via `deleteUri(context, doc)` and returns `false`.
  - **SAF-to-MediaStore Transparent Fallback**: When `getDownloadsDexUri` returns a granted tree URI but writing fails (e.g. revoked permissions, full disk, or invalid tree location), `saveUrisToSandbox` now transparently falls back to `createMediaStoreUri` with a fresh input stream rather than reporting 0 saved files and failing the batch.
  - **Per-Item Loop Isolation & Traversal Sanitization**: Replaced the fragile outer `try ... catch` with per-URI exception handling so that a `SecurityException` or unreadable stream on one shared URI does not abort subsequent valid files in the batch. Introduced `sanitizeFileName` to strip directory traversal sequences (`..`), separators (`/`, `\`), and illegal characters before passing names to SAF or MediaStore.
  - **Regression Verification**: Added unit tests in `SafStorageTest` verifying `IS_PENDING` clearing, null stream rejection, loop isolation across failing URIs, SAF-to-MediaStore fallback, and filename path traversal sanitization.
- **[fix] Android upload worker cancellation lifecycle, error reporting & activeWorkId cleanup (`UploadWorker.kt`, `PunchSendWorker.kt`, `UploadWorkerTest.kt`)**:
  - **Notification Cancellation Funnel & UploadState Propagation**: When an active upload was cancelled via Android WorkManager notification action ("Cancel") or timeout, `UploadWorker.doWork` previously caught `CancellationException` and re-threw it without updating `client.updateUploadState` or clearing `client.activeWorkId`. As a result, `client.uploadState.value.isUploading` remained permanently `true`, locking the UI in a perpetual "sending" state. Added `catch (e: CancellationException)` to immediately transition `UploadState(isUploading = false, error = "Upload cancelled")`, clear `client.activeWorkId = null`, and notify the UI before re-throwing.
  - **Terminal HTTP Status & Rejection Error Reporting**: When `prepareUpload` returned `null` (e.g. peer rejected with 401/403 unauthorized, 507 insufficient disk space, 400 bad request, or transport retries exhausted), `UploadWorker` previously returned `Result.failure()` without updating `client.uploadState.error` (which had been cleared by `resetUploadState`). Added `determineTerminalError(httpStatus)` to map HTTP response codes to human-readable error reasons, update `client.updateUploadState(UploadState(isUploading = false, error = errorMsg))`, log failed files into `TransferHistory`, and clear `client.activeWorkId = null`.
  - **NAT Hole-Punch Send Worker Cancellation & Exception Guard**: In `PunchSendWorker.kt`, wrapped `punchSession.sendTo` and `relayViaPc` in `try ... catch (CancellationException)` and `catch (e: Exception)` to capture cancellations and failures, update `UploadState(isUploading = false, error = ...)`, and clear `client.activeWorkId = null`.
  - **Regression Verification**: Added unit tests in `UploadWorkerTest` demonstrating both rejection error reporting and cancellation lifecycle handling without state hangs.
- **[fix] Desktop file send active session cancellation funnel & false success prevention (`ClientEngine.kt`, `DesktopFileSendService.kt`, `TransferOverlayBridgeTest.kt`, `DesktopTransferOwnershipTest.kt`, `ClientEngineTransferContractTest.kt`)**:
  - **Centralized Cancellation Funnel & Active Session Binding**: In `ClientEngine.kt`, introduced a thread-safe listener registry (`registerCancelHandler` and `unregisterCancelHandler`) invoked whenever `cancelUpload()` is executed. In `DesktopFileSendService`, bound an `init` hook registering `cancelActiveSession()`. Previously, `clientEngine.cancelUpload()` only cancelled Android WorkManager tasks via `activeWorkId`, leaving `DesktopFileSendService.sessionJob` uncancelled. Outbound file uploads continued transferring bytes in the background despite the desktop user clicking "Cancel" on the overlay banner.
  - **False Success State & Post-Cancellation Guard**: In `DesktopFileSendService.kt`, guarded `finishUpload` calls in both `executeSessionAttempt` and `sendViaWanRelay` behind `if (sessionCancelled) return ...`. Previously, background coroutines that continued transferring or concluded after cancellation invoked `clientEngine.finishUpload`, causing `UploadState.isSuccess` to flip to `true` and prompting `TransferOverlayBridge` to display false-positive "Sent 'files' successfully" notifications for aborted transfers.
  - **Regression Verification**: Added unit tests in `DesktopTransferOwnershipTest` proving that calling `clientEngine.cancelUpload()` cancels the active `DesktopFileSendService` session and prevents `finishUpload` from firing; in `ClientEngineTransferContractTest` verifying listener invocation; and in `TransferOverlayBridgeTest` proving that banner cancel actions invoke `clientEngine.cancelUpload()` and dismiss the active banner.
- **[fix] Desktop transfer checkpoint nested parent directory creation & commit resilience (`TransferCheckpointRegistry.kt`, `TransferCheckpointRegistryTest.kt`)**:
  - **Nested Parent Directory Creation on Commit**: In `TransferCheckpointRegistry.kt`, added explicit parent directory creation (`free.parentFile?.mkdirs()` and `destFile.parentFile?.mkdirs()`) before performing `part.renameTo(free)` and inside `createUniquePlaceholder`. Previously, when an incoming transfer contained a relative path with uncreated subfolders (e.g. `reports/2026/quarterly.pdf`), `destFile` pointed into a non-existent directory. Both `part.renameTo(free)` and `createUniquePlaceholder` failed, returning `null` from `commitPartFile` and causing `ShareRoutes` to answer `500 InternalServerError` despite the file having arrived completely and cleanly in staging.
  - **Staging Parent Directory Defense-in-Depth**: In `getOrCreatePartFile`, invoked `parentDir.mkdirs()` to guarantee the parent staging directory exists before creating `.part` checkpoint files on disk.
  - **Regression Verification**: Added an empirical unit test in `TransferCheckpointRegistryTest` proving that `commitPartFile` to deeply nested, non-existent parent directories succeeds, automatically creates all parent directory levels, and cleans up the staging `.part` file upon successful commit.
- **[fix] Desktop pull transfer cancellation routing, progress integrity & false receive prevention (`FileExplorerService.kt`, `TransferOverlayBridge.kt`, `WebSocketRoutes.kt`, `FileExplorerServiceTest.kt`, `TransferOverlayBridgeTest.kt`)**:
  - **Pull Progress State Enrichment & Targeted Cancellation**: Added `isCancelled: Boolean = false`, `isFailed: Boolean = false`, and `fingerprint: String = ""` to `PullProgressState` in `FileExplorerService.kt`. `pullFiles` now populates `fingerprint` directly on the progress state. In `cancelPull`, resolved `fingerprint` fallback from `_pullProgress.value.fingerprint` or active connected WebSocket sessions when blank, and resolved `requestId` fallback from active pull progress. `cancelPull` dispatches `MessageTypes.PULL_CANCEL` and transitions the state to `isPulling = false, isDone = false, isCancelled = true`, fixing a critical bug where cancellation previously set `isDone = true`.
  - **Desktop Overlay Action Callback & False Receive Prevention**: In `TransferOverlayBridge.kt`, updated banner cancellation action callback to pass `state.fingerprint` and `state.requestId` to `fileExplorerService.cancelPull`. In the completion handler, gated the AirDrop receive alert (`overlayManager.showAlert`) behind `state.isDone && !state.isCancelled && !state.isFailed`, completely eliminating false-positive "Received 'file' - Saved to Downloads/DeX" success alerts when a user or peer aborts or fails a pull operation.
  - **Stale WebSocket Progress Isolation & State Mapping**: In `WebSocketRoutes.kt`, added request ID validation to `MessageTypes.PULL_PROGRESS` handling (`current.isPulling && current.requestId.isNotBlank() && current.requestId != reqId`), discarding out-of-order or late progress frames from superseded pull requests. Correctly mapped incoming terminal states (`STATE_DONE`, `STATE_CANCELLED`, `STATE_FAILED`) onto `isDone`, `isCancelled`, and `isFailed` while preserving device fingerprint.
  - **Regression Verification**: Added unit tests in `FileExplorerServiceTest` verifying that `pullFiles` registers fingerprint and request metadata, that `cancelPull` resolves omitted fingerprints and broadcasts `PULL_CANCEL`, and that cancelled transfers set `isDone = false` and `isCancelled = true`. Added tests in `TransferOverlayBridgeTest` verifying that banner cancellation forwards the device fingerprint and dismisses without spawning receive alert cards.
- **[fix] Pairing PIN brute-force lockout, attempt threshold & state invalidation (`PairingEngine.kt`, `WebSocketRoutes.kt`, `PinPairingPanel.kt`, `PairingEngineTest.kt`)**:
  - **Consecutive Failed Attempt Rate-Limiting & Permanent Lockout**: In `PairingEngine.kt`, added `failedAttempts: Int = 0` to `PairingState.PinPhase` and introduced `MAX_PIN_ATTEMPTS = 3`. In `verifyInboundPin`, incremented the attempt counter on mismatch when matching the active pending peer's fingerprint. Once failed attempts reach `MAX_PIN_ATTEMPTS`, the engine immediately cancels `expiryJob` and transitions to `PairingState.Error("Too many failed PIN attempts")`, permanently invalidating the pairing offer so that subsequent attempts (even if submitting the correct PIN) are rejected. An unrelated peer's fingerprint cannot increment the pending peer's failed attempts, preventing denial-of-service lockout attacks.
  - **Dynamic Error Recovery & Telemetry Reset**: `handlePinDigitEntered` now clears `isError` when digits are entered (`digitCount > 0`) during an active `PinPhase`, allowing legitimate users to receive immediate feedback when typing a retry after a typo. Fixed `armExpiry` to ensure unresolved offers with error feedback still honor the 60s TTL deadline and transition cleanly to `"Pairing timed out"`.
  - **Server WebSocket Unproven Assertion & Lockout Routing**: In `WebSocketRoutes.kt`, updated `MessageTypes.PAIR_RESPONSE` handling so that unproven assertions (`accepted: true` without PIN) do not abort the pairing session, preserving the desktop user's ability to manually accept via the panel. Incorrect PIN submissions update the attempt counter and trigger lockout without premature rejection bypasses, while explicit user declines (`!accepted`) route to clean cancellation.
  - **Desktop UI Failure Subtitle Integration**: In `PinPairingPanel.kt`, updated `PairingState.Error` rendering to use `s.message.ifBlank { "Pairing failed" }`, surfacing "Too many failed PIN attempts" and other failure reasons directly to the user.
  - **Regression & Lockout Verification**: Added unit tests in `PairingEngineTest` verifying attempt incrementing, telemetry error reset, cross-fingerprint isolation, and permanent session lockout after 3 consecutive failed PIN attempts.
- **[fix] Cross-platform clipboard echo-guard priming, payload threshold & ADB broadcast bounds (`clipboardRoutes.kt`, `DesktopClipboardSync.kt`, `ClipboardReceiver.kt`, `ClipboardRoutesTest.kt`)**:
  - **Desktop Route Echo-Guard Priming & Payload Bounds**: In `clipboardRoutes.kt`, routed inbound `/api/dex/clipboard` requests through `ClipboardSyncState.applyRemoteText(text)` (invoking `ClipboardSyncUseCase.applyRemoteClipboard`) rather than directly setting AWT system clipboard. Direct AWT writes previously bypassed the echo guard, leaving `lastReceivedHash` unset and causing AWT change listeners to bounce the exact same text back to the sender in an infinite sync loop. In addition, enforced `MAX_CLIPBOARD_TEXT_BYTES` (1MB) threshold on incoming text length and `Content-Length`, rejecting oversized payloads with `413 Payload Too Large` to prevent memory exhaustion.
  - **Android ADB Broadcast Echo Prevention & Safe Decoding**: In `ClipboardReceiver.kt`, set `ClipboardSyncState.lastIncoming = text` before committing clips to Android's `ClipboardManager`. Previously, receiving clipboard broadcasts via ADB (`SET_CLIPBOARD`) left `lastIncoming` unset, prompting `ClipboardSyncManager`'s listener to interpret the incoming clip as a fresh local phone copy and push it right back to the PC. Added safe Base64 decode error handling to guard against malformed intent extras.
  - **Desktop ADB Broadcast Command-Line Bound**: In `DesktopClipboardSender.kt`, introduced `MAX_ADB_CLIPBOARD_BYTES` (16KB) upper bound for the ADB broadcast fallback. Text payloads exceeding this threshold avoid `am broadcast -e` command line parameter expansion, preventing Win32 `CreateProcess error=206` (The filename or extension is too long) crashes.
  - **Regression Verification**: Added unit tests in `ClipboardRoutesTest` proving that `/api/dex/clipboard` primes the echo guard to suppress re-broadcast and that payloads exceeding 1MB are rejected with `413 Payload Too Large`.
- **[fix] Desktop multi-file concurrent upload cancellation & transfer session synchronization (`ShareRoutes.kt`, `TransferUseCase.kt`, `ShareRoutesTest.kt`, `TransferUseCaseTest.kt`)**:
  - **Multi-File Concurrent Upload Cancellation**: Fixed a race condition in `ShareRoutes.kt` where `activeUploadJobs[sessionId]` stored only a single `Job`. In multi-file concurrent transfers, newly arriving uploads overwrote previously registered upload jobs for the same session ID. As a result, issuing `/api/localsend/v2/cancel` only cancelled the most recently registered upload, allowing earlier in-flight uploads to continue writing, commit files to disk, and falsely report success. Implemented session coordinator jobs (`SupervisorJob`) with `activeUploadCounts` tracking, binding all concurrent child upload coroutines so that `/cancel` or session expiration immediately aborts all active uploads in the session.
  - **Transfer Session Registry Concurrency & State Preservation**: In `TransferUseCase.kt`, synchronized `registerSession` under `lock`, resolving unsynchronized map writes that raced against `reportProgress`, `markComplete`, and `removeSession`. Furthermore, `registerSession` preserves existing in-flight session progress (`filesReceived`, `bytesReceived`, `isComplete`, `speedBps`, `etaSeconds`) when called for an existing session (e.g. from `TransferStateMonitor.updateIncomingProgress`), preventing progress metrics from being reset to zero during active transfers.
  - **Regression & Concurrency Verification**: Added tests in `ShareRoutesTest` verifying that `/cancel` aborts all concurrent uploads in a multi-file batch and prevents any file commits, and in `TransferUseCaseTest` confirming state preservation and synchronized session re-registration.
- **[fix] Desktop unique destination filename anchoring & directory relativePath preservation (`ReceiveStorage.kt`, `ReceiveStorageTest.kt`)**:
  - **Directory-Only Relative Path Filename Anchoring**: Fixed destination resolution in `ReceiveStorage.uniqueDest`. Previously, when `relativePath` specified a directory without a filename (e.g. `"documents/reports"` or `"DCIM/"`), `uniqueDest` resolved the folder itself as the file destination (`downloads/documents/reports`), completely dropping `fileName` (`"report.pdf"`). `uniqueDest` now detects directory paths and trailing slashes, appending `safeName` as the terminal file leaf (`downloads/documents/reports/report.pdf`) while preserving existing file-level relative paths (`"DCIM/photo.jpg"`).
  - **Regression Verification**: Added unit tests in `ReceiveStorageTest` confirming that directory-only relative paths and trailing-slash paths anchor `fileName` correctly without path traversal risk.
- **[fix] Cross-platform WAN relay zero-byte size integrity & unbounded stream protection (`DesktopPlatformEngine.kt`, `WanRelayClient.kt`, `WanDownloadWorker.kt`, `WanRelayClientTest.kt`)**:
  - **Zero-Byte Size Enforcement on Desktop & Android**: Corrected post-transfer size validation in `DesktopPlatformEngine.downloadWanRelay` and Android's `WanDownloadWorker.doWork`. Previously, both sides evaluated `totalBytes > 0`, which silently bypassed size verification for declared 0-byte files (`totalBytes == 0L`) and accepted non-empty payloads as valid 0-byte downloads. Both platforms now strictly enforce `totalBytes >= 0L`, asserting that 0-byte files strictly match 0 received bytes.
  - **Unbounded WAN Stream Protection**: `WanRelayClient.download` now accepts an optional `maxBytes` upper bound parameter and aborts with `IllegalStateException` immediately when incoming decrypted plaintext exceeds the threshold, eliminating runaway streaming from misconfigured or malicious peers. `WanDownloadWorker` similarly guards its frame processing loop against streaming beyond declared `totalBytes`.
  - **Zero-Byte Round-Trip & Overflow Verification**: Added tests in `WanRelayClientTest` confirming zero-byte transfers round-trip cleanly through the E2EE relay and verify that streams exceeding `maxBytes` abort early.
- **[fix] Android batch download worker size verification, stream bounds & channel position reset (`BatchDownloadWorker.kt`, `BatchDownloadWorkerTest.kt`)**:
  - **Zero-Byte File Size Integrity**: Corrected `sizeMatches` in `BatchDownloadWorker.kt`. Previously, `expected <= 0L || received == expected` evaluated to `true` when `expected == 0L`, causing the worker to accept non-empty stream data (e.g. 100 bytes received for a declared 0-byte file) as valid downloads and commit them as corrupted files. The logic now strictly requires `if (expected < 0L) true else received == expected`, ensuring 0-byte files strictly require 0 received bytes.
  - **Channel Position Reset on Transport Retry**: In `downloadOne`, explicitly reset `channel.position(0)` alongside `channel.truncate(0)` before attempting subsequent transports (QUIC to HTTP fallback), preventing non-zero file pointer offsets and offset drift across transport retries. Flush channel to disk via `channel.force(false)` before committing completed downloads.
  - **Unbounded HTTP Stream Protection & Heap Allocation**: `httpDownload` replaces off-heap `ByteBuffer.allocateDirect` with heap `ByteBuffer.allocate(65536)` to eliminate native off-heap memory fragmentation on Android, and enforces an upper bound check (`downloaded > file.size` when `file.size >= 0L`) to immediately abort runaway or misconfigured HTTP streams and protect storage from exhaustion.
- **[fix] Android file share manager non-blocking explorer, sanitized names & pull lifecycle (`FileShareManager.kt`, `FileShareManagerTest.kt`)**:
  - **Non-Blocking File Explorer & Thumbnail Decoding**: Offloaded `LIST_SHARED_FOLDERS` and `BROWSE_FOLDER` request handlers in `FileShareManager.handleRequest` to `scope.launch(Dispatchers.IO)`. Android SAF ContentResolver queries and thumbnail generation for up to 30 images (`BitmapFactory.decodeStream`, scaling, and JPEG compression) execute concurrently in coroutines instead of synchronously blocking the WebSocket client listener thread, preventing protocol stalls, ping timeouts, and UI jank.
  - **Pull Foreground Service Guaranteed Teardown & Map Eviction**: Wrapped pull transfer execution (`replyPull`) in a strict `try ... catch ... finally` lifecycle block. Unexpected exceptions or coroutine cancellations guarantee notification teardown via `PullForegroundService.stop(context)`, dispatching a terminal `PULL_REPLY` / `PULL_PROGRESS` frame to the PC and evicting tracking entries from `cancelledRequests` and `lastProgressReport` maps, eliminating foreground notification leaks in the Android status bar and memory leaks.
  - **Path Traversal & Blank Filename Sanitization**: Hardened `resolveName` and added `sanitizeName` to strip directory traversal sequences (`../`, `..\`), path separators, and illegal filesystem characters from incoming file names, falling back safely to `"unnamed_file"` if names are empty or all-whitespace.
- **[fix] Desktop upload integrity, size enforcement & pull-cancel routing (`ShareRoutes.kt`, `MessageHandler.kt`, `ShareRoutesTest.kt`, `MessageHandlerTest.kt`)**:
  - **Zero-Byte File Upload Validation**: Corrected `ShareRoutes.kt` upload validation where uploads for declared 0-byte files (`fileMeta.size == 0L`) bypassed length verification due to a faulty `fileMeta.size > 0L` condition, allowing non-empty bodies to be committed to disk and answered 200 OK. The route now strictly asserts `stagedBytes == fileMeta.size` across all file sizes.
  - **Oversized Upload Protection & Staging Eviction**: Read loop in `ShareRoutes.kt` enforces upper bound check against `fileMeta.size`, throwing `IllegalArgumentException` and responding with `400 Bad Request` if received stream bytes exceed declared size, guarding the desktop against disk exhaustion and unbounded streaming. Corrupted, oversized staging files (`stagedBytes > fileMeta.size`) are evicted and deleted via `TransferCheckpointRegistry.discardPartFile` rather than lingering permanently as unresumable disk waste.
  - **Zero-Allocation Channel Stream Reading**: Replaced per-chunk `ByteReadPacket` heap allocations (`channel.awaitContent()` + `channel.readRemaining(...)`) with direct `channel.readAvailable(buffer, 0, buffer.size)` into the reusable 256KB buffer while honoring coroutine cancellation via `currentCoroutineContext().ensureActive()`.
  - **Shared MessageHandler Pull-Cancel Routing**: Added missing `MessageTypes.PULL_CANCEL` message type to `MessageHandler.kt` in `core/network` (`when (type)` block), ensuring cancellation requests initiated from desktop file explorer (`FileExplorerService.cancelPull`) are properly forwarded to `engine.handleFileExplorerRequest(type, data)` and cancel active transfers on the peer.
- **[fix] Android punch crypto stream chunk buffering & zero-read tolerance (`PunchCryptoChannel.kt`, `PunchCryptoTest.kt`)**:
  - **NAT Hole-Punch Stream Chunk Buffering**: `PunchCryptoChannel.streamFile` loops to fill `toRead` up to the full 64KB frame chunk size (`CHUNK_SIZE`) instead of emitting a partial frame per `fileStream.read(buffer)` call. Streams backed by Android ContentResolver pipes or buffered streams returning 1KB–8KB fragments are buffered into full 64KB AES-GCM frames, eliminating excessive TCP frame overhead.
  - **Zero-Byte Read Tolerance**: Tolerates temporary 0-byte stream yields without prematurely failing transfers (`n == 0`), terminating only on authentic EOF (`n == -1`) or cancellation, preventing spurious transfer failures on non-blocking and delayed input streams.
- **[fix] WAN relay chunk stream buffering, direct channel reads & platform staging sanitization (`WanRelayClient.kt`, `DesktopPlatformEngine.kt`, `PunchSession.kt`, `WanRelayClientTest.kt`)**:
  - **WAN Chunk Stream Buffering & Zero-Tolerance**: `WanRelayClient.upload` loops to fill the 256KB buffer (`CHUNK_SIZE`) instead of sending a raw slice per `input.read(buffer)` call, preventing streams returning 1KB–8KB fragments from inflating HTTP POST requests to the relay server by up to 32x–256x. Replaced `read <= 0` with proper EOF `-1` checking, tolerating non-blocking or delayed 0-byte stream pauses without premature transfer truncation.
  - **Zero-Allocation Relay Channel Reads**: `WanRelayClient.download` and `readExactOrNull` use direct `channel.readAvailable(out, filled, count - filled)` directly into destination buffers, eliminating `ByteReadPacket` and intermediate byte array allocations on every incoming frame.
  - **Desktop WAN Staging & Path Sanitization**: `DesktopPlatformEngine.downloadWanRelay` sanitizes incoming `fileName`, `sessionId`, and `transferId` via `ReceiveStorage.sanitizeFileName`, preventing Windows reserved device collisions (`CON`, `PRN`, `AUX`, `NUL`) and path traversals, and ensures staging directory creation (`part.parentFile?.mkdirs()`) before opening output streams.
  - **Android NAT Hole-Punch MediaStore Completion**: `PunchSession.handleIncoming` calls `SafStorage.finishMediaStoreUri(context, docUri)` upon successful file reception, clearing `IS_PENDING = 1` so received downloads are immediately published to Android media scanners and external applications.
- **[fix] Desktop pull stream URL encoding, zero-allocation reads & pre-flight connect validation (`DesktopPullService.kt`, `DesktopPullServiceTest.kt`)**:
  - **URL Parameter Encoding**: `DesktopPullService.pullOne` URL-encodes both `file.fileId` and `file.token` (UTF-8) before constructing download URLs (`https://$senderIp:$httpsPort/download/$encodedFileId?token=$encodedToken`). Cryptographic tokens with Base64 characters (`+`, `/`, `=`) and file IDs with spaces or punctuation are properly received by Ktor HTTP servers rather than decoding `+` into space and failing authentication with 403/404.
  - **Pre-Connect File Staging Protection**: `DesktopPullService.streamToFile` queries HTTP status and validates `response.status.isSuccess()` before creating or truncating `.part` files on disk, preventing zero-byte staging files and disk lock contentions during 404/403 rejections or unreachable peers.
  - **Zero-Allocation Direct Channel Reads**: Stream read loop replaces packet allocations (`readRemaining(COPY_BUFFER)`) with direct `channel.readAvailable(buffer, 0, buffer.size)` on the reusable byte array, eliminating continuous `ByteReadPacket` heap churn on large multi-gigabyte transfers while honoring coroutine cancellation via `ensureActive()`.
  - **Staging File ID Sanitization**: Staging `.part` filenames sanitize `file.fileId` through `ReceiveStorage.sanitizeFileName`, preventing filesystem IO failures on Windows from illegal filename characters.
- **[fix] Download worker session lifecycle, MediaStore path specification & nested commit safety (`BatchDownloadWorker.kt`, `SafStorage.kt`, `SafStorageTest.kt`, `ReceiveStorage.kt`, `ReceiveStorageTest.kt`)**:
  - **Batch Download Worker Lifecycle & UI Cleanup**: User cancellation now explicitly sets `TcpDownloadService.updateState(isDownloading = false, error = "Transfer cancelled")` instead of leaving the download overlay stuck in an active downloading spin. An unexpected exception during a batch download now catches cleanly, purges partial documents and pending MediaStore records, updates download state, and records failed transfer history.
  - **Concurrent Task Isolation**: Isolated child file downloads inside `BatchDownloadWorker`'s coroutine scope with dedicated try/catch error reporting so that a transient failure in one file does not abort sibling concurrent downloads in the same batch.
  - **Channel & Stream Resource Scoping**: Wrapped `FileOutputStream` in a `use` block inside `BatchDownloadWorker.downloadOne`, guaranteeing proper stream flushing and file descriptor channel closure.
  - **Android MediaStore Relative Path Compliance**: `SafStorage.buildRelativePath` guarantees that `RELATIVE_PATH` strictly ends with a trailing slash (`/`) across all root and nested relative paths, fulfilling the Android MediaStore specification and eliminating `IllegalArgumentException` on Android Q+ OEM variants.
  - **Nested Storage Commit Directory Creation**: `ReceiveStorage.safeCommit` creates parent directories (`free.parentFile?.mkdirs()`) before performing file renames or cross-volume copy operations, preventing `FileNotFoundException` failures when committing nested folder transfers.
- **[fix] Partial hash stream chunking and case normalization (`HashUtils.kt`, `DesktopFileSendService.kt`, `ShareRoutes.kt`, `HashUtilsTest.kt`, `DesktopFileSendPartialHashTest.kt`)**:
  - **Stream Chunking Protection**: `HashUtils.computePartialHash` (Android) and `DesktopFileSendService.computePartialHash` (Desktop) now use dedicated `readFully` and `skipFully` routines instead of relying on single `read(...)` or `skip(...)` invocations. Dynamic streams (such as Android ContentResolver pipes, network sockets, or buffered chunk streams) that return partial byte arrays (e.g. 1KB–8KB chunks) are read up to the full required 32KB window, preventing truncated slice hashes and false cache misses.
  - **Hash Case Normalization**: `ReceivedFileIndex.key` normalizes partial hashes via `.uppercase()` so that uppercase hexadecimal formats (from Android and desktop senders) and any lowercase variants match deterministically, ensuring robust cross-platform deduplication.
- **[fix] Received file index size verification & bounded deduplication cache (`ShareRoutes.kt`, `ReceivedFileIndexTest.kt`)**:
  - **Live Content Integrity**: `ReceivedFileIndex.findLive` now verifies that the cached file on disk not only exists, but is a regular file whose current length exactly matches the indexed payload size. Stale entries whose disk files have been truncated, modified, or replaced with directories are automatically invalidated and evicted from the deduplication index, preventing false `[SKIP]` responses that would cause peers to withhold transfers and lead to corrupt/missing data in onward relays.
  - **Invalid Size & Hash Guard**: `ReceivedFileIndex.record` and key generation reject non-positive sizes (`size <= 0`) and missing/empty partial hashes, preventing malformed dedupe entries.
  - **Bounded Memory Footprint**: Capped `ReceivedFileIndex` cache to 4,096 entries with automatic FIFO pruning when capacity is reached, preventing unbounded memory growth in long-running desktop sessions.
- **[fix] Windows reserved device names collision & path segment sanitization (`ReceiveStorage.kt`, `TransferCheckpointRegistry.kt`, `ShareRoutes.kt`, `ReceiveStorageTest.kt`)**:
  - **MS-DOS Reserved Device Protection**: Inbound file transfers and relative path segments are strictly guarded against Windows reserved device names (`CON`, `PRN`, `AUX`, `NUL`, `COM1`–`COM9`, `LPT1`–`LPT9`, case-insensitively, including stems with multiple extensions like `con.tar.gz`). Reserved device stems are prepended with `_` (e.g. `_con.txt`), preventing Win32 IO character device collision crashes. Legitimate names beginning with reserved prefixes (such as `contact.txt`, `auxiliary.bin`) are preserved intact.
  - **Staging Part File Safety**: Staging filenames in `TransferCheckpointRegistry` sanitize the target filename with `ReceiveStorage.sanitizeFileName` before appending `.part.$sessionId.$fileId`, eliminating character device driver collisions during active write staging.
  - **Trailing Dots & Spaces Pruning**: Prunes trailing spaces and periods from file stems and extensions to prevent Win32 filesystem truncation and `ERROR_INVALID_NAME` exceptions.
  - **Relative Path Hierarchy Sanitization**: Sanitizes each path segment in relative folder transfers individually while enforcing strict non-escaping path bounds, preventing nested reserved directories (`aux/`) and illegal character failures.
- **[fix] Android SAF directory reuse, recursive tree traversal & MediaStore pending lifecycle (`SafStorage.kt`, `BatchDownloadWorker.kt`, `WanDownloadWorker.kt`, `SafStorageTest.kt`, `MainScreenViewModelTest.kt`)**:
  - **SAF Subfolder Reuse**: `SafStorage.createDocumentWithPath` now queries intermediate directories via `findChildDirectory` and reuses existing directory handles instead of blindly calling `createDirectory`, preventing SAF from scattering files in the same folder across fragmented duplicate directories (`folder (1)`, `folder (2)`).
  - **Recursive Tree Traversal**: Fixed `SafStorage.listTreeFiles` to pass the subdirectory's own `docId` rather than re-extracting the root tree ID, eliminating infinite recursion / stack overflow when indexing nested folders.
  - **MediaStore Pending State**: `createMediaStoreUri` marks new downloads with `IS_PENDING = 1` on Android Q+ to prevent premature indexing or corruption exposure to third-party file managers; `finishMediaStoreUri` clears the pending flag upon successful completion in `BatchDownloadWorker` and `WanDownloadWorker`.
  - **Warning Cleanups**: Removed unnecessary `!!` assertion in `BatchDownloadWorker.kt` and redundant instance check in `MainScreenViewModelTest.kt`.
- **[fix] Transfer destination integrity, atomic commit & stream resumption (`ReceiveStorage.kt`, `DesktopPullService.kt`, `DesktopPlatformEngine.kt`, `ClientEngine.kt`, `DesktopFileSendService.kt`, `TransferHistory.kt`)**:
  - **Collision Renaming**: `ReceiveStorage.uniqueDest` and `firstFreeDestination` extract base name and extension once, preventing recursive nested collision filenames (`file (1) (2).txt`). Successive collisions advance sequentially (`file (1).txt`, `file (2).txt`).
  - **Non-Destructive Staging & Commit**: Eliminated destructive destination deletion in `DesktopPullService` and `DesktopPlatformEngine`. Staging files are disambiguated by session and file ID (`${dest.name}.part.$sessionId.$fileId`), eliminating race collisions between concurrent streams. Partial files are safely promoted via `ReceiveStorage.safeCommit` without overwriting existing files, and aborted/cancelled downloads clean up only `.part` staging without touching pre-existing user data.
  - **Resumption Skip Integrity**: `ClientEngine.skipFully` (common core & Android client) guarantees exact stream advancement even when underlying `InputStream.skip` returns 0 (buffered streams and Android content resolvers), with EOF protection preventing silent stream truncation.
  - **Windows Path Separator Normalization**: `DesktopFileSendService` extracts clean file names via `File(path).name` rather than assuming POSIX `/` separators, ensuring Windows paths display properly in the send telemetry header.
  - **Decoupled TransferHistory Injection**: `TransferHistory` gracefully handles missing Koin application graphs in tests and offline environments, updating in-memory state and allowing test DataStore injection via `overrideDataStore` without throwing unhandled `IllegalStateException`.
- **[fix] Receiver integrity: commit, length and collision safety (`ShareRoutes.kt`, `TransferCheckpointRegistry.kt`, `ShareRoutesTest.kt`, `TransferCheckpointRegistryTest.kt`)**: An incoming upload now requires a SUCCESSFUL staging commit before any success side effect (relay registration, dedupe indexing, history, progress, HTTP 200), so a failed commit can no longer be reported as a delivered file. A body that ends cleanly but short of the declared size is refused (staging is kept for resume), an offset that cannot be honoured against the staged bytes is answered 409 instead of silently restarting from zero, staging files are unique per file id (two same-named files in one batch no longer share a `.part` and interleave), and a commit NEVER deletes an existing destination — it claims a free name or disambiguates to `name (1).ext`. Staging and its checkpoint survive every failure, so an interrupted upload stays resumable instead of becoming an untracked `.part` the sweeper cannot see.
- **[fix] Onward relay manifests keep deduplicated files (`ShareRoutes.kt`, `RelayService.kt`, `RelayServiceTest.kt`)**: Files answered `[SKIP]` at prepare time are now tracked per relay session and merged into the A → PC → B manifest. A partially deduplicated batch no longer forwards a partial file list, and an entirely deduplicated batch no longer resolves an empty manifest and fails with `relay-error` although every file was already on the PC.
- **[fix] Cancelled uploads stop writing (`ControlRoutes.kt`, `ShareRoutes.kt`, `ShareRoutesTest.kt`)**: `/cancel` now cancels the live upload handler instead of only deleting bookkeeping. The read loop and the commit path both re-check cancellation, so a cancelled transfer can neither land its bytes nor republish itself as successful, and the staging file stays resumable.
- **[fix] Pairing transitions bound to the pending peer (`PairingEngine.kt`, `WebSocketRoutes.kt`, `PairingEngineTest.kt`)**: `pair-response` and `pin-digit-entered` are applied only when they arrive from the fingerprint that owns the pending offer (`PairingEngine.isPendingPeer`). A stale rejection from a superseded pairing — or any unpaired LAN peer asserting `accepted=false` — can no longer abort the pairing in progress, and no other session can drive the PIN panel. Acceptance was already PIN-bound; rejection is now bound just as tightly.
- **[fix] Inbound `/ws` control-plane trust gate (`WebSocketRoutes.kt`)**: `set-clipboard`, `pull-progress`, `telemetry`, the `*-reply` family, `device-roster`, `peer-endpoint` and `relay-transfer` now require a live TRUSTED session (paired token, same-account proof, or PIN). Previously any socket that had merely connected — including one that never presented a fingerprint — could overwrite the desktop clipboard, forge request replies, poison punch rendezvous, or have the PC host and push staged files at a trusted target. The gate reads LIVE trust, so a session upgraded mid-flight by PIN or identity-proof is not penalised.
- **[fix] WebSocket slot cleanup is ownership-checked (`WebSocketConnectionManager.kt`, `WebSocketRoutes.kt`, `WebSocketConnectionManagerTest.kt`)**: `unregister` removes a fingerprint slot only when the calling connection still owns it, so a superseded connection's delayed cleanup can no longer evict the newer connection that took the slot (which broke its prompts, roster and connection status).
- **[fix] Android WAN downloads verify the advertised size (`WanDownloadWorker.kt`)**: A relay stream that ends cleanly BETWEEN frames is now rejected as truncated and cleaned up, instead of being recorded as a successful, silently cut file. The desktop receiver already enforced this (`DesktopPlatformEngine.downloadWanRelay`); the two platforms no longer disagree about what "delivered" means.
- **[fix] Desktop upload retries & relay fallback (`DesktopFileSendService.kt`, `DesktopFileSendRetryTest.kt`)**: Whole-batch transport failures now trigger capped exponential retries and fall back to relay transfer upon exhaustion, while HTTP auth/rejection errors fail fast immediately without retrying.
- **[fix] Desktop transfer ownership & session lifecycle (`DesktopFileSendService.kt`, `DesktopTransferOwnershipTest.kt`)**: Sending process holds session ownership until hosted delivery completes; cancellation preserves ownership during cleanup to prevent race conditions; duplicate sends cannot overwrite active transfer state.
- **[fix] Hosted download stream lifecycle & completion tracking (`RelayService.kt`, `ShareRoutes.kt`, `RelayServiceTest.kt`)**: Hosted pushes are awaited through completion or timeout; cancelling the awaiting caller revokes tokens and cancels active response streams; transfer completion is recorded only after the full payload has been flushed.
- **[fix] Durable Android transfer manifest persistence (`UploadManifestStore.kt`, `UploadWorkRequestFactory.kt`, `UploadWorker.kt`, `PunchSendWorker.kt`)**: WorkManager tasks reference app-private, work-ID-keyed URI manifests instead of unbounded JSON blobs in WorkManager Data, preventing TransactionTooLargeException; manifests survive retries and are purged upon terminal work states.
- **[fix] Off-thread Android manifest queueing (`Navigation.kt`, `ShareTargetActivity.kt`, `PendingShareForwarder.kt`)**: Picker, share-target, and pending-share operations dispatch manifest creation and WorkManager enqueueing on background dispatchers, preventing UI stalls during large multi-file shares.
- **[fix] Concurrent Android selection-size calculation (`SelectionSizeCalculator.kt`, `MainScreen.kt`, `SelectionSizeCalculatorTest.kt`)**: File size calculations snapshot selection and cache immutably, check cancellation after provider calls, and publish updates safely to the main thread for the matching selection set.
- **[fix] CI/CD validation & containerized deployment repair (`validate.yml`, `release-desktop.yml`, `server-deploy.yml`, `Dockerfile`, `deploy.sh`)**: Script execution uses explicit shells; Windows release actions target gradlew.bat; CI validation runs core modules and Android unit tests; server deployments select pre-built Docker target jars while failing fast if artifacts are missing.

### Changed
- **[minor] The five device animations are single-sourced and the app's duplicate copy is deleted (`core/designsystem/src/{desktopMain,commonMain}/composeResources/files`, `DeX/app/src/main/assets/lottie/`, `OnboardingSheet.kt`, `DeviceCarousel.kt`)**: `DevicesMorph`, `device_connected`, `tablet_connected`, `laptop_connected` and `watch_connected` (8.7 MB) existed twice — in the design system's `desktopMain` resources and again in the app's `assets/lottie/`, read through airbnb Lottie's `LottieCompositionSpec.Asset`. Both copies were byte-identical, so the second bought nothing but a quiet way for the platforms to drift: editing one file repaints desktop and leaves Android untouched, with no build error to warn anyone. The JSONs now live in `commonMain/composeResources/files`; the four Android call sites load them with `rememberLottieJson` + `LottieCompositionSpec.JsonString`, and `assets/lottie/` is gone entirely. Loading is centralized instead of duplicated a fifth time: the `LottieAssetCache` that was buried `internal` inside `icons/DeXAnimatedIcons.kt` is promoted to public API in a new `assets/LottieResources.kt` (the app module could not have reused it while it was `internal`), and `LottiePaths` replaces all 15 hand-typed resource paths across Android and desktop, so a renamed file can no longer break one platform silently. No `cacheKey` is passed and none is needed: lottie 6.6.2 derives the composition cache key from `jsonString.hashCode()` — read out of the shipped bytecode, not assumed — so every call site rendering the same animation shares one parsed composition. `LottieAnimation` already accepted a null composition, which is why the 140 dp boxes and the card's progress-driven playback needed no restructuring and no layout jumps. Verified: `:app:assembleDebug`, `:composeApp:desktopTest` and root `spotlessCheck` green; the APK still ships all five animations as 78 `composeResources` entries with `assets/lottie` at 0 and no desktop-only artwork leaked, and the five files are byte-identical in both builds (8873 KB uncompressed / 6245 KB stored, delta 0). The debug APK total rose about 1 MB only because the dex set gained a file — not from the resource move, which is a wash.
- **[minor] Android reads the shared design tokens; the app's duplicated copies are deleted (`DeX/app/.../ui/theme/Type.kt`, `Shape.kt`, `Animations.kt`; `ConnectionOptionsDialog.kt`, `DeviceContextMenu.kt`, `DeviceListItem.kt`)**: The app re-declared `Typography`, `Shapes`, `SpatialPhysics`, `PopInEase`, `HoverEase`, `spatialMenuEnter` and `spatialMenuExit` — a second copy of values the shared design system already publishes, which is exactly how two platforms drift apart unnoticed. All three files are gone and the six import lines that reached them now point at `core.designsystem.theme`; `DeXTheme` and `Color.kt` deliberately stay put, because the Android theme still needs its `android.os.Build` dynamic-colour branch and its own palette seeds. Equivalence was proven before deletion rather than assumed: the old premise was "byte-identical" and it was false — the copies differ in indentation, trailing commas and expression-vs-block bodies — so the files were compared as TOKEN MULTISETS with comments and whitespace stripped. Identical for `Type.kt` and `Shape.kt`; for `Animations.kt` the only delta is `return` twice (block-body syntax), with all nine `SpatialPhysics` constants and every default value matching exactly. Verified: `:app:assembleDebug` green with `:core:designsystem:compileAndroidMain` and `:app:compileDebugKotlin` both re-executing, and the APK still packs 73 `composeResources` entries plus all 5 Lottie assets.
- **[patch] The shared palette no longer claims a parity it does not have (`core/designsystem/.../theme/Color.kt`)**: The header asserted the file was "1:1 with the Android app's palette". It is not: `LightSurfaceVariant` is `0xFFF1F4FF` here against `0xFFE0E2EC` in the app, and `LightError`/`DarkError` exist only here, since Android's `Theme.kt` never consumes an error role. The comment now states both divergences and marks them deferred until the pending palette revision, with an explicit warning against "fixing" either side alone — a one-sided edit repaints one platform's surfaces and leaves the other's untouched. Every other seed is value-identical across both files. No colour values were changed.
- **[fix] Shared Compose resources now actually ship inside the Android APK (`core/designsystem/build.gradle.kts`)**: AGP 9's `com.android.kotlin.multiplatform.library` plugin does not process Android resources unless it is explicitly asked, unlike the legacy `com.android.library` where it was implicit. Without `androidResources { enable = true }` no assets output directory was ever published to the variant, so Compose Multiplatform's `copyAndroidMainComposeResourcesToAndroidAssets` bridge task was created but left unconfigured: it silently contributed nothing, the APK shipped without `src/commonMain/composeResources`, and every `Res.readBytes` call — shared Lottie JSONs, Fluent icon SVGs, the shared logo — failed at RUNTIME while still compiling cleanly. `core:protocol` and `core:network` never exposed this because they carry no resources; the design system is the first module that does. The APK now packs 73 `composeResources` entries.
- **[patch] One Gradle output tree per build, and 1.33 MB of provably dead artwork removed (`DeX/settings.gradle.kts`)**: Every `:core:*` module in the Android build maps onto the same `../core/<name>` source directories the root desktop build compiles, and Gradle's default build directory is `<projectDir>/build`, so both builds wrote intermediates into one folder. They are not interchangeable: `commonMain/composeResources` is assembled PER TARGET, so the desktop build produces `assembledResources/desktopMain` while this build needs `androidMain`, and each read the other's output. Concretely, after the design system's desktop-only artwork left `commonMain`, `:app:packageDebug` kept packing the previous desktop-assembled set and reported ~27 MB that existed in no source set — and `--rerun-tasks` did NOT clear it, because the inputs had not changed, only the OTHER build's copy had. `gradle.beforeProject` now relocates shared modules to this build's own `build/shared/<name>`; proven isolated by priming the desktop tree to 89 files and confirming the Android package leaves it untouched while the bridge output lands with exactly 73 files and 0 desktop-only leaks. Also removed `laptop_connected.webp`, `tablet_connected.webp` and `watch_connected.webp` (1.33 MB) — no Kotlin reference, no dynamic path builder and no Lottie JSON names a `.webp`: all 88 image assets in the device animations are embedded as `"p": "data:image/png;base64,..."` with `"u": ""`, so the animations are self-contained and need no external artwork.
- **[minor] Screen mirroring paused (`PausedFeatures.kt`, `WebSocketRoutes.kt`, `MessageHandler.kt`, `MirrorWindow.kt`, `MainMenuColumn.kt`, `AndroidPlatformEngine.kt`, `PausedFeaturesTest.kt`)**: Screen mirroring is not an immediate feature and is now deliberately frozen rather than half-enabled. `/ws` drops `mirror-start` / `mirror-config` / `mirror-stop` and inbound binary frames at the boundary (nothing is decoded, nothing reaches the engine), the Android capture entry point is a documented no-op (no MediaProjection consent, no encoder), the desktop mirror window renders the pause notice instead of a stream, and the dock toggle no longer activates it. The new `PausedFeatures` registry records WHAT is paused, WHY, and the exact resume checklist (inbound trust gate, capture-side trust check, frame rate/size bounds, UI entry point) that must be executed before the flag is flipped back on; `PausedFeaturesTest` fails if the pause is reverted without that work.

- **[minor] One Lottie pipeline for both apps; the Airbnb engine leaves the Android build (`DeXLottie.kt`, `DevicesMorphAnimation.kt`, `LottieResources.kt`, `DeXAnimatedIcons.kt`, `OnboardingSheet.kt`, `DeviceCarousel.kt`, `DeviceStatusPanel.kt`, `DeviceListPanel.kt`, `DeX/app/build.gradle.kts`, `libs.versions.toml`)**: Seven surfaces each assembled their own chain — read bytes, remember a composition, drive progress, remember a painter, draw an `Image` — and the chains had already drifted. Two of them kept private byte caches, and one (`DeviceListPanel.kt`'s `LottieAssets`) bypassed the shared cache entirely behind a second mutex, re-reading an 8 MB JSON that was already in memory. The DevicesMorph choreography existed twice and had measurably diverged: the Android copy decelerated linearly where the desktop copy decelerates quadratically, mixed `System.nanoTime()` deltas with the frame clock, and drove its fades from `System.currentTimeMillis()` instead of the animation clock — so the two apps showed visibly different easing while both comments claimed "exact desktop playback tuning". `components/lottie/` is now that pipeline, once: `rememberDeXLottieComposition` (read → parse, cached at both levels and for different reasons — the JSON string process-wide because `Res.readBytes` is suspend IO over files reaching 8 MB, the parsed composition keyed by content hash so ten cards referencing four clips still parse four times), `DeXLottie` as the one place a frame reaches the screen, `DeXLottiePlayback` for the sites whose timing *is* the feature (the carousel's tap-to-replay), and `DeXLottieForever` re-exported so no call site imports the rendering engine at all. `DevicesMorphAnimation.kt` is the desktop version — the reference implementation — and both apps now run it. The carousel's hand-rolled frame clock (its own `Animatable` + `withFrameNanos` + `System.nanoTime` pump) is gone with it; the 0.5× playback stays, because the asset's own `fr` is 30 and playing it at 1.0× would be a 2× speed-up, not a correction.
  - **Deferred loading is a gate, not a visibility flag**: `rememberLottieJson`/`rememberDeXLottieComposition` gained an `enabled` parameter that skips the read outright rather than hiding a result that was already paid for. The dock's empty state stays composed behind `contentAlpha = 0f` for as long as the card is collapsed, and a `withFrameNanos` loop left running behind an invisible card forces frame production at refresh rate for an animation nobody is looking at.
  - **`com.airbnb.android:lottie-compose` 6.6.2 removed**: one APK was carrying two animation engines — Android drew through Airbnb, the design system drew through Compottie — and no review could keep them in step. Compottie is the engine because it is the only one that already ran on both targets: the design system's `commonMain` draws with it on Android and on desktop, and its Android runtime was already packaged.
  - **Verified**: root `spotlessCheck`, `:composeApp:desktopTest`, and Android `spotlessKotlinCheck` / `compileDebugKotlin` / `assembleDebug` green; no `com.airbnb` or `lottie-compose` reference survives in any source file or catalog entry; and on a physical device the dock loop and the carousel's connection clips were captured mid-playback as distinct frames with an empty crash buffer.
- **[minor] The Android build is no longer the only Kotlin in the repo that no formatter ever looks at (`DeX/build.gradle.kts`, `libs.versions.toml`)**: `DeX/app/src` holds the larger half of the UI and was the one tree Spotless had never been applied to, which is how dead imports and hand-ordered import blocks survive in review on the platform that ships to phones. `DeX/` now applies the same ktlint configuration as the root desktop build, deliberately duplicated rather than omitted — every `core:*` module is compiled by both builds, so the two catalogs must agree on version and alias names, which the `[libraries]` section of this catalog already documents as a rule for shared modules.
  - **Ratcheted, not switched on**: `ratchetFrom("HEAD")` checks only the files a change actually touches. A plain `spotlessCheck` could only be made green by reformatting all 126 non-conforming legacy files in one whitespace commit, which buries whatever real change it rides in; ratcheting checks every file a developer edits, leaves the untouched backlog alone, and drains it as files are edited naturally.
  - **Only indentation is relaxed**: `DeX/app/src` is 2-space indented — sources and build scripts alike — while `core/*` and `composeApp` are 4-space. `ktlint_code_style = intellij_idea` pins the indent rule to 4 regardless of `indent_size`, so enforcing it here would rewrite the entire Android tree for whitespace alone. Indentation stays the tree's own convention; the rules that find real defects — dead imports, import order, trailing whitespace — stay on. The two files this change touches came out conformant as a side effect, verified whitespace-insensitively: import order fixed, dead imports removed, no semantic change.
- **[minor] The corner overlays stop disagreeing about how wide, how round and how sharp they are (`OverlayPhysics.kt`, `FluidOverlaySurface.kt`, `MessageToast.kt`, `NotificationBanner.kt`, `AlertDialog.kt`)**: The three corner surfaces each carried their own width, radius and type scale, so a toast could render wider than the dialog that was raised on top of it and nothing flagged the contradiction. `CORNER_RADIUS` drops from a single 48dp to 28dp with named `CORNER_RADIUS_PILL` / `_CARD` / `_DIALOG` variants, the toast is pinned to 340dp and its `TOAST_MAX_WIDTH` drops from 380dp to 340dp so it can no longer outgrow the banner and dialog column, the banner's expanded card comes down from 420x164dp to 340x108dp, and `AlertDialog` tightens throughout (20dp to 16dp padding, 17sp to 15sp title, 13sp to 12sp message, 44dp to 38dp icon badge).
  - **The corner radius morphs with the bounds instead of snapping**: `FluidOverlaySurface` takes a `targetCornerRadius` animated on the same `SizeMorphDpSpring` as width and height, and the resulting `effectiveShape` is threaded through the clip, the background, the border and the glare rim together. Passing `null` keeps the caller's `shape` verbatim, so the parameter is additive rather than a forced migration. The banner therefore travels 24dp to 28dp as it expands while its box is already moving.
  - **Colour and content join the morph**: surface and border colours animate via `animateColorAsState` (200ms, `FastOutSlowInEasing`), the toast's badge and icon tint animate with them so a variant change recolours rather than cuts, and `transientContentBlur` blurs the banner body, the dialog body and the toast body on their respective trigger keys. The banner's `AnimatedContent` gained `scaleIn`/`scaleOut` at 0.96 alongside the existing fades (140ms in, 90ms out).
  - **The shared morph spring was retuned once, for all of them**: `MORPH_DAMPING` 0.58 to 0.62 and `MORPH_STIFFNESS` 300 to 320. Because all three surfaces read the same constant, this is a single edit rather than three divergent curves.
  - **The copy-pasted Cancel chains collapsed to one style**: the banner's compact and expanded action buttons are now the same `DeXButton` style differing by a single `horizontalPadding` value, replacing two hand-maintained `Box` + `bubbleFluidity` + `clickable` chains.
- **[minor] The desktop surfaces adopt the shared button and spotlight primitives (`BottomDockPanel.kt`, `SettingsPanel.kt`, `QuickActionBar.kt`, `FileExplorerPanel.kt`, `DeviceListPanel.kt`, `DeviceStatusPanel.kt`, `QuickLookModal.kt`, `MirrorWindow.kt`, `DragPillHandle.kt`, `InboundPairingDialog.kt`, `PinPairingPanel.kt`, `OverlayTestingPlayground.kt`, `DeXCloseButton.kt`, `FluidNotificationStack.kt`)**: Thirteen desktop surfaces moved their ad-hoc `Box`/`Row` + `bubbleFluidity` + `shinyGlare` chains onto `DeXButton`, and `SettingsPanel`/`FileExplorerPanel`/`QuickLookModal` gained pointer-tracking `SpotlightConfig.Focused` beams. Net -1077/+916 lines with the animation vocabulary now defined once. `DeviceListPanel`'s device rows are the notable case: they are styled as buttons that stay transparent at rest and keep their own lateral WPF slide on the caller modifier, so adopting the primitive did not cost the dock its distinct row motion.

### Added
- **[minor] `DeXButton` — one button primitive with a real shadow ramp, and a cursor-tracking spotlight beam (`DeXButton.kt`, `Spotlight.kt`, `DeXCloseButton.kt`)**: Every interactive surface in the app was assembling its own press physics, hover lift, cast shadow and glare rim inline, which is why the same 4dp shadow measured `0.20/0.10` in one panel and `0.15/0.08` in the next. `DeXButton` makes the ramp a single table — `DeXButtonShadow` declares only an elevation and derives both the spot and ambient alpha from `alphasFor()`, so raising or calming every button in the app is one value instead of a sweep. `DeXButtonStyle` carries the geometry, motion and photometry as one immutable value; `DeXButtonDefaults` ships the presets so that most call sites configure nothing at all.
  - **One shape, four coupled consumers**: `shape` is threaded through the clip, the shadow, the glare rim and the spotlight together, so no call site can desynchronise them — the failure mode when each effect took its own shape argument.
  - **`fillSurface` is opt-in on purpose**: a `Row` offers bounded constraints to every child, so a button that filled unconditionally would stretch a circular icon button into a pill. It is required only when the style carries no min size, otherwise the surface collapses onto its content.
  - **`spotlight` (`Spotlight.kt`)**: an additive radial beam that follows the pointer, with the power falloff approximated over a fixed sample count rather than an unbounded per-pixel loop. Enter is under-damped (`dampingRatio = 0.58f, stiffness = 320f`) so the beam overshoots slightly as it strikes; exit is near critically damped (`0.86f / 420f`) so the surface settles without ringing; the pointer chase is stiff (`0.78f / 900f`) to stay glued to the cursor. The pool rests on the centre until the first pointer position arrives, so a surface never flashes a beam at `0,0` on load. `SpotlightConfig.Default`/`.Broad`/`.Focused` cover a wide wash and a tight primary-CTA pool.
  - **`DeXCloseButton` is now a `DeXButton`**: it keeps its five size presets and four colour moods but stops restating touch physics, shadow, glare rim, hand cursor and `Role.Button` semantics, inheriting them instead. Ghost colours are lit safely because the beam is additive — it only becomes visible once the surface has something to sit on.
- **[minor] Multi-Tier Dynamic Island Selection Counter with Interactive Inspection Carousel (`SelectedItemsCounterPill.kt`, `IslandComponents.kt`, `Formatters.kt`, `Navigation.kt`)**:
  - **Tier 1 (Compact 56dp Circular Capsule)**: Displays the latest selected media thumbnail disc (`MediaThumbnailDisc`) with an anchored top-right floating count badge (`RollingOdometerText`) driven by an elastic pulse swell (`1.25x` overshoot spring at `dampingRatio = 0.40f, stiffness = 380f`) on every selection change.
  - **Tier 2 (Middle Stadium Pill ~180–220dp x 56dp)**: Left-aligned stacked circular preview discs (up to 3 items with +N overflow badge) featuring direct touch routing: tapping preview discs directly opens In-Island Inspection mode; tapping the selection telemetry label opens standard Big Island gallery view; tapping the dedicated Send action button immediately dispatches to the active target device; tapping '×' (`DynamicDismissButton`) clears selections.
  - **Tier 3 (Big Island Dispatch Board ~152dp / ~248dp)**: Dual-mode dynamic board morphing organically between standard gallery mode (~152dp height) and interactive In-Island Inspection mode (~248dp height). Features a top thumbnail strip (`LazyRow`) with active selection accent rings auto-centering the active item, synchronized with a swipeable center carousel (`HorizontalPager`) rendering rich semantic cards (`InIslandPreviewCard`) specialized for Photos, Videos (with micro play glyph), Audio (vinyl disc with metadata), and Documents (MIME chip with byte size). Each card hosts an anchored '×' removal button that updates telemetry and collapses smoothly. Downward flick gesture dismisses back to gallery view, and pinned bottom target device row enables one-tap dispatch.
  - **Centralized Metadata Helpers (`Formatters.kt`)**: Added safe, non-blocking `resolveFileName(context, uri)` and `resolveMimeType(context, uri)` supporting both `content://` and `file://` schemes.

### Fixed
- **[fix] Relocate Expanded Panel Close Button from QuickActionBar to Dock Top-Right Corner (`TopActionsPanel.kt`, `QuickActionBar.kt`)**:
  - **Clean Quick Actions Row (`QuickActionBar.kt`)**: Removed the ad-hoc collapsible 5th danger close pill from `QuickActionBar`. The quick actions row now permanently retains its balanced, centered 4-pill layout (DND, Mirror, Transfers, Clipboard) without squishing or re-layout jumps when an expanded subpanel is opened.
  - **Top-Right Dedicated DeXCloseButton (`TopActionsPanel.kt`)**: Positioned the centralized `DeXCloseButton` (`size = DeXCloseButtonSize.Small`, `subtleColors()`) at the top-right corner of the dock card inside the `DragPillHandle` row (`Alignment.CenterEnd`). Equipped with fluid spring scale/fade entrance and exit kinematics (`DynamicMotionConfig.Default`) driven by `controller.isExpanded`, providing a natural and accessible dismiss target for expanded subpanels (Settings, File Explorer, Device Details) with zero drag handle interference.
- **[fix] Relocate Overlays Testing Lab to Settings & Centralize Dedicated Multi-Sized DeXCloseButton (`DeXCloseButton.kt`, `SettingsPanel.kt`, `TopActionsPanel.kt`, `OverlayTestingPlayground.kt`, `FluidOverlaySurface.kt`, `QuickLookModal.kt`, `PullProgressDock.kt`, `PinPairingPanel.kt`, `DeviceStatusPanel.kt`, `FileExplorerPanel.kt`, `MirrorWindow.kt`)**:
  - **Relocation of Overlays Button to Settings Developer Tools (`SettingsPanel.kt` & `TopActionsPanel.kt`)**: Removed the temporary `Overlays` button and `overlayManager` dependency from the top dock bar (`TopActionsPanel.kt`). Added an "Overlay Testing Lab" item under the "Developer Tools" section of `SettingsPanel.kt`, enabling an inline collapsible test container (`OverlayTestingPlayground`) for rapid live verification of toasts, banners, and overlays without obstructing the desktop workspace or cluttering the primary dock bar, easily removable prior to shipping.
  - **Standardized & Centralized Dedicated Close 'X' Button (`DeXCloseButton.kt`)**: Created `DeXCloseButton` in `:core:designsystem` with five distinct sizing presets (`Micro` 18dp/10dp icon, `Small` 24dp/12dp icon, `Medium` 28dp/14dp icon, `Large` 32dp/16dp icon, `ExtraLarge` 40dp/20dp icon), accessible semantics (`Role.Button`), `PointerIcon.Hand` hover cursor, tactile press kinematics via `bubbleFluidity(DeXCloseButtonDefaults.Fluidity)`, and optical specular rim lighting (`shinyGlare`). Includes color presets (`subtleColors`, `ghostColors`, `glassColors`, `dangerColors`) with zero liquid-glass or backdrop dependencies for universal safe usage.
  - **Cross-Surface Close/Dismiss Button Standardization**: Eliminated dozens of lines of ad-hoc Box/Icon/interaction boilerplate across the application by adopting `DeXCloseButton`:
    - `OverlayTestingPlayground.kt`: Replaced raw "Close" text with `DeXCloseButton(size = Small)`.
    - `FluidOverlaySurface.kt`: Upgraded the hover close pill to `DeXCloseButton(size = Small, colors = subtleColors())`.
    - `QuickLookModal.kt`: Upgraded modal header close button to `DeXCloseButton(size = Medium, colors = glassColors())`.
    - `PullProgressDock.kt`: Upgraded transfer cancellation button to `DeXCloseButton(size = Small, colors = ghostColors())`.
    - `PinPairingPanel.kt`: Upgraded header cancel button to `DeXCloseButton(size = Medium)`.
    - `DeviceStatusPanel.kt`: Upgraded panel header close button to `DeXCloseButton(size = Small)`.
    - `FileExplorerPanel.kt`: Upgraded error banner dismiss button to `DeXCloseButton(size = Micro, colors = dangerColors())`.
    - `MirrorWindow.kt`: Upgraded screen mirror disconnect button to `DeXCloseButton(size = Large, colors = glassColors())`.
- **[fix] Natural Entry Kinematics & Dynamic Island Bloom Lifecycle Across All Notification Surfaces (`FluidOverlaySurface.kt`, `NotificationBanner.kt`, `FluidNotificationStack.kt`, `OverlayPhysics.kt`, `PullProgressDock.kt`, `FileExplorerPanel.kt`, `ActiveTransferDashboard.kt`, `CornerOverlayHost.kt`)**:
  - **Dynamic Spring Entrance on Foundational Surface (`FluidOverlaySurface.kt`)**: Implemented dynamic spring entrance kinematics (`dampingRatio = 0.58f, stiffness = 320f`) into `FluidOverlaySurface`. Every notification surface (Banners, Alert Dialogs, Message Toasts, Confirmation Popups, Stacked Screens) now enters with authentic Apple Dynamic Island overshoot (`scale: 0.88f -> 1.0f -> ~1.035x overshoot`, settling elastically at `1.0f`), synchronized alpha fade (`0f -> 1f`), and physical upward glide (`16dp -> -1.6dp -> 0dp`).
  - **Natural Dynamic Island Entry Lifecycle (`NotificationBanner.kt`)**: Eliminated mouse hover requirements for notification details. Rich notifications (transfers, file shares, announcements with progress or subtitles) naturally blossom into view in `BannerMorphState.Expanded` upon arrival to display file names, speed metrics, ETA, preview thumbnails, progress bars, and action buttons immediately without requiring hover or clicks. After an organic announcement window (~3.5s), if it is an ongoing background activity, the container fluidly contracts to `BannerMorphState.Compact` (ambient pill) using `OverlayPhysics.SizeMorphDpSpring`. Tap/click toggles between expanded and compact states at any time and prevents auto-contract fighting.
  - **Refined Size Morphing Kinematics (`OverlayPhysics.kt`)**: Refined `MORPH_DAMPING` from `0.70f` to `0.58f` and stiffness to `300f` for `SizeMorphDpSpring` and `SizeMorphFloatSpring`, delivering subtle bouncy overshoot (~1.03x–1.05x) when cards expand and contract.
  - **Stack Item Composition Identity (`FluidNotificationStack.kt` & `CornerOverlayHost.kt`)**: Wrapped notification stack items in `key(item.id)` and passed stable `data.id` to `NotificationBanner`, preserving individual composition identity so existing notifications cascade smoothly across shelf peek levels when a new notification springs into view without re-triggering entrance animations or resetting morph state.
  - **Eradication of LinearSlideSpec Across In-App Transfer Entries (`FileExplorerPanel.kt` & `ActiveTransferDashboard.kt`)**: Replaced flat linear animations (`DockCardAnimations.LinearSlideSpec` and `LinearFadeSpec`) with fluid overshoot spring kinematics (`dampingRatio = 0.58f, stiffness = 320f`) for vertical slides and scale pop-in (`0.90f -> 1.0f`). Added physical drop shadow elevation (`8.dp` / `6.dp`) and `shinyGlare(RoundedCornerShape(16.dp))` optical rim lighting to `PullProgressDock.kt` and `ActiveTransferDashboard.kt`.
- **[fix] Authentic Fluent Corner Radius Morphing, Interactive Drag-to-Dismiss & Staggered Pop-In Trajectory (`DynamicPillButton.kt`, `SelectedItemsCounterPill.kt`, `IslandComponents.kt`)**:
  - **Dynamic Corner Roundness Parity (`DynamicPillButton.kt` & `SelectedItemsCounterPill.kt`)**: Eliminated forced `CircleShape` on `DynamicPillStage.FullIsland`. Added animated `currentCornerRadius` that springs from `28.dp` (exact semicircular stadium caps at 56dp height) to `48.dp` (`RoundedCornerShape(48.dp)`, matching `LiquidGlassPresets.ProfileIsland` 1:1) upon expanding to the Big Island, delivering true fluent shape morphing where bounds and corner radii interpolate simultaneously as one organic membrane.
  - **Interactive Vertical Drag-to-Dismiss Gesture (`IslandComponents.kt`)**: Equipped `ExpandedSelectionDispatchContent` with downward touch tracking featuring fluid `0.25f` rubberband resistance. Dragging past a 44dp threshold triggers haptic tick feedback (`HapticFeedbackType.TextHandleMove`) and automatically dismisses the Big Island back to the compact pill, while releasing early elastically bounces back to resting position.
  - **Apple-Grade Staggered Child Pop-In Trajectory (`IslandComponents.kt`)**: Added a 4-tier 25ms cascade with overshoot spring kinematics (`dampingRatio = 0.65f, stiffness = 380f`). The preview thumbnails, items counter telemetry, dismiss button, and target device chips pop in sequentially with coordinated scale (`0.85 -> 1.0`), opacity, and directional translations.
- **[fix] Elimination of RenderNode Hardware Recording Crash & Padding Overshoot Exception in Dynamic Island (`Navigation.kt`, `DynamicPillButton.kt`, `LiquidGlassIconButton.kt`, `IslandComponents.kt`)**:
  - **Resolution of `IllegalArgumentException: Padding must be non-negative` (`Navigation.kt`)**: Replaced `counterStartPadding` and `.padding(start = counterStartPadding)` with `counterStartOffset` and `.offset { IntOffset(x = counterStartOffset.roundToPx(), y = 0) }`. When expanding the counter pill to the Big Island, the underdamped spring (`dampingRatio = 0.50f`) overshoots past `0.dp` into negative values; using draw-layer `IntOffset` supports elastic negative overshoot without layout invalidation or Compose padding assertion failures.
  - **Resolution of Zero-Dimension Hardware Layer Recording Crash (`DynamicPillButton.kt` & `LiquidGlassIconButton.kt`)**: Replaced the permissive `if (resolvedWidth > 0.01.dp || isAnyExpanded)` condition with `if (resolvedWidth >= 1.dp && resolvedHeight >= 1.dp)` in `DynamicPillButton.kt`, and added defensive `>= 1.dp` and `.coerceAtLeast(0.dp)` guards in `LiquidGlassIconButton.kt`. This prevents `drawBackdrop` from calling `RenderNode.beginRecording(0, height)` on the initial animation frame of expansion when width interpolates up from 0.
  - **Sampling & Capture Box Decoupling (`Navigation.kt`)**: Switched `SelectedItemsCounterPill` from sampling `bottomBarBackdrop` to `sheetContentBackdrop`. Decouples the floating dock layer from `MorphingSheetNavPill`'s opacity exit spring, preventing capture texture thrashing when the navbar tabs collapse during Big Island expansion.
  - **Safe Thumbnail Overlap Layout (`IslandComponents.kt`)**: Replaced negative `Arrangement.spacedBy((-12).dp)` in `ExpandedSelectionDispatchContent` with explicit stacked start padding (`padding(start = (index * 24).dp)`) inside an explicitly sized container `Box`.
- **[fix] Tactile Press Optics Standardization Across Desktop Pairing, Device Discovery & Quick Look Surfaces (`PinPairingPanel.kt`, `InboundPairingDialog.kt`, `DeviceListPanel.kt`, `QuickLookModal.kt`, `PullProgressDock.kt`, `DragPillHandle.kt`)**:
  - **Pairing & Inbound Verification Flows (`PinPairingPanel.kt` & `InboundPairingDialog.kt`)**: Standardized `pressProgress` dynamic spring optics across the circular Close button and `PairingActionButton` in `PinPairingPanel.kt`, and the elevated modal container and Cancel button in `InboundPairingDialog.kt`. Every surface couples `bubbleFluidity(onPressedChanged = ...)` with flaring specular glare (`glareIntensity = DefaultGlareIntensity * (1f + 0.60f * pressProgress)`) and physical shadow depression (`elevation = baseElevation * (1f - 0.20f * pressProgress)`).
  - **Device Discovery & Empty-State Demonstration (`DeviceListPanel.kt`)**: Upgraded `DeviceListItemRow` and the `DeviceEmptyState` Demo Action Pill to the unified tactile press optics pipeline, adding press tracking, dynamic specular flares, physical elevation sinking, and hand hover pointers.
  - **Quick Look & Overlay Controls (`QuickLookModal.kt`, `PullProgressDock.kt`, `DragPillHandle.kt`)**: Unified the "Open App" / "Open Folder" action button, header Close button, and "Show in File Location" button in `QuickLookModal.kt`, the circular cancel button in `PullProgressDock.kt`, and the pin button in `DragPillHandle.kt` with live press springs, flaring glare, and tactile depression.
- **[fix] Tactile Press Optics Standardization Across Desktop File Explorer & Device Status Panels (`FileExplorerPanel.kt` & `DeviceStatusPanel.kt`)**:
  - **File Explorer Panel Optics (`FileExplorerPanel.kt`)**: Wired `pressProgress` dynamic spring tracking into Up-Directory circular button, SAF/History mode toggle button, and "Send Files" / "Send Folders" action pills. Each surface now executes dynamic specular glare flare (`glareIntensity = DefaultGlareIntensity * (1f + 0.60f * pressProgress)`) and shadow sinking (`elevation = baseElevation * (1f - 0.20f * pressProgress)`) with live `onPressedChanged` bubble fluidity synchronization.
  - **Device Status Panel Optics (`DeviceStatusPanel.kt`)**: Wired `pressProgress` dynamic spring tracking into the circular Close button and the bottom "Send Files" pill button, pairing `bubbleFluidity` with dynamic specular rim flares and tactile shadow depression on click.
- **[fix] Authentic 1:1 Bubble Fluidity Kinematics, Optical Press Response, Desktop Profile Restoration & QuickActionBar Parity (`BubbleFluidity.kt`, `DynamicPillButton.kt`, `BottomDockPanel.kt`, `QuickActionBar.kt`, `ModifierUtils.kt`)**:
  - **Restored Dedicated Circular Profile Button (`BottomDockPanel.kt`)**: Reverted the Desktop dock Profile button from the hover-expanding stadium pill back to a clean, non-expanding 34x34dp circular avatar button (`CircleShape`) alongside the 2-stage Exit Engine button in a single unified `Row`. Removed artificial spacer clearing hacks (`Spacer(80.dp)`), preserved instant click-to-settings (`onProfileClick`), and added support for live Google profile avatar bitmaps, initial fallback letters, and default assets.
  - **Live Optical Press Feedback Across Dock & QuickActionBar**: Plumbed `onPressedChanged = { isFluidityPressed = it }` and `interactionSource.collectIsPressedAsState()` into `BottomDockPanel.kt` (profile avatar and exit button) and `QuickActionBar.kt` (`DeXQuickActionButton`), driving animated `pressProgress` (0f -> 1f) springs with dynamic specular glare flares (`intensity = DefaultGlareIntensity * (1f + 0.60f * pressProgress)`) and tactile physical shadow sinking (`elevation = baseElevation * (1f - 0.20f * pressProgress)`).
  - **Short-Click Tactile Impulse & Velocity Preservation**: Fixed `BubbleFluidityNode` so short mouse clicks (<70ms) no longer cut off press deformation mid-flight; an internal remaining-impulse completion window guarantees the bubble reaches full squish/swell depth before releasing, and the release spring now captures and preserves `initialVelocity = baseScaleX.velocity` / `baseScaleY.velocity` across both `:core:designsystem` and `DeX/app` to deliver lively high-bouncy oscillation on every click.
  - **Public Glare Constants & Exact Token Parity**: Exposed `DefaultGlareIntensity`, `DefaultGlareWidth`, and `DefaultGlareAngle` as public constants in `:core:designsystem` `ModifierUtils.kt` for cross-module tactile parity. Aligned `LiquidGlassShadowProperties.Unexpanded` with Android's deep atmospheric 23.dp elevation (`alpha = 0.28f`, `offsetY = 18.dp`, `innerRadius = 10.dp`, `innerAlpha = 0.22f`, `innerOffsetY = 2.dp`) and `Expanded` with 28.dp floating sheet elevation.
- **[minor] Standardized DynamicPillButton Adoption for Desktop Profile Dock Button (`BottomDockPanel.kt` & `DynamicPillButton.kt`)**:
  - **Full Centralization**: Migrated the Desktop Profile button in `BottomDockPanel.kt` to the shared `DynamicPillButton` from `:core:designsystem`, eliminating ad-hoc Box/Row container logic and unifying Desktop dock kinematics with 1:1 Android parity.
  - **Authentic Anticipation Physics**: Bound `ExpansionAnchor.Start` via `rememberExpandingAnticipationPhysics`. On hover, the container executes the authentic ~70–75ms anticipation windup (elastic squish and directional nudge) before bounds morph outward to the right.
  - **Exact Android Stadium Dimensions**: Switched to `DynamicDimensions.ProfilePill` (56.dp x 56.dp collapsed circle to 210.dp x 56.dp expanded stadium pill), featuring a 34.dp avatar with a symmetrical 11.dp glass bezel when collapsed.
  - **Android Parity Slot Architecture**: Expanded slot presents a 34.dp circular avatar, 10.dp spacer, bold user display name, and standard `GOOGLE`/`DESKTOP` badge pill with native `DynamicPillDefaults.ContentTransition` and transient optical blur.
  - **Click vs. Hover Separation & Dock Baseline**: Hover drives smooth capsule expansion while clicks at any state trigger `onProfileClick` to open the Settings drawer. Unified the Exit Engine button height to 48.dp/52.dp and adjusted dock spacer clearance to 80.dp for clean horizontal baseline alignment.
- **[minor] Modular Dynamic Dismiss Button, Rolling Odometer & Apple 3-Tier Dynamic Island Spatial Regulation (`DynamicDismissButton.kt`, `RollingOdometerText.kt`, `DynamicPillButton.kt`, `SelectedItemsCounterPill.kt`)**:
  - **Modular Zero-Glass Dismiss Button (`DynamicDismissButton.kt`)**: Built a centralized, reusable dismiss/close button with tactile bubble fluidity physics (`pressScale = 0.88f`, `scalePressSpeed = 350f`, `elasticity = 0.12f`), mechanical haptic feedback (`HapticFeedbackType.TextHandleMove`), and zero liquid-glass or backdrop dependencies, allowing universal reuse across selection pills, search bars (`SheetSearchIsland.kt`), dialogs, and chips without shader overhead.
  - **Direction-Aware Rolling Odometer Physics (`RollingOdometerText.kt`)**: Implemented mechanical vertical rolling odometer animations for numeric digits using direction-aware vertical slides (`slideInVertically` / `slideOutVertically`) with overshoot spring kinematics (`stiffness = 301f`, `dampingRatio = 0.40f/0.56f`) and mechanical haptic ticks on every count increment/decrement, keeping static labels anchored.
  - **Apple-Style 3-Tier Spatial Regulation (`DynamicPillStage` in `DynamicIslandConfig.kt` & `DynamicPillButton.kt`)**: Upgraded `DynamicPillButton` to natively support 3-tier spatial states (`Collapsed` at 0.dp/56.dp, `Compact` at 56.dp capsule, `Expanded` at 180.dp stadium) with continuous stadium geometry (`CircleShape`), direction-aware dual damping, anticipation physics, and transient optical blur dissipation across tier morphs, while preserving 100% backward compatibility for binary 2-state callers.
  - **Mutual Island Regulation in Selection Counter (`SelectedItemsCounterPill.kt` & `Navigation.kt`)**: Connected media tray selection counter to the 3-tier engine: when items are selected and siblings are collapsed, it uncoils into full 180.dp stadium (`Send (N)` + `DynamicDismissButton`); when a sibling expands (Profile NamePill, History, Devices), it gracefully contracts to a 56.dp circular capsule (Send icon + mini rolling odometer badge) without disappearing; tapping the compact capsule uncoils back to full stadium; and clearing selections smoothly collapses it to 0.dp.
- **[fix] Pure Centralized Bounds-Morphing for Selected Items Counter Action Pill (`SelectedItemsCounterPill.kt` & `DynamicPillButton.kt`)**:
  - **Eradicated AnimatedVisibility & Custom Transitions**: Completely removed `AnimatedVisibility`, `expandHorizontally`, `shrinkHorizontally`, `scaleIn`, and `scaleOut` wrappers from `SelectedItemsCounterPill.kt`.
  - **Pure `DynamicPillButton` Reuse**: Connected `SelectedItemsCounterPill` directly to `DynamicPillButton` with `collapsedWidth = 0.dp` at rest and `isExpanded = (selectedCount > 0) && isExpanded && !isSiblingExpanded`.
  - **Authentic Dynamic Expansion**: When items are selected (`selectedCount > 0`), the counter pill dynamically expands from `0.dp` into view just like a button being tapped, using `DynamicMotionConfig.Default` overshoot springs (`0.50f` damping / `170f` stiffness), `ExpansionAnchor.Start` (+32dp nudge, 1.25x swell over 70ms), continuous `CircleShape` stadium capsule geometry, and real-time `LiquidGlassIconButton` backdrop refraction.
  - **Smooth Settle & Collapse**: When items are cleared or sent, it collapses smoothly back down to `0.dp` using centralized collapse springs, while preserving `lastPositiveCount` so text never flashes `Send (0)` during the exit spring.
  - **Undershoot Guard & Immediate 0dp Uncoil**: Updated `DynamicPillButton` with `shouldExpandBounds = isExpanded && (!anticipation.enabled || anticipationState.canExpandBounds || collapsedWidth == 0.dp)` and coerced `resolvedWidth = currentWidth.coerceAtLeast(0.dp)` to prevent negative Dp spring undershoots while allowing immediate uncoil when expanding from zero.
- **[minor] Centralized Dynamic Pill Physics & Optical Blur (`DynamicFluidityConfig` & `TransientContentBlur`)**:
  - **Cross-Platform Shared Design System (`:core:designsystem`)**: Centralized `DynamicIslandConfig.kt` (including `DynamicFluidityConfig`, `DynamicMotionConfig`, `DynamicContentBlurConfig`, `DynamicDimensions`, `DynamicAnticipationConfig`, `DynamicShadowVariants`, and `DynamicPillConfig`) in `commonMain`.
  - **Centralized Parallax Scaling & Jelly Physics (`BubbleFluidity.kt`)**: Upgraded `Modifier.bubbleFluidity` in `:core:designsystem` and `DeX/app` to accept `DynamicFluidityConfig`, adopting the signature tactile parameters (`pressScale = 1.08f`, `pullFactor = 0.14f`, `elasticity = 0.13f`, `scalePressSpeed = 288f`, `scalePressDamping = 0.35f`, `scaleSettleSpeed = 300f`) along with multi-axis jelly stretch kinematics (`stretchX`, `stretchY`) and release damping adjustment.
  - **Zero Desktop Screen Rewrites**: Because all desktop buttons (`QuickActionBar`, `DeviceListPanel`, `BottomDockPanel`, `PinPairingPanel`, `FileExplorerPanel`) already call `.bubbleFluidity()`, the entire Windows UI immediately inherited the dynamic pill tactile feel without screen-level code changes.
  - **Centralized Transient Optical Blur (`TransientContentBlur.kt`)**: Created `Modifier.transientContentBlur(trigger, config, motion)` for smooth 8dp optical blur dissipation during rapid structural transitions, eliminating duplicate manual `Animatable` boilerplate across `DynamicPillButton.kt` and `Navigation.kt`.
  - **Non-Expandable Button Support (`LiquidGlassIconButton.kt`)**: Upgraded `LiquidGlassIconButton` to accept `fluidity: DynamicFluidityConfig` and `contentBlur: DynamicContentBlurConfig`, wrapping child content with `transientContentBlur`.
- **[minor] Dynamic Island Lab — Companion Button Made Fully Expandable (`DynamicIslandPlayground.kt`)**: Replaced the static non-expanding companion `LiquidGlassIconButton` with a second `DynamicPillButton` sharing the exact live-tuned kinematics (`liveMotion`, `liveFluidity`, `livePillExpandedFluidity`, `liveShadows`, `liveColors`, `liveContentBlur`) so every playground slider now drives both pills. Added `isCompanionExpanded` state, mutual exclusivity (expanding one pill collapses the other), extended the screen-level outside-tap dismissal scrim to cover both expanded states, and preserved the companion's original toggle identity (tap flips the Check action state; a dedicated toggle action button lives inside the expanded "Companion Pill" stadium capsule).
- **[fix] Audit Remediation — Server Relay Quota Release, Punch Identity Hardening, Cleartext Leak & Multi-Stage Dockerfile**:
  - **Relay Drop Cleanup Guarantee (`server/RelayRoutes.kt`)**: Placed `try ... finally { RelaySessionRegistry.close(sessionId) }` inside `call.respondBytesWriter` streaming coroutine, ensuring that whether the receiver finishes draining normally or abruptly disconnects/drops mid-stream, the session is promptly closed, cancelling the underlying frame channel to immediately unblock any suspended sender and freeing the tenant's concurrent session quota slot (`MAX_CONCURRENT_SESSIONS_PER_TENANT = 2`). Added route and registry unit tests in `RelayAndPunchRoutesTest`.
  - **Mutual Identity Proof Hardening (`PunchCrypto` & `PunchCryptoChannel`)**: Upgraded punch handshake mutual identity proof from unsalted, publicly-deriveable `identityHash` (derived from email) to `identitySecret` prioritizing unadvertised `googleSub` (`deviceConfig.googleSub.ifBlank { deviceConfig.identityHash }`). Defeats on-path MITM spoofing by known contacts on hostile hotspots. Added regression test `testGoogleSubHardeningDefeatsKnownEmailIdentityHashForgery` in `:core:data` and `googleSubHardeningRejectsEmailHashAttacker` in `DeX/app`.
  - **Eliminated Cleartext Wire Leak (`PunchHelloDto`)**: Removed cleartext `sessionId` from `PunchHelloDto` transmissions over unencrypted initial TCP packets. Direct NAT punch handshakes reveal zero metadata to passive network observers; session IDs and file manifests ride exclusively inside authenticated, sequence-bound AES-256-GCM frames.
  - **Multi-Stage Server Dockerfile & `.dockerignore`**: Upgraded `server/Dockerfile` to a self-contained multi-stage build using `eclipse-temurin:21-jdk-alpine` builder and `eclipse-temurin:21-jre-alpine` non-root runtime (`dex` user), enabling zero-dependency VPS builds directly from `git clone`. Added root `.dockerignore` excluding build artifacts, legacy WPF assets, and Android modules from build context.
- **[fix] Wire protocol compliance & envelope parsing hygiene (Audit Remediation)**: Added `STREAM_TOKEN`, `RELAY_URL`, `FILE_NAME`, `SIZE`, and `PEER_FINGERPRINT` to `FieldNames` in `:core:protocol` and forwarded them in `DeX/app`'s `ProtocolKeys` shim; added golden fixture test `relay_offer_envelope_is_canonical`; eliminated hand-rolled envelope decoding in `MessageHandler.kt` and `WebSocketRoutes.kt` via `ProtocolEnvelope.decodeType`/`decodeData`; replaced raw string literals (`"sessionId"`, `"streamToken"`, `"relayUrl"`, `"fileName"`, `"size"`, `"fingerprint"`, `"targetFingerprint"`, `"peerFingerprint"`) across `WebSocketRoutes.kt`, `DesktopFileSendService`, `WanRelayClient`, `DiscoveryEngine`, `DesktopUdpService`, and `:server`'s `RelayRoutes` with `FieldNames.*`; and updated `docs/ARCHITECTURE.md` to document the KMP `androidMain` targets.
- **[fix] Android punch resume-state memory leak (ROBUST-PUNCH-02)**: Declined or prompt-timed-out punch transfers leaked their per-session resume map forever — `PunchResumeState.mapFor(sessionId)` runs before the acceptance check in `PunchSession.handleIncoming`, but `prune()` only sweeps sessions that were actually accepted. Added `PunchResumeState.discard(sessionId)` and wired it into the declined/timeout reject path; regression test added to `PunchResumeStateTest`; `:app:testDebugUnitTest` green.
- **[minor] Deferred-finding closure: println to structured logging (DX-02)**: Migrated the only production-code `println` calls (`core/designsystem/icons/DeXAnimatedIcons.kt` Lottie asset-failure catch blocks) to Kermit `Logger.e` with a `DeXAnimatedIcons` tag, matching the established logging convention. Remaining `println` uses documented as deliberate in the findings ledger: the server's pre-exit `System.err` FATAL line (emergency channel before any logging exists), manually-run `scripts/*.kts` dev tools, and one Android unit test. `:core:designsystem` compile verified green.
- **[fix] Plan 032 pre-deploy hardening — Caddyfile directive correctness**: Removed `buffer_requests false` and `buffer_responses false` from `server/Caddyfile`; these `reverse_proxy` subdirectives no longer exist in current Caddy 2.x (verified against the live Caddy docs) and would have failed config parse on the first `docker compose up`. The zero-buffer streaming law is preserved: Caddy does not buffer proxied request/response bodies by default, and the already-present `flush_interval -1` flushes each read to the client immediately.
### Added
- **[minor] Direct Big Island Expansion on Selection Counter Pill & Target Device Chooser (`SelectedItemsCounterPill.kt`, `DynamicPillButton.kt`, `DynamicIslandConfig.kt`, `Navigation.kt`)**:
  - **Direct Pill Morphing & Roller Isolation**: Directed Big Island expansion to occur directly on `SelectedItemsCounterPill` itself rather than commandeering the bottom-right profile roller button; the profile roller remains untouched and strictly dedicated to profile/transfer modes.
  - **4-Tier Dynamic Island Spatial Regulation (`DynamicPillStage.FullIsland`)**: Upgraded `DynamicPillStage` with `FullIsland` and equipped `DynamicPillButton` with `fullIslandWidth`, `fullIslandHeight`, `fullIslandGlassConfig`, and `fullIslandContent` slots, enabling any dynamic pill to morph seamlessly from 0.dp collapsed or 56.dp compact into an expansive `(screenWidth - 32.dp) × 140.dp` dynamic island container with Apple-style overshoot springs.
  - **Dynamic Start-Padding & Z-Index Elevation (`Navigation.kt`)**: Animated `counterStartPadding` from `66.dp` down to `0.dp` via spring physics during Big Island expansion, elevating container z-index to `35f` and fading `navPillAlpha` to `0f` so the counter pill gracefully blooms across the full dock width without off-axis drift or overflowing the screen bounds.
  - **Tactile Tap-and-Hold Trigger**: Integrated `combinedClickable(onClick, onLongClick)` across both compact and expanded states of the counter pill; tap triggers immediate default send while long-press triggers mechanical `HapticFeedbackType.LongPress` and blooms into the Big Island.
  - **Self-Contained Dispatch & Dismissal**: `fullIslandContent` embeds `ExpandedSelectionDispatchContent` directly inside the expanded counter pill, displaying thumbnail stack, item count, formatted byte telemetry, and destination device chips for instant dispatch. Dismiss button ('✕'), outside-tap scrim, and Android predictive back gesture seamlessly collapse the Big Island back to the 180.dp stadium pill while preserving selections intact.
- **[minor] Total Payload Size Telemetry for Dynamic Selection Counter Pill (`SelectedItemsCounterPill.kt`, `Formatters.kt`, `Navigation.kt`)**:
  - **Asynchronous Background Size Calculation (`Navigation.kt`)**: Wired a coroutine-backed URI size resolution system using `Dispatchers.IO` and an in-memory session cache (`uriSizeCache`), asynchronously summing total selected bytes without dropping frames on the Compose UI thread even during multi-selection bursts.
  - **Centralized Robust File Size Resolver (`Formatters.kt`)**: Added `Formatters.resolveFileSize(context, uri)` supporting both `content://` (via `OpenableColumns.SIZE` query and `openFileDescriptor` stat fallback) and `file://` (via direct `File.length()`), eliminating duplication across `ShareSheetContent.kt` and UI components.
  - **Apple-Style Two-Line Telemetry Layout (`SelectedItemsCounterPill.kt`)**: Upgraded Tier 2 (Expanded Stadium Pill) to present a clean two-line hierarchical layout: primary action row (`"Send ("` + `RollingOdometerText` + `")"`) on top with 14.sp SemiBold, and secondary payload telemetry (`formattedSize`, e.g. `42.5 MB`) below with 11.sp 75% opacity and graceful ellipsis truncation.
  - **Seamless Collapse Preservation**: Cached `lastPositiveSize` alongside `lastPositiveCount` so telemetry text never flickers to `"0 B"` or pops abruptly during spring collapse transitions.
  - **Compact Tier 1 Cleanliness**: Preserved clean badge aesthetics in Tier 1 (Compact 56.dp Capsule), displaying icon and badge while cleanly hiding payload bytes until uncoiled.
- **[minor] Multiplatform Dynamic Pill Stadium Container (`DynamicPillButton.kt` & `ExpandingAnticipationPhysics.kt`)**:
  - **Multiplatform Stadium Primitive (`:core:designsystem`)**: Created pure-Compose `DynamicPillButton` in `commonMain`, bringing Apple-style fluid overshoot spring kinematics, tactile squish physics, dynamic multi-tier shadow morphing, native frosted surface styling, and directional specular glare (`shinyGlare`) to Compose Desktop and future KMP targets without external backdrop library dependencies.
  - **Strict Stadium Capsule Geometry**: Enforces continuous semicircular caps (`CircleShape`) at all frames, preventing deformation into cards or rounded rectangles during bounds morphing.
  - **RenderThread Anticipation Physics (`ExpandingAnticipationPhysics.kt`)**: Ported hardware-accelerated anticipation squish (1.25x), directional nudge (+32dp / -32dp based on `ExpansionAnchor`), and uncoil rebound kinematics directly into `commonMain`.
  - **Integrated Tactile Fluidity & Optical Blur**: Direct integration with `Modifier.bubbleFluidity` (1.08x swell, 0.14 drag pull, 0.13 jelly elasticity) and `Modifier.transientContentBlur` (8dp peak blur dissipation during structural state changes).
  - **Decoupled Slot API**: Pure generic Compose slots (`collapsedContent: @Composable () -> Unit`, `expandedContent: @Composable (collapse: () -> Unit) -> Unit`) with both granular inline parameter overrides and unified `config: DynamicPillConfig` composite parameter support.
- **[minor] Selected Items Counter Pill (`SelectedItemsCounterPill.kt`)**:
  - **Dynamic Stadium Action Pill**: Added `SelectedItemsCounterPill` which animates into view beside the bottom navigation pill whenever media items are selected in the picker tray.
  - **Kinematics & Dual Actions**: Features direction-aware anticipation (+32dp nudge, 1.25x swell over 70ms with `ExpansionAnchor.Start`), overshoot spring bounds expansion, tactile bubble fluidity, and dedicated send and clear actions.
  - **Responsive Spatial Adaptation**: Compacts dynamically to an icon-only stadium capsule when sibling pills expand, preventing layout collisions.
- **[minor] Desktop Bottom Dock & Send Files Stadium Kinematics (`BottomDockPanel.kt` & `DeviceStatusPanel.kt`)**:
  - **Exit Engine Stadium Morphing (`BottomDockPanel.kt`)**: Replaced manual `RoundedCornerShape(30.dp)` with strict `CircleShape` stadium capsule geometry. Upgraded expansion kinematics from rigid high-damping springs to direction-aware overshoot kinematics (`expandDampingRatio = 0.50f`, `collapseDampingRatio = 0.56f`, `stiffness = 170f`) via `DynamicMotionConfig.Default`.
  - **Transient Optical Blur on Exit Confirmation**: Wrapped `exitText` animated content in `Modifier.transientContentBlur(trigger = confirmationStage)`, delivering an 8dp optical depth dissipation during 2-stage state switches.
  - **Dynamic Elevation & Specular Light**: Upgraded confirmation elevation from 4dp to 8dp with directional `shinyGlare(shape = CircleShape)` and `PointerIcon.Hand` cursor affordances.
  - **Non-Expanding Fluidity Parity (`DeviceStatusPanel.kt`)**: Unified the "Send Files" action pill and header close button into strict `CircleShape` and `DynamicFluidityConfig.Default` (`pressScale = 1.08f`), eliminating legacy hardcoded overrides (`0.95f`/`0.92f`).
- **[minor] Desktop Action Bar, Explorer & Pairing Stadium Modernization (`QuickActionBar.kt`, `FileExplorerPanel.kt`, `PinPairingPanel.kt`)**:
  - **Dynamic Danger Close Pill Kinematics (`QuickActionBar.kt`)**: Upgraded collapsible Danger Close pill expand and shrink transitions from static springs to `DynamicMotionConfig.Default` direction-aware overshoot springs (`expandDampingRatio = 0.50f`, `collapseDampingRatio = 0.56f`, `stiffness = 170f`).
  - **Quick Action Stadium Capsule & Optical Blur (`QuickActionBar.kt`)**: Enforced strict `CircleShape` geometry on all 4 action pills (DND, Mirror, History, Clipboard) and Danger Close. Standardized non-expanding tactile behavior on `DynamicFluidityConfig.Default` (`pressScale = 1.08f`, `pullFactor = 0.14f`, `elasticity = 0.13f`), added hand cursor affordance (`PointerIcon.Hand`), and bound `Modifier.transientContentBlur(trigger = isChecked)` for smooth optical dissipation during toggle transitions.
  - **File Explorer Stadium & Non-Expanding Tactile Feel (`FileExplorerPanel.kt`)**: Upgraded 40dp Up Directory button, 40dp Search / Path indicator pill, and 40dp Mode Toggle button from legacy rounded corners to strict `CircleShape` stadium capsules. Standardized on `DynamicFluidityConfig.Default`, applied `transientContentBlur(trigger = mode)` across Phone SAF and PC History switches, added `PointerIcon.Hand`, and transformed bottom "Send Files" and "Send Folders" actions to stadium geometry.
  - **Pin Pairing Panel Stadium Standardization (`PinPairingPanel.kt`)**: Modernized 28dp header Close button and `PairingActionButton` (Cancel / Use PIN Code) to strict `CircleShape` stadium capsules, integrated `DynamicFluidityConfig.Default` tactile physics, `PointerIcon.Hand`, and `transientContentBlur(trigger = label)` during mode switches.


- **[minor] Liquid Glass History Button Kinematics, Multi-Tier Elevation & Roller Dual-Damping**:
  - **Dedicated Preset (`LiquidGlassConfig.kt`)**: Added `LiquidGlassPresets.HistoryIconButton` with `CircleShape` and `LiquidGlassShadowProperties.Unexpanded` (23dp/18dp outer, 10dp/2dp inner); active view elevates to `LiquidGlassShadowProperties.Expanded` (28dp/24dp outer, 12dp/7dp inner) with theme-aware `primary` tint.
  - **Tactile Bubble Fluidity**: Bound CodeDeX's tuned pointer physics (`pressScale = 1.08f`, `pullFactor = 0.14f`, `elasticity = 0.13f`, `scalePressSpeed = 288f`, `scalePressDamping = 0.35f`, `scaleSettleSpeed = 300f`) to `RollerButtonItem`.
  - **Icon Bounce Kinematics**: Upgraded `iconSpringScale` in `RollerButtonItem` from rigid 500f spring to CodeDeX's tuned overshoot spring (`dampingRatio = 0.40f, stiffness = 301f`).
  - **Direction-Aware Magnetic Roller Springs**: Upgraded `rollerOffset.animateTo` transitions (automatic cycle, gesture release, drag snap) to direction-aware dual damping (`0.40f` moving / `0.56f` settling, `301f` stiffness).
  - **Interactive High/Half Tier Toggle**: Tapping the History button when History screen is open toggles between `SheetTier.High` and `SheetTier.Half`.
- **[minor] Liquid Glass Segmented Control Highlighter Lens Kinematics & Multi-Tier Elevation**:
  - **Direction-Aware Dual Damping Kinematics**: Upgraded highlighter slide spring (`dampingRatio = 0.40f, stiffness = 301f`) and bulge springs (`0.40f` active / `0.56f` settling, `301f` stiffness) in `LiquidGlassSegmentedControl.kt`.
  - **Dynamic Multi-Tier Shadows**: Bound `LiquidGlassShadowProperties.Unexpanded` (23dp/18dp outer, 10dp/2dp inner) at rest and `LiquidGlassShadowProperties.Expanded` (28dp/24dp outer, 12dp/7dp inner) during touch/slide interaction, eliminating resting visual flatness and achieving authentic volumetric glass elevation.
  - **Transient Lens Blur & Optics**: Integrated dynamic 1.5dp optical blur through the highlighter during motion settling to 0dp at rest, with specular glare boost to 0.85f during drag.
  - **Tab Icon Spring Alignment**: Upgraded tab icon selection bounce to CodeDeX's tuned overshoot spring (`dampingRatio = 0.40f, stiffness = 301f`).
- **[minor] Sheet Search Island Kinematics, Multi-Tier Shadows & Transient Blur Integration**:
  - **Dynamic Pill Reusability (`SheetSearchIsland.kt`)**: Refactored the floating search island to delegate directly to `DynamicPillButton`, standardizing the stadium pill morphology and eliminating duplicated spring and shadow logic.
  - **Tuned Overshoot Kinematics**: Bound CodeDeX's direction-aware dual damping (`expandDampingRatio = 0.40f`, `collapseDampingRatio = 0.56f`, `stiffness = 301f`) to horizontal and vertical bounds expansion.
  - **Tactile Bubble Fluidity**: Bound tuned touch physics (`pressScale = 1.08f`, `pullFactor = 0.14f`, `elasticity = 0.13f`, `scalePressSpeed = 288f`, `scalePressDamping = 0.35f`, `scaleSettleSpeed = 300f`) across collapsed and expanded states.
  - **Multi-Layer Liquid Glass Shadows (`LiquidGlassConfig.kt`)**: Bound `LiquidGlassShadowProperties.Unexpanded` (23dp/18dp outer, 10dp/2dp inner) to `LiquidGlassPresets.SearchIconButton` and `LiquidGlassShadowProperties.Expanded` (28dp/24dp outer, 12dp/7dp inner) to `LiquidGlassPresets.SearchIsland` with strict `CircleShape`.
  - **Transient Optical Content Blur**: Applied 75ms rapid rise to 8dp peak blur with elastic spring dissipation during expand and collapse, rendering at zero GPU overhead when settled at rest.
  - **Interactive Search Collapse**: Tapping the search icon on the left inside the expanded pill calls `collapse()` with haptic feedback; text styling bound to `MaterialTheme.colorScheme.onSurface` for automatic light/dark theme adaptation.
- **[minor] Dynamic Island & Profile Button Kinematics, Multi-Tier Shadows, and Squircle Deletion**:
  - **Profile Island Refinement (`Navigation.kt`)**: Upgraded Profile button and expanded island morphing with CodeDeX's tuned kinematics (`expandDampingRatio = 0.40f`, `collapseDampingRatio = 0.56f`, `stiffness = 301f`).
  - **Tuned Bubble Fluidity**: Bound tactile pointer physics (`pressScale = 1.08f`, `pullFactor = 0.14f`, `elasticity = 0.13f`, `scalePressSpeed = 288f`, `scalePressDamping = 0.35f`, `scaleSettleSpeed = 300f`) to the Profile button, active across both collapsed and expanded states.
  - **Transient Optical Content Blur**: Added a 75ms transient optical blur (peak 8dp) with direction-aware spring dissipation during Profile expansion and collapse, rendering at zero GPU cost in resting states.
  - **Multi-Tier Liquid Glass Shadows (`LiquidGlassConfig.kt`)**: Bound CodeDeX's tuned multi-layer outer and inner shadows directly to `LiquidGlassPresets.ProfileIconButton` (unexpanded: 23dp/18dp outer, 10dp/2dp inner) and `LiquidGlassPresets.ProfileIsland` (expanded: 28dp/24dp outer, 12dp/7dp inner).
  - **Squircle Deletion & Playground Consolidation**: Deleted `DynamicIslandButton.kt` completely from the codebase; simplified `DynamicIslandPlayground.kt` to focus exclusively on `DynamicPillButton` stadium morphs.
  - **Zero Regression Guarantee**: Preserved `ExpandedProfileContent` layout and logic, downloading/transfer island, and roller drag gestures verbatim. All 67 Android unit tests and Desktop modules green.
- **[major] Plan 046 executed — Punch Data-Plane End-to-End Encryption (E2EE)**:
  - **Shared Cryptographic Engine (`:core:data`)**: Created `PunchCrypto` (`commonMain`, `androidMain`, `jvmMain`) providing ephemeral NIST P-256 (`secp256r1`) ECDH key agreement, HKDF-SHA256 key schedule (`"dex-punch-session-v1"`, `"dex-punch-auth-v1"`), mutual HMAC-SHA256 proof-of-identity bound to `identityHash` and ephemeral public keys (constant-time verification), and frame sealing/opening with AES-256-GCM sequence AAD binding.
  - **Android Forwarding Shim**: Added `PunchCrypto.kt` in `DeX/app/.../crypto` forwarding directly to `:core:data`.
  - **Encrypted Framed Streaming (`PunchCryptoChannel.kt`)**: Implemented length-prefixed binary frame reader and writer (`4-byte length + [12-byte nonce][ciphertext + 16-byte tag]`) with monotonic sequence numbers and bounded frame sizes (`MAX_FRAME_BYTES`).
  - **Direct Punch Upgrades (`PunchTransferChannel.kt` & `PunchSession.kt`)**: Upgraded phone-to-phone NAT punch data plane from plaintext TCP to fully authenticated and encrypted streams. Ephemeral handshake executes prior to manifest; manifests, resume offsets, file headers, 64 KiB chunks, and completion markers ride inside authenticated frames. Legacy v1 peers cleanly fail with `{"type":"reject","reason":"upgrade_required"}` without hanging or crashing.
  - **Comprehensive Test Coverage**: Added desktop test suite `PunchCryptoTest.kt` in `:core:data` (5 tests) and Android test suite in `DeX/app` (8 tests) verifying key agreement, mutual identity proof validation, rogue identity rejection, replay/reordering defenses, and framed streaming. `:core:data:desktopTest`, `:app:testDebugUnitTest`, `:core:network:desktopTest`, and `:app:assembleDebug` all passing; `spotlessCheck` passing across all 36 tasks.
- **[minor] Plan 044 executed — UI state-holder extraction, Sheet Search Island repositioning & obsolete FloatingPillNavBar cleanup (Android plan-024 Phase 4)**: Per /grill-me alignment, removed obsolete prototype `FloatingPillNavBar.kt` (511 lines) and cleaned up KDocs in `LiquidGlassSegmentedControl.kt`. Repositioned the liquid-glass bouncy expanding Search Island (`SheetSearchIsland.kt`) from the root top app bar to the top-right of the sheet card, visible exclusively when History mode is selected; retired `FloatingTopAppBar.kt` leaving the top screen clean with only the central Dynamic Island. Updated placeholder to "Search history..." and removed device search filtering on `MainScreen.kt`. Decoupled state architecture into `HistoryUiState.kt` (`HistoryState`), `TopIslandState` (profile/island expansion), and a backward-compatibility facade in `TopAppBarState`. Added `HistoryUiStateTest.kt` (7 tests); `:app:assembleDebug`, `:app:testDebugUnitTest`, and `:composeApp:desktopTest` green. Manual soak pending user.
- **[minor] Plan 043 executed — NavBottomSheet drag-state extraction (Android plan-024 Phase 4)**: Extracted pure tier geometry, dynamic gap/radii calculations, golden scrim formula (`baseScrimAlphaFor`), and drag-settle decision engine (`NavSheetDecider`) into `NavSheetModel.kt`. `NavBottomSheet.kt` simplified to delegate geometry, scrim calculation, and gesture settling directly to the extracted models with zero visual/kinematic change (verbatim thresholds: dismiss 50dp, fling velocity 350dp/s, drag commit 36dp, fling dismiss bound 30dp). Added unit test suite `NavSheetModelTest.kt` (13 tests) verifying golden values and all gesture settle actions; `:app:assembleDebug`, `:app:testDebugUnitTest`, and `:composeApp:desktopTest` green. Manual soak pending user.
- **[minor] Plan 042 executed — PunchSession split (Android plan-024 Phase 4)**: Split the 511-line `PunchSession` into verbatim-moved seams: `PunchLineProtocol` (UTF-8 newline framing with 64 KiB hostile-line drop), `PunchSocketConnector` (endpoint registration with TLS cert pinning + simultaneous-open NAT punch, socket lifecycle observed via provider so cancellation semantics are unchanged), and `PunchTransferChannel` (manifest/header framing, resume-offset streaming, completion marker). `PunchSession` retains lifecycle, receiver prompting, and send orchestration; public surface (`start`/`stop`/`sendTo`) unchanged for `DexService`, `PunchSendWorker`, and Koin wiring. All punch wire values and timers preserved byte-identically; `:app:assembleDebug` and `:app:testDebugUnitTest` green. Manual soak pending user.
- **[minor] Plans 042-045 — Android plan-024 Phase-4 entries created**: Grounded plan entries for the deferred high-risk Android refactors: 042 PunchSession split (rendezvous / transfer / line-protocol seams, wire-verbatim), 043 NavBottomSheet drag-state extraction (kinematics byte-identical, backdrop regression guard), 044 UI state-holder extraction for FloatingPillNavBar + TopAppBarState (includes a user decision gate on state-retention semantics), 045 OkHttp/Cronet client consolidation (WP0 audit of all four builder profiles incl. cert-pinning posture). All four require manual soak testing before DONE; ledger rows registered and plan 024 row updated to reference them.
- **[minor] Plan 032 load-test harness** (`server/scripts/loadtest.sh`): production load test for the deployed relay host — `/healthz` liveness, all four unauthenticated 401 gates (relay/punch/sync), the 429 quota gate enforced before first byte, concurrent relay streaming with byte-integrity verification and throughput measurement, punch register/resolve round-trip, sync exchange smoke, and an opt-in 2 GiB session-cap breach probe (`DEX_MB=2050`). Validated against a live fixture-auth server instance: liveness and auth gates pass, authenticated phases fail closed on invalid tokens.
- **[minor] Plan 032 deploy runbook** (`docs/SERVER_DEPLOY.md`): canonical first-deploy procedure via `server/scripts/deploy.sh` + compose (Caddy auto-HTTPS), required user-decision inputs (Hetzner VPS, domain/DNS, Google client ID, GitHub secrets), post-deploy load-test and convergence-test checklist for closing plan 032, rollback protocol, and a flagged decision on the divergent `server-deploy.yml` CI path (bare `docker run`, no TLS — must not target production until aligned with the compose stack).
- **[minor] Plan 032 CI deploy path resolved (Option A, user-approved)**: `.github/workflows/server-deploy.yml` reworked to the single canonical deploy path — CI builds and tests `dex-server-all.jar`, ships the JAR + `server/` source bundle over SSH, and the VPS executes `server/scripts/deploy.sh` (compose + Caddy auto-HTTPS), so TLS, health probing and rollback semantics can never diverge between CI and manual deploys. Server env (`DEX_GOOGLE_CLIENT_ID`, `DEX_DOMAIN`) now lives only in `/opt/dex/server/.env` on the VPS (excluded from the CI bundle, never overwritten by CI); SSH credentials remain the only GitHub secrets. Runbook updated with one-time VPS provisioning steps.

### Removed
- **[major] `AGENTS.md` deleted; superseded by the out-of-repo `~/.gemini/GEMINI.md` (user directive)**: The 87-line agent-operating document is gone from version control. Its content was not discarded — it now lives at `C:\Users\NicoDex\.gemini\GEMINI.md`, which is line-for-line the same 87 lines with one improvement: the mojibake is repaired. The committed copy had UTF-8 read back through CP1252, so every em-dash rendered as `ΓÇö`, `❌` as `Γ¥î`, `⚠️` as `ΓÜá∩╕Å` and the `🚨` heading as `≡ƒÜ¿`; all four now decode correctly. The move out of the repository is what makes the repair meaningful — a mojibake file that is diffed on every commit is a file nobody reads. No source file, build script or CI workflow referenced `AGENTS.md`, so nothing breaks.
  - **What leaves the repo's audit trail with it**: `advisor-plans/003-remove-android-targets.md` grounds its purge of Android targets in "No Android target may be added to the Compose desktop app", and `advisor-plans/011-remove-glow-effects.md` grounds its removal of `subpixelBorderGlow` in "AVOID GLOW effects." Both rules were enforced and both citations now point at a path that is no longer in the repository. Separately, the ecosystem-scope decision this file carried — `core/protocol` as wire-contract law, `composeApp` desktop-only, the Android app independent on a lockstep `ProtocolKeys` until plan 025's integration phase — survives only in the older changelog entry `[major] Governance — AGENTS.md Scope Amendment (user-approved)`, and that entry's final clause is already stale because plan 025 is DONE. Worth noting that commit `57805747` ("give the design system an Android target so both apps share one UI") appears to have amended or outgrown the first rule without recording it anywhere.
  - **Consequence, stated plainly**: the project now has no in-repo governance document. The rules are still enforced — they are simply enforced from a path that does not travel with a clone, and therefore not with a collaborator or a CI runner.

## [10.1.45.0] - 2026-09-03
### Added
- **[major] Plan 032 Phase 6 / Work Package 4 — Cross-Platform WAN Cloud Relay Transfer Integration**:
  - **`IPlatformEngine` Multiplatform Expansion**: Added `downloadWanRelay(sessionId, streamToken, relayUrl, fileName, totalBytes, fingerprint, sourceAlias)` to the shared cross-platform engine contract in `:core:network`.
  - **`MessageHandler` Wire Routing**: Wired `MessageTypes.RELAY_OFFER` handling in shared `MessageHandler.kt`, extracting wire parameters (`sessionId`, `streamToken`, `relayUrl`, `fileName`, `size`, `fingerprint`, `alias`) per `docs/PROTOCOL.md` and routing directly to `engine.downloadWanRelay(...)`.
  - **Android Platform Engine**: Implemented `AndroidPlatformEngine.downloadWanRelay(...)` with fail-closed paired token verification via `DeviceManager.getPairedToken(fingerprint)`, delegating trusted requests to `TcpDownloadService.downloadWanRelay(...)` and `WanDownloadWorker`.
  - **Desktop Platform Engine**: Implemented `DesktopPlatformEngine.downloadWanRelay(...)` with fail-closed paired token verification via `AuthState.pairedTokens.value[fingerprint]`, collision-free destination allocation via `ReceiveStorage.uniqueDest(...)`, and streaming/decrypting frame-by-frame via `WanRelayClient.download(...)` while updating `TransferStateMonitor` and `TransferHistoryRecorder`.
  - **Centralized Path Sanitization**: Extracted and centralized collision-free file naming logic into `ReceiveStorage.uniqueDest(...)`, eliminating duplicate code between `DesktopPullService` and `DesktopPlatformEngine`.
  - **Desktop Outbound WAN Relay Transfer**: Integrated `sendViaWanRelay` into `DesktopFileSendService` when `deviceConfig.syncHostUrl` is configured, opening relay sessions via `WanRelayClient`, prompting remote peers with `MessageTypes.RELAY_OFFER`, and streaming AES-256-GCM sealed chunks concurrently with progress telemetry, falling back seamlessly to LAN relay if unset or unreachable.
  - **Zero UI Disruption Guarantee**: Zero modifications to UI composables, layouts, screens, or experimental components in either Windows or Android.

## [10.1.44.0] - 2026-09-03
### Added
- **[major] Plan 030 Phase 5 — Android Platform Engine Adapter & Network Multiplatform Expansion**:
  - **KMP Android Target for `:core:network`**: Added AGP 9.3.1 `com.android.kotlin.multiplatform.library` target to `core/network/build.gradle.kts` with JVM 17 bytecode alignment, allowing client interfaces and models to compile for Android while keeping desktop-only Netty server and JmDNS cleanly isolated in `desktopMain`.
  - **Android Platform Actuals (`PlatformUtils.android.kt`)**: Implemented platform information actuals in `:core:network` resolving device name, model, and declaring platform type as `"mobile"`.
  - **Android Monorepo Dependency Resolution**: Linked `:core:network` into `DeX/settings.gradle.kts` and `DeX/app/build.gradle.kts`, adding `ktor-server-test-host` catalog definition and using dynamic `findProject(":server")` evaluation to guarantee clean cross-project compilation.
  - **Android Platform Engine Adapter (`AndroidPlatformEngine.kt`)**: Created the native Android implementation of `com.dexstudios.dex.core.network.engine.IPlatformEngine` in `DeX/app`, bridging shared core commands (pairing notifications, clipboard text synchronizing, and batch downloading) into native Android services (`NotificationHelper`, `ClipboardManager`, and `TcpDownloadService`).
  - **Zero UI Disruption Guarantee**: Zero modifications to UI composables, layouts, screens, or experimental components in either Windows or Android.

## [10.1.43.0] - 2026-09-02
### Added
- **[major] Plan 030 Phase 4 — Device Discovery & Registry Unification**:
  - **Bidirectional DTO & Domain Bridges (`ProtocolDto.kt`)**: Added type-safe converters between Android's `RegisterDto`/`DiscoveredDevice` and the shared `:core:domain:discovery.DiscoveredDeviceInfo`/`ObservedDevice` models.
  - **Discovery Configuration Centralization (`NetConfig.kt`)**: Pinned `DEVICE_CAP` (100) and `NSD_DISCOVERY_TTL_MS` (20,000L) to delegate directly to `DeviceRegistry.MAX_DEVICES` and `DeviceRegistry.FRESHNESS_MS`.
  - **Shared Discovery Registry Engine (`DiscoveryEngine.kt`)**: Integrated the shared `:core:domain:discovery.DeviceRegistry` inside Android's `DiscoveryEngine`, synchronizing discovery lifecycles (`start()`, `stop()`, `clear()`, `addDevice()`) and exposing `registry` to shared consumers while preserving `devices: StateFlow<Map<String, DiscoveredDevice>>` for seamless UI zero-breakage.

## [10.1.42.0] - 2026-09-02
### Added
- **[major] Plan 030 Phase 3 — Domain Layer Multiplatform Expansion & Pairing Logic Centralization**:
  - **KMP Android Target for `:core:domain`**: Configured AGP 9.3.1 `com.android.kotlin.multiplatform.library` with JVM 17 bytecode alignment and multiplatform host unit tests in `core/domain/build.gradle.kts`.
  - **Android Build System Wiring (`:core:domain`)**: Linked `:core:domain` into `DeX/settings.gradle.kts` and added `implementation(project(":core:domain"))` to `DeX/app/build.gradle.kts`.
  - **Pairing & Identity Proof Centralization**: Wired `ProtocolKeys.PIN_LENGTH` to delegate directly to `PairingEngine.PIN_LENGTH` (pinned to 5 digits across the ecosystem) and updated Android identity challenge proof-of-possession to consume `com.dexstudios.dex.core.network.HashUtils.hmacSha256Base64`.
  - **Zero UI Disruption Guarantee**: Windows desktop UI and Android mobile UI (including in-progress, deferred, and experimental UI files) remain completely preserved and untouched.

## [10.1.41.0] - 2026-09-02
### Added
- **[major] Plan 030 Phase 2 — Cryptographic Engine Unification & Multiplatform Shared Data**:
  - **KMP Android Targets for `:core:sync` and `:core:data`**: Enabled multiplatform Android compilation via AGP 9.3.1 with JVM 17 bytecode alignment and host unit tests across both modules.
  - **Android Hardware-Accelerated Cryptographic Actuals**: Implemented `RelayCrypto.android.kt` and `HashUtils.android.kt` in `:core:data`, providing standard `javax.crypto` AES-256-GCM AEAD, RFC 5869 HKDF-SHA256 session key derivation, and HMAC-SHA256 identity proof primitives.
  - **Android Dependency Resolution & Gradle Catalog Sync**: Linked `:core:sync` and `:core:data` into `DeX/settings.gradle.kts` and `DeX/app/build.gradle.kts`, adding missing catalog entries to ensure synchronized dependency resolution.
  - **Compile-Time Cryptographic Forwarding Shim (`RelayCrypto.kt`)**: Replaced duplicate cryptographic implementation in `DeX/app` with a forwarding shim delegating directly to `com.dexstudios.dex.core.network.RelayCrypto`. Single shared cryptographic engine now drives Desktop, Android, and future mobile peers.

## [10.1.40.0] - 2026-09-02
### Added
- **[major] Plan 030 Phase 1 — Android Shared Core Integration & Protocol Wire Parity**:
  - **KMP Android Multiplatform Target in `:core:protocol`**: Applied modern AGP 9.3.1 `com.android.kotlin.multiplatform.library` with `android { ... }` alongside `jvm("desktop")`, configured with explicit JVM target 17 bytecode compatibility and enabled host unit tests (`withHostTest {}`).
  - **Android Project Build Integration**: Linked `:core:protocol` into `DeX/settings.gradle.kts` via directory mapping, resolving the multiplatform leaf library into the Android build pipeline without polluting `composeApp`.
  - **Compile-Time Protocol Forwarding Shim (`ProtocolKeys.kt`)**: Refactored `DeX/app`'s `ProtocolKeys` to forward directly to `com.dexstudios.dex.core.protocol.FieldNames`, `MessageTypes`, and `ProtocolEnvelope`. Zero breaking changes for existing Android call sites, while eliminating wire-contract drift permanently at compile time.
  - **Dual-Platform Test Verification**: Host unit tests (`testAndroidHostTest`), golden fixture tests, and desktop test suites (`desktopTest`) verified green across both Android and Desktop Gradle targets.

## [10.1.39.0] - 2026-09-02
### Added
- **[major] Cloud Relay Deployment & Production Ops (Option 2 / Plan 032)**:
  - **Unbuffered Caddy TLS reverse proxy (`server/Caddyfile`)**: Configured with `buffer_requests false`, `buffer_responses false`, and `flush_interval -1` to enforce zero disk buffering across WAN transfers. Full HTTP/2 and HTTP/3 QUIC support with automated Let's Encrypt certificates.
  - **Docker Compose orchestration (`server/docker-compose.yml`)**: Production multi-container definition with memory cap (1536M), non-root `dexserver` user, healthcheck against `/healthz`, and persistent Caddy volumes.
  - **Automated deployment (`server/scripts/deploy.sh`)**: One-command Ubuntu 24.04 provisioning script with dependency validation, fat JAR compilation, container build, and health liveness verification.
- **[major] Android Phone-Side Streaming WAN Receiver (Option 3 / Plan 032)**:
  - **Cryptographic parity (`RelayCrypto.kt`)**: Implemented HKDF-SHA256 session key derivation and sequence-bound AES-256-GCM AEAD decryption in `DeX/app`. Monotonic 8-byte big-endian sequence verified in AAD; drops, replays, and corruptions fail closed. Pinned by 8 property unit tests.
  - **Streaming receiver worker (`WanDownloadWorker.kt`)**: WorkManager foreground service (`FOREGROUND_SERVICE_TYPE_DATA_SYNC`) streaming frames directly from OkHttp into SAF document output streams with bounded ~256 KiB heap footprint. Includes ETA/speed smoothing, cancellation handling, and `TransferHistory` logging.
  - **Wire contract routing**: Added `RELAY_OFFER` (`relay-offer`) to `core/protocol`, golden fixture tests, `ProtocolKeys`, and `MessageHandler.kt`.
- **[major] Plan 024 Phase 3 — Structural Centralization & Service Extraction**:
  - **Critical bug fixes**: Corrected layout toggle in `HistoryScreen.kt` where `HistoryViewMode.LIST` mapped back to `LIST`, making grid view unreachable; eliminated `DeviceManager` `lateinit prefs` crash-before-init hazard by introducing safe lazy initialization and defensive fallbacks.
  - **Transfer foreground delegate (`TransferProgressNotifier.kt`)**: Consolidated WorkManager foreground notification creation, Android 14+ `ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC` enforcement, channel binding, and cancel pending intent handling across `UploadWorker` and `WanDownloadWorker`. Pinned with unit tests.
  - **Pairing isolation (`PairingCoordinator.kt`)**: Decoupled pairing state machine, tie-breaking race condition resolver, PIN countdown timeouts, and zero-knowledge HMAC-SHA256 identity proof responses from `MessageHandler.kt` into dedicated `com.dexstudios.dex.network.pairing.PairingCoordinator`. Pinned with unit tests.
- **[minor] Plan 024 Phase 2 — Android Mechanical De-duplication & Centralization**:
  - **`SettingsSwitchRow` shadow merge**: Deleted private shadow implementation in `SettingsScreen.kt` and consolidated into `SettingsComponents.kt` with circular icon container support.
  - **Centralized `Formatters.kt`**: Extracted canonical byte size (`formatBytes`), duration (`formatDuration`), and speed (`formatSpeed`) formatters into `ui/util/Formatters.kt`. Refactored `HistoryScreen`, `MediaPickerTray`, and `ShareSheetContent`. Pinned with unit tests.
  - **Standardized `UploadWorkRequestFactory`**: Unified repeated `OneTimeWorkRequestBuilder<UploadWorker>` construction across `AppFunctions`, `Navigation`, `ShareTargetActivity`, and `PendingShareForwarder`. Pinned with unit tests.
  - **Release APK hygiene**: Isolated developer sandbox `LiquidGlassExperiment.kt` to `src/debug`, stripping experimental code from production release artifacts.

## [10.1.38.0] - 2026-09-02
### Added
- **[minor] Round-3 hardening — client law mirror, streaming timeout, botnet caps, shutdown hygiene**:
  - **Client-side legal-collections law (`SyncEngine`)**: `mutate` rejects illegal collections with a contract error and `mergeIncoming` IGNORES them — the client mirror of the server's door law. A hostile/buggy host answering with unknown collections (or crafted prefix variants like `devices-x`) can no longer plant garbage rows in local storage. `DataStoreSyncStorage` adds defense-in-depth: dots are rejected in collection/key segments (namespace-collision guard for the prefix scan).
  - **WAN streaming timeout fix (transfer-killing bug I introduced)**: the download's whole-request 120s timeout aborted any transfer slower than 2 minutes total (multi-GB files over slow uplinks die mid-stream). Now connect (10s) + inactivity (60s) guards only — the pattern the LAN pull service already uses — while control-plane calls (open/complete/close/push) keep the 120s cap.
  - **Punch table GLOBAL cap (10,000)**: the per-tenant cap alone never bounded total memory — a botnet of throwaway accounts could each register 64 entries and OOM the host. New tenants are rejected first; established tenants keep refreshing (never wedged by junk).
  - **`SyncBridge.stop()`**: the bridge's supervisor scope was never cancelled — a straggler `engine.mutate` after DataStore teardown crashed as an uncaught exception in whatever ran next (the same pollution class the MessageHandler fix addressed). Now cancelled by the shutdown coordinator; late enqueues are dropped (offline-first: re-queued next session).
- **[minor] Clock-persistence write amplification fixed**: `storeClock` fired on EVERY merged record (a 5k-record bootstrap = 5k DataStore writes for one logical state change). Now persisted only when the clock actually advanced — pinned by the existing restart-causality test.

## [10.1.37.0] - 2026-09-02
### Added
- **[major] Delta Sync (cursor-based) — protocol + host + client (round-2 enhancements)**:
  - **Wire law (core/sync)**: `SyncExchangeRequest.sinceHostSeq` (absent = full snapshot — backward compatible with every deployed client) + `SyncExchangeResponse.hostSeq/hasMore` + shared `SyncLimits.MAX_RECORDS_PER_RESPONSE` (5k). One definition; host and every peer consume it.
  - **Host**: `SyncHostStore` stamps each accepted record with a per-tenant monotonic sequence; `snapshotSince(tenant, since)` returns only newer records, seq-ordered, batched with hasMore. An up-to-date client's 5-minute exchange is now an empty no-op pull instead of a full-subtree download. Route honors the cursor, bounds `deviceId` (256 chars).
  - **Client**: `SyncEngine.flush` sends the persisted cursor, drains hasMore pages immediately (bounded at 8 pages — a hostile host cannot spin the loop), and advances the persisted cursor only after a fully-merged response. `DataStoreSyncStorage` persists the cursor alongside the HLC state. Test-pinned: cursor persisted after clean flush, delta windows return only newer records, idle exchange = 0 records.

### Fixed
- **[major] HLC clock persistence (causality bug)**: the engine never persisted its advanced HLC state — after a restart, a device could issue timestamps that LOSE HLC-LWW conflicts against its OWN pre-restart records (silent data regression: your newer write reverts to your older one). Clock state is now persisted with every mutation and every merged remote record; the restart contract is pinned by a test where session 2 (restored clock) must supersede session 1 and reject session-1 replays.
- **[major] Relay frame sequencing (cryptographic replay/reorder/gap defense)**: sealed relay frames now bind their sequence number via AES-GCM AAD (`sealFrame`/`openFrame`). A duplicated frame (HTTP retry), a reordered frame, or a gap fails authentication on the receiver — previously any of these silently corrupted the file. Adversarial tests: replay-at-wrong-seq, reorder, gap, and seq-uniqueness all fail closed; the WAN client uses sequenced frames end-to-end.
- **[minor] Cancellation hygiene**: a cancelled `flush` (shutdown/scope death) no longer swallows `CancellationException` — deltas re-queue and the cancellation propagates (no zombie coroutine states).
- **[minor] Client-side response bound**: the transport refuses sync responses above 64 MiB before parsing — a hostile/buggy host cannot OOM the client.
- **[minor] Flush jitter**: the scheduler sleeps interval ± 30s randomized — a fleet of devices no longer flushes on the same wall-clock grid (thundering-herd de-sync). Test seam pins jitter to 0 for deterministic assertions.
- **[minor] Synced-history GC**: `compact()` now trims local synced HISTORY to the freshest 500 records (matching the desktop UI window) — unbounded DataStore growth otherwise. Test: 602 records → 500 freshest survive, oldest trimmed first.

## [10.1.36.0] - 2026-09-02
### Fixed
- **[major] Backend Edge-Case Hardening Pass (security, memory, concurrency, DoS)**:
  - **SECURITY — punch rendezvous auth (plan-032 law violation)**: `/punch/register` and `/punch/resolve` previously accepted ANY caller; now both require the verified Google ID token, entries are tenant-scoped (cross-account resolve returns indistinguishable 404 — no account-membership oracle), input lengths are bounded, and a per-tenant 64-entry cap with sweep-on-every-request prevents table poisoning/DoS. New tests: unauthenticated/forged rejection, cross-account isolation.
  - **Memory discipline — `WanRelayClient.download` streamed**: previously buffered the ENTIRE file in memory (a 10 GiB WAN transfer would OOM the desktop); now decrypts frame-by-frame straight to `OutputStream` via the response channel (KiB-scale memory regardless of file size). Frame parser hardened against hostile lengths (negative/oversized → fail closed mid-stream).
  - **WAN failure semantics**: `upload` now signals `/complete` ONLY on a fully-pushed stream and hard-closes the session on ANY failure (previously a failed upload completed the channel, letting the receiver accept a truncated file as complete); blank paired-token and blank target guards added; 120s request timeouts on every relay call (a wedged host fails the request instead of stalling the transfer forever).
  - **Sync exchange timeouts**: `HttpSyncTransport` gets a 90s request timeout — a hung sync host now fails the flush (engine re-queues + backs off) instead of blocking the flush loop indefinitely.
  - **Concurrency — domain state machines serialized**: `DeviceRegistry` (beacon threads + telemetry + roster + sweep could lose updates or double-evict), `TransferUseCase` (progress/complete/remove could interleave, flipping complete→in-flight or losing a removal), and `RelaySessionRegistry.openSession` (parallel opens could both pass the quota count-then-act) now guard read-modify-write sequences.
  - **SyncEngine re-queue regression fix**: a failed exchange re-queued its drained deltas unconditionally, which could OVERWRITE a newer delta queued mid-exchange; re-queue now only restores a record when no newer HLC for the same key arrived (regression test: newest write wins).
  - **Server DoS bounds**: sync exchange rejects oversized bodies (Content-Length pre-check + body-char bound) and delta batches >1000 BEFORE parsing; `SyncHostStore` caps records per tenant at 20,000 (hostile accounts can never OOM the host; existing keys always remain updatable — the cap never wedges an account).
  - **Ops — `/healthz` + Dockerfile HEALTHCHECK fix**: the old healthcheck probed an auth-gated route (always 401 → container restart-looped on a perfectly healthy server). New unauthenticated `/healthz` liveness endpoint; Dockerfile updated to probe it.
- **[minor] Concurrency load test**: four parallel relay sessions (two tenants × the per-tenant cap) pump + drain concurrently through the bounded channels — all frames arrive intact, all sessions release quota (registry-level).

## [10.1.35.0] - 2026-09-02
### Added
- **[major] E2EE Relay Crypto + WAN Orchestration (plan 032 WP2)**:
  - **`RelayCrypto` (core/data, KMP expect/actual)**: the end-to-end encryption key schedule for WAN relay transfers — HKDF-SHA256 (RFC 5869 extract-then-expand) over the paired token (IKM) + relay sessionId (salt) with "dex-relay-v1" domain separation, yielding AES-256-GCM per-chunk AEAD (random 96-bit nonces, 128-bit tags). Both peers derive the identical key; no key material ever crosses the wire — the relay stays an unknowing postman by construction. JVM actuals use javax.crypto exclusively (zero hand-rolled primitives). 10-test suite: deterministic peer derivation, per-session key uniqueness, nonce randomness, 0B–1MiB+ round-trips, wrong-key/tamper/truncation fail-closed, independent multi-chunk streams.
  - **`WanRelayClient` (core/network)**: desktop WAN transfer orchestration — authenticated relay session open, sender streams 256 KiB chunks sealed as `[4-byte length][sealed]` frames (framing rides INSIDE the opaque stream; the relay learns only chunk sizes it already quota-accounts), explicit `/complete` termination, receiver drains and opens every frame under the same derived key with zero plaintext leakage on any AEAD failure. 5 orchestration tests run against the REAL server module's relay routes (embedded), including 37-chunk framing-integrity and per-test quota hygiene.
- **[major] Server relay data-plane defect fixed (found by the orchestration tests)**: the original SharedFlow pass-through had no completion semantics — the receiver's HTTP response never terminated (infinite hang) and subscriber-less emissions were silently dropped. Rewritten as a capacity-bounded Channel (64 frames ≈ 16 MiB): an outrunning sender suspends at capacity (bounded-memory law now mechanically enforced), `/complete` closes the channel so the receiver's drain always terminates, and an idempotent `/close` releases quota immediately.

## [10.1.34.0] - 2026-09-02
### Added
- **[major] core/domain Clipboard Sync Use Case (plan 029 DONE)**:
  - **`ClipboardSyncUseCase` (core/domain/clipboard)**: the platform-neutral clipboard sync brain — the content-hash **echo guard** (received content is written locally AND hash-marked so the platform's own change event never re-broadcasts it, killing the classic two-device infinite copy loop), the enable policy (injected value source — the UI toggle drives it live), Text-XOR-Image payload lanes, and send-failure propagation so callers own fallback channels. `ClipboardAccess` + `ClipboardSender` ports; zero sync dependency by design (clipboard content is real-time P2P only — the privacy law restated in code). 8-test contract suite pins every semantic.
  - **Desktop wiring**: ONE process-wide instance (NetworkModule.jvm: AWT access + WS-broadcast sender, eagerly resolved at server start so the guard exists before any frame arrives). The server receive path (`WebSocketRoutes` `set-clipboard`) routes through the same shared instance via `ClipboardSyncState.applyRemoteText` — receive and change-listener consult the SAME echo guard. `ClipboardSyncService` is reduced to AWT flavor-listener plumbing; the Windows ADB fallback (bundled platform-tools, bounded process) lives in `DesktopClipboardSender` (WS-first, ADB only when no live session).
- **[minor] Governance**: `AuthState` disposition decided and recorded in plan 029 — it stays in `core/network` (it is the DeviceManager persistence mirror, not domain logic); plan 030's Android integration is the decision point where a shared mirror is re-evaluated with full information.

## [10.1.33.0] - 2026-09-01
### Added
- **[major] core/domain Discovery & Roster Registry (plan 028 DONE)**:
  - **`DeviceRegistry` (core/domain/discovery)**: the observed-device state machine extracted to the domain layer — fingerprint-keyed replace-on-change detection (ip/info/viaWan/viaRoster), 100-entry DoS cap with oldest-lastSeen eviction, 20s-freshness/10s-sweep TTLs, telemetry merge (battery/isCharging/wifiSsid + lastSeen refresh), roster upsert lane (`viaRoster=true`, no TTL — roster entries are not beacon-driven), and blank-fingerprint rejection. Every number and rule migrated EXACTLY from the live `DiscoveryEngine`, pinned by a 12-test contract suite.
  - **Ports**: `KnownPeerPersistence` (desktop's PcMemory already implements the shape; formal wiring lands with the first non-desktop consumer) and `DiscoveryProbe` (per-platform transport plug-point).
  - **`DiscoveryEngine` is now the desktop adapter**: DTO↔domain mapping at the network boundary; the registry owns state; the adapter keeps platform feeds (JmDNS/UDP beacons, identity re-advertisement, dual-port UDP + HTTPS/HTTP manual probe) unchanged. The legacy wire-typed `devices` flow is bridged with SYNCHRONOUS write-through — every existing consumer (UI, engines, routes) compiles and behaves identically; the full legacy DiscoveryEngineTest (disclosure rule, cache semantics, probe parsing) passes unmodified against the registry-backed adapter.

## [10.1.31.3] - 2026-09-01
### Added
- **[minor] Sync Client Loop Closed (plan 031 WP4 — plan now DONE)**:
  - **`DesktopSyncScheduler`**: the always-on flush loop — 5-minute periodic exchange that also PULLS host records when the queue is empty (fresh-boot convergence), idles safely when sync is disabled (no host configured) or signed out (queued deltas retained, never dropped), and backs off on failure (cadence-magnitude — an unreachable host never becomes a busy loop). Started with the server lifecycle, cancelled by the desktop shutdown coordinator (queued deltas persist to DataStore — offline-first).
  - **Settings-gated sync host**: `DeviceConfig.syncHostUrl` (persisted, empty = disabled, zero hardcoded endpoints); the transport resolves it per exchange so a settings change takes effect without restart (test-pinned).
  - **Live Google ID token for sync auth**: `GoogleOAuth` now retains the raw ID token in memory (process-lifetime only — never persisted, cleared on sign-out) and the transport presents it as the exchange bearer.

### Fixed
- **[major] SyncEngine convergence defect**: `flush` previously returned early on an empty delta queue, so a device with no local changes NEVER pulled host records — breaking the "new device instantly inherits history/settings" promise. Empty-delta flushes now still perform the exchange.
- **[minor] DeviceConfig init race**: the async DataStore hydration could clobber a `syncHostUrl` write that fired before initialization completed (any early settings write would silently revert). Init now never overwrites a setter-touched flow — the newest user intent always wins.

## [10.1.32.0] - 2026-09-01
### Added
- **[major] `server/` Module — Streaming E2EE Relay + Sync Host (plan 032 WP1)**:
  - **New JVM module `server/`** (Ktor 3.x Netty): the self-hosted cloud peer for the Hetzner VPS. Consumes ONLY `core/protocol` + `core/sync` (the two wire laws) — structurally incapable of growing desktop dependencies. Shadow fat JAR (`dex-server-all.jar`), non-root Dockerfile (streaming law = zero disk writes), GitHub Actions deploy workflow (all credentials via Actions secrets, env-only config: `DEX_PORT`, `DEX_GOOGLE_CLIENT_ID`).
  - **Google ID Token auth** (`GoogleIdTokenVerifier`, current documented approach — research-verified): signature/iss/aud/exp against Google's cached public keys; the tenant subtree is derived ONLY from the verified `sub` claim (the same `googleSub` namespace the trust model uses). The server REFUSES to boot without real verification (fixture verifier double-gated for dev only) — a silent open relay is the one failure mode that must never ship.
  - **Sync host surface** `/sync/v1/exchange`: the core/sync wire law verbatim — same `SyncExchangeRequest/Response` DTOs, same `supersedes` HLC-LWW law as every peer; in-memory tenant store (cross-tenant access structurally impossible); illegal collections dropped at the door. 6 contract tests: auth gates, tenant isolation, merge law, stale-resend immunity, illegal-collection rejection.
  - **NAT-punch rendezvous** `/punch/register` + `/punch/resolve`: 5-min TTLs (desktop parity), self-contained JSON responses.
  - **Streaming relay** (`RelaySessionRegistry` + REST surface): quotas BEFORE first byte (2 concurrent sessions/tenant, 2 GiB/session, 10-min idle + 1-h hard TTL — CX22 budget), bounded SharedFlow pass-through — content NEVER touches disk, bytes stay OPAQUE end-to-end (the relay structurally cannot read content; session keys live on peers), data plane gated by the unguessable per-session stream token. 11 contract tests: auth/token gates, quota rejection, opaque byte pass-through, session lifecycle, punch round-trips.
- **[minor] Root build hardening**: the `allprojects` test-router task now registers only for KMP/Android projects — the previous unconditional `tasks.register("test")` collided with the Java plugin's built-in `test` task and broke plugin application for every JVM module (the first one being `server/`).

### Changed
- **[fix] Android DeX UI Visibility & Native RenderNode Crash Fix**:
  - **LaunchedEffect Entrance Trigger**: In `NavBottomSheet.kt`, replaced the single-key `remember(totalHeightPx)` with a persistent `Animatable(0f)` and a `LaunchedEffect(totalHeightPx, initialTier)` entrance animation. This prevents the bottom sheet from getting stuck at height 0 (100% collapsed translation off-screen) due to missing `Lifecycle.Event.ON_RESUME` on cold launch.
  - **Backdrop RenderNode Recursion Fix**: Removed self-referential `.layerBackdrop(sheetContentBackdrop)` modifier from `MorphingSheetNavPill` and eliminated the duplicated `MorphingSheetNavPill` composable invocation in `Navigation.kt`. This eliminates cyclic backdrop sampling in `libhwui.so`, resolving a fatal native `SIGSEGV` (stack overflow in `RenderNode::prepareTreeImpl`) on Vulkan-rendered devices.
- **[minor] Plan 032 status**: WP1 DONE (module + all three surfaces + deploy scaffolding, 17 tests green); follow-ups are client-side WAN wiring, E2EE session-key plumbing, load testing, and first deploy (user decisions: VPS provisioning, domain/DNS).

## [10.1.31.2] - 2026-09-01
### Added
- **[minor] Sync Transport + Feature Wiring (plan 031 WP3)**:
  - **Sync REST wire law (`core/sync`)**: `SyncExchangeRequest`/`SyncExchangeResponse` DTOs + `SyncEndpoints` paths defined once in the pure sync module — plan 032's server consumes these exact definitions, making client↔host exchange drift structurally impossible. Auth is the live Google ID token; the tenant is the verified `googleSub` (the same identity namespace the trust model already uses — never a Firebase UID).
  - **`HttpSyncTransport` (core/network)**: authenticated Ktor POST exchange with failure propagation to the engine (offline-first: a failed exchange re-queues, never loses data). 4 embedded-server tests: full DTO round-trip, HTTP error propagation with status surfaced, blank-token refusal ("sign in first"), empty-delta legality.
  - **`SyncBridge` (core/data)**: the single choke point from desktop domain state into the sync engine — HISTORY records (metadata only by construction of the model), the own-device DEVICES roster card (alias/deviceModel/platform, published at server start), and DEVICES tombstones on identity reset. Koin-optional: absent engine means local-only operation, never a startup failure.
  - **Wiring**: `TransferHistory.log` returns its record (recorder queues sync mutations without re-reading storage); `TransferHistoryRecorder` bridges every history write through the bridge; `TrustRevocationService.revokeAll` tombstones the old fingerprint before rotating identity; `DeXServer.start` attaches the engine and publishes the roster card, failure-tolerant.
- **[minor] Plan 032 amended**: the future `server/` module consumes `core/sync` for the sync wire law in addition to `core/protocol`.

## [10.1.31.1] - 2026-09-01
### Added
- **[minor] Sync Persistence Layer (plan 031 WP2)**:
  - **`DataStoreSyncStorage` (core/data)** — the desktop `SyncStorage` adapter: one serialized `SyncRecord` per `(collection, key)` under `sync.*` preference keys plus the persisted HLC state; corrupt entries and clock values degrade to absent (never block startup or crash a flush — the repo-wide persistence tolerance rule). 8-test contract suite: payload + tombstone round-trips, per-collection snapshots, purge, clock persistence across adapter restarts, corrupt-entry tolerance.
  - **DI wiring (NetworkModule)** — `SyncStorage` over the app's DataStore, `HybridLogicalClock` on the platform wall clock with persisted state restored (monotonic-only) at graph construction, `SyncEngine` with `deviceId = DeviceConfig.fingerprint`.
  - **Layering hardened**: `core/sync` is now a pure leaf (protocol + coroutines + serialization; the `HashUtils` default clocks were removed — HLC and engine take mandatory wall-clock injection), preventing the `sync ↔ data` dependency cycle. Final graph: sync (pure) ← data (adapter) ← network (composition).

## [10.1.30.2] - 2026-09-01
### Added
- **[major] core/domain Layer — Transfer Registry Slice (plan 027)**:
  - **`TransferUseCase` & `TransferModels`**: Platform-neutral transfer session registry — `TransferSession` (verbatim legacy `TransferStateMonitor` shape), `TransferFile`, `TransferOffer`, `TransferProgress`, `TransferOutcome`; register / reportProgress / markComplete / completeSession (with 6s linger) / removeSession; history direction (`received`/`sent`) and status (`success`/`failed`) constants frozen by test.
  - **Pinned legacy contract**: `markComplete` never auto-removes — callers own entry lifetimes (desktop dashboard + overlay tests depend on it); progress reports replace fields verbatim; blank session ids never register.
  - **Facade + single history funnel**: `core/network`'s `TransferStateMonitor` now delegates to the domain use case (public API byte-identical; one process-wide instance via Koin with partial-DI-safe fallback); `TransferHistoryRecorder` is the only writer of `TransferHistory.log` across ShareRoutes (upload success/failure), DesktopPullService (pull success/failure), and DesktopFileSendService (sent success/failed).
  - **Contract suite (`TransferUseCaseTest`)**: 9 tests — register/replace semantics, unknown-session no-op, linger timing, no-auto-removal pin, constant freezes.
- **[major] core/sync Layer — Offline-First Metadata Sync Engine (plan 031, Work Package 1)**:
  - **New module `core/sync`**: offline-first, metadata-only sync between DeX peers via the self-hosted sync host (decision settled 2026-08-31: Hetzner VPS, not Firebase). Depends only on `core/protocol`, `core/data` primitives, coroutines, serialization.
  - **`HybridLogicalClock`**: Kulkarni-style `physical.counter` timestamps — strictly monotonic under frozen or backwards wall clocks; causally absorbs remote stamps (`receive` beats both sides); monotonic-only `restore`. No drift bounds or rollover machinery — by design, the algorithm needs neither.
  - **`SyncRecord` & `SyncEngine`**: deterministic HLC-LWW convergence (`supersedes()`: HLC order, deviceId tiebreak); offline-first local writes persist immediately and queue coalesced deltas; `flush` exchange is idempotent and re-queues on failure; tombstones block stale-peer resurrection and compact after 30 days for own records only.
  - **Strict Privacy Law Enforcement**: `SyncCollections` locks the only legal surfaces (devices/history/settings); `FORBIDDEN_PAYLOAD_FIELDS` reject file/clipboard content and token values at any nesting depth before anything enters the queue.
  - **`SyncPorts`**: `SyncStorage`, `SyncTransport`, `SyncChangeSource`, `SyncScheduler` — DataStore/Ktor adapters stay platform-side (server surface is plan 032).
  - **Contract suite (`HybridLogicalClockTest`, `SyncEngineTest`)**: 23 tests — frozen/backwards-clock monotonicity, the skewed-phone causal-supersession scenario, receive-time absorption, tombstone resurrection immunity, offline re-queuing, coalescing, privacy rejection, compaction scoping.
- **[minor] `MessageHandler` scope hygiene (real defect fix)**: pairing/trust persistence (`pair-accepted`, `unpair`, `trust-check` downgrade) previously ran on unowned `CoroutineScope(Dispatchers.IO)` fire-and-forget coroutines that outlived test teardown and poisoned the next test class (`UncaughtExceptionsBeforeTest`). The handler now owns a supervised injectable scope; tests call `shutdown()` in teardown.
- **[minor] DeX Ecosystem Roadmap Plans (025–039)**:
  - Added comprehensive ecosystem architecture plans (`advisor-plans/025` through `039`) with strict phase gates, stop conditions, and dependency order.
- **[minor] Android DeX UI Polish & Liquid Glass Refinements**:
  - `LiquidGlassSegmentedControl`: Apple-grade liquid glass backdrop shader integration for tabbed and segmented controls.
  - `MediaPermissions` & `ProfileComponents`: Clean modularization of Android 13+ media permission requests and profile UI surfaces.

## [10.1.30.1] - 2026-09-01
### Added
- **[minor] core/domain Layer — Pairing Use-Case Extraction (plan 026)**:
  - **New module `core/domain`** — platform-neutral domain layer for the DeX ecosystem (first slice: pairing). Depends ONLY on `core/protocol`, `core/data` primitives, and coroutines — no Ktor, DataStore, Koin, or Compose. Every future peer (Android, Wear, iOS, watchOS) consumes this layer verbatim; adapters stay platform-side.
  - **`PairingEngine` + `PairingState` relocated verbatim** from `core/network/.../auth/` to `core/domain/.../pairing/`. State machine semantics byte-identical: 60s TTLs, 5-digit PIN range, fingerprint-bound proof, deliver-first-then-transition, one-offer last-wins. The full 21-test contract suite moved with it and passes unmodified (one test-data inconsistency fixed: the relocated `qrTarget()` fixture vs a stale `test-fingerprint` assertion).
  - **`PairingGrantStore` port** — the engine's persistence default (previously inline `DeviceManager` + `HashUtils` calls) is now a domain interface; `DeviceManagerPairingGrantStore` (core/network) implements it with the exact previous behavior and is Koin-wired in `NetworkModule`. Covered by a new persistence adapter test (token minting + both-sides persistence + per-device independence).
  - **`initiatePairing(DiscoveredDevice)` → `initiatePairing(PairingTarget)`** — the domain engine no longer accepts transport DTOs; `DockCardContent` maps discovery output into the 3-field target.
  - **`TrustRevocationService`** (core/network) — the forget-device flow previously duplicated between `MainMenuColumn` ("Forget device") and `SettingsPanel` ("Reset Identity & Trust") is now one implementation: send `unpair` (peer self-revocation contract), downgrade the live session, drop persisted trust; reset-all additionally rotates the identity hash and returns the pairing state machine to Idle.

### Changed
- **[minor] Koin wiring**: `NetworkModule` now provides `PairingGrantStore` (adapter) and injects it into `PairingEngine`; all consumers (`DeXServer`, `WebSocketRoutes`, composeApp UI: `DockCardContent`, `FloatingDockCard`, `PinPairingPanel`, `InboundPairingDialog`) re-pointed to the `core.domain.pairing` package. `AuthState` deliberately stays in `core/network` (DeviceManager-coupled mirror; later slice). Verified: `:core:domain:desktopTest` (21), `:core:network:desktopTest` (129), `:composeApp:desktopTest`, `spotlessCheck` all green.

## [10.1.30.0] - 2026-09-01
### Added
- **[major] DeX Ecosystem Foundation — Shared Wire Contract (`core/protocol`, plan 025)**:
  - **New leaf module `core/protocol`**: single source of truth for the `{type, data}` envelope (`ProtocolEnvelope` builder + tolerant decode), every WebSocket message-type constant (`MessageTypes`), and every payload field name (`FieldNames`). Zero dependencies beyond kotlinx.serialization — transport engines, DataStore, Koin, and platform APIs stay in the layers above. Future peers (Wear, iOS, watchOS, the `server/` relay) consume this exact module so the protocol can never drift per-platform.
  - **Golden-fixture conformance suite (`ProtocolGoldenFixtureTest`)**: canonical JSON frames (pair-prompt, pair-response, pin-digit-entered's `digitCount`, identity-proof, device-roster, relay acks, pull-progress field set) plus frozen constant assertions — accidental wire-value edits fail CI before reaching any peer.
  - **Gradle wiring**: module registered in `settings.gradle.kts`; `core:network` and `core:data` expose it via `api()` so every consumer sees the contract.

### Changed
- **[major] Desktop Protocol-Literal Migration (all values moved verbatim, zero wire-format change)**: Eliminated the ~100 scattered message-type/field-name string literals across the desktop build — `MessageHandler`, `WebSocketEngine`, `PairingEngine` (commonMain); `WebSocketRoutes`, `FileExplorerRoutes`, `FileExplorerService`, `RelayService`, `DesktopWallpaperWatcherService` (desktopMain); `ClipboardSyncService`, `MirrorWindow`, `MainMenuColumn`, `SettingsPanel` (composeApp). Restored the previously-unhandled `grant-shared-folder-reply` dispatch constant in the WS reply router (was silently falling to the unknown-type branch). Verified with `:core:protocol:desktopTest`, `:core:network:desktopTest`, `:composeApp:desktopTest` all green.
- **[major] Governance — AGENTS.md Scope Amendment (user-approved)**: scope changed from "desktop-only" to the DeX ecosystem (desktop flagship + phone + tablet + watch + server on ONE shared headless Kotlin core). `core/protocol` declared wire-contract law; `composeApp` remains desktop-only; the Android app stays independent (lockstep `ProtocolKeys`) until plan 025's integration phase. Plan filed at `advisor-plans/025-ecosystem-foundation.md` with STOP conditions and next phases (core/domain, self-hosted sync, streaming E2EE relay).

## [10.1.29.91] - 2026-08-30
### Changed
- **[minor] Android DeX: Protocol Constants Centralization & Dead Code Removal (Refactor Phase 1/4)**:
  - **Centralized Wire Protocol Registry (`network/ProtocolKeys.kt`)**: Introduced `ProtocolKeys` holding every WebSocket message type (~28 literals previously scattered across 9 files), envelope field names (`type`/`data` law per `docs/PROTOCOL.md`), and a canonical `envelopeOf()` builder so the outbound `{type, data}` shape can never drift per call site. All values moved verbatim — zero wire-format change. `ProtocolMessages` carries the three frame-constant messages (`pair-request`, `unpair`, `device-roster`) previously written as raw string literals in `WebSocketClientService`.
  - **Canonical API Routes (`network/NetConfig.kt` → `ApiRoutes`)**: Consolidated the 7 duplicated URL-path literals (`/api/localsend/v2/prepare-upload`, `/upload`, `/api/dex/clipboard`, `/download`, `/punch/endpoint`, `/api/localsend/v2/info`, `/ws`) previously repeated across `ClientEngine`, `QuicClient`, `BatchDownloadWorker`, and `PunchSession`, with `httpsUrl`/`httpUrl` builders preserving byte-identical URLs.
  - **Single Shared Json Instance (`DexJson`)**: Replaced the three separate `Json { ignoreUnknownKeys = true }` instances in `PunchSession`, `FileShareManager`, and `MessageHandler` with one shared `DexJson` (same configuration). `TransferHistory`'s stricter instance (coerceInputValues + encodeDefaults) deliberately kept separate — its flags change decode behavior. Bare `Json` decodes in workers now use `DexJson` too.
  - **WorkManager Input-Key Vocabulary (`TransferWorkKeys`)**: Centralized the `ip`/`port`/`uris`/`targetFingerprint`/`targetAlias`/`targetIdentityHash`/`targetGoogleSub`/`folderTreeUri`/`files`/`httpsPort` key strings that were defined independently at 5 writer sites (`ShareTargetActivity`, `Navigation`, `MainScreen`, `AppFunctions`, `PendingShareForwarder`) and 3 reader sites (`UploadWorker`, `BatchDownloadWorker`, `PunchSendWorker`), eliminating the silent key-drift hazard between enqueuers and workers. All string values unchanged.
  - **Notification Intent Contract (`TransferIntents`)**: The `ACCEPT_TRANSFER`/`REJECT_TRANSFER` broadcast actions and `SESSION_ID`/`NOTIFICATION_ID`/`FINGERPRINT` extras previously shared by convention between `NotificationHelper` and `FileTransferReceiver` are now defined once and referenced by both.
  - **Network Tuning Constants (`NetConfig`)**: Named the previously-anonymous operational values — `[SKIP]` token sentinel (was 4 scattered literals), 200ms UI throttle, concurrency cap 3, retry caps, 20s discovery TTL, 100-device DoS cap, UDP presence intervals (3s/10s/30s burst), multicast group `224.0.0.167`, NSD type `_dex._udp`/name `DeX_Android`, pairing timeouts. Numbers unchanged; only named and referenced.
  - **PIN Length Protocol Constant (`ProtocolKeys.PIN_LENGTH = 5`)**: The magic `5` hardcoded at 4 sites in the pairing UI (`ErrorDialogs.kt` `repeat(5)`, `length <= 5`, `length == 5`, `PinInputField`) now references the protocol-defined digit count in one place.
  - **Dead Code Removal**: Deleted `HistoryScreen.getDateGroupLabel` (verified unused — grouping is computed inline with a different algorithm); deleted dead `PROMPT_TIMEOUT_MS`/`GRANT_WAIT_MS` constants in `MessageHandler` (unused / duplicated the live one in `FileShareManager`); removed 9 unused imports from `MainScreen.kt` and 7 from `DiscoveryComponents.kt`; removed a duplicated `graphicsLayer` import from `ErrorDialogs.kt`.
  - **Scope**: Android app only (`DeX/app`). Desktop Compose modules and `Archived_Legacy_WPF/` untouched. Part of the phased refactor plan 024 (`advisor-plans/024-android-refactor-centralization.md`); verified with `:app:assembleDebug` green.

## [10.1.29.90] - 2026-08-30
### Added
- **[minor] Android DeX: Real Audio Track Picker, Coil Video Decoding & Modularized Onboarding**:
  - **MediaStore Audio & Music Hub (`ui/main/components/MediaPickerTray.kt`, `ui/icons/MaterialSymbols.kt`)**: Added native MediaStore audio querying with artist, album, duration, file size, and album art URI metadata. Integrated audio permission handling across Android 13+ (`READ_MEDIA_AUDIO`) and legacy storage.
  - **Hardware Video Frame Decoding (`DeXApplication.kt`, `libs.versions.toml`, `build.gradle.kts`)**: Added `coil-video` decoder integration in Coil `ImageLoader` for smooth video thumbnail rendering.
  - **Modularized Onboarding Hierarchy (`ui/components/OnboardingSheet.kt`, `ErrorDialogs.kt`)**: Extracted all onboarding permission cards, identity sign-in flows, and completion dialogs into a clean standalone composable file.

## [10.1.29.89] - 2026-08-30
### Changed
- **[minor] Android DeX: Fluid Sheet Kinematics, Bouncy Physics & Haptic Calibration**:
  - **Fluid Bouncy Spring Tuning (`ui/components/NavBottomSheet.kt`)**: Tuned the bottom sheet spring dynamics (`dampingRatio = 0.74f`, `stiffness = 350f`) delivering an organic, slight bouncy settling feel when expanding and docking into tiers.
  - **Calibrated Kinematic Fling & Drag Thresholds (`NavBottomSheet.kt`)**: Lowered fling velocity threshold from 1000 dp/s to 350 dp/s and introduced 36dp directional drag commit thresholds, allowing effortless swipes without rigid pull-backs or micro-stalls.
  - **Overscroll Elastic Resistance (`NavBottomSheet.kt`)**: Added 0.28x rubber-band overscroll dampening beyond 100% fullscreen height with automatic spring recovery.
  - **Opaque Scale-Down Dismissals (`NavBottomSheet.kt`)**: Maintained solid sheet opacity (`cardAlpha = 1f`) when dragging below 50% or during scale-down exit animations.
  - **Device Carousel Phantom Haptic Fix (`ui/main/components/DeviceCarousel.kt`)**: Guarded item tracking haptics with `listState.isScrollInProgress && !isFirstEmission`, eliminating phantom double-haptic ticks when collapsing from 80% to 50%.
  - **Quick Settings Tile Minimalist Subtitle (`network/DexTileService.kt`)**: Explicitly cleared QS tile subtitles on Android 10+ (API 29+).

## [10.1.29.88] - 2026-08-29
### Changed
- **[minor] Android DeX: Haptic Precision & Clean 80% Detent Bypass**:
  - **Haptic Feedback Precision (`ui/components/NavBottomSheet.kt`)**: Prevented haptic feedback from firing during snap-backs when a gesture is released without changing tiers. Suppressed haptics on direct 100% to 50% downward collapses so haptics only trigger on genuine, user-intended detent transitions.
  - **Seamless 80% Content Bypass (`Navigation.kt`)**: Maintained active 100% mode and segmented controls across collapse animations to prevent intermediate 80% media views from flashing during 100% to 50% downward transitions.

## [10.1.29.87] - 2026-08-29
### Changed
- **[minor] Android DeX: Direct 100% to 50% Fullscreen Collapse**:
  - **Detent Skipping on Swipe Down (`ui/components/NavBottomSheet.kt`)**: Added `dragStartTier` detection so that when dragging or flinging down from the 100% fullscreen tier, the sheet intentionally skips the intermediate 80% detent and collapses directly to the 50% resting position (`halfHeightPx`). Releasing within 65dp of the top seamlessly springs back to 100%.

## [10.1.29.86] - 2026-08-29
### Changed
- **[minor] Android DeX: Relaxed Sheet Spring Physics**:
  - **Fluid Detent Settling (`ui/components/NavBottomSheet.kt`)**: Re-tuned `springSpec` parameters from rigid medium stiffness (`Spring.StiffnessMediumLow` / 400f) down to `Spring.StiffnessLow` (200f) with smooth organic damping (`0.82f`). Eliminates abrupt snapping and excessive tension when swiping between 50%, 80%, and 100% tiers for a silky, effortless settling motion.

## [10.1.29.85] - 2026-08-29
### Added
- **[minor] Android DeX: Velocity Fling Recognition & Tactile Haptic Snapping**:
  - **Directional Fling Detection (`ui/components/NavBottomSheet.kt`)**: Added `VelocityTracker` to track drag velocities in real-time. High-velocity downward flings (> 1000 dp/s) from 50% immediately trigger smooth dismissal without requiring full distance dragging, while upward flings snap instantly to higher tiers (80% / 100%).
  - **Subtle Tactile Feedback (`NavBottomSheet.kt`)**: Integrated `LocalHapticFeedback` (`HapticFeedbackType.TextHandleMove`) delivering subtle tactile ticks when snapping between 50%, 80%, and 100% tiers and on fling dismissals.

## [10.1.29.84] - 2026-08-29
### Changed
- **[minor] Android DeX: Physics-Based Scale-Down Sheet Dismissals & Predictive Back Navigation**:
  - **Scale-Down Dismissal Physics (`ui/components/NavBottomSheet.kt`)**: Re-engineered downward swipe-to-dismiss transitions so the floating card no longer squishes or clips its layout vertically when pulled below 50%. Clamped base layout height at 50% resting height and applied proportional translation (`translationY`), smooth proportional scale-down (`scaleX` / `scaleY` from 1.0 down to 0.84), and soft alpha fade (`alpha` down to 0.55).
  - **Predictive Back Navigation (`NavBottomSheet.kt`, `Navigation.kt`)**: Integrated `PredictiveBackHandler` across the navigation hierarchy. Edge back swipes smoothly interpolate expanded 100%/80% sheets down toward 50%, while resting 50% sheets dynamically scale and glide down following the user's gesture in real-time, restoring seamlessly if cancelled.

## [10.1.29.83] - 2026-08-29
### Changed
- **[minor] Android DeX: Quick Settings Tile App Launcher & Dynamic Service State Sync**:
  - **Direct App Launch & Lockscreen Support (`network/DexTileService.kt`, `AndroidManifest.xml`, `ui/settings/SettingsScreen.kt`)**: Replaced the clipboard toggle tile with a dedicated `DexTileService` that directly launches [MainActivity](file:///w:/CodeDeX/DeX/DeX/app/src/main/java/com/dexstudios/dex/MainActivity.kt) and collapses the notification shade on tap using `startActivityAndCollapse` (with Android 14+ `PendingIntent` compatibility). Added `unlockAndRun` to seamlessly unlock and navigate to DeX when tapped from the lockscreen shade. Removed custom subtitles to keep the tile label strictly minimalist.
  - **Live Service State Reflection (`network/DexService.kt`, `DexTileService.kt`)**: Exposed `DexService.isRunning` state flow that automatically signals `TileService.requestListeningState` on foreground service creation and destruction, illuminating the tile in active accent color (`STATE_ACTIVE`) when DeX is running in the background and returning to neutral gray (`STATE_INACTIVE`) when stopped or killed.

## [10.1.29.82] - 2026-08-29
### Added
- **[minor] Android DeX: Notification Channel Grouping & Centralization**:
  - **System Settings Channel Groups (`network/NotificationHelper.kt`, `values/strings.xml`)**: Grouped all notification channels under two top-level `NotificationChannelGroup` entries ("DeX Connectivity" and "DeX File Transfers") in Android system settings. Each channel features descriptive subtitles explaining its exact purpose, allowing fine-grained user notification controls (e.g. silencing background service alerts without affecting incoming transfer rings).
  - **Full Architecture Centralization (`NotificationHelper.kt`, `PullForegroundService.kt`, `UploadWorker.kt`, `PunchSendWorker.kt`, `BatchDownloadWorker.kt`)**: Consolidated all channel definitions and IDs (`CHANNEL_SERVICE`, `CHANNEL_PULL`, `CHANNEL_TRANSFERS`, `CHANNEL_PENDING_SHARE`, `CHANNEL_UPLOAD`, `CHANNEL_DOWNLOAD`, `CHANNEL_PUNCH`) in `NotificationHelper.Companion` with unified zero-badge enforcement and automatic legacy channel cleanup.

## [10.1.29.81] - 2026-08-29
### Fixed
- **[fix] Android DeX: Disable Launcher App Icon Badges on Foreground & Transfer Notifications**:
  - **Channel Badge Suppression (`network/NotificationHelper.kt`)**: Disabled launcher badge dots / numeric unread indicators (`setShowBadge(false)`) across background service, direct share, and transfer channels. Migrated channel IDs (`dex_service_channel_v2`, `dex_transfers_channel_v2`, `dex_share_pending_channel_v2`) with proactive legacy channel deletion so existing installs clear cached OS-level badge counters immediately.
  - **Builder Suppression (`NotificationHelper.kt`, `PullForegroundService.kt`, `UploadWorker.kt`, `PunchSendWorker.kt`, `BatchDownloadWorker.kt`)**: Added `setBadgeIconType(BADGE_ICON_NONE)` and `setNumber(0)` across all foreground and worker notification builders to prevent launchers (Samsung One UI, Nova, Pixel Launcher, etc.) from badging the DeX app drawer icon with '1' while the background daemon or transfers are active.

## [10.1.29.80] - 2026-08-29
### Added
- **[minor] Android DeX: Simple Dim Backdrop for the Overlay Panel**:
  - **`ShareDimScrim` (`ui/share/ShareOverlayWindow.kt`)**: Full-screen, fully touch-transparent `TYPE_APPLICATION_OVERLAY` window with a flat 0.5-black tint — the same contrast the activity path gets from its theme dim — shown beneath the share panel and torn down with it. Every touch outside the panel still passes straight through to the app beneath. Pure backdrop: no blur, no API gating, works identically on every device and Android version.

## [10.1.29.79] - 2026-08-29
# Changelog
## [10.1.29.79] - 2026-08-29
### Reverted
- **[minor] Android DeX: Live Compositor Blur Removed — Back to Native Dim**:
  - Supersedes 10.1.29.78 per product decision to stay minimal: the `ShareBlurScrim` overlay backdrop window, the `FLAG_BLUR_BEHIND`/`blurBehindRadius` usage on the activity window, and the blur-radius helper were removed entirely. Both share presentations (overlay panel and bottom sheet) rely on the normal theme dim/translucency as before. No behavioral surface remains from the blur experiment.

## [10.1.29.78] - 2026-08-29
# Changelog
## [10.1.29.78] - 2026-08-29
### Added
- **[minor] Android DeX: Live Compositor Blur Behind the Share Picker**:
  - **Overlay Backdrop Scrim (`ui/share/ShareOverlayWindow.kt`)**: New `ShareBlurScrim` — a full-screen, fully touch-transparent `TYPE_APPLICATION_OVERLAY` window that renders a LIVE compositor blur (`FLAG_BLUR_BEHIND` + `blurBehindRadius`, 32dp clamped to SurfaceFlinger's 254px ceiling) of whatever is physically on screen behind the share picker: launcher mid-scroll, other apps, the drawer, the shade. Applied by SurfaceFlinger at composite time on Android 12+, so no content is ever captured by the process. Shown beneath the panel window (same-type z-order by insertion) and torn down with it.
  - **Structural Fallback**: A flat 0.5-black tint always renders under the blur; when cross-window blur is unavailable (< Android 12), disabled ("Remove animations" accessibility setting, battery saver) or unsupported by the GPU, the tint alone reads as the same dim scrim — no listeners, no re-layout, no dead states.
  - **Activity Path (`ShareTargetActivity.kt`)**: The bottom-sheet fallback gets the same live blur via `FLAG_BLUR_BEHIND` on the activity window, with the theme's existing dim scrim as the automatic fallback.
  - **Verification Note**: Blur-behind on `TYPE_APPLICATION_OVERLAY` follows stock Android 12+ behavior; a handful of OEM skins gate overlays differently — needs a one-time on-device smoke test. The dim fallback covers any device where it does not render.

## [10.1.29.77] - 2026-08-29
## [10.1.29.77] - 2026-08-29
### Added
- **[minor] Android DeX: Boot Persistence & Queue-and-Send-When-Online**:
  - **Boot Auto-Start (`BootCompletedReceiver.kt`, `AndroidManifest.xml`)**: New `RECEIVE_BOOT_COMPLETED` receiver auto-starts `DexService` after reboot (with OEM `QUICKBOOT_POWERON` variant) so the phone rejoins the mesh and keeps receiving PC pushes without the app ever being opened. Deliberately gated by the existing battery contract: auto-start requires at least one paired PC and a boot inside the `KeepAliveWorker` 6-hour window since last app use — outside it, opening the app once re-arms everything.
  - **Queue-and-Send-When-Online (`network/PendingShareForwarder.kt`)**: A Direct Share tap on an offline PC no longer dumps files into the sandbox after a 6-second miss — the share is queued (AirDrop-style) behind an ongoing "Waiting for PC" notification (new silent `dex_share_pending_channel`) and fires automatically the moment the target appears in discovery, within a 10-minute window. `DexService` is started for the wait so discovery runs and the process (holding the URI grants) stays alive. On expiry without the PC, files fall back to the sandbox save plus a terminal notification; the user can cancel the wait from the shade (`CANCEL_PENDING_SHARE` action routed through `FileTransferReceiver`).
  - **Sandbox-Save Centralization (`SafStorage.kt`, `ShareTargetActivity.kt`)**: The sandbox-save body moved into `SafStorage.saveUrisToSandbox()` / `SafStorage.queryFileName()` so the activity and the pending-share forwarder share one implementation instead of duplicated markup.

## [10.1.28.80] - 2026-08-29
### Added
- **[minor] Desktop Compose DeX: History Search Field Auto-Focus & Escape Clearing**:
  - **Instant Search Input (`FileExplorerPanel.kt`)**: Attached `searchFocusRequester` to the search `BasicTextField` with automatic focus acquisition whenever History is opened (via `Ctrl+H` / hotkey or top bar button), enabling immediate keyboard filtering of received files without manual mouse clicks.
  - **Hierarchical Escape Clearing**: Pressing `Escape` while search text is present clears the query; pressing `Escape` on an empty search un-focuses the field to restore arrow key grid navigation.

## [10.1.28.79] - 2026-08-29
### Changed
- **[minor] Desktop Compose DeX: Harmonious Smooth Fade Transitions**:
  - **Calibrated Alpha Fade Timings (`DockCardContent.kt`)**: Tuned `fadeIn(tween(280, FastOutSlowInEasing))` and `fadeOut(tween(200, FastOutSlowInEasing))` for expanding the left drawer from collapsed state, paired with `fadeIn(tween(260))` and `fadeOut(tween(200))` when toggling directly between History and Settings, producing a smooth, fluid fade in across both panels.

## [10.1.29.76] - 2026-08-29
### Added
- **[minor] Android DeX: Share Picker Recents Exclusion & True Floating Overlay**:
  - **Recents Exclusion (`AndroidManifest.xml`)**: Added `android:excludeFromRecents="true"` to `ShareTargetActivity` so the share picker never lingers in the Recent Apps menu like a regular app screen.
  - **System Overlay Presentation (`ui/share/ShareOverlayWindow.kt`)**: New `TYPE_APPLICATION_OVERLAY` window host that floats the picker over the source app (and launcher) once the user grants "Display over other apps". Compose-in-overlay is enabled by a purpose-built `OverlayLifecycleOwner` that fabricates and drives `LifecycleOwner` + `ViewModelStoreOwner` + `SavedStateRegistryOwner` through the view tree. Window flags: `FLAG_NOT_TOUCH_MODAL` passes outside touches through to the source app while `FLAG_WATCH_OUTSIDE_TOUCH` converts an outside tap into dismissal — the panel never traps the user.
  - **Invisible Trampoline (`ShareTargetActivity.kt`)**: In overlay mode the activity window becomes transparent, non-dimming (`FLAG_DIM_BEHIND` cleared) and non-touchable (`FLAG_NOT_TOUCHABLE`), so the source app stays visible and interactive underneath; the activity exists only to carry the URI grants and is finished the moment the overlay closes.
  - **Graceful Fallback + Opt-in (`ui/share/ShareSheetContent.kt`, `strings.xml`)**: While the permission is missing, the existing translucent bottom sheet remains the presentation and gains a one-tap "Send over other apps" row that deep-links to the system overlay-permission page; the next share after granting renders as the floating panel.
  - **Leave-App Equals Dismissal (`ShareTargetActivity.kt`)**: Pressing HOME or switching tasks while the picker is on screen tears it down exactly like the back gesture — the overlay panel is removed and the activity finished on `onStop` (guarded by a `presentationActive` flag so the headless direct-send path keeps its bounded discovery wait alive when backgrounded).
  - **Host-Agnostic Sheet Extraction (`ShareSheetContent.kt`)**: Device picker and upload-progress bodies extracted into top-level host-agnostic composables (`ShareTargetSheetContent`, `UploadProgressContent`) shared verbatim by the bottom-sheet and overlay presentations — both surfaces stay behaviorally identical by construction instead of duplicated markup.

## [10.1.29.75] - 2026-08-29
## [10.1.28.78] - 2026-08-29
### Changed
- **[minor] Desktop Compose DeX: Right-Anchored Fixed Panel Dimensions**:
  - **Eliminated Content Relayout Sweep (`DockCardContent.kt`)**: Fixed left-drawer panel containers (`FileExplorerPanel` and `SettingsPanel`) to their target full content widths ($734\text{dp}$ and $355\text{dp}$) and aligned them to `Alignment.CenterEnd` (against the right column). Switching between Settings and History now unmasks the static layout as the outer card bezel glides open without causing search pills, action bars, or grid items to stretch or slide horizontally.

## [10.1.28.77] - 2026-08-29
### Changed
- **[minor] Desktop Compose DeX: Left Drawer Sweep Removal & Stationary Fade Expansion**:
  - **Eliminated Horizontal Sweep Motion (`DockCardContent.kt`)**: Removed `slideInHorizontally` and `slideOutHorizontally` from the left drawer's `AnimatedVisibility`. The drawer contents now expand and collapse via stationary, smooth alpha fading (`fadeIn` / `fadeOut`) in sync with the outer card's spring width expansion, completely eliminating jarring horizontal content sweeping.

## [10.1.28.76] - 2026-08-29
### Changed
- **[minor] Desktop Compose DeX: Left Drawer Pure Fade Crossfade Transition**:
  - **Clean Alpha Crossfade (`DockCardContent.kt`)**: Replaced the sliding physics with a lightweight, pure fade in/out (`fadeIn(tween(180, FastOutSlowInEasing)) togetherWith fadeOut(tween(140, FastOutSlowInEasing))`) for the entire left drawer content when toggling between History (`FileExplorerPanel`) and Settings (`SettingsPanel`).

## [10.1.29.75] - 2026-08-29
### Added
- **[minor] Android DeX: True Direct Share — Long-Lived Sharing Shortcuts**:
  - **Shortcut Publisher Rewrite (`ShortcutHelper.kt`)**: Replaced the online-only dynamic shortcut publication with `syncShareShortcuts()` — long-lived sharing shortcuts (`setLongLived(true)`) published via `setDynamicShortcuts()` for all paired PCs, ranked online-first (`setRank`) and capped at the launcher's 4-target direct-share limit. Targets now survive process death, reboots, and offline PCs, matching native Quick Share behavior.
  - **Persisted Alias Store (`DeviceManager.kt`, `TransferState.kt`)**: Added `paired_aliases` persistence (fingerprint → alias) so Direct Share labels stay correct while a PC is offline; alias refreshes no-op on unchanged values to avoid redundant disk writes during discovery rebroadcast cycles.
  - **Startup Publication (`DeXApplication.kt`)**: Publishes persisted share targets at process start, before discovery completes, so the share sheet offers paired PCs immediately.
  - **Unpair Funnel Teardown (`DeviceManager.removePairedFingerprint`)**: Every unpair path (UI forget, PC-initiated `unpair`, `trust-check` downgrade) now purges both the dynamic and long-lived shortcut copies in one place.
  - **Pairing Alias Capture (`MessageHandler.kt`)**: PIN-pairing acceptance records the peer's alias for the Direct Share label.
  - **Direct-Share Routing Hardening (`ShareTargetActivity.kt`)**: Falls back to the system-injected `EXTRA_SHORTCUT_ID` when the chooser drops custom extras, and gives discovery a bounded 6-second window to surface a just-woken PC before falling back to the sandbox save.
  - **Tests (`DeviceManagerTest.kt`)**: Covered alias persistence, idempotent writes, blank-alias rejection, and shortcut teardown on unpair.

## [10.1.28.74] - 2026-08-28
### Added
- **[minor] Desktop Compose DeX: Comprehensive Keyboard Shortcut Navigation**:
  - **Hierarchical Escape Handler (`FloatingDockCard.kt`)**: Pressing `Escape` while an expanded drawer is open collapses it smoothly back to the compact main menu; pressing `Escape` from the compact menu hides the floating card.
  - **Global Hotkeys (`FloatingDockCard.kt`)**: Added `Ctrl+H` / `Cmd+H` to quickly toggle History (`ExpandedPanel.FileExplorer`) and `Ctrl+,` / `Cmd+,` / `Alt+Ctrl+S` to toggle Settings (`ExpandedPanel.Settings`).
  - **Focus Auto-Acquisition**: Integrated `FocusRequester` on the root card canvas so keyboard shortcuts immediately engage whenever the card appears.

## [10.1.28.73] - 2026-08-28
### Added
- **[minor] Desktop Compose DeX: Left Drawer History & Settings Animated Transition**:
  - **Drawer Content Crossfade & Slide (`DockCardContent.kt`)**: Wrapped the left drawer panel content in `AnimatedContent` with smooth bidirectional crossfade and subtle $40\text{dp}$ horizontal gliding (`fadeIn(tween(220, FastOutSlowInEasing)) + slideInHorizontally` togetherWith `fadeOut(tween(180)) + slideOutHorizontally`) when directly switching between History (`FileExplorerPanel`) and Settings (`SettingsPanel`).

## [10.1.28.72] - 2026-08-28
### Fixed
- **[fix] Desktop Compose DeX: Main Menu Column Animation Stability Restoration**:
  - **Right-Column Slide Target Isolation (`DockCardContent.kt`)**: Mapped `null`, `ExpandedPanel.FileExplorer` (History), and `ExpandedPanel.Settings` to a unified right-column target state, preventing the main menu column (`MainMenuColumn`) from erroneously re-animating or sliding whenever expanding or contracting between History and Settings.
  - **Sub-Panel Slide Exclusivity**: Ensured right-column slide animations only fire when transitioning to or from dedicated replacement views (`ExpandedPanel.Pairing`, `DeviceStatusPanel`).

## [10.1.28.71] - 2026-08-28
### Added
- **[minor] Android & Desktop DeX: Real-Time Speed & ETA Analytics and HTTP Checkpoint Resumption**:
  - **Universal Transfer Speed & ETA Calculator (`TransferSpeedCalculator.kt`)**: Built thread-safe Exponential Moving Average (EMA, $\alpha = 0.3$) rate calculator in `core:network` and Android `app`, providing sliding-window smoothed throughput ($B/\text{s}$, $KB/\text{s}$, $MB/\text{s}$, $GB/\text{s}$) and human-readable ETA formatting (`"< 5s"`, `"45s left"`, `"2m 15s left"`, `"1h 10m left"`).
  - **HTTP Resumable `.part` Checkpoints (`TransferCheckpointRegistry.kt`, `ShareRoutes.kt`)**: Added temporary `.part` file staging for incoming HTTP/1.1 and HTTP/3 file streams on Desktop. Interrupted transfers retain verified byte chunks on disk and support resuming via `offset` query parameters and seek-skipping (`stream.skip(resumeOffset)`), committing to the final destination upon full arrival.
  - **Dynamic Island Overlay Live Metrics (`TransferOverlayBridge.kt`)**: Enhanced Desktop Dynamic Island live banners across Outbound Uploads, Inbound Pulls, and Inbound LAN pushes to display real-time formatted speed and dynamic remaining time (e.g. `1/3 files • 12.5 MB/s • 45s left`).
  - **Android Notification Speed & ETA Enrichment (`UploadWorker.kt`, `BatchDownloadWorker.kt`)**: Integrated `TransferSpeedCalculator` into Android transfer workers, appending live speed and ETA telemetry to ongoing foreground notifications.

## [10.1.28.70] - 2026-08-28
### Fixed
- **[fix] Android & Desktop DeX: Transfer Alerts & Transfer History Recording Overhaul**:
  - **Android Notification Channel Importance Separation (`NotificationHelper.kt`)**: Created high-importance notification channel `dex_transfers_channel` (`IMPORTANCE_HIGH`, vibrating, badged) for all interactive pairing requests, transfer prompts, and completion alerts, resolving silent notification muting caused by sharing `IMPORTANCE_LOW` from background foreground services.
  - **Desktop Native Audio Handle Leak Fix (`OverlaySoundService.kt`)**: Attached `LineListener` to `AudioSystem.getClip()` to cleanly call `clip.close()` upon `LineEvent.Type.STOP`, eliminating native OS mixer line leaks during synthesized chime and audio dispatches.
  - **Desktop Unified Inbound Transfer Overlay Alerts (`TransferOverlayBridge.kt`)**: Connected `TransferStateMonitor.activeTransfers` to the Dynamic Island Compose overlay bridge, displaying real-time live transfer banners and rich AirDrop completion cards with "Open Folder" / "Dismiss" actions and sound feedback for all inbound LAN uploads and background pulls.
  - **Dual-Platform Startup History Race & Thread Safety (`TransferHistory.kt`)**: Added synchronization and initialization pre-checks on both Android and Desktop before applying mutations, preventing history overwrites when logging early transfer events.
  - **Android Partial Batch & Worker Retry Accuracy (`BatchDownloadWorker.kt`, `UploadWorker.kt`, `PunchSendWorker.kt`, `PunchSession.kt`, `FileShareManager.kt`)**: Corrected batch download outcome handling to record both succeeded and failed files in partial batches, consolidated upload history recording to execute once on final session resolution (eliminating duplicate logs on WorkManager retries), and included remote peer aliases and failure statuses across all NAT punch and file pull-share paths.
  - **Desktop File Explorer History Data Alignment (`FileExplorerViewModel.kt`)**: Mapped `ExplorerMode.History` directly to `TransferHistory.items` to display all inbound, outbound, and failed transfer records with thumbnail previews, and tied `refreshHistory()` to `TransferHistory.refresh()`.

## [10.1.28.69] - 2026-08-28
### Added
- **[minor] Desktop Compose DeX: Inline Device Name Real-Time Editor**:
  - **Inline Alias Editor (`SettingsPanel.kt`)**: Replaced the modal dialog for editing the device name with an inline expandable editor featuring auto-focus (`FocusRequester`), 32-character counter (`${length}/32`), Enter-to-save and Escape-to-cancel keyboard shortcuts, and instant persistence to `DeviceConfig.alias`.
  - **Edit Badge Affordance**: Added an "Edit" button pill to the collapsed device name row for quick access and clear affordance.

## [10.1.28.68] - 2026-08-28
### Added
- **[minor] Desktop Compose DeX: Storage Download Location Card Modernization**:
  - **Quick Action Pills (`SettingsPanel.kt`)**: Enhanced the Download Location card in Settings with an **"Open Folder"** quick-action button (opens native file manager with auto-directory creation) and **"Change"** folder picker button.
  - **Custom Location Indicator & Reset**: Added a "Custom" path badge and a 1-click **"Reset"** button whenever a custom destination is active, instantly restoring the default `~/Downloads/DeX` storage folder.

## [10.1.28.67] - 2026-08-28
### Added
- **[minor] Desktop Compose DeX: Native 480p Wallpaper Streaming & Live Change Watcher**:
  - **Native Wallpaper Downscaling Service (`DesktopWallpaperService.kt`)**: Built native OS wallpaper extraction for Windows (`%APPDATA%\Microsoft\Windows\Themes\TranscodedWallpaper` + Registry fallback) and macOS (Finder AppleScript), scaling to 480p JPEG with bilinear filtering, HTTP `ETag` generation (`W/"<ticks>-<size>"`), and 5-second double-checked RAM caching.
  - **Wallpaper Routes & HTTP 304 Caching (`wallpaperRoutes.kt`)**: Exposed authenticated `GET /api/dex/wallpaper` and `GET /api/localsend/v2/wallpaper` with `BearerTrust` authentication, serving wallpaper bytes with `Cache-Control: public, max-age=300` and `304 Not Modified` conditional validation.
  - **Live Wallpaper Change Watcher (`DesktopWallpaperWatcherService.kt`)**: Attached a Java NIO `WatchService` with a $1000\text{ms}$ write-debounce timer to the OS wallpaper directory, automatically invalidating cache and broadcasting `{"type":"wallpaper-updated"}` frames to paired mobile devices.

## [10.1.28.66] - 2026-08-28
### Added
- **[minor] Android DeX: Connected Device Context Menu with Elevated Surface & Forget Option**:
  - **Connected Device Long-Press Action (`MainScreen.kt`, `MainScreenCompact.kt`, `MainScreenGrid.kt`)**: Re-introduced the floating context menu (`DeviceContextMenu.kt`) exclusively for trusted/connected devices in the "My Devices" section, styled with an elevated Material 3 `Surface` ($28\text{dp}$ corner radius, tonal and shadow elevations) instead of liquid glass shaders.
  - **Unpair & Forget Pipeline**: Provides quick access to **"Send File"**, **"Forget"** (which fires unpair requests to the remote PC and cleans stored pairing certificates in `DeviceManager`), and collapsible **"Device Details"** (IP, OS, ports, protocol).
  - **Discovered Device Cleanliness**: Untrusted / newly discovered devices remain streamlined with standard immediate click actions and no long-press context menu popup.

## [10.1.28.65] - 2026-08-28
### Added
- **[minor] Desktop Compose DeX: FluidSegmentedPicker Theme Control & Fast Click-Outside Dismissal**:
  - **`FluidSegmentedPicker` Component (`core:designsystem`)**: Built a reusable, spring-sliding segmented pill selector (`FluidSegmentedPicker.kt`) featuring smooth spring translation physics (`spring(dampingRatio = 0.76f, stiffness = 450f)`), elevated active indicator pill with glare and ambient shadow, hand cursor affordance, and high-contrast light/dark background tokens.
  - **Settings Theme Segmented Control (`SettingsPanel.kt`)**: Replaced the 3-way cycling text clicker with a modern segmented pill selector for **System**, **Light**, and **Dark** modes with instant 1-tap switching.
  - **Connected Screen 2s Click-Outside Auto-Dismissal (`DeviceStatusPanel.kt`)**: Added window focus loss tracking (`LocalWindowInfo.current.isWindowFocused`) so clicking outside the window into another application or desktop immediately dismisses the paired/status card after $2\text{s}$ ($2\,000\text{ms}$), while keeping the $5\text{s}$ idle timer when actively focused.

## [10.1.28.64] - 2026-08-28
### Added
- **[minor] Android DeX: Native Android 12+ Splash Screen with Solid Black Full-Screen Theme**:
  - **Native Splash Screen Configuration (`themes.xml`, `values-v31/themes.xml`)**: Configured Android 12+ splash screen theme attributes with `android:windowSplashScreenBackground = #000000` (deep pitch-black full-screen window background) and `android:windowSplashScreenIconBackgroundColor = #000000`.
  - **Centered Black Circular Box & White Logo (`ic_dex_splash_icon.xml`)**: Created layered vector drawable placing the high-res white logo (`alall.png` $\rightarrow$ `dex_splash_logo_white`) optically centered ($dX = 0.0\text{dp}, dY = 0.0\text{dp}$) with $29\text{dp}$ radial edge clearance inside Android 12+'s $160\text{dp}$ center circular safe zone with zero edge clipping.

## [10.1.28.63] - 2026-08-28
### Fixed
- **[fix] Multi-Subnet Discovery & Socket Auto-Recovery Resilience**:
  - **Auto-Recovering Multicast Listeners (`DesktopUdpService.kt`)**: Re-architected `startListening` to survive transient packet errors, socket resets, and network disconnects with auto-recovery and backoff instead of terminating the listening coroutine.
  - **Dynamic Multicast Group Re-Joining (`DesktopUdpService.kt`)**: Ensured background discovery broadcast loops re-join `224.0.0.167` across newly appeared network interfaces (e.g. Wi-Fi reconnection, mesh router handoffs, VPN adapters).
  - **Dual-Scheme Manual REST Discovery (`DiscoveryEngine.kt`)**: Added HTTPS probing with fallback to HTTP during manual IP discovery so TLS-secured DeX peers respond reliably.

## [10.1.28.62] - 2026-08-28
### Fixed
- **[fix] Desktop Compose DeX: WebSocket Clipboard Sync & Loop-Free Broadcast**:
  - **Inbound WebSocket Clipboard Dispatcher (`WebSocketRoutes.kt`)**: Added missing `"set-clipboard"` frame handler on Desktop, writing remote clipboard text directly to the native OS clipboard (`Toolkit.systemClipboard`) and emitting `ClipboardSyncState.emitReceived(text)` to prevent echo loopback.
  - **Zero-Friction Dual-Direction Sync**: Synchronizes clipboard text and image payloads across Desktop and Android in real time over authenticated WebSockets and HTTPS endpoints.

## [10.1.28.61] - 2026-08-28
### Fixed
- **[fix] Cross-Platform Zero-Prompt File Transfer Delivery**:
  - **Removed Notification Accept/Decline Gate (`MessageHandler.kt`)**: Replaced the blocking notification prompt (`TransferState.pendingPrompts` deferred wait) on Android and Desktop with immediate execution of `downloadBatch(...)` into `Downloads/DeX`.
  - **Unified Seamless Trust Model**: Because devices are already cryptographically paired or auto-trusted via shared Google identity, transfers in both directions (PC $\rightarrow$ Phone and Phone $\rightarrow$ PC) now begin downloading instantly without requiring manual notification button taps or popups.

## [10.1.28.60] - 2026-08-28
### Added
- **[minor] Android DeX: AOT Baseline Profiles, Coil 3 Memory Caching & Zero-Copy NIO Buffering**:
  - **Redundant Avatar Button Removed (`SettingsScreen.kt`)**: Removed the duplicate `FloatingTopAppBar` overlay from `SettingsScreen.kt` since account management is already baked directly into the top Account card, cleaning up the settings layout and setting top padding to a clean `24.dp`.
  - **AOT Baseline Profiles (`baseline-prof.txt`)**: Bundled Ahead-Of-Time ART compilation rules covering `MainActivity`, `MainNavigation`, `FloatingTopAppBar`, `FloatingPillNavBar`, `DeviceListItem`, `LiquidGlassPanel`, `LiquidGlassIconButton`, `HistoryScreen`, `SettingsScreen`, and network daemons (`DiscoveryEngine`, `WebSocketClientService`, `QuicClient`). Eliminates JIT compilation frame drops on first launch and delivers instant 120fps tab transitions.
  - **Coil 3 Singleton ImageLoader Memory & Disk Caching (`DeXApplication.kt`)**: Implemented `SingletonImageLoader.Factory` capping RAM bitmap cache at $25\%$ available heap and disk cache at $50\text{ MB}$ (`cacheDir/image_cache`), with automatic memory eviction on `onTrimMemory(TRIM_MEMORY_BACKGROUND)`.
  - **Window Inset Layout Hoisting (`Navigation.kt`)**: Replaced composition-time `WindowInsets.statusBars.asPaddingValues().calculateTopPadding()` with layout-phase `Modifier.statusBarsPadding().padding(top = 2.dp)` on the DeX logo header, eliminating recomposition passes during scrolling.
  - **Zero-Copy Direct NIO Buffering (`QuicClient.kt` & `BatchDownloadWorker.kt`)**: Streamed file upload and download chunks directly through `Channels.newChannel()` into $64\text{ KB}$ direct native `ByteBuffer` allocations (`ByteBuffer.allocateDirect(65536)`), eliminating byte array heap churn and Garbage Collection pauses during multi-gigabyte transfers.

## [10.1.28.59] - 2026-08-28
### Fixed
- **[fix] Android DeX: Main Content Touch Interception Fix**:
  - **Hit-Test Culling on Inactive Tab Stack (`Navigation.kt`)**: Wrapped individual tab screens inside `if (isSelected || alpha > 0.01f)` instead of leaving invisible tabs (`graphicsLayer { alpha = 0f }`) in the layout hierarchy. Prevents the trailing `SettingsScreen` full-screen `LazyColumn` from intercepting and swallowing touch gestures on `MainScreen`.
  - **Dimming Scrim Hit-Test Gating (`Navigation.kt`)**: Gated the global dimming overlay with `if (isDimmed)` (active only when TopAppBar profile or search is expanded), preventing residual transparent float alphas from trapping full-screen clicks.

## [10.1.28.58] - 2026-08-28
### Added
- **[minor] Desktop Compose DeX: FluidSwitch Toggle & Settings Modernization**:
  - **`FluidSwitch` Component (`core:designsystem`)**: Built a centralized, reusable spring-driven fluid switch component (`FluidSwitch.kt`) featuring squash-and-stretch kinematics (thumb dynamically expands from $20\text{dp}$ to $24\text{dp}$ on press/drag), spring physics (`spring(dampingRatio = 0.72f, stiffness = 420f)`), frosted glass border with directional glare rim (`shinyGlare(shape = CircleShape)`), subtle ambient drop shadow, and hand cursor affordance.
  - **Settings Panel Integration (`SettingsPanel.kt`)**: Replaced text badges and static subtitles with interactive `FluidSwitch` controls across all boolean toggle rows:
    - *Do Not Disturb* (mute incoming alerts)
    - *Notification Sounds* (play chime on inbound transfers)
    - *Clipboard Sync* (seamless bidirectional clipboard sharing)
    - *Wiggle-to-Open Menu* (shake cursor horizontally to reveal dock)
    - Unified vibrant emerald active track (`#34C759`) with high-contrast slate/charcoal inactive tracks across both Light and Dark themes.
  - **Modular `SettingsToggleItem`**: Standardized toggleable preference rows with synchronized row/switch clicking and instant preference persistence in `DeviceConfig`.

## [10.1.28.57] - 2026-08-28
### Fixed
- **[fix] Desktop Security & Relay Audit Fixes (misconfiguration / miscommunication bugs)**:
  - **Phone→PC→Phone Relay Fallback Restored (`RelayService.kt` & `ShareRoutes.kt`)**: `finishIncomingSession` removed the upload session record the moment the last file landed, while the sender's `relay-transfer` request arrives only AFTER its uploads complete — `relayUploadedSession` resolved its expected count from the already-dead record and always answered `relay-error` ("The target device is offline") for every fully-successful relay upload. The expected arrival count is now recorded at prepare-upload time (`RelayService.trackRelayExpected`) so it outlives the session record, with its own relay-TTL sweep and maintenance-loop accounting.
  - **Clipboard Push Authentication (`clipboardRoutes.kt`, new `AccessControl.kt`)**: `POST /api/dex/clipboard` accepted unauthenticated writes from any LAN peer — the Bearer token clients dutifully sent was ignored server-side. Bearer-trust resolution (googleSub → identityHash → paired token, constant-time) is now centralized in `server/BearerTrust`; the clipboard route enforces it with a 401 gate and the `/ws` handshake delegates to the same implementation.
  - **File-Explorer Proxy Locked to Loopback (`FileExplorerRoutes.kt`)**: `/local/dex/...` was mounted on the LAN-facing TLS listener with zero auth, letting any LAN peer drive `list-shared-folders` / `browse-folder` / `grant-shared-folder` requests into a connected phone's WebSocket session (grant pops a user-facing dialog that hangs up to 190 s). Every handler now gates on `guardLoopback()` (403 when the request does not arrive on a loopback-bound listener), matching the plan-021 `/local/` contract; `/local/share-target` now shares the same helper instead of its inline copy.
  - **Dead SSL Config Removed (`DeXServer.kt`)**: `keyStorePath` pointed at `%TEMP%\dex_cert.jks` while Ktor's Netty engine only ever reads the `keyStore` instance (`~/.dex/security/dex_cert.jks` via `CertificateGenerator` — verified against the Ktor 3.5.2 sources); the misleading line is gone.
  - **Tests**: regression coverage added — relay prompt delivery after the session record was removed, relay fail-closed without a recorded count, the clipboard 401 matrix, and bearer-trust/loopback unit suites (`AccessControlTest`, `ClipboardRoutesTest`, extended `RelayServiceTest`).

## [10.1.28.56] - 2026-08-28
### Added
- **[minor] Android DeX: 14.4MB APK Slimming, Compose Strong Skipping & Battery Optimization**:
  - **Google Play Services Cronet (`play-services-cronet`)**: Replaced `cronet-embedded` fat binary with `play-services-cronet` (v18.1.1), dynamically linking to the OS-managed Chromium engine. Slashed APK bundle size from **$34.2\text{ MB}$ down to $19.8\text{ MB}$ ($-42\%$ / $-14.4\text{ MB}$)** while preserving full HTTP/3 QUIC file transfer performance.
  - **Compose Compiler Stability & Strong Skipping (`compose_stability.conf`)**: Added Compose stability configuration mapping standard collections (`List`, `Set`, `Map`), system models (`Uri`, `UUID`), and domain DTOs as stable types. Enables Compose strong skipping mode across all cards, dialogs, and lists for solid 120fps stutter-free rendering.
  - **Adaptive MulticastLock & Discovery Radio Throttling (`UdpMulticastManager.kt` & `DiscoveryEngine.kt`)**: Automatically releases Wi-Fi `MulticastLock` when an active TCP/WebSocket session is established with a PC, allowing the Wi-Fi modem to enter low-power sleep mode. Relaxed UDP presence broadcast interval from 2s down to 10s/30s when idle/connected.
  - **Telemetry Battery Throttling (`WebSocketClientService.kt`)**: Throttled periodic telemetry broadcasts to transmit only when battery level changes by $\ge 15\%$ or Wi-Fi network SSID changes, preventing unnecessary modem wakeups.
  - **Coil Thumbnail Memory Downsampling (`HistoryScreen.kt` & `DeviceListItem.kt`)**: Configured direct stream downsampling on image thumbnail requests (`192x192`, `384x384`, `512x512`), preventing large raw camera photos from inflating RAM heap and eliminating Garbage Collection frame drops.
  - **Lazy Layout `contentType` Slot Recycling (`HistoryScreen.kt`, `MainScreenCompact.kt`, `MainScreenGrid.kt`)**: Added explicit `contentType` tags across all list rows and grid cells, enabling Compose to recycle composition slots without destroying and recreating nodes during fast scrolling.
  - **Liquid Glass Shader Shadow Bypass (`LiquidGlassPanel.kt` & `LiquidGlassIconButton.kt`)**: Bypassed GPU shadow pass allocations when `shadowRadius <= 0.dp`, eliminating redundant multi-pass blur render targets on standard glass surfaces.
  - **Device Card Context Menu Removal (`MainScreen.kt`, `MainScreenCompact.kt`, `MainScreenGrid.kt`, `DeviceListItem.kt`)**: Removed the long-press popup context menu from discovered and paired device cards in favor of standard responsive tap gestures.
  - **Flat Settings Item Styling (`SettingsComponents.kt`)**: Removed `shadowRadius = 4.dp` from `SettingsGroup` `DeXPanel` instances for clean, modern flat settings list rows.
  - **ABI Splitting Configuration (`build.gradle.kts`)**: Configured architecture splitting for `arm64-v8a` and `x86_64` alongside universal debug builds.

## [10.1.28.55] - 2026-08-28
### Fixed
- **[fix] Desktop-Android Cross-Platform Miscommunication & Wire Route Alignment**:
  - **Live Battery & Telemetry Ingestion (`WebSocketRoutes.kt` & `DiscoveryEngine.kt`)**: Added missing `"telemetry"` message handler on Desktop, capturing remote phone battery %, charging state, and Wi-Fi SSID into `DiscoveryEngine.updateTelemetry(...)` so `DeviceStatusPanel` and `DeviceListPanel` display live power levels in real time.
  - **Canonical Data Envelope on File Explorer REST RPCs (`FileExplorerRoutes.kt`)**: Wrapped `list-shared-folders`, `browse-folder`, and `grant-shared-folder` payloads inside the mandatory `{"data": { ... }}` JSON object, fixing immediate frame drops on Android and eliminating 25-second HTTP request timeouts.
  - **Same-Account Auto-Trust Nonce Challenge (`MessageHandler.kt` & `HashUtils.kt`)**: Added missing `"identity-challenge"` message handler to Android's `MessageHandler`, enabling phones to answer PC nonce challenges with `hmacSha256Base64(sub, nonce)` (`identity-proof`) to establish session auto-trust.
  - **Pull Transfer Cancellation Routing (`MessageHandler.kt`)**: Added `"pull-cancel"` to Android's message router, ensuring PC file pull abort commands cleanly signal `FileShareManager` to terminate active background streams.

## [10.1.28.54] - 2026-08-28
### Fixed
- **[fix] Cross-Platform Protocol & Communication Integrity Hardening**:
  - **Premature Telemetry PIN Lockout (`PairingEngine.kt`)**: Prevented `handlePinDigitEntered` in `QrPhase` from mutating state into a broken `-----` placeholder PIN. Keystrokes are now only tracked when an active `PinPhase` exists, protecting the minted verification PIN.
  - **Relay Transfer Fallback Port Resolution (`BatchDownloadWorker.kt` & `RelayService.kt`)**: Eliminated silent `Result.failure()` download worker aborts on Android when `tcpFallbackPort` was missing by falling back to `DeXPorts.PULL` (`48426`) and explicitly declaring standard HTTPS/QUIC/PULL ports in `RelayService.hostAndPushAsync`.
  - **Canonical Image Clipboard Payload (`ClipboardSyncService.kt` & `MessageHandler.kt`)**: Wrapped copied desktop images in the standard `{"type": "set-clipboard", "data": {"imageBase64": "...", "imageMime": "..."}}` wire envelope, resolving dropped frame rejections on Android.
  - **Screen Mirroring Configuration & Memory Cleanup (`WebSocketRoutes.kt`, `IMirrorEngine.kt`, `MirrorWindow.kt`)**: Added `"mirror-config"` frame parsing to dynamically register incoming video stream resolution and FPS (`MirrorConfig`), and ensured `mirrorEngine.stop()` is invoked on `MirrorWindow` disposal to free cached bitmaps and release memory.
  - **Active Session Unpair on Reset (`SettingsPanel.kt`)**: Ensured *"Reset All Settings & Identity"* broadcasts `"unpair"` control frames to all active connected peers and marks them untrusted before resetting identity hashes and storage.
  - **UDP Broadcast Socket Reuse (`DesktopUdpService.kt`)**: Replaced repetitive ephemeral `DatagramSocket()` allocations inside the 2000ms discovery loop with a reused, managed broadcast socket, eliminating socket churn and port exhaustion.
  - **QR Code TLS Scheme Alignment (`QrPayloadGenerator.kt`)**: Corrected pairing QR URL format to `https://` matching DeX's TLS server.
  - **Reactive Connected Peer Stream in File Explorer (`FileExplorerViewModel.kt`)**: Subscribed `activeFingerprint` reactively to `WebSocketConnectionManager.connectedFingerprintsFlow`, resolving connection state lag when entering File Explorer.

## [10.1.28.53] - 2026-08-28
### Fixed
- **[fix] Cross-Platform Pairing Synchronization & Silent Re-Authentication**:
  - **Immediate Outbound Wire Dispatch (`ErrorDialogs.kt` & `Navigation.kt`)**: Decoupled network transmission of `pair-response` from local client-side animations on Android. When PIN entry completes, `onAccept(enteredPin)` is called immediately over WebSocket without waiting for the 1.5s domino animation to finish, eliminating race conditions against Desktop 60s TTL expiry.
  - **Android `pair-accepted` Dispatcher (`MessageHandler.kt`)**: Added missing `"pair-accepted"` handler to Android's WebSocket message dispatcher, ensuring the PC's minted UUID pairing token is persisted to `DeviceManager` so future reconnects authenticate silently.
  - **Desktop Drawer Collision Resolution (`DockCardContent.kt`)**: Guarded `ConnectionEvent.Connected` handling so it does not hijack `ExpandedPanel.Pairing` while pairing is active. `PinPairingPanel` smoothly renders the green `"Devices connected"` state for 1200ms before cleanly collapsing and resetting.
  - **Reactive Connected Session Tracking (`WebSocketConnectionManager.kt` & `DeviceStatusPanel.kt`)**: Added `connectedFingerprintsFlow: StateFlow<Set<String>>` to provide reactive session state to Compose UI, eliminating stale device resolution and fallback strings in `DeviceStatusPanel`.
  - **Bidirectional `trust-check` Identification (`WebSocketRoutes.kt` & `WebSocketClientService.kt`)**: Desktop returns its own fingerprint in `trust-check` responses so Android accurately knows which PC's trust state is being reported; client includes its own fingerprint in queries.
  - **DataStore Access Safety (`DeviceManager.kt`)**: Guarded preference writes with `if (::dataStore.isInitialized)` to guarantee safe in-memory state manipulation during tests and startup sequences.

## [10.1.28.52] - 2026-08-28
### Fixed
- **[fix] Android DeX: Elevated PIN & Modal Dialog Layering Above Dim Overlays**:
  - **Z-Index Elevation**: Elevated `PairingRequestDialog`, `OnboardingDialog`, and `NetworkErrorDialog` to `zIndex(100f)` in `ErrorDialogs.kt` and `Navigation.kt`, eliminating layer collision where the navigation-level scrim (`zIndex 2f`) and top app bar (`zIndex 3f`) were rendering over the dialogs.
  - **Scoped Global Dimming**: Restricted `isDimmed` in `Navigation.kt` to top bar profile and search expansions, preventing double-dimming and click interception when full-screen modal dialogs are presented.
  - **Soft Keyboard (IME) Repositioning**: Moved `.imePadding()` to the dialog container in `PairingRequestDialog` so the dim background covers the entire screen seamlessly while the PIN card smoothly floats above the on-screen keyboard during entry.

## [10.1.28.51] - 2026-08-28
### Fixed
- **[fix] Desktop Compose DeX: Streamlined Pairing Screen & Lifecycle Contract Alignment**:
  - **Single Action Button in PIN Mode**: Removed the *"Show QR Code"* toggle button from the PIN view for both phone-initiated and desktop-initiated pairing flows (one-way progression from QR to PIN). The PIN pairing view now exclusively renders the single centered primary *"Cancel"* action button.
  - **QR Mode Actions**: Preserves the QR-first view for desktop-initiated offers with quiet *"Cancel"* and filled accent *"Use PIN Code"*.
  - **Timer Expiry Contracts**:
    - **QR Code Screen Expiry**: Auto-dismisses and collapses the pairing panel back to the dock card upon 60s timeout.
    - **PIN Code Screen Expiry**: Auto-dismisses and collapses the pairing panel silently without toast notifications upon 60s timeout, safely resetting the pairing engine to `Idle`.
  - **Clean Wire Rejection (`rejectInboundPairing`)**: Cancelling an active PIN offer from the Desktop pushes a standard `pair-cancelled` frame over WebSocket, immediately dismissing the phone's PIN dialog.
  - **Pairing UI Typography & Layout Refinement**:
    - Truncated device title to a single line with ellipsis (`maxLines = 1, TextOverflow.Ellipsis`) for long peer aliases and added top breathing room (`padding(top = 4.dp)`).
    - Removed redundant header subtitles in both QR and PIN views.
    - Replaced multi-line glyph soup and copy chip with a clean formatted instruction: *"Enter this **PIN** on Pairing Device"* without icons.
    - Reordered hierarchy so the countdown timer text (*"Expires in 60s"*) sits cleanly above the instruction message.
    - Removed the horizontal draining progress bar, keeping the crisp timer readout.

## [10.1.28.50] - 2026-08-28
### Added
- **[minor] Desktop FileExplorer: Spacebar Quick Look Modal & Double-Click to Open** — native macOS/Windows-style instant preview and double-click file opening for History and remote SAF file items:
  - **Fluid Quick Look Modal (`QuickLookModal.kt`)**:
    - Pressing `Spacebar` while any history/remote item is selected immediately opens a centered modal with `frostedSurface`, `bubbleFluidity`, `RoundedCornerShape(24.dp)`, shiny glare rim, and backdrop dim.
    - Pressing `Spacebar` or `Escape` dismisses the Quick Look preview.
    - `←` / `→` (and `↑` / `↓`) arrow keys smoothly step through adjacent files, updating the preview dynamically in real-time.
    - `Enter` / `Return` key or the primary "Open with App" tactile button launches the active file natively in the OS default application.
    - **Image Preview**: Asynchronously decodes and scales high-res images (`jpg`, `png`, `webp`, `gif`, `bmp`) with aspect-ratio preservation.
    - **Text / Code Preview**: Displays scrollable monospace source code / log / document preview with line numbering (up to 120 lines / 16KB).
    - **Binary / Audio / Video / APK / Folder Preview**: Stylized icon glyph, detailed metadata breakdown (file size, exact timestamp, full path), and fast *"Open File"* / *"Show in File Location"* actions.
  - **Responsive Double-Click Launch**:
    - Double-clicking any history file card instantly opens it in the OS default viewer/application via `openFileNative()` (with executable security protection).
    - Double-clicking directories drills down into the folder in both History and SAF modes.
  - **Adaptive Modal Aspect-Ratio Morphing & Razor-Thin 2dp Bezels**:
    - Calculates the natural aspect-ratio geometry of images upon asynchronous decode.
    - Dynamically morphs the modal window dimensions: portrait mobile format (`310-480dp x 580dp`), square/standard format (`520dp x 400-540dp`), widescreen landscape format (`660dp x 360-480dp`), code/log document format (`600dp x 460dp`), and compact metadata format (`440dp x 300dp`).
    - Ultra-narrowed container bezels down to razor-thin `2.dp` at the sides and bottom with concentric corner curvature (`22.dp` outer frame with `20.dp` bottom inner clip, `10.dp` top inner clip), maximizing the active media preview canvas to edge-to-edge frosted glass.
    - Smoothly animates size changes via spring kinematics (`spring(dampingRatio = 0.82f, stiffness = 380f)`) and cross-fades content between file stepping (`tween(220ms)`).
  - **ViewModel & Test Coverage**:
    - Added `quickLookItem`, `openQuickLook()`, `closeQuickLook()`, `toggleQuickLook()`, `quickLookNext()`, and `quickLookPrevious()` to `FileExplorerViewModel.kt`.
    - Added unit test suite in `FileExplorerViewModelTest.kt` verifying opening, closing, and toggling logic.
### Fixed
- **[fix] Quick Look UI streamlined & borderless image preview** — removed the extra inner container, dark outline borders, and footer pagination/hint text (`Spacebar or Esc...`, `N of Total`) from `QuickLookModal.kt` so the preview surface seamlessly expands across the full height of the modal card; added directional `shinyGlare` lighting rim to the 24dp rounded frosted surface.
- **[fix] Quick Look modal placement & history deletion cleanup** — `AnimatedVisibility` for `QuickLookModal` was accidentally nested inside the `if (isClearHistoryConfirmOpen || isBatchDeleteConfirmOpen || itemToDelete != null)` conditional block, causing Spacebar to appear unresponsive during normal browsing (since the block was bypassed) and popping the modal behind the confirmation prompt whenever a delete action made the condition true. Unnested the preview modal so it renders independently as a sibling of the confirmation overlay, and ensured `FileExplorerViewModel` resets active `_quickLookItem` upon single/batch deletion or history clearing.
- **[fix] Quick Look keyboard wiring: focus ownership consolidated in the panel root** — Space/Escape/arrows/Enter were dead for four stacked reasons, the decisive one last: (1) `QuickLookModal` stole Compose focus via its own `FocusRequester` on open, and since the panel root's capture-phase `onPreviewKeyEvent` consumes all Quick Look keys first, the modal's internal `onKeyEvent` was unreachable dead code — and when `AnimatedVisibility` removed the focused modal on close, Compose dropped focus entirely (plain `focusable()` has no restoration), leaving every subsequent Space press unrouted until a file click; (2) the card `onClick` and grid Final-pass press handler called `focusRequester.requestFocus()` BEFORE `focusManager.clearFocus()`, so any click made while the search field was focused ended with nothing focused at all — order inverted in both places; (3) the panel's initial focus was a single `LaunchedEffect(Unit)` request that raced the drawer's enter animation inside `AnimatedVisibility` and could silently lose; (4) **the decisive bug**: `onPreviewKeyEvent` sat AFTER `.focusable()` in the root Box's modifier chain, placing its node BELOW the focus target — Compose key dispatch only visits KeyInputModifierNodes that are ANCESTORS of the focused node, so the handler never fired when the Box itself held focus (exactly the state every file click produced via `requestFocus()`), and only worked when a descendant (e.g. the search field) happened to hold focus. Fixes: the modifier chain reordered to `.onPreviewKeyEvent {}` BEFORE `.focusRequester().focusable()` so the key-input node is an ancestor of the focus target; the modal no longer claims focus or handles keys (it is purely visual; backdrop-click dismiss retained); the click handlers clear search focus before requesting it; and the panel re-acquires focus keyed on `isExpanded`/`expandedPanel`/`quickLookItem` transitions (one `withFrameNanos` tick after the state change) so keys work on first open, while the modal is open, and immediately after it closes. Additionally, Space no longer lifts the Quick Look while a delete/clear-history confirmation dialog is active — the confirmation overlay (`zIndex 99f`) outranks the preview (`zIndex 95f`), so opening the preview beneath an active prompt is now blocked at the key handler instead of producing a layered glitch.

## [10.1.28.49] - 2026-08-28
### Added
- **[minor] Tests: MessageHandler control-channel contract suite (20 tests) + TokenCodec persistence suite (5 tests)** — first coverage for the client-side WebSocket protocol layer, pinning docs/PROTOCOL.md behavior:
  - `MessageHandlerTest` (core/network): malformed/incomplete/unknown frames are swallowed without replies; `set-clipboard` routes to the platform clipboard and blank text is ignored; `mirror-start`/`mirror-stop` and `wallpaper-updated` route to engine/revision state; `relay-started`/`relay-error` complete and clear the pending punch-relay fallback; `endpoint-info` resolves the pending punch target; `peer-endpoint` records only valid announcements; `pair-prompt` auto-accepts pinless when already paired and resolves simultaneous-pairing races by lexicographic fingerprint tie-break; `pair-accepted` persists the token against the proven session identity (provider wins over wire claims, tokenless grants ignored); `identity-challenge` answers HMAC proof only when signed in and survives undecodable nonces; `public-address` auto-fills only a blank address; `prepare-upload` raises a prompt whose accept/reject routes downloadBatch accordingly.
  - `TokenCodecTest` (core/data, new `commonTest` source set with kotlin-test wired): paired-token map round trip is lossless; blank, corrupt, and non-string store values all degrade to an empty map instead of killing trust hydration.
  - Conventions: hand-rolled recording `IPlatformEngine` fake, per-test temp DataStore stores, real-time polling (`runBlocking` + `awaitUntil`) since the handler effects run on real IO threads. Full gate green (`spotlessCheck` + `:composeApp:desktopTest`).

## [10.1.28.48] - 2026-08-28
### Added
- **[minor] Docs: FEATURES.md** — new repo-root feature reference documenting the full verified feature surface of the desktop app (discovery, trust, pairing, transfers, history, remote file explorer, mirroring, clipboard sync, Google account, desktop shell, settings, design system, persistence, platform layer, security) plus companion projects and verification commands. All facts traced to live code; companion to ARCHITECTURE.md and PROTOCOL.md.
### Fixed
- **[fix] Changelog numbering repaired** — the uncommitted run carried duplicate version headings: an empty stray `[10.1.28.43]` heading, and the pairing-panel restructure mis-numbered as a second `[10.1.28.44]`. The stray heading is removed (no content lost), the pairing restructure is renumbered to `[10.1.28.46]`, the History multi-selection entry to `[10.1.28.47]`, and this entry to `[10.1.28.48]`. No entry content was altered.

## [10.1.28.47] - 2026-08-27
### Added
- **[minor] Desktop FileExplorer: History Multi-Selection, Marquee Box Drag, External Drag Blur & Device Drop Target** — complete interaction suite for History files and cross-app drag operations on Windows and macOS:
  - **External Drag History Blur & Focus Shifting**:
    - When external files are dragged from Windows Explorer or macOS Finder into the DeX window while the floating card is expanded in History mode, the entire History canvas automatically blurs with a `20dp` frosted glass blur, smooth fade-in (`250ms`), rounded corners (`24dp`), and vertical fading edges.
    - A centered tactile badge (*"Drop on a device to send"*) appears inside the blurred History card, indicating that files should be dropped on the device column.
  - **Device Section Drop Target (`dragAndDropTarget`)**:
    - The Device column on the right serves as the active drop zone for external files.
    - Hovering dragged files over the Device section triggers a `1.03f` scale lift with a `1.5dp` accent highlight border.
    - Dropping files immediately transmits them to the connected device via `DesktopFileSendService.sendFiles()`.
    - If no device is connected, surfaces a warning toast notification (*"No device connected to receive files"*).
  - **Rubberband Marquee Drag-Selection**:
    - Clicking and dragging on the empty history grid background draws a semi-transparent selection marquee box with rounded corners and high-contrast outline (`6dp` radius, theme primary fill & stroke).
    - Dynamically intercepts card layout bounds in root coordinate space in real time.
    - Supports `Ctrl / Cmd` modifier to additively union with previous selections or replace selections on clean drag.
  - **Multi-Selection Engine**:
    - **Single Click**: Focuses and highlights card in pure absolute white (`Color.White`).
    - **Ctrl / Cmd + Click**: Toggle individual item selection in or out of the selected set.
    - **Shift + Click**: Selects a contiguous range of history files between the active anchor item and clicked item.
    - **Keyboard Shortcuts**: `Ctrl/Cmd + A` selects all non-button history items; `Escape` or clicking empty canvas clears selection; `Delete` / `Backspace` opens confirmation dialog to remove selected items.
  - **Native OS Drag-and-Drop (`dragAndDropSource`)**:
    - Implemented `FileListTransferable` containing `DataFlavor.javaFileListFlavor` and `DataFlavor.stringFlavor`.
    - Dragging a single file or multiple selected files from DeX directly transfers them to Windows Explorer, macOS Finder, desktop folders, and external desktop apps.
  - **Batch History Context Menu (`HistoryItemContextMenu`)**:
    - Custom-styled Material 3 `DropdownMenu` with `frostedSurface` (matching searchbar & UpDir button theme styling with directional shiny glare rim), `bubbleFluidity` physics, `18dp` rounded corners, `PopupProperties(clippingEnabled = true)` edge safety, Fluent icons, and keyboard shortcut badges.
    - Dynamically adapts action titles for multi-selection (`Open (N items)`, `Send N items to Phone`, `Delete (N items)`).
    - Batch deletion is guarded by a centered modal `ConfirmationPopup` displaying the exact item count before removing DataStore records while preserving physical disk files.
  - **Canvas Context Menu (`HistoryCanvasContextMenu`)**: right-clicking the empty background canvas with `frostedSurface`, `bubbleFluidity`, and `18dp` rounded corners pops beside the mouse cursor:
    - `Open Downloads Folder` — opens `%USERPROFILE%\Downloads\DeX` or `~/Downloads/DeX`.
    - `Refresh Listing` (F5) — re-scans directory and clears thumbnail caches.
    - `Clear All History` (error accent) — triggers centered modal `ConfirmationPopup` before clearing all transfer records.
  - **Context Menu Item Overshoot Hover Kinematics**: integrated `DockCardPhysics.HoverEase` overshoot easing (`scale = 1.03f`, `translationX = 3.dp`) on context menu rows for responsive hover feedback.
  - **Grid Breathing Room & Edge Clipping Prevention**: expanded `LazyVerticalGrid` content padding to `PaddingValues(horizontal = 8.dp, vertical = 8.dp)` with 10dp item gaps and tuned card hover scale to `1.05f`, ensuring scaled cards never clip against viewport edges.
  - **Point Anchor Positioning & Boundary Safety**: context menus anchor to a zero-size cursor point box `(cursorX, cursorY)` rather than the full 118dp card bounds, eliminating vertical jumps for items near the top search bar while respecting window edge-clipping clamping.
  - **ViewModel & Test Coverage**: added `selectSingle`, `toggleSelection`, `selectRange`, `selectAll`, `setSelectedIds`, `clearSelection`, `removeSelectedFromHistory`, `clearAllHistory`, and `refreshHistory` to `FileExplorerViewModel.kt` with unit test coverage in `FileExplorerViewModelTest.kt` passing all test suites.

## [10.1.28.46] - 2026-08-26
### Changed
- **[minor] Desktop pairing panel: layout + UX restructured for clarity (visual language untouched)** — the pairing card's information architecture was rebuilt without touching theme, glass or the engine contract:
  - Header: title tightened to 16sp SemiBold with 2-line ellipsis (long device names no longer stretch the row), a status-oriented subtitle per phase ("Scan with the DeX app on your phone" / "Waiting for the code to be entered" / "Preparing a pairing code"), close button pinned top-right.
  - PIN view: the legacy inline glyph run "Enter This Pin On Your Phone <E8EA> or PC <E7F4>" became a two-line instruction block (phone-first primary line, computer-second secondary line); a new "Copy code" chip (clipboard -> checkmark, "Copied" feedback for 1.5s) writes the PIN via AWT clipboard for the PC-to-PC flow and only reports success after a verified write (a locked clipboard never fakes it).
  - Countdown: the bare "Expires in Xs" text is now a shared `PairingCountdown` — a 180dp draining bar (500ms tween, fraction from the new public `PairingEngine.PIN_TTL_SECONDS`, replacing the panel's hardcoded 60) plus label that flips to the error accent + SemiBold under 10s. The QR view now shows the same countdown since its idle deadline is real and re-armed.
  - QR view: code enlarged 140 -> 168dp on a 16dp-radius white card with a hairline `outlineVariant` border; single scan instruction "Open DeX on your phone and scan" (the old subtitle duplicated the toggle hint and said "tap" on desktop).
  - Action hierarchy: Cancel demoted to a quiet `surfaceVariant` pill (the common path ends on the phone, so cancel must not out-shout the method toggle); the toggle now reads action-oriented "Show QR Code" / "Use PIN Code" and yields the filled accent to Accept when a peer offer is on screen (`secondaryContainer`); Accept Once row unchanged.
  - Failure slot: the PIN-request-failure message moved from a QR-only alpha-faked Text into a shared `PairingStatusMessage` (warning icon + AnimatedVisibility expand/fade) rendered in both views.
  - Success view: 72dp check circle, "Devices connected" + "File transfers are now enabled" (title unified with the header, which previously said "Connected!" while the body said "Pairing Complete").
  - Content split into `PinContentView`/`QrContentView`/`PairingCountdown`/`PairingStatusMessage` composables; public API, flip animation, snapshot model, shake and all `PairingEngine` wiring unchanged. Verified via `:composeApp:compileKotlinDesktop` + `:composeApp:desktopTest` + `:core:network:desktopTest` green.

## [10.1.28.45] - 2026-08-26
### Added
- **[major] Desktop: Fluid Overlay & Notification System (Dynamic Island Banners, Alerts, Toasts & Stacked Screens)** — complete multi-surface overlay and notification engine for DeX Desktop (Windows + macOS):
  - **Dual AWT Host Windows**: separate `UTILITY` undecorated, transparent, `alwaysOnTop` windows operating independently of dock card visibility:
    - `BottomCenterNotificationHost`: positioned on the active monitor's bottom-center (top-center on macOS) with dynamic AWT hit-testing for Banners, Modal Alerts, Confirmations, and Stacked Screens.
    - `CornerToastHost`: positioned in the bottom-right corner (top-right on macOS) with 16dp screen edge margins for status toasts.
  - **Dynamic Island 3-State Morph**: `NotificationBanner` supports Compact (220x44dp), Medium (380x88dp), and Expanded (420x220dp) states with spring interpolation (`SizeMorphDpSpring`), progress bar, and user interactive tap toggle.
  - **Apple-Style Card Stack & Hover Fan-Out**: `FluidNotificationStack` renders resting stacks with 8dp peek shelves and 0.96f scale factor (up to 3 visible shelves + overflow badge), dynamically expanding vertically with 12dp gaps on hover using spring kinematics (`dampingRatio = 0.7f, stiffness = 350f`).
  - **Modal Alert & Confirmations**: AirDrop-style `AlertDialog` with media preview slot and dual pill buttons (`Decline` / `Accept`) with `bubbleFluidity` squish, and compact `ConfirmationPopup` with destructive styling.
  - **Full-Content Stacked Screens**: `StackedScreen` with iOS drag-pill handle for pull-down dismiss, back button, and arbitrary slot body.
  - **Semantic Toasts**: `MessageToast` with 5 semantic variants (Info, Success, Warning, Error, Progress) and inline action button.
  - **Tactile Drag Physics**: `FluidOverlaySurface` base atom with 48dp corners, 96% opacity surface fill, 1dp `outlineVariant` border, `shinyGlare` directional rim, and elastic horizontal drag pull with 0.5x resistance and spring snap-back / fling dismiss.
  - **Hover-Aware Auto-Dismiss & Audio**: `OverlayManager` central state coordinator with hover timer pausing/resuming, 20-item recent history retention, and `OverlaySoundService` with in-memory synthesized harmonic chime and user toggle (`DeviceConfig.notificationSoundEnabled`).
  - Full test suite verified (`:composeApp:desktopTest`, `:core:designsystem:desktopTest`, `:core:network:desktopTest`, `spotlessCheck` clean).

## [10.1.28.44] - 2026-08-25
### Changed
- **[major] Desktop: kyant liquid-glass stack deleted from the codebase entirely** — after the explorer controls de-glassing left zero `drawBackdrop`/`LiquidGlass*` consumers anywhere in `composeApp` (verified by full-tree scan), the dead stack is gone: deleted `LiquidGlassIconButton.kt`, `LiquidGlassPanel.kt`, `BackdropUtils.kt` (unused `LocalBackdrop`) and `LiquidGlassConfig.kt` (config, presets, tokens) from `core/designsystem/.../glass/`; `shinyGlare` (`ModifierUtils.kt`) survives — it never sampled backdrops, it only paints a directional rim — with its three token defaults (1dp width, -52.82° angle, 0.78 intensity) carried over verbatim as local constants so visuals are byte-identical. Dropped `api(libs.backdrop)` from `core/designsystem/build.gradle.kts` and the `io.github.kyant0:backdrop 2.0.0` version+library entries from `libs.versions.toml`. All remaining surfaces (dock, quick actions, settings, pairing, device list, drag handle, pull toast) were already glare/jelly-only — no real glass anywhere to strip. Android app copies at `DeX/app` untouched. Note: a concurrent session's in-flight `PinPairingPanel` type error (`TweenSpec<Float>` vs `IntSize`) was fixed by that session itself mid-verification; no action taken to avoid stepping on live work. Verified via `:composeApp:compileKotlinDesktop` green.
## [10.1.28.43] - 2026-08-25
### Changed
- **[minor] Desktop FileExplorerPanel: liquid glass removed from Row 0 controls — flat translucent pills with the non-refracting shinyGlare and a stronger shared shadow** — `explorerControlSampling` (SearchIsland drawBackdrop sampling: blur/lens/tint) deleted along with its tuning constants; the three controls (search pill, UpDir, mode toggle) are now plain surfaces: 12dp-elevation drop shadow at 36% spot / 18% ambient black (slightly up from previous treatments), clip to shape, theme-aware `surfaceVariant` fill at 45% alpha for readability over the grid, and the custom `shinyGlare` rim which draws light without bending it. Shadow now applies uniformly to UpDir/toggle too. Dead plumbing removed with it: the grid's `layerBackdrop(contentBackdrop)` recording, `controlsBackdrop`, FileExplorerPanel's `cardBackdrop` parameter + DockCardContent's card-level layer capture that existed solely to feed the glass, and all orphaned kyant/designsystem imports in both files. Hover overshoot, bubbleFluidity (incl. pill-specific params) and hit-testing preserved. Verified via `:composeApp:compileKotlinDesktop` green.
## [10.1.28.42] - 2026-08-25
### Changed
- **[minor] Desktop FileExplorerPanel: Row 0 control shadow deepened** — the shared glass spec is now a scoped `.copy()` of the SearchIsland preset with `shadowRadius` 33dp -> 48dp and shadow black alpha 20% -> 32%, so the drop reads clearly over the scrolling grid instead of washing out; offset stays at the signature 36dp below and the preset itself is untouched (other consumers unaffected). Applies uniformly to search pill, UpDir and mode toggle through the single `explorerGlass` config. Verified via `:composeApp:compileKotlinDesktop` green.
## [10.1.28.41] - 2026-08-25
### Changed
- **[minor] Desktop FileExplorerPanel: search pill width slightly reduced** — a symmetric 12dp horizontal inset added between the Row-0 flex weight and the pill's glass chain, narrowing the visible glass by 24dp total while keeping it centered in its slot (UpDir/toggle spacing untouched). Note the `.weight(2f)` factor itself was left alone since the pill is the row's only weighted child - the value changes nothing there; the inset is what actually shrinks it. Verified via `:composeApp:compileKotlinDesktop` green.
## [10.1.28.40] - 2026-08-25
### Fixed
- **[fix] Desktop FileExplorerPanel: Row 0 controls rebuilt on the SearchIsland liquid-glass recipe — real refraction, theme-aware tint, signature shadow** — all three controls (search pill, UpDir, mode toggle) had been painting a solid opaque `surfaceVariant` background OVER the backdrop sampling, which hid the refraction entirely, and the helper nulled its shadow so only a tiny 4dp `Modifier.shadow` remained. `explorerControlSampling` now takes the shared `LiquidGlassPresets.SearchIsland` config verbatim (2dp blur, 1.05 rest refraction, surfaceVariant tint at 23% dark / 50% light drawn via `onDrawSurface`, signature 33dp-radius shadow dropped 36dp below through the `drawBackdrop` pipeline) with the .38-widened refraction band kept as local scale constants (x1.4 band / x1.25 pull on top of the preset's rest refraction). Per-control `.shadow(4dp)`, `.clip` and opaque `.background` removed from all three chains — glass + tint + shadow now come from the sampling pipeline itself; hover overshoot, bubbleFluidity and shinyGlare rims untouched. Dead imports (`ui.draw.shadow`, `LiquidGlassTokens`) removed. Verified via `:composeApp:compileKotlinDesktop` green.
## [10.1.28.39] - 2026-08-25
### Fixed
- **[fix] Desktop FileExplorerPanel: search pill's hover overshoot, bubbleFluidity and glare restored** — the concurrent restyle had stripped the pill down to clip+background+padding, losing the treatment its UpDir/toggle siblings kept: hover now drives the same 1.08x scale + 3dp lift via `tween(500, DockCardPhysics.HoverEase)` (the WPF BackEase overshoot curve) through a new `searchInteraction` source, with `.zIndex(hovered)` so the swelling pill overlaps its neighbours like the buttons do, and the modifier chain regained `.bubbleFluidity()` press jelly, the shared 4dp drop shadow and `.shinyGlare` rim. Deliberate difference from the button siblings: the pill binds its interaction source with `.hoverable(...)` instead of `.clickable(...)` so hover detection never consumes taps meant for the inner `BasicTextField`. Verified via `:composeApp:compileKotlinDesktop` green.
## [10.1.28.38] - 2026-08-25
### Changed
- **[minor] Desktop FileExplorerPanel: sampling-bend area of the top controls widened** — `explorerControlSampling` scaled up from the shared token base with named local tuning constants instead of inline multipliers: blur 1dp -> 8dp (`ExplorerControlBlurRadius`, frosted smear across the whole pill instead of near-clear), lens refraction band x1.4 -> 42dp (`ExplorerControlLensHeightScale`, full-surface bend on the 40dp controls since the band now exceeds their height) and refraction pull x1.25 -> ~44dp (`ExplorerControlLensAmountScale`) so the wider band reads as an actual bend. Shared `LiquidGlassTokens` untouched - they stay 1:1 with the Android seeds and feed every other glass surface. Verified via `:composeApp:compileKotlinDesktop` green.
## [10.1.28.37] - 2026-08-25
### Fixed
- **[minor] Desktop FileExplorerPanel: controls and error banner z-raised so the grid truly renders beneath them** — instead of physically reordering ~240 lines inside the overlay Box, the Row-0 control bar and the error banner's `AnimatedVisibility` each got `.zIndex(1f)` while the grid Box stays at the default 0f, making declaration order irrelevant: Compose sorts Box siblings by `zIndex` for both draw order and hit testing, so scrolling items always sample into the glass controls and clicks land on the controls first regardless of child order. Duplicate `androidx.compose.ui.zIndex` import collapsed to one. Verified via `:composeApp:compileKotlinDesktop` green.
## [10.1.28.36] - 2026-08-25
### Changed
- **[minor] Desktop FileExplorerPanel: explorer/history items now pass UNDER the top controls and get bent by their glass** — the grid area moved into a full-bleed overlay Box (controls + error banner float above it; grid contentPadding top 52dp keeps the initial position identical), and the scrolling grid is captured into a new `contentBackdrop` (`rememberLayerBackdrop` — one node per instance, so it cannot share the card haze capture). The search pill, UpDir button and SAF/History toggle each gained `.explorerControlSampling(controlsBackdrop)` — a shared private `drawBackdrop` helper (2dp blur + 30/35dp lens at 1.05 rest refraction, `highlight`/`shadow` nulled so their existing `shinyGlare` rims and 4dp drop shadows stay the only treatments) sampling `rememberCombinedBackdrop(cardBackdrop, contentBackdrop)`: haze plus live grid, so scrolling items visibly refract under all three controls. The search pill's fill went semi-translucent (45%) to let the sampling show; UpDir/toggle hover, bubbleFluidity, shadows and glares (the concurrent styling) preserved untouched. Verified via `:composeApp:compileKotlinDesktop` green (error banner's `AnimatedVisibility` qualified to the top-level overload after the layout move took it out of ColumnScope).

## [10.1.28.35] - 2026-08-25
### Added
- **[minor] Desktop: skeleton loading wall for the file explorer (both SAF and History modes)** — new `ExplorerSkeletonGrid` replaces the old centered spinner with a pulsing wall of placeholder cards that mirror `FileGridItemCard` geometry exactly (100x115dp, 48dp glyph box, name+size lines on the same adaptive 100dp columns and spacing), so real content arrives without any layout shift; widths vary deterministically per row so the bones do not read as cloned rectangles. One shared infinite alpha pulse drives the whole grid (0.35-0.75 on flat `surfaceVariant`, 700ms reverse loop - deliberately no gradient shimmer per design rules), it exists only while skeletons are composed (loading && no stale content), costing zero frames once content lands; drill-downs that already have visible files keep them on screen instead of flashing bones. History listings get their own busy signal: `FileExplorerViewModel.isHistoryLoading` is raised inside the `displayedFiles` combine while the disk walk + micro-thumbnail generation runs, and the panel folds both modes into one `isListingLoading`. Two visibility corrections make the bones actually perceivable: the flag seeds `true` (History is the default mode and its first listing is pending from construction - previously the initial open flashed the empty state because loading was still false while items were empty), and every History listing holds the skeleton state for a minimum 450ms beat since local disk walks finish inside one frame and read as a glitch otherwise. Verified via `:composeApp:compileKotlinDesktop` + spotlessCheck green.

## [10.1.28.34] - 2026-08-25
### Fixed
- **[fix] Desktop pairing panel: endless QR/PIN slide loop killed and action row restored to legacy AnimatedActionBtn metrics**:
  - The flip transition replayed forever because `AnimatedContent` keyed on the whole `PinPairingUiState`, whose `remainingSeconds` tick (500ms) and keystroke `digitCount` emissions minted structurally-new values every frame window. The animated target is now a stable view-kind (`Pin/Qr/Success`) derived from the state; per-kind snapshots render branch content so genuine phase switches cross-fade once while countdown/digit updates mutate in place (countdown read live, WPF pairWaitTimer parity).
  - Action buttons were weight-stretched edge-to-edge with no vertical padding (squished boxes, labels visually adrift). Restored WPF grid parity: natural-width centered cluster with 8dp gaps, each button MinWidth 80dp / Padding 16,10 / CornerRadius 12 / 14sp Medium label dead-centered via the new `PairingActionButton`; toggle keeps its icon only in the "QR CODE" state. Accept Once stays full-width bordered.
  - Verified via `:composeApp:desktopTest` green; formatting gate clean for all pairing-scope files.

## [10.1.28.33] - 2026-08-25
### Changed
- **[minor] Desktop FileExplorerPanel: search island gains the hover overshoot + bubbleFluidity** — hovering the glass search pill now scales 1.08x with a -3dp lift over 500ms `HoverEase` (same curve as the quick action pills, overshoot included) and press squish comes from `bubbleFluidity`. The transform rides a new `layerBlock` parameter on `LiquidGlassPanel` (routed into `drawBackdrop`, so the backdrop sampler inverse-transforms and the refraction stays glued during the animation — the same fix proven on the pills); `hoverable` observes the interaction source. Text field, hint and clear behavior untouched. Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.32] - 2026-08-25
### Changed
- **[minor] Desktop QuickActionBar: flat pill treatment restored (clarified strip-down intent)** — the earlier "remove everything" pass is walked back to what was meant: only the liquid glass material is gone, while the original flat pill look returns in full — state-morphing background (checked = primary, danger hover = error, idle = surfaceVariant), 8% ink hover wash, icon color morph (onPrimary/onError/onSurface), contrast-inverted badge, bubbleFluidity press feel and the hover 1.08x / -3dp lift; no glass, no glare, no shadow. The `cardBackdrop` threading is removed from the pill chain (`QuickActionBar`/`TopActionsPanel`/`MainMenuColumn`) but the `DockCardContent` capture stays — the FileExplorerPanel SearchIsland still consumes it. Also repaired the concurrent FileExplorerPanel rewrite's missing imports (`CircularProgressIndicator` + the three glass imports its edit clobbered). Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.31] - 2026-08-25
### Changed
- **[minor] Desktop FileExplorerPanel: search pill now wears the Android expanded SearchIsland material** — the flat `surfaceVariant` pill is replaced by `LiquidGlassPanel` on the verbatim `SearchIsland` preset (restored into the designsystem config): 2dp blur, 1.05 rest refraction with lens 30/35dp, twin-lobe glare at 0.78, `surfaceVariant` tint @ 0.23 dark / 0.5 light, and the island's signature 33dp shadow dropped 36dp below; stadium geometry kept at the pill's own 20dp/40dp proportions, sampling the card's smoke-haze backdrop (`cardBackdrop` threaded through `DockCardContent`). Preset theme detection uses the file's `surface.luminance()` convention (the concurrent migration away from `isSystemInDarkTheme`, which no longer resolves in this Compose). Icon, text field, hint and clear behavior untouched. Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.30] - 2026-08-25
### Fixed
- **[fix] Desktop QuickActionBar: glare no longer vanishes during the hover scale overshoot** — root cause: the hover scale/translate rode an outer `Modifier.graphicsLayer` wrapping the whole glass pipeline, and `LayerBackdrop`'s sampling offset (`localPositionOf`/`positionInWindow` fallback, which the library's own TODO flags as wrong under outer transformations) went through the animated transform — the sampled region shifted by `(scale-1) x pillPosition`, so below scale 1.0 the lens band sampled darker card content off the rim and the glare look disappeared until settle. Fix: `LiquidGlassIconButton` gained a `layerBlock` parameter routed into `drawBackdrop` itself, and the hover transform now lives there — `LayerBackdrop` inverse-transforms sampling by the block (`inverseTransform(density, layerBlock)`), keeping refraction glued to the haze at any scale. Rest-state look identical; verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.29] - 2026-08-25
### Added
- **[minor] Desktop pairing panel re-based 1:1 onto the legacy WPF click-a-discovered-device flow** (Bindings_Window.ps1 664-731 / Bindings_Settings.ps1 75-90 / UIComponents.ps1 Show-PinPanel):
  - QR-first open: clicking a Discovered Device now always lands the PIN panel on the QR view with subtitle "Scan this code with your phone, or tap PIN CODE" and the toggle reading "PIN CODE" (icon hidden, legacy `txtQrBtnIcon` collapse parity) — the previous masked digit placeholder is gone; titles read "Pairing with {alias}" via a new `alias` carried on `PairingState.QrPhase/PinPhase` (captured at click time, resolved from discovery for inbound `pair-request`s).
  - "PIN CODE" toggle = server-side pair-initiate port: new `PairingEngine.requestPinForActiveDevice()` mints the 5-digit PIN, pushes `pair-prompt{pin, alias, fingerprint}` to the phone's live session (deliver-first so an unreachable phone never displays an undeliverable PIN), flips to the digits view on a fresh 60s TTL, and fires the legacy Windows toast "Enter PIN {pin} on {alias}" through the new `IPlatformEngine.showPairingPinNotification`. A failed push keeps the QR view and surfaces an inline "The phone has no active connection..." status line (the QR view itself no longer renders a countdown, legacy parity).
  - "QR CODE" toggle-back: new `PairingEngine.revertToQrPhase()` cancels the pending offer locally (never unpairing), keeps the device context, and re-arms the 60s idle expiry exactly like Start-QrPhaseTimer.
  - Accept / Accept Once are force-hidden for desktop-initiated offers (`manualAcceptAvailable` flag on PinPhase) matching the legacy Collapsed lines; peer-initiated offers keep them and Cancel still sends a real rejection, while desktop-initiated cancels reset locally only.
  - Session lifecycle in `DockCardContent`: re-clicking the SAME device while its panel is open is a no-op (never resets a mid-flight session); switching devices fully cancels first; Success/Error hold 800ms (success flash / red shake) then auto-close and clear like the WPF succTimer/errTimer; active phases now set `controller.isPairingActive` so focus-loss can no longer hide the window mid-pairing.
  - Verified via `:core:network:desktopTest` + `:composeApp:desktopTest` green (new engine tests: prompt delivery frame shape, undeliverable-PIN state preservation, idle no-op, revert semantics) + spotlessCheck green.

## [10.1.28.28] - 2026-08-25
### Fixed
- **[fix] Desktop: explorer icon reads can no longer kill the EDT during continuous-build rebuilds, and History mode finally shows real thumbnails**:
  - Root cause of the recurring `ZipFile invalid LOC header (bad signature)` crash: `getFileIcon` streamed SVG glyphs out of the app jar through ZipFile on every grid-item composition, and a `-t` rebuild rewriting the jar under the live process tears that read - the exception then propagated uncaught through `painterResource`'s blocking loader on AWT-EventQueue-0. Compose forbids try/catch around composable invocations, so guarding at the call site was not an option; instead all four explorer glyphs now decode exactly once in a startup warmup (jars are always intact at t=0) into a session painter cache, and every later render reads painters from memory only - the torn-read window is structurally unreachable for icons. Grid items composed before warmup completes render a neutral code-drawn placeholder.
  - History thumbnails were missing because the History branch of `FileExplorerViewModel.displayedFiles` constructed its items without ever populating `thumbBase64` - only the phone-SAF path did, since there the phone pre-encodes micro-thumbs. Local PC files now generate their own 96px JPEG micro-thumbnails (ImageIO decode, aspect-preserving downscale, Base64), gated to image extensions and a 25MB source cap, cached by path+mtime so unchanged files decode once per session; non-images and undecodable formats keep their glyph.

  Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.27] - 2026-08-25
### Changed
- **[minor] Desktop QuickActionBar restored to the exact Android SearchButton treatment** — each pill is again a `LiquidGlassIconButton` on the verbatim `SearchIconButton` preset (blur 1dp, lens 30/35dp refraction at rest 0.5 with the spring 0.6/600 press boost, twin-lobe glare highlight 0.78, 4dp shadow, `surfaceVariant` tint @ 0.23 dark / 0.75 light) sampling the card's smoke-haze backdrop; the `cardBackdrop` capture threading through `DockCardContent` -> `MainMenuColumn` -> `TopActionsPanel` was re-established (haze `mood` choreography preserved). Only deviations: pill geometry stays 62x48dp / 22dp corners, and the desktop hover lift (1.08x / -3dp) rides the wrapper; icons keep a single neutral `onSurface` tint, badge block dormant. Compile verification deferred: an unrelated in-flight edit in `FileUiUtils.kt` (try/catch around a composable call) currently blocks `:composeApp:compileKotlinDesktop`; all four touched files pass the compiler.

## [10.1.28.26] - 2026-08-25
### Changed
- **[minor] Desktop QuickActionBar pills stripped to bare icon buttons** — all surface treatment removed per direction: no glass, no state fills/tints, no glare, no shadow, no icon color morph (single neutral `onSurface` tint; the animated DND/clipboard glyphs carry active state). What remains is exactly `bubbleFluidity` press feel + the hover scale 1.08x / -3dp lift; the dormant clipboard badge block is kept. The now-dead `cardBackdrop` threading (`DockCardContent` capture layer -> `MainMenuColumn` -> `TopActionsPanel` -> `QuickActionBar`) was removed with it; the glass foundation (`core/designsystem/components/glass/*` + backdrop dependency) stays in place for future consumers, and the haze's new `mood` choreography is untouched. Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.25] - 2026-08-25
### Fixed
- **[fix] Desktop QuickActionBar: bottom-left glare bloat root-caused and replaced with the Android `shinyGlare` rim** — the kyant `Highlight` shader is a symmetric twin-lobe gradient (`pow(abs(dot(grad, angle)), falloff)`): falloff only slims the tails while the lobe cores stay at full intensity, and on the pills' 22dp quarter-circle corners the bottom-left core wrapped a long rim arc, then `Plus`-blended over the bright smoke haze into a fat band (worsened by the ceil-to-2px stroke at 1x density). The config highlight is now zeroed and the ported Android `DeXButton` `shinyGlare` rim (asymmetric: crisp top-right line at 0.78 intensity, faint 35% bottom-left tip, 1dp, no blur bloom, no Plus) is layered on the pill wrapper — same ordering as Android (`bubbleFluidity` inside, glare outside). Glass body remains the exact SearchButton recipe. Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.24] - 2026-08-25
### Fixed
- **[fix] Desktop: discovery UDP reply storm eliminated - was burning ~65-100% of one core continuously** — live thread sampling caught `DefaultDispatcher-worker` pinned in `DesktopUdpService.sendReply -> NetworkInterface.isLoopback()` (156s CPU / 242s uptime): every announcement received by either port listener triggered a reply fanned out as two multicast sends per network interface (fresh `MulticastSocket` per interface per packet) plus a unicast copy; those multicast replies re-entered the same group, other peers answered them, and those answers re-triggered replies - an unbounded mutual amplification loop between any two DeX endpoints (two simultaneous local instances or a phone on the LAN ignite it). Fixes, wire format untouched:
  - Replies are now unicast-only back to the announcing sender through one persistent ephemeral socket; the multicast fan-out, its per-packet `NetworkInterface.getNetworkInterfaces().toList()` enumeration and per-interface socket allocation are gone from the reply path entirely (peers that miss an exchange still learn from periodic announcements).
  - New fingerprint cooldown gate: each announcing peer earns at most one discovery reaction per 3s window, which also coalesces the duplicate delivery where both port listeners receive the same announcement; the tracked-peer map self-prunes past 256 entries.
  - Verified on the running build: process idle dropped from ~100% of one core to 0.62%, with no JVM or native thread exceeding a fifth of that window; discovery receive joins and the 2s broadcast announcer are unchanged.

## [10.1.28.23] - 2026-08-25
### Added
- **[minor] Desktop: the ambient smoke haze is now a living constellation that re-choreographs itself per expansion state** — `AmbientSmokeBackground` gained an `AmbientSmokeMood` axis (Resting / Explorer / Settings / Pairing) mapped from `DockedWindowStateController.expandedPanel` at the `DockCardContent` call site; every mood retunes the existing parametric plume math only (no new colors): Explorer drifts quickest, swells 8% and leans left with violet leading; Settings drifts slowest of the open states, settles downward with purple leading; Pairing pulls all anchors 35% toward center and dims to 0.82 so PIN/QR owns contrast.
- Engagement pacing is deliberately lazy: a requested mood arms only after a 200ms beat (140ms on release) so quick panel flicks never churn the haze; all geometry glides on one critically damped slow spring (stiffness 90) and drift clocks run at 60-110s cycles while a panel holds the stage, ramping in with the same spring.
- Motion discipline preserved from the perf audit: at Rest the haze settles back along the shortest modular arc to the exact user-tuned static pose and the clock coroutine exits (zero frames); all animated values are read exclusively inside the draw scope, so frames invalidate redraw-only and the composition tree never recomposes per frame. Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.22] - 2026-08-25
### Changed
- **[fix] Desktop QuickActionBar glass reverts to the exact Android SearchButton recipe** — the desktop-specific tune (lens removal, 0.35dp glare rim, 0.60 dark tint) is fully rolled back: `LiquidGlassPresets.SearchIconButton` was restored verbatim into the designsystem config and the pills now consume it with only the shape squared to their 22dp corners — default glare width (0.5dp) at -52.82deg/0.78 alpha, full refraction stack (lens 30/35dp, rest refraction 0.5, press boost spring 0.6/600), 1dp blur, 4dp shadow, `surfaceVariant` tint @ 0.23 dark / 0.75 light exactly as Android. Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.21] - 2026-08-25
### Changed
- **[minor] Desktop QuickActionBar glass tuned: refraction off, thinner glare, translucent fill restored** — the lens effect (and its press refraction boost) is removed from all five pills (`lensHeight/Amount = 0`); the glare highlight stays on a subtler rim (`Highlight.width` 0.5dp -> 0.35dp, blurRadius halved to match, verified against the backdrop 2.0.0 sources); and the unchecked pills regain their `surfaceVariant` color semi-translucently (dark tint alpha 0.23 -> 0.60; light keeps its existing 0.75), so they read as frosted buttons over the smoke haze instead of clear windows. Checked/danger overlays unchanged. Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.20] - 2026-08-25
### Added
- **[minor] Desktop: liquid-glass foundation + QuickActionBar converted to liquid glass**:
  - `io.github.kyant0:backdrop` 2.0.0 added to the version catalog and `core/designsystem` as an `api` dependency (glass components expose `Backdrop` in public signatures); Android's glass stack ported 1:1 into `core/designsystem/components/glass/` — `LiquidGlassConfig` (all tokens/presets), `LiquidGlassPanel`, `LiquidGlassIconButton`, `shinyGlare`, `LocalBackdrop`.
  - `DockCardContent` now captures a `cardBackdrop` layer containing the card face fill + smoke haze, so glass controls refract real content; the layer sits below the content tree so glass can't sample itself.
  - All five QuickActionBar pills (DND, Mirror, History, Clipboard, Danger Close) are now `LiquidGlassIconButton`s on the `IconButton` preset squared to RoundedCornerShape(22dp): crisp stack (blur 1dp, lens 30/35dp with press refraction boost spring 0.6/600, glare highlight -52.82deg @ 0.78, 4dp shadow). State fills moved to a single animated surface overlay — checked = primary wash, danger hover = error, idle hover = 8% ink — drawn over the glass under the icon; icon/badge contrast logic unchanged.
  - Desktop port deviation: `LiquidGlassIconButton` now applies the caller's `modifier` first in its chain (Android original ignored it) so hover transforms wrap correctly.
  - Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.19] - 2026-08-25
### Fixed
- **[fix] Desktop PIN panel status line corrected to the legacy runtime text** — the WPF pairing screen never shows "Waiting for acceptance..." on the PIN view; `Show-PinPanel` overwrites `txtPinStatus` at runtime with inline icon runs: "Enter This Pin On Your Phone <E8EA> or PC <E7F4>". The panel now renders exactly that line under the digits, using cross-platform Fluent SVGs (`ic_fluent_smartphone` / `ic_fluent_computer`, 14dp) instead of Windows-only Segoe font glyphs so macOS renders identically; the now-dead `statusText` field was removed from `PinPairingUiState.PinView`. Verified via `:composeApp:desktopTest` green.

## [10.1.28.18] - 2026-08-25
### Fixed
- **[fix] Desktop pairing screen re-based 1:1 onto the legacy WPF PIN panel** (all values read from `Archived_Legacy_WPF`, not eyeballed):
  - **PIN length corrected to five digits.** The legacy server minted `Random().Next(10000, 99999)` (`LocalSendEndpoints.cs:91`) and the Android entry dialog enforces exactly five slots (`length <= 5`, `length == 5`, domino `repeat(5)`), but the desktop engine generated six — meaning phone-side entry of a PC-displayed PIN could never complete. `PairingEngine` now generates `(10000..99999)` and publishes `PIN_LENGTH = 5`; panel slots, masked placeholder, inbound-dialog auto-submit and its copy all derive from that constant.
  - **Pairing no longer grows the dock card.** The WPF window was fixed 1420x760 NoResize with the PIN view sliding into the column; now both the rendered height (`DockCardContent`) and the window-placement math (`DockedWindowStateController.currentContentHeight()`) treat Pairing as contracted-height — only FileExplorer/Settings expand.
  - **WPF-exact control styling**: digit boxes are filled accent (`primary`) with transparent idle border, bright ring when entered, red on error (legacy `icPinDigits` template: AccentBrush fill / BorderThickness 2 / CornerRadius 8); buttons use radius 12 with padding-based sizing per `AnimatedActionBtn` (Padding 16,10, FontSize 14 Medium) — Cancel moved to accent fill; Accept Once keeps its full-width accent-bordered row; the missing status line ("Waiting for acceptance...") is rendered under the digits again.
  - Tests updated to the five-digit contract (`PairingEngineTest`, `Milestone3AdversarialStressTest` formatting matrix, `Milestone3ComponentsTest`). Verified via `:core:network:desktopTest` + `:composeApp:desktopTest` green (`--rerun-tasks`, exit 0); also unblocks the compile deferral noted in 10.1.28.17.

## [10.1.28.17] - 2026-08-25
### Changed
- **[minor] Desktop dock card face uses the `background` role** — was `surface`, so light rendered pure white and dark #1E1E20 instead of the Android main-screen canvas tones (#DAD9DD / #111318); now 1:1 with the phone app. Compile verification deferred: an unrelated in-progress edit in `PinPairingPanel.kt` currently blocks `:composeApp:compileKotlinDesktop`.

## [10.1.28.16] - 2026-08-25
### Fixed
- **[fix] Desktop: three always-on idle CPU drains eliminated after a live resource audit** (audit baseline at process level: memory flat ~715MB private over 8min, GC near-silent, threads/handles stable - no leak; but ~1% of one core burned while fully idle):
  - Lottie scan loop in the device-list empty state keys its `LaunchedEffect` on panel visibility now - once the dock card hides, the `withFrameNanos` playback coroutine is cancelled instead of forcing frame production at display refresh rate forever behind contentAlpha=0 (previously the loaded JSON was never cleared, so the first empty-state appearance ignited a permanent per-frame loop). The composed Lottie view keeps its footprint while hidden so there is no layout jump mid fade-out; each appearance restarts the cycle deterministically at frame 0.
  - Wiggle-to-open detector switched from an unconditional 66Hz x5-native-call poll to adaptive cadence: a single key-state probe every 50ms while no button is held, full-rate 15ms sampling with the complete cursor/foreground-window pipeline only during an actual press. Detection thresholds (900ms history, 150ms min drag, 300px bounds, 3 reversals @15px), ring-buffer mechanics, double-fire cooldown and the 5s sleep/wake detector are preserved 1:1; worst-case press-detection lag is bounded by the 50ms idle tick.
  - Live Shift+Click affordance poller gated by real dock visibility, threaded through `MainMenuColumn -> BottomDockPanel -> ShiftClickCombo`; the old "no idle cost" doc premise was false because the menu tree stays composed behind graphicsLayer alpha when hidden, so the 64ms GetAsyncKeyState poll ran permanently since the exit-row relocation. Held-state resets when disabled so the glyph can never reopen stale-filled.

  Verified via `:composeApp:compileKotlinDesktop` green plus live gesture harness on the running build: hidden-state idle measured at 0.78% of one core (down from ~1% baseline that even had wiggle disabled - the armed case costs more under the old code); plain buttonless movement produced no false trigger, and a held-button wiggle past the reversal thresholds fired exactly once and re-showed the dock.

## [10.1.28.15] - 2026-08-25
### Changed
- **[major] Desktop theme re-based 1:1 onto the Android app's palette (both themes)**:
  - `core/designsystem/theme/Color.kt` rebuilt around the seven Android seeds per mode — light: #DAD9DD background / #FFFFFF surface / #E0E2EC surfaceVariant / **black** primary / #1A1C1E+#44474E text; dark: #111318 / #1E1E20 / #2F3033 / **white** primary / #E3E2E6+#C4C6CF. The porcelain/royal-purple light identity and the emerald-accent dark identity are fully retired.
  - Every M3 role the desktop fills derives from those seeds with no invented hexes: primary/secondary/tertiary collapse into the single monochrome accent Android uses for CTAs, containers = SurfaceVariant steps, the dark surfaceContainer ladder maps onto #111318/#1E1E20/#2F3033 exactly, hairlines become #44474E @55%/28% (light) and solid #2F3033 (dark), inverse roles mirror the opposite mode.
  - Ripple color parity: raw black in light / white in dark (was Violet Ink in light).
  - Kept untouched: danger reds (semantic), `GlassSurfaceAlpha`, the user-tuned smoke trio. Old Brand* tokens (Lavender/VioletInk/RoyalPurple/Porcelain/Slate) deleted — grep-verified they were referenced only inside designsystem itself.
  - Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.14] - 2026-08-25
### Changed
- **[minor] Desktop: smoke haze re-synced to the current Android tune** — the designsystem smoke tokens now carry the user's exact Android hexes (`SmokePurple` #C6FF8BEA soft lavender, `SmokeViolet` #FFA226FF vivid purple, `SmokePink` #673AB7 deep violet) and the plume color placement was updated to match (violet top-left, pink right, purple bottom); anchors, pose, falloff and 0.40/0.40 alphas were already identical. Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.13] - 2026-08-25
### Added
- **[minor] Desktop: the ambient smoke haze now backs the dock card face** — the tuned static Android composition is ported 1:1 into shared `core/designsystem` as `AmbientSmokeBackground` (`commonMain`, pure Compose APIs): same pink/violet/purple plumes (#EC4899 / #8B5CF6 / #9333EA), anchors, `StaticSmokePhase` 0.35 frozen pose and user-tuned 0.40/0.40 alphas; plume colors added to the designsystem `Color.kt` beside the brand seeds. Mounted in `DockCardContent` as the first child above the `surface` fill, so the rounded-corner clip contains the haze, all panels render over it, and the static canvas costs nothing while idle. Verified via `:composeApp:compileKotlinDesktop` green.

## [10.1.28.12] - 2026-08-25
### Changed
- **[minor] Android: ambient smoke haze frozen into a static composition** — the 72s drift clock is replaced by a single `StaticSmokePhase` (0.35) constant, so the three plumes hold one chosen pose and the canvas paints once per size change with zero idle cost; the plume parametric math is kept intact so re-enabling animation later is a one-line clock swap. Verified via `:app:compileDebugKotlin` green.

## [10.1.28.11] - 2026-08-25
### Changed
- **[minor] Android: acrylic grain and glinting dust removed from the ambient smoke** — the haze is back to just the three drifting plumes (single 72s clock, draw-phase only, three gradient circles per frame); both overlay experiments deleted cleanly along with their now-unused imports, and the user-tuned plume alphas (0.40/0.40) stay as-is. Verified via `:app:compileDebugKotlin` green.

## [10.1.28.10] - 2026-08-25
### Changed
- **[minor] Android: acrylic grain replaced with a glinting dust field** — the static speckle tile is gone; instead a seeded pool of 96 tiny dots (0.9–2.2dp, positions identical every launch) twinkles over the haze on a second 8s draw-phase clock, each speck riding a narrow sine glint (`sin^6` falloff) so roughly half sit dormant at any instant and only a few sparkle at once. Count scales with screen area (48–96); ~15% of specks pick up the plume pink/violet/purple tints, the rest stay white; peak glint alpha 55% dark / 50% light. Still zero recomposition per frame — knobs: `GlintCycleMillis`, `GlintPeakAlpha*`, `GlintFalloffPower`, `GlintAreaPerParticlePx`. Verified via `:app:compileDebugKotlin` green.

## [10.1.28.9] - 2026-08-25
### Changed
- **[minor] Android: ambient smoke haze gains an acrylic grain finish** — a deterministic 192px black/white speckle tile (seeded, identical every launch) is generated once and drawn as a single repeating `ImageShader` rect over the plumes at 6% dark / 5% light opacity, giving the surface a Fluent-acrylic tooth and dithering the soft gradients so they cannot band on OLED panels; the tile rides the existing draw pass so it adds no recomposition or extra frames. User-tuned plume alphas (0.40/0.40) preserved untouched. Verified via `:app:compileDebugKotlin` green.

## [10.1.28.8] - 2026-08-25
### Changed
- **[minor] Android: ambient smoke haze retuned** — plume color placement swapped (pink now drifts top-left, purple closes at the bottom, violet stays right) and peak center opacity nudged 16% -> 18% dark / 13% -> 15% light; anchors, drift paths and timing untouched. Verified via `:app:compileDebugKotlin` green.

## [10.1.28.7] - 2026-08-25
### Added
- **[minor] Android: ambient smoke haze behind the main screen background**:
  - New `AmbientSmokeBackground` composable (`ui/components`) paints three slow-drifting plumes — purple #9333EA, violet #8B5CF6, pink #EC4899 — as soft multi-stop radial gradients anchored near the top-left, right edge and bottom of the screen; peak center opacity is 16% dark / 13% light so content readability is untouched.
  - Each plume follows a seamless Lissajous drift (integer frequency ratios over a shared 72s cycle, per-plume phase) plus a ±7% "breathing" radius oscillation; all animation values are read inside the draw phase only, so the effect re-issues gradient circles per frame without ever recomposing the tree.
  - No real blur pass is used by design: the gradient falloff (solid-ish core to transparent at 40% stop shaping) reads as pre-blurred smoke while avoiding a full-screen `RenderEffect` GPU cost every frame; plume colors are centralized as `SmokePurple`/`SmokeViolet`/`SmokePink` in the Android theme `Color.kt`.
  - Mounted inside `MainScreen`'s glass backdrop box directly above the base fill and below all content, so the liquid-glass scroll edges sample the moving haze too. Verified via `:app:compileDebugKotlin` green.

## [10.1.28.6] - 2026-08-25
### Added
- **[minor] Website: Spline 3D integration scaffolded behind a build-time asset gate**:
  - New `SplineBot.astro` landing section (mounted between BentoFeatures and Compare) hosting a `<spline-viewer>` stage in a rounded glass-card frame with fixed aspect ratios (4:3 mobile / 16:9 desktop) so the canvas never shifts layout. The section renders only when the compiled scene export exists at `public/assets/spline/bot.splinecode` (`fs.existsSync` gate in frontmatter), so the site never ships a section pointing at a missing asset — dropping Spline's editor export there and rebuilding brings it online.
  - Client behavior: `@splinetool/viewer` (v2.0.5, self-hosted through the bundle, no unpkg CDN) is dynamically imported only when the stage nears the viewport (IntersectionObserver, 600px margin); reduced-motion users get a static branded poster instead of any canvas; on `load-complete` the poster fades out, on viewer error or a 20s load timeout the poster returns an honest status line instead of spinning forever.
  - Raw `.spline` editor files cannot be rendered by the web runtime — an editor Export (Spline Viewer) is required to produce the `.splinecode`. Embedded texture PNGs extracted from the provided project during inspection (bot eyes, phone screen) confirmed scene content but were removed again; the real export carries its own assets. License of the remixed community file must be checked before shipping commercially.
  - The compiled export has since landed at the expected path (47KB, fully self-contained — zero external asset or CDN references) and the section is verified live in headed Chrome: `load-complete` fires, the poster fades, the bot renders with its baked speech bubbles, and the console stays clean.
  - `@types/node` added as devDependency for Node builtins used by the gate; `astro check` 0/0/0, production build green, absence gate verified against dist output.

## [10.1.28.5] - 2026-08-25
### Changed
- **[major] Desktop light theme rebuilt on the new brand palette (#D0BCFF / #381E72 / #7560A3 / #EAF6FA / #4D5156)**:
  - `Color.kt` restructured around five named brand seeds (Lavender Mist #D0BCFF, Violet Ink #381E72, Royal Purple #7560A3, Porcelain #EAF6FA, Slate #4D5156); every scheme role derives from them — no orphan hexes in the light identity.
  - Light "porcelain canvas" model (v2 after first-pass review): the dock card face itself carries the mist identity (`surface` = Porcelain #EAF6FA) while every raised element — pills, wells, hovers, dialogs, transfer toast — is pure white via `surfaceVariant`/container roles, restoring visible tonal steps like the approved dark theme. Royal Purple drives interaction, Lavender fills selected containers with Violet Ink text, Violet Ink is the strong CTA accent (`secondary`), Slate carries typography and hairlines; danger reds preserved. Ripple tint follows Violet Ink instead of raw black. `outlineVariant` = Slate @ 28% for hairlines that read on both porcelain and white.
  - Dividers and hairline borders migrated from `surfaceVariant` to `outlineVariant` so they stay visible over white raised elements: BottomDockPanel, TopActionsPanel (x2), PIN digit boxes and the Accept-Once outline (PinPairingPanel), inbound pairing card border; PullProgressDock toast now paints `surfaceContainerLowest`.
  - Dark parity guard: `DarkOutlineVariant` pinned to the solid legacy hairline tone (#2B2631) so every border/divider migration renders exactly like the pre-rebuild dark surfaces — the approved dark look stays untouched until its own pass.
  - `Theme.kt` now fills the complete Material 3 role set for BOTH themes (containers, outline/inverse, full `surfaceContainer` ladder) so M3 defaults (dialogs, text fields, buttons) can never fall back to baseline purple; dark keeps its approved emerald/neutrals exactly, with the new roles filled from its existing dark tones.
  - Theme-blind hardcoded dark colors replaced with roles so light actually renders: device avatar glyph now uses `onPrimary` instead of hardcoded black (DeviceListPanel), QR/PIN toggle button content uses `onSecondary` instead of black (PinPairingPanel), file-grid selection paints `primaryContainer` + hover wash instead of dark-only hexes (FileGridItemCard), transfer toast background uses a theme role instead of `#141118` (PullProgressDock), dock card border moved to `outlineVariant` so the floating card keeps definition over any wallpaper (DockCardContent), mirror letterbox normalized to pure black in both themes (MirrorWindow). Semantic file-type category colors intentionally untouched.
  - Verified: `:composeApp:compileKotlinDesktop` and `:composeApp:desktopTest` green.

## [10.1.28.4] - 2026-08-25
### Changed
- **[major] Website hero: the DeX morph becomes a mirrored ping-pong pair around a direction-synced arrow divider**:
  - The hero now stages two `[data-logo-morph]` instances of the same composition playing in opposite directions — left starts forward (monitor -> DeX), right starts `data-logo-morph="reverse"` (settled DeX -> monitor). When a stage reaches its end it halts on the settled pose; once every stage has settled and the 6s idle hold passes, all stages flip direction IN PLACE (`setDirection` + `play()` from the rest frame, ping-pong) instead of restarting from frame 0, so the pair stays mirrored forever. Nav-logo clicks force an immediate flip; flips defer while the page is hidden or no stage is on screen (IntersectionObserver).
  - Remnant hiding is now rest-state-driven instead of stage-identity-driven: monitor parts baked into the composition's final frames are hidden only while a stage rests on the DeX end (`currentRawFrame > totalFrames/2`) and restored as soon as playback leaves that end, because they are legitimate content at the monitor rest state and during every reverse pass.
  - The chevron divider is replaced by a single centered arrow accent (`[data-logo-accent]`, JSON chosen per element via `data-logo-src`; `chevron-right.json` and the just-added `activity.json` removed again). The arrow runs its own alternating rounds while the morphs play — facing left for one slide, then right for the next (instant facing-class swap, no rotation swing), each new round opening with a short springy X-nudge (10px overshoot keyframes on the CSS `translate` property, so the `transform` rotation stays untouched) — and rests on frame 120, where its trim-path draw-on completes and before its opacity fade starts (frame 0 rested invisible), whenever the morphs halt. Logo stages grew to h-40/sm-h-52 and the arrow h-14/sm-h-20.
  - Verification note: headless Chrome (with or without virtual time / anti-throttling flags) starves lottie-web's rAF loop after 1-2 frames — earlier DOM-based "playback" checks were actually measuring the timer-driven park/replay safety nets. Playback is now verified in headed Chrome via playwright-core driving the real compositor: sampled SVG transforms advance over time, remnant hidden-count cycles 4 -> 1 -> 4 across two settle phases, and the `accent-alt` class flips with the cycle. `astro check` 0/0/0, production build green; all harness/profile/temp artifacts removed.

## [10.1.28.3] - 2026-08-24
### Changed
- **[minor] Live Shift+Click affordance moves onto the Exit Engine button itself**: the real-time glyph combo (`KeyboardShiftGlyph` filling the moment Shift is held + `MouseGlyph` blinking/rippling its primary button, driven by `ShiftKeyState` global polling) is now pinned to the far right of the Exit Engine row — right where the gesture applies — and hides only in the "Transfer Active! Click to Force Exit" stage, where a plain click already exits and a Shift hint would contradict the label. Shared composables extracted to `ShiftClickAffordance.kt`; the Settings shortcut-reference row returns to its static badge.

## [10.1.28.1] - 2026-08-24
### Fixed
- **[minor] Settings item icons were undersized and double-padded**: each row's icon rendered at 20dp inside a 20dp slot while ALSO carrying its own trailing padding, squeezing glyphs off-center. Icon slot is now a proper 32dp centered box with 22dp glyphs (animated DND bell matched); spacing owned by the slot alone. Also carries a concurrent cleanup on the same file: the Instant Exit row's live Shift+Click glyph animation was replaced by a static "Shift+Click" badge.


## [10.1.28.2] - 2026-08-24
### Changed
- **[minor] Website: shrink the static-logo fallback window before the DeX morph plays**:
  - `logoMorph.ts` now imports `lottie-web` statically instead of via dynamic `import()` — the library rides the page's module graph and is fetched during module instantiation rather than discovered only after the entry script executes and requests a separate chunk.
  - `LandingLayout` preloads `/assets/brand/dex-morph.json` (`as="fetch" crossorigin`) so the animation data downloads in parallel with JS, plus media-matched image preloads for both fallback logos. The `crossorigin` attribute is required — without it Chrome discards the hint ("request credentials mode does not match") because Lottie's XHR uses same-origin credentials; verified consumed with zero preload warnings after the fix.
  - The static fallback logos remain by design (no-JS / reduced-motion / slow-network cover); these changes only shorten how long they hold the stage. `astro check` 0/0/0, build green, morph boot confirmed (`morph-loaded` present) under headless virtual time.

## [10.1.28.1] - 2026-08-24
### Added
- **[minor] Website: the hero DeX morph now auto-replays on an idle loop instead of holding forever**:
  - `logoMorph.ts` previously replayed only on nav-logo click — after parking, the settled wordmark never moved again. A shared idle timer (`REPLAY_IDLE_MS = 6000`) now restarts the morph ~6s after any stage parks; per-stage parks re-arm one module-level timer so multiple stages can't double-restart each other.
  - The auto-cycle fires only while a morph stage intersects the viewport (IntersectionObserver, 0.25 threshold) and the tab is visible (`document.hidden` guard); otherwise the cycle defers and retries on the next tick, so nothing animates offscreen or in a background tab. Manual trigger replays clear the pending auto timer; the loop re-arms on the next park. `prefers-reduced-motion` stays fully static.
  - Verified in headless Chrome under virtualized time: DOM dump at t=12s shows the parked hero's 4 remnant groups hidden; at t=16.5s (park ≈8.5s fallback + 6s idle) they are restored — replay fired inside the window. `astro check` 0/0/0, production build green.

## [10.1.28.0] - 2026-08-24
### Changed
- **[minor] Product-direction settings corrections (plan 023): DND mutes alerts instead of refusing, UPnP always-on, ADB scoped to a picked phone, Auto-Connect removed, GitHub row removed**:
  - Do Not Disturb semantics flipped: it now MUTES the alert layer only (tray balloon notifications for incoming files and pairing requests are suppressed while DND is ON); transfers still arrive and pairing still works. The old behavior refused trusted inbound transfers with Forbidden (ShareRoutes) and silently dropped pairing requests (WebSocketRoutes) — both refusal paths removed; an end user who wants total silence closes the app entirely.
  - UPnP port forwarding is core product behavior and no longer has a settings surface: the `upnp_enabled` preference, its flow/setter, the panel toggle and the pref-gating in DesktopUpnpService were all removed; mappings configure unconditionally at startup and are still released on shutdown.
  - "Connect ADB" now targets ONE phone: a picker dialog lists discovered devices (name + IP) for the power user to choose from, replacing the blast-everything loop; empty state explains itself.
  - "Auto-Connect ADB Hotspot" feature removed entirely: AutoAdbHotspotService deleted, its startup wiring, the `auto_adb_hotspot_enabled` preference/flow/setter and the settings row are gone — out of scope for the project's sole purpose.
  - "DeX Project" (View on GitHub) settings item removed; section renamed to "Maintenance"; Reset Identity & Trust retained behind its confirmation dialog.
  - Download Location note: changing it does not delete or move existing files; the History browser simply points at the new folder going forward, and previously received files stay in the old folder on disk (also recorded in the transfer-history store).
  - Verified: gradlew build + spotlessCheck + all desktopTest suites green; runtime smoke boot clean.



## [10.1.27.7] - 2026-08-24
### Changed
- **[minor] Website: light mode no longer reads as dead white/empty; display type upgraded from generic Space Grotesk to Bricolage Grotesque**:
  - Root cause of the washed-out light theme: `--background` was `oklch(99% 0 0)` (pure white, zero chroma) while every card surface used dark-tuned translucent whites (`border-white/10 bg-white/5`), which are invisible on white — sections floated on an empty field. Light `:root` tokens now sit on a cool paper tint (`oklch(98.4% 0.007 261)`, hue follows primary) with stronger borders (`90.5% 0.012 261`), deeper muted-foreground, and tinted secondary/muted; light `theme-color` meta synced to `#fafafd`.
  - Centralized `.glass-card` (+ `.glass-card-hover`) component class in `global.css` replaces the 14 duplicated dark-only card treatments across BentoFeatures (6 tiles), HowItWorks, Compare, Security, FAQ, FinalCta, DownloadSection (2), and Pricing (2, Pro keeps its `border-primary-500/40` override): light mode gets frosted white 62% + dark 8% border + blur; dark mode keeps the exact previous white/5-on-black values. Radius/padding/shadow stay per-call-site utilities.
  - New fixed `.ambient-bg` layer in `LandingLayout` (theme-aware radial washes: primary top, accent right, cool left) so no section floats on a bare background; dark variant adds the same depth subtly.
  - Typography: `--font-display` swaps Space Grotesk for `@fontsource-variable/bricolage-grotesque` (kept as fallback; Space Grotesk package/import retained for the `--font-brand` chain). Hero/DownloadSection h1 `font-black` → `font-extrabold` (Bricolage wght caps at 800). Body stays Manrope; brand faces untouched (Creepy Notes wordmark, Caveat accents).
  - Light-mode polish: StickyCta pill border `white/10` → `black/10 dark:white/10`; theme-toggle buttons get visible `black/5` hover states in light (Hero, StickyCta, PageHeader).
  - Verified via headless-Chrome captures (forced-light harness pages, removed afterwards): hero, HowItWorks, and Compare in light show frosted bordered cards on the tinted ambient field; dark hero unchanged plus subtle glows. `astro check` 0/0/0, production build green, temp clones/profiles/screenshots cleaned up. Pre-existing uncommitted `site.ts`/`logoMorph.ts` edits from an earlier session left untouched.

## [10.1.27.6] - 2026-08-24
### Changed
- **[minor] Live Shift+Click affordance in the Shortcuts card**: the Instant Exit row's static text badge is replaced by a real-time glyph combo — code-drawn `KeyboardShiftGlyph` (outline Shift arrow that fills the moment Shift is held) plus `MouseGlyph` (the DeX reference mouse whose primary/left button blinks and emits a body-clipped ripple ring while Shift is down), driven by a new `ShiftKeyState` platform provider (Win32 `GetAsyncKeyState` VK_SHIFT / macOS CoreGraphics `CGEventSourceFlagsState`, focus-independent, polled at 64ms only while Settings is open). `SettingsItem` gained an optional trailing composable slot to host the combo.
  - Verified: `:composeApp:spotlessCheck` + `:composeApp:desktopTest` green; `:core:designsystem` compiles (no test sources).

## [10.1.27.5] - 2026-08-24
### Changed
- **[minor] Website: inline DeX wordmark is now live text in the 'Creepy Notes' face**: every DeX logo rendered inside running copy (BrandMark component in BentoFeatures/Compare/FinalCta/Pricing, plus the duplicated `brandInline` img strings in HowItWorks and FAQ) was a PNG pair with canvas-padding scaling hacks (`h-[2.2em]`/`h-[2.3em]`, `fixedLight` for gradient buttons). It now renders as real text — `<span class="font-logo font-bold">DeX</span>` — inheriting size and color from the surrounding typography like any word.
  - Font: locally installed 'Creepy Notes' (verified family name via PrivateFontCollection) bundled at `website/public/assets/fonts/CreepyNotes.ttf` (43 KB) with an `@font-face` rule (`local()` short-circuit + `font-display: swap`) in `global.css`; new `--font-logo` theme token falls back to Caveat/cursive. Caveat `--font-brand` accents ("instant", "Phone"/"Computer" headings) untouched.
  - Single source: new `website/src/data/brand.ts` exports `brandWordmarkHtml` consumed by the two raw-HTML interpolation contexts; `BrandMark.astro` renders the same markup as a component; obsolete `fixedLight` prop and em-height sizing removed from all call sites (`normal-case` added on the Pricing Pro heading so uppercase styling can't flatten the brand casing).
  - Standalone logo surfaces (header nav, hero morph stage, download/sticky-cta marks, favicons) intentionally remain images/animations — this change covers only inline-typography contexts.
  - Verified: `astro check` 0 errors/0 warnings; production build green; dist CSS carries the @font-face and all wordmarks emit the text span.

## [10.1.27.4] - 2026-08-24
### Changed
- **[minor] Shortcut discovery: read-only Shortcuts card in Settings → Interaction**: the gestures with no visible affordance are now documented in-app — global Show/Hide dock toggle rendered from `DesktopEnvironment.globalToggleShortcutHint` (`Win+Shift+D`, hidden entirely on platforms without a registered shortcut), Shift+Click instant exit bypass on Exit Engine, and force-exit-on-click while a transfer is live. Reference rows reuse the existing `SettingsItem` badge pill for the combos and stay non-clickable.
  - Verified: `:composeApp:spotlessCheck` + `:composeApp:desktopTest` green.

## [10.1.27.3] - 2026-08-24
### Fixed
- **[fix] Morph mark containment, park frame, and remnant sweep (verified via headless captures)**:
  - Root cause of the mark rendering outside its stage (user screenshots): the Lottie SVG overflowed its box because the dark-mode fallback used `dark:block` (a block box) that filled the stage, pushing the in-flow SVG one stage-height down; and the animation's raw end frame (op=456) still shows device remnants (monitor frame/stand, shelf line, iPhone buttons) behind the DeX letters — those keyframes extend beyond op, so no clean stop frame exists in playback.
  - Fallback logos are now `absolute inset-0 object-contain` inside a `relative` stage, leaving the SVG as the only in-flow child (both themes); `overflow: hidden` on the stage svg guards against inline-SVG visible-overflow (the UA hidden default only applies to root SVG documents).
  - Park logic rewritten in `logoMorph.ts`: on `complete` (plus an 8.5s DOMLoaded fallback timer, since `complete` proved unreliable under virtualized time) the animation stops at the end and every non-letter sibling group of the settled wordmark is hidden — monitor frame `matrix(1,0,0,1,124,88)`, stands at 124,168/124,191, and the identity-transform shelf line matched by its `M20,124…228,124` path; replay restores them before `goToAndPlay`.
  - Verified with headless-Chrome screenshots + a same-origin measurement harness: stage/svg rects coincide, `elementFromPoint` at the old stray-mark position now hits the svg, hero and download stages render the clean white (dark) / black (light) wordmark with zero remnant strokes; `astro check` 0/0/0 across 23 files; debug harness and preview server removed afterwards.

## [10.1.27.2] - 2026-08-24
### Fixed
- **[fix] Exit row no longer advertises an unrelated shortcut**: the monospace hint pinned inside the Exit Engine row displayed the global window toggle (`Win+Shift+D`, registered by `GlobalShortcutService` to show/hide the whole dock), reading as if a Win+Shift combo exits the engine — it does not. The hint block was removed from `BottomDockPanel`; the exit row now carries only its own semantics ("Exit Engine" / "Cancel / Shift+Click Exit", Shift+Click instant-exit bypass unchanged, active-transfer force-exit unchanged). `DesktopEnvironment.globalToggleShortcutHint` remains the single source of truth for the registered global shortcut for future Settings/help surfaces.
  - Verified: `:composeApp:spotlessCheck` + `:composeApp:desktopTest` green.

## [10.1.27.0] - 2026-08-24
### Changed
- **[minor] Settings audit follow-ups (plan 022): honest profile data, non-blocking sign-in, destructive-action guard, alias editor**:
  - Google sign-in trigger no longer times out: `/local/settings/google-signin` responds immediately ("Continue in your browser…") and a supervisor scope awaits the browser round-trip; on completion it now persists email AND name AND picture AND sub — previously desktop never persisted name/picture/sub at all (only Android did), so the Settings header could never show real profile data.
  - Profile header de-faked: fabricated "DeXStudios"/"dexify@dex.net" fallbacks and the unconditional "Premium User" badge removed; honest signed-out state ("DeX Desktop" / "Not signed in" / hint line); avatar now renders the real Google picture (fetched + decoded off the UI thread via the shared skia `toImageBitmap` helper) with the bundled placeholder as fallback.
  - "Reset Identity & Trust" moved behind a confirmation dialog — it is a destructive one-click action (sign-out + revoke all pairings + identity-hash rotation).
  - New Device Name item under Identity with an editor dialog: persists `DeviceConfig.alias` (trim, 32-char cap, same key as Android), feeding discovery advertisement.
  - SettingsRoutes switched to constructor injection (`deviceConfig` parameter resolved at the DeXServer call site), matching sibling routes; panel doc comment rewritten to match reality.
  - Verified: gradlew build + spotlessCheck green, zero compiler warnings; runtime smoke boot clean.


## [10.1.26.0] - 2026-08-24
### Fixed
- **[fix] Settings surface audit remediation (plan 021): LAN-exposed account routes, dead-end download location, dead UPnP toggle**:
  - Security: `/local/settings/*` (email/signout/google-signin/google-profile) were registered on the shared app module and therefore reachable from ANY LAN peer on the WAN HTTPS listener — an unauthenticated peer could overwrite the identity email (re-deriving the auto-trust identity hash), force sign-out, remotely pop the OAuth browser flow, or read back the Google profile. DeXServer now splits the module: protocol surface on `0.0.0.0:48424`, settings routes ONLY on the loopback control listener (`127.0.0.1:28425`). The OAuth callback route was removed from all shared modules and is served exclusively by its dedicated loopback 48425 listener (Google-Console-registered URI untouched).
  - Download Location: the Settings picker only wrote panel-local state — transfers kept landing in hardcoded `~/Downloads/DeX` and the choice reset every restart. New persisted `download_dir` pref in DeviceConfig; ReceiveStorage (single read authority for inbound saves) honors it via a single-writer mirror in main.kt; picker writes the pref so the choice takes effect immediately and survives restarts.
  - UPnP toggle: `upnpEnabled` was persisted but consumed nowhere — mappings were always attempted at startup regardless of the setting. DesktopUpnpService.configureAsync() is now pref-aware: awaits the DataStore load, maps ports only when ON, releases existing router mappings on toggle-off, and follows live toggles from the panel.
  - Verified: gradlew build + spotlessCheck + all desktopTest suites green.



## [10.1.27.1] - 2026-08-24
### Fixed
- **[fix] Morph stage overflow + dark-mode mark color**:
  - The Lottie SVG carries its intrinsic 256px canvas, so it overflowed the download heading's 2.2em stage and rendered the mark below the headline (user screenshot). The stage CSS now forces the injected svg to `width/height: 100%; display: block`, confining the animation to any stage box (download H1 + hero).
  - Dark mode now inverts the monochrome morph (`filter: invert(1)` on `.dark [data-logo-morph] svg`), so the animated mark reads white like the `dex-light.png` fallback; hero stage bumped to h-40/h-48 to restore visual weight now that the overflow is contained.
  - Verified: `astro check` 0/0/0; build clean; containment + invert rules present in the shipped CSS (lightningcss emits `invert()`, valid per the optional-argument filter spec).

## [10.1.27.0] - 2026-08-24
### Changed
- **[minor] Brand mark scale pass, equal download cards, Lottie mark in the download heading**:
  - Inline wordmark scaled 2.3x in typography: `BrandMark` default is now `h-[2.3em]` with `align-middle` (the logo canvas carries padding, so the visible mark reads at text scale); all `h-[0.95em]` usages dropped to the default, the pricing "Pro" label raised to `h-[3em]`, and the raw-img inline pattern in HowItWorks/FAQ strings moved to `h-[2.2em] align-middle`. Button marks (`h-[1.1em]` fixedLight) unchanged.
  - Download page: phone cards now use the same `sm:grid-cols-3` grid as the computer cards (equal card size, two cards + open column).
  - The download H1 mark ("Get ▸ free") is now a live `[data-logo-morph]` Lottie stage — the monitor→DeX morph plays in the heading and parks on the settled frame; `logoMorph.ts` refactored to mount N stages (`querySelectorAll` + shared replay on nav-logo click), reduced-motion still falls back to the static wordmark pair.
  - Verified: `astro check` 0/0/0 across 23 files; build clean; morph stage present in /download HTML, both grids 3-col, scaled marks on all three pages.

## [10.1.26.0] - 2026-08-24
### Changed
- **[minor] Brand mark replaces DeX text, Caveat brand font, white Apple logo, LocalSend de-branding**:
  - Every visible "DeX" text now renders as the theme-swapped wordmark image via a new `BrandMark.astro` inline component: download H1 ("Get [mark] free"), pricing "DeX Pro" label + free CTA, FinalCta heading subline + CTA, Compare closer, Bento features subline, How-it-works subline + step 1, and three FAQ answers (string answers moved to `Fragment set:html` with an inline-mark pattern, matching the bento icon approach). Only `<title>`/meta keep the literal word (browser tabs cannot render images); aria-labels keep "DeX" for screen readers.
  - Brand accent font swapped per feedback (Creepy Notes too thin): now Caveat Variable 5.3.0 (OFL, handwritten like the wordmark but with real stroke weight) applied at semibold; Creepy Notes @font-face, TTF asset, and fonts directory removed.
  - Apple logo gets a white variant (`apple-white.png`, alpha-preserving recolor) shown via `dark:` classes in dark mode; `site.ts` mobile entries gained optional `iconDark` with an `'iconDark' in` type guard for the const-asserted union.
  - LocalSend de-branding: "LocalSend v2 compatible" hero badge removed (user request), and the two remaining mentions swept — "Works alongside LocalSend apps" pricing feature and the LocalSend FAQ entry (FAQ now five questions). Flagged for user veto.
  - Housekeeping: dead `free.cta` config field removed after the CTA moved to the mark+Download pattern.
  - Verified: `astro check` 0/0/0 across 23 files; build clean (3 routes); zero LocalSend strings in any built page; Caveat in shipped CSS; apple/apple-white both referenced on /download.

## [10.1.25.1] - 2026-08-24
### Changed
- **[minor] Warning sweep: removed K2-redundant null assertions**:
  - Dropped `!!` sites the compiler already proves safe via smart-cast (`PullProgressDock` pull-state accessors behind the `isPulling == true` check, `FileExplorerPanel` SAF pull behind the `uri != null` guard, `WebSocketRoutes.grantPairing(fingerprint)` behind PIN verification) and an always-true `dataObj != null` condition implied by `requestId != null`.
  - `compileKotlinDesktop` for composeApp and core/network now emits zero warnings; spotlessCheck + desktopTest green.


## [10.1.25.0] - 2026-08-24
### Changed
- **[minor] Desktop shell: animation-spec centralization, port constants, loopback API, shutdown flush reorder**:
  - `DockCardAnimations` extended into the single source for motion specs: panel slide/fade (`PanelSlideSpec`, `PanelSlideOffsetSpec`), exit/hide (`HideEase`), expansion settle, soft/snap hover tiers, linear family (`LinearFade/Slide/MoveDp/Color/ColorSnap`, `QuickFade`) and reveal/collapse duration constants; dock panels (BottomDockPanel, PinPairingPanel, DeviceListPanel, ActiveTransferDashboard, FileGridItemCard, DragPillHandle, FileExplorerPanel, SettingsPanel, MainMenuColumn, DockCardContent, FloatingDockCard, MirrorWindow) now consume these instead of ad-hoc tween/dp literals.
  - `DockCardMetrics.MAIN_MENU_WIDTH` added; hardcoded `310.dp` menu/pairing column widths replaced with the metric so Compose geometry stays tied to window-placement math.
  - `DeXServer` listeners moved off magic numbers onto `DeXPorts.HTTPS` / `DeXPorts.LOOPBACK_CONTROL` / `DeXPorts.PULL`.
  - New `LoopbackControlApi` (core/network): one lazy in-process HTTP client for Google sign-in / email / sign-out calls to the app's own loopback control plane, replacing an `HttpClient(CIO)` constructed inside a Compose click handler on every click.
  - `DesktopShutdownCoordinator`: pending DataStore flush moved from step 0 to after full teardown (bounded 2.5 s), so settings written BY the teardown itself (e.g. disconnect handlers persisting pairing state) are captured too; stale doc comment updated to match.
  - Fixed: seven dock component files referenced `DockCardAnimations` via a stale `com.dexstudios.dex.window` import (object lives in `window.kinematics`), which broke `compileKotlinDesktop` outright; imports corrected.
  - Verified: `compileKotlinDesktop`, `desktopTest` suites and `spotlessCheck` all green.



## [10.1.25.0] - 2026-08-24
### Fixed
- **[fix] Store badges invisible in light mode + inline-link whitespace collapse**:
  - The App Store / Google Play badge SVGs are white-content with transparent backgrounds, so they vanished on light-theme cards. Badge buttons now sit on the official always-black badge treatment (`bg-black`, `border-white/15`) in both themes, matching store brand guidelines; at-launch dimming kept.
  - Astro whitespace collapse glued inline links to the preceding word ("on thepricing page", "already there.Get it free"); explicit `{' '}` spacers added in DownloadSection and Compare.
  - Verified: `astro check` 0/0/0 across 22 files; build clean; built HTML shows black badge containers and restored link spacing.

## [10.1.24.0] - 2026-08-24
### Changed
- **[minor] Download page phone-first store cards + brand typography system**:
  - Download page reordered per request: a new "Phone" group now leads with two store cards matching the desktop card chrome — Apple (apple.png icon, App Store badge) and Android (robot icon, Google Play badge) — with the official store badges acting as the card buttons in honest at-launch states (dimmed, tooltip, no dead links); the old combined phone row is gone. "Computer" group (Windows/macOS active, Linux at-launch) follows. `site.ts` mobile config restructured into per-device entries (icon + badge + badgeAlt + available).
  - Typography system replaced Inter: body is now Manrope Variable, headings h1-h3 are Space Grotesk Variable (both self-hosted via @fontsource-variable@5.3.0, Inter uninstalled); `--font-sans`/`--font-display`/`--font-brand` defined in the Tailwind @theme with a base-layer heading rule.
  - Brand accent font wired subtly: Creepy Notes (the DeX wordmark face; FontFreebies by IanMikraz, free for commercial use, pay-what-you-like) self-hosted at `assets/fonts/CreepyNotes.ttf` via @font-face; applied to the hero H1 accent word "instant" (normal weight, 1.12em, primary tint) and the download page's Phone/Computer group labels.
  - Apple logo asset resized 2000×2200 → 240 px (69→6 KB) into `assets/platform/apple.png`.
  - Verified: `astro check` 0 errors/warnings/hints across 22 files; build clean (3 routes); built CSS carries Manrope/Space Grotesk/Creepy Notes with zero Inter references; smoke HTTP 200 for /download, CreepyNotes.ttf, apple.png; temp download artifacts removed.

## [10.1.23.0] - 2026-08-24
### Changed
- **[minor] Animated brand morph, dedicated Pricing/Download pages, GitHub de-branding, share card**:
  - Logo animation: chose the Lottie export (`animation.json` → `public/assets/brand/dex-morph.json`, monitor→DeX wordmark with decelerating settle at frame 455) over DevicesMorph GIF (440 KB, uncontrolled infinite loop) and MP4s (no park-on-final-frame); added `lottie-web@5.13.0` as a lazy chunk (306 KB JS, separate from page scripts). Hero plays the morph once on load and parks on the settled mark; clicking the nav logo scrolls home and replays; `prefers-reduced-motion` keeps the static fallback logos and normal anchor behavior (`src/scripts/logoMorph.ts` + `[data-logo-morph]` CSS in global.css).
  - Page split per request: `/pricing` and `/download` are now standalone pages sharing a new compact `PageHeader.astro` (brand trigger, theme toggle, Download pill); index no longer mounts Pricing.
  - New `/download` "Free Download" screen (`DownloadSection.astro`): desktop cards for Windows 10+/macOS 12+ (active download buttons) and Linux ("At launch"), mobile group led by the Android icon with official App Store + Google Play badges shown as at-launch states; reassurance footer links to pricing.
  - New `Compare.astro` section on index: cloud drive / cable / email-or-chat pain cards closing into the free-download CTA.
  - GitHub removed from every visible surface: nav (already gone), footer link, FAQ support sentence, and all CTA labels — zero `GitHub` strings in any built HTML. Download hrefs resolve to the release backend URL without showing the host in the UI (`site.releaseUrl`, swap point documented in site.ts for a future CDN/store move).
  - `site.ts` restructured: `downloadPage`/`pricingPage` routes, `releaseUrl`, `latestVersion` chip (shown in hero platform strip), typed `desktop[]`/`mobile.stores[]` download config replacing bare release URLs and `repo`.
  - Share metadata: generated 1200×630 navy OG card (`public/og.png`) composited from the light wordmark + tagline via System.Drawing; wired `og:image(+dims)` and `twitter:image`; added `public/robots.txt`.
  - Housekeeping: shared page behavior extracted to `src/scripts/pageEnhance.ts` (theme/sticky/reveal/parallax) used by all three pages; android store icon resized 1000→240 px (470→40 KB); orphaned pre-DeXMart components excluded from `astro check` scope via tsconfig (files untouched on disk pending user deletion decision).
  - Verified: `astro check` 0 errors/warnings/hints across 22 files; build emits 3 routes; smoke test HTTP 200 for /, /pricing, /download, og.png, dex-morph.json, appstore.svg, robots.txt; lottie confirmed as an isolated lazy chunk.

## [10.1.22.0] - 2026-08-24
### Changed
- **[minor] Landing page persuasion structure: How-it-works, FAQ, closing CTA + hero merge**:
  - New `landing/HowItWorks.astro` (#how): three-step Scan / Pick / Done strip with staggered reveal, placed directly under the hero to answer "is it hard?" before features.
  - New `landing/Faq.astro` (#faq): six objection-handling Q&As (uploads, long-range sending, setup, size limits, LocalSend interop, price) as a zero-JS `<details>` accordion; support routed to GitHub issues.
  - New `landing/FinalCta.astro`: closing band ("Ready when your phone is") repeating the download CTA with "No account. No card. Your files never touch a server."
  - Hero merge after the concurrent 10.1.21 typographic-hero landing left two stacked hero blocks in `Hero.astro`: kept the 10.1.21 badge/accent/platform-strip skeleton, adopted the punchier subhead ("Scan once and send anything — photos, videos, whole folders. No cables, no cloud, no accounts."), primary CTA relabeled "Download free", secondary CTA retargeted from #features to #how ("See how it works").
  - Top nav simplified to How it works / Features / FAQ / Pricing / Download (GitHub stays footer-only); sticky pill nav gained How-it-works and FAQ anchors; footer links updated to match.
  - Security section lightened without losing facts: intro cut to two sentences, all six points compressed to one-liners, card shadow reduced.
  - Page order now Hero → HowItWorks → BentoFeatures → Security → Pricing → Faq → FinalCta → StickyCta → SiteFooter (mounted in `index.astro`, compatible with 10.1.21's inlined script).
  - Verified: `astro check` 0 errors/warnings/hints across 23 files; build clean; smoke test shows one hero H1 and live `#how/#features/#security/#pricing/#faq` anchors in `dist/index.html`.

## [10.1.21.0] - 2026-08-24
### Removed
- **[minor] Spline 3D scene removed from the landing page entirely**:
  - Viewer component, fixed stage layer, scene choreography (scroll keyframes/lerp loop), board-hiding scene-API code, loader spinner, stage mask CSS, and the `@splinetool/viewer` dependency all deleted; the page now ships zero external JS chunks (behavior script inlines into the HTML; the ~2.4 MB Spline bundle is gone).
  - Hero replaced with a typographic first screen on the same design system: "LocalSend v2 compatible" glass badge, "Phone to PC transfers that feel instant" headline with navy accent, Download CTA (Releases) + "See what it does" anchor, and a Windows/macOS/Android/no-cloud platform strip; floating nav and hero fade preserved.
  - Verified: build + `astro check` 0/0/0, no `spline` references in source or built HTML, smoke test HTTP 200, theme/sticky-CTA/reveal/parallax scripts confirmed inlined.

## [10.1.20.0] - 2026-08-24
### Fixed
- **[fix] Spline board (DeXMart billboard) hidden at runtime + canvas edge blending**:
  - On scene `load-complete`, the page reaches the viewer's scene API (`findObjectByName`) and hides the `Board` billboard group, with defensive name matches (DeXMart/Logo/Billboard/Sign) and one retry at 1.5 s; failures surface via `console.warn` rather than silently.
  - The fixed stage gained a radial alpha mask, so the scene's own background no longer shows as a hard rectangular band against the page in either theme.
  - Verified: build + `astro check` clean; board-removal code and mask present in the shipped bundle. The runtime hide effect needs a browser refresh to confirm (viewer `scene` access is version-sensitive); fallback if it persists is a clean scene re-export.

## [10.1.19.0] - 2026-08-24
### Changed
- **[minor] Landing page consumer copy pass (Blip-style plain language)**:
  - All engineering jargon translated to outcome/scenario copy modeled on Blip's landing: "Parallel QUIC streams... LocalSend v2 protocol" → "Full Wi-Fi speed — videos, whole camera rolls, giant folders"; "NAT punching... relay path" → "Works anywhere — files still go straight across, device to device"; pairing tile now leads with the AirDrop analogy and drops token/TTL mechanics ("Your devices remember each other after that").
  - Security section reframed from crypto spec sheet to reassurance stories: new headline "Your files never touch our servers"; points now read as consumer promises ("One tap to approve", "Codes expire in 60 seconds", "Invisible until invited", "Verified every single time") with HMAC-SHA256/beacon/bearer-token terminology removed.
  - Pricing plan features de-jargoned in `site.ts` ("LAN transfers to paired devices" → "Phone-to-computer transfers on the same Wi-Fi"; "Remote transfers via NAT punch" → "Send anywhere, even across the internet"; etc.), header subline rewritten, mono-path `~/Downloads/DeX` footer note replaced with a plain sentence.
  - Meta description rewritten consumer-first ("No cables, no cloud, no accounts — scan once and send"); features section subline simplified. Structure, components, and styling untouched — copy only.
  - Verified: `astro check` 0 errors/warnings/hints across 20 files; production build clean.

## [10.1.18.0] - 2026-08-24
### Changed
- **[minor] Spline robot integrated across the entire landing page**:
  - The 3D stage moved out of the hero into a page-level layer that becomes `position: fixed` behind all content (pointer-events-none, so clicks/scroll pass through; `events-target="global"` keeps cursor tracking working page-wide).
  - Scroll choreography with lerp smoothing: the robot holds the hero at full presence, then drifts right and shrinks beside the features grid (opacity 0.55), swings left through Security (0.4), settles small behind Pricing (0.22), and rests faint at the footer (0.12); X offsets halved on narrow viewports; keyframes re-measured on resize/load.
  - Progressive enhancement: without JS or with `prefers-reduced-motion`, the stage stays absolutely scoped to the hero (previous behavior); glass cards in Features/Security/Pricing now backdrop-blur the robot behind them for extra depth.
  - Verified: build + `astro check` clean (0/0/0), smoke test HTTP 200, choreography code present in the shipped bundle.

## [10.1.17.0] - 2026-08-24
### Changed
- **[minor] Landing page DeX content pass**:
  - "Trusted by" marquee section removed (component + CSS deleted); floating header content centered via `max-w-5xl` inset and now links Features / Security / Pricing anchors plus GitHub; both "Get Started" CTAs renamed to "Download" and pointed at the GitHub Releases page.
  - Bento tiles rewritten with DeX product copy (pairing QR/PIN with 60 s TTL, clipboard sync, QUIC + LocalSend v2, NAT punch + relay, file explorer, private-by-design); DeXMart's fabricated testimonials replaced by a Security section carrying the real trust-model facts; Pricing section added (Free $0 vs Pro $29 one-time from `site.ts`, Pro CTA honestly marked "at launch" until checkout exists).
  - Footer rebranded: `dex-gray.png` logo + "Dex Studios", anchor links + GitHub; page metadata (title/description/OG) switched to DeX; theme storage key renamed `DeXMart-theme` → `DeX-theme` in both the no-FOUC init script and toggle handler; smooth scrolling enabled for anchors.
  - Verified: build + `astro check` 0 errors/warnings/hints (hint pass caught a dropped `<StickyCta />` mount — restored); smoke test HTTP 200 page + CSS; zero DeXMart strings remain in the bundle.

## [10.1.16.0] - 2026-08-24
### Changed
- **[minor] Landing page rebrand pass (DeX identity + navy accent + Spline zoom)**:
  - DeX wordmark logos (`DeX-Dark/Light/Gray.png` from user assets) copied to `website/public/assets/logos/`; hero nav and sticky CTA now show the DeX logo with light/dark theme variants (`dex-dark` on light, `dex-light` on dark); favicons switched to theme-matched DeX PNGs (media-query based), DeXMart logo references and `favicon.ico` removed.
  - Primary accent scale converted from WhatsApp green to brand navy `#20355B` (`oklch(33.2% 0.073 261.4)`): full 50-950 OKLCH scale regenerated on hue 261.4, with step 600 pinned to the exact brand color (light-mode primary) and 500 as its dark-mode lift — buttons, links, rings, glows, and spinner all follow.
  - Spline hero zoomed in: viewer stage now renders at 140% with -20% offsets (native-resolution zoom, no upscaling blur), clipped by the existing overflow-hidden hero.
  - `dex-gray.png` staged in assets but not yet referenced (available for footer/neutral contexts).
  - Verified: build + `astro check` clean, smoke test HTTP 200 for page and all three logo assets; no hue-155 green remains in the bundle.

## [10.1.15.0] - 2026-08-24
### Changed
- **[minor] `website/` landing page replaced with the DeXMart expressive landing, re-implemented on the Astro stack** (no Next.js/React/framer-motion/next-themes):
  - Pixel-faithful port of `DeXMart/frontend` landing: Spline 3D hero (`spline-viewer` web component via pinned `@splinetool/viewer@1.12.69`, `events-target="global"`, lazy loading, spinner dismissed on `load-complete` with a 12 s fallback), floating nav, scroll-triggered sticky CTA pill (600 px threshold), trust marquee (CSS keyframe loop, edge fade masks), bento feature grid with layered parallax (three speed tiers, lerp smoothing ≈ spring config), testimonial cards with staggered reveal + hover lift, theme toggle (light/dark, `DeXMart-theme` storage key, system default, no-FOUC inline init), footer.
  - Design tokens ported verbatim from DeXMart `globals.css`: OKLCH primary green/violet accent scales, light/dark shadcn variable mapping via Tailwind v4 `@theme`, custom radii/shadow scales (e.g. `rounded-2xl` = 1.5 rem, lighter `shadow-2xl`), skip-link and glass-distortion SVG filter.
  - Logo assets copied to `website/public/assets/logos/`; favicon now the DeXMart `.ico`.
  - Previous DeX-branded sections (`components/Header|Features|Security|Pricing|Faq|Footer.astro`, `data/site.ts`) remain on disk unused pending user decision — not deleted.
  - Verified: build passes, `astro check` 0 errors/warnings across 20 files, preview smoke test HTTP 200 for page/logos/favicon/spline bundle.

## [10.1.14.0] - 2026-08-24
### Removed
- **[minor] Plan 020 — orphaned UI layer deleted in full** (user verdict after visual gallery review):
  - **Unwired feature modules gone**: `feature/discovery` + `feature/settings` were compiled into every build yet imported by nothing — the live device list and settings surfaces live in `composeApp/.../window/components/`. Directories, `settings.gradle.kts` include, and composeApp dependencies all removed.
  - **Glass family deleted from designsystem**: `components/glass/*` (`LiquidGlassConfig`, `LiquidGlassPanel`, `LiquidGlassIconButton`, `LiquidToastNotification`, `GlassScrollEdge`) — orphaned since 10.1.13.0 purged the last wired consumer. `LocalBackdrop` removed from `Theme.kt`; `api(libs.backdrop)` dropped from designsystem; `backdrop` entries removed from the version catalog.
  - **Other zero-reference components**: `DeXButtons`, `DeXPanel`, `DeXScrollbar` (+jvm), `HoverState` (+jvm), `FloatingPillNavBar`, `state/UIState.kt`.
  - **composeApp dead files**: empty `App.kt` stub, commonMain `mirror/MirrorScreen.kt` + `ImageUtils.kt` (+ jvm actual) superseded by `MirrorWindow`, backward-compat shims `window/PinPairingPanel.kt` / `DockCardAnimations.kt` / `ScreenBoundsHelper.kt`, dead `DownloadDockToast.kt`, now-unused `SkiaDropShadow.kt`.
  - **Tests**: `Milestone4ThemeAndStylingTest` + `Milestone4AdversarialStressTest` deleted — they pinned the removed glass API. Color-token ground truth remains in the archived WPF source.
  - **Explicitly kept**: `BubbleFluidity` (wired everywhere), `FilePicker` expect/actual (candidate home for future picker centralization), `DeXAnimatedIcons`, compottie/coil deps.
  - `docs/ARCHITECTURE.md` module graph corrected to match reality; plan recorded as `advisor-plans/020-remove-orphaned-ui-code.md`.
  - **Also lands `DeXPorts.kt`**: committed code (`MainMenuColumn`) already referenced `DeXPorts.LOCALSEND_DEFAULT`, but its defining file was still uncommitted — master could not build standalone without it. Included here so HEAD is whole again; the remaining port-constant migration continues in its own workstream.


## [10.1.14.0] - 2026-08-24
### Added
- **[minor] Product landing page under `website/`** (Astro 7.2.5 static output + Tailwind v4.3.3 via `@tailwindcss/vite`, zero-JS page):
  - Single page with hero, features grid, three-step how-it-works, security section, Free/Pro pricing, FAQ, and footer CTA. All copy grounded in shipped behavior from `docs/ARCHITECTURE.md` (LocalSend v2 compatibility, QUIC transfers, NAT punch + relay fallback, 60 s PIN TTL, per-fingerprint bearer tokens, HMAC-SHA256 constant-time identity challenge, `~/Downloads/DeX` receive path).
  - Theme tokens mapped 1:1 from `core/designsystem/theme/Color.kt` (`#0AE66D` accent, `#16121A` base, `#2B2631` elevated surface, `#F2F2F7` mist); glass styling uses translucent fills + backdrop blur only — no gradients, no glow.
  - Centralized content config at `website/src/data/site.ts` (name, repo/release URLs, pricing tiers); Inter Variable self-hosted via Fontsource.
  - Verified: `npm run build` (static route generated), `npm run check` (0 errors/warnings), preview server smoke test returning HTTP 200 for page + stylesheet.

## [10.1.12.1] - 2026-08-24
### Changed
- **[minor] Hardcoded-value audit tier eliminated — every magic number moved to its spec home**:
  - **H1/H2 loopback control plane**: the ad-hoc `HttpClient(CIO)` constructed inside the SettingsPanel click handler (one leaked client per sign-in click) and its inline `http://127.0.0.1:28425/...` magic string are replaced by a centralized `LoopbackControlApi` (single lazy in-process client, 5 s timeout, URLs derived from ports) living next to the SettingsRoutes it mirrors.
  - **Ports are constants now**: `DeXPorts` gained `LOOPBACK_CONTROL = 28425` and `LOCALSEND_DEFAULT = 53317`; DeXServer's three listeners (48424/28425/48426) stopped restating literals; MainMenuColumn's clipboard-push fallback uses the named LocalSend default.
  - **H3/H4 glass fallback token**: `LiquidGlassConfig` gained `fallbackSurface` / `fallbackSurfaceAlpha` so the no-backdrop path reads config instead of an inline `Color(0xFF16121A)` literal.
  - **H5 single-source version/repo URL**: composeApp now generates `AppBuildConfig.kt` from Gradle (`dexVersionName`, `dexRepoUrl`) via a `generateDexBuildConfig` task wired into the desktop source set; `packageVersion`, both About rows, and the GitHub link all derive from it — the "DeX v1.0.0" string can no longer drift from the build script.
  - **H6 Lottie asset cached process-wide**: DevicesMorph.json loads once through a mutex-guarded cache (`LottieAssets`) instead of re-reading from resources on every empty-state appearance; visibility-gated loading preserved.
  - **H7 geometry tiers completed in DockCardMetrics**: added `MAIN_MENU_WIDTH` and `AWT_HIT_SHAPE_CORNER_RADIUS`; FloatingDockCard paddings/AWT hit-shape corner and DockCardContent's 320dp wrapper + 310dp columns + slide offsets all reference metrics.
  - **H8 animation specs consolidated**: `DockCardAnimations` grew the missing semantic families (HideEase/Dp 200, PanelSlideSpec/OffsetSpec 250 Float+IntOffset, ExpansionSettleSpec 450, SoftHover/SnapHover, LinearFade/Slide/MoveDp/Color(+Snap), QuickFade, CONTENT_REVEAL/COLLAPSE_MS); ~30 inline `tween(...)` sites across BottomDockPanel, DockCardContent, MainMenuColumn, DockedWindowStateController, ActiveTransferDashboard, DownloadDockToast, FileExplorerPanel, FileGridItemCard, DragPillHandle, PinPairingPanel and DeviceListPanel now reference them — durations/easings byte-for-byte identical, so visuals are unchanged.

## [10.1.13.0] - 2026-08-24
### Changed
- **[minor] P0 performance batch + Liquid Glass fully removed from the desktop shell** (user directive: no liquid glass in Compose Desktop; a replacement will be implemented later at the appropriate time):
  - **`window.shape` churn eliminated** (`FloatingDockCard`): `onGloballyPositioned` fires on every layout pass — every frame of the 320↔1054dp spring — and each call assigned a fresh AWT `RoundRectangle2D`, forcing a native Win32 window-region recomputation per frame. Bounds are now cached and the native shape updates only when the card rect moves/resizes beyond 0.5px.
  - **Layer-backdrop pipeline deleted**: `rememberLayerBackdrop` + `LocalBackdrop` provider in `FloatingDockCard` existed solely to feed the inbound-pairing dialog's glass shader; the extra content layer was captured even though the dock card itself never consumed it. `InboundPairingDialog` now renders on plain `MaterialTheme.colorScheme.surface` — same visual family as the dock card, zero SkSL cost.
  - **No-op `skiaDropShadow` blocks removed** (`DockCardContent`, `InboundPairingDialog`): both fed `DeXGlassPresets.DockCardDark.shadowColor/shadowRadius`, which are `Transparent/0.dp` since the plan-011 glow removal — invisible shadows that still ran the modifier chain. Dock card keeps its themed border; visuals unchanged.
  - **Empty-state Lottie gated on visibility** (`DeviceListPanel`): the DevicesMorph asset load and its infinite playback loop now run only while the dock card is visible (`controller.isVisible` passed down); previously they kept burning frames behind `contentAlpha = 0f`.
  - **`devicesMap.values.toList()` memoized** (`MainMenuColumn`) with `remember(devicesMap)` instead of reallocating per recomposition; **taskbar progress coalesced to integer percent** (`main.kt`) so the native API is hit once per percent instead of per float tick.
  - Designsystem glass components/presets are untouched (tests pin them); wired desktop UI no longer references any of them. Full gate suite verified green against HEAD + this diff in an isolated worktree.


## [10.1.12.0] - 2026-08-24
### Fixed
- **[fix] Unwired-controls audit batch — every decorative toggle now does what it claims**:
  - **Do Not Disturb was pure local `remember` state** (QuickActionBar pill + Settings row reset to OFF on every recomposition; nothing ever rejected anything). Now persisted via `DeviceConfig.dndEnabled` (`dnd_enabled` pref) and enforced server-side: `WebSocketRoutes` pair-request handler no longer surfaces the pairing prompt or mints a PIN under DND, and `ShareRoutes` prepare-upload refuses new inbound transfer sessions with `Forbidden` so senders hit their normal "Not authorized" path instead of stalling.
  - **"Auto-Connect ADB Hotspot" was a fake badge defaulting ON** with no backing logic. Replaced by a persisted preference (default OFF) plus a real `AutoAdbHotspotService`: watches discovery and runs `adb connect` once per `fingerprint@ip` (bounded 400ms port-5555 probe inside AdbManager) whenever the device appears while enabled; joining a phone hotspot surfaces the phone through discovery, which is how hotspot join is detected without OS gateway probing. Attempt ledger clears when devices vanish or the toggle goes off.
  - **Theme row existed but wrote to throwaway state**, while `DeXTheme` always followed the OS. Now a persisted three-state override (`system`/`dark`/`light`) resolved app-wide in the `main.kt` shell composition.
  - **"Connect ADB" settings row was an empty `{ /* Launch ADB connection */ }` stub**; now runs `adb connect` against every discovered device (each attempt self-gates on the bounded port probe).
  - **Exit row hardcoded "⌘Q" on every platform** while the actual registered global shortcut is Win+Shift+D (Windows-only; macOS registers none). The label now comes from `DesktopEnvironment.globalToggleShortcutHint` and hides entirely where no shortcut exists.
  - `ShareRoutesTest`'s strict `DeviceConfig` mock gained a `dndEnabled = false` stub for the new enforcement read; all suites green (`spotlessCheck`, `:core:data`, `:core:network`, `:composeApp` desktopTests).
  - Audit corrections: "Forget Device" and the transfers drawer toggle were verified already fully wired (unpair → `DeviceManager.removePairedFingerprint` → session downgrade; drawer expand/collapse) — left untouched.


## [10.1.12.1] - 2026-08-24
### Fixed
- **[fix] Shutdown lifecycle deep-audit repairs — close/exit/tray-hide paths**:
  - **Ghost-process safety net**: `main()` registers a JVM shutdown hook that runs `DesktopShutdownCoordinator.stopAllServices()`; uncaught exceptions, OS logoff/shutdown and `taskkill` previously left JmDNS timers, Netty workers and UDP listeners alive inside an invisible zombie JVM. The coordinator is idempotent (`AtomicBoolean` gate) so explicit Quit handlers plus the hook can never double-tear-down.
  - **Quit no longer loses settings**: every `DeviceConfig` persisted write flows through a tracked `persist()` helper (`pendingWrites` + lock), and the coordinator awaits `flushPersistedWrites()` (bounded 2.5s) before teardown — fire-and-forget `scope.launch { dataStore.edit }` writes were killed mid-flush by `exitProcess(0)`, silently reverting the user's latest toggle.
  - **WebSocket close frame actually sent on quit**: `WebSocketEngine.stop()` queued the session close inside `serviceScope.launch` and cancelled that scope on the very next line — the close coroutine died cancelled and peers waited out their 15s ping timeout. The session now closes BEFORE scope cancellation via a bounded `runBlocking` (750ms cap), then `mirrorEngine.stop()`, then scope cancel/recreate.
  - **Google sign-in callback was dead**: the OAuth loopback redirect targets `http://127.0.0.1:48425/local/oauth/callback` (registered in the Google Cloud Console client; legacy WPF Kestrel parity per the archive), but nothing in the migration bound 48425 — sign-ins dead-ended at a connection-refused tab. `DeXServer` gained a dedicated loopback-only listener on 48425 serving extracted `oauthCallbackRoutes()` (one shared route function, still also registered on the full app listeners); `DeXPorts.OAUTH_CALLBACK` centralizes the port.
  - **UPnP mappings are no longer forever-leases**: `DesktopUpnpService.configureAsync()` caches the discovered IGD and new `releaseMappedPorts()` deletes the 48424/TCP, 48423/UDP and 48425/TCP mappings at shutdown (bounded 1.5s on a side thread joined with a deadline so a slow router cannot stall Quit). Mappings used `NewLeaseDuration=0` and were never removed, leaving router ports open after exit.
  - **Global keyboard hook unhooks on quit**: `DesktopShutdownCoordinator` now stops `GlobalShortcutService` too (only wiggle + clipboard were wired); its WH_KEYBOARD_LL hook leaked to process death.
  - **Startup error dialog cites real ports** (48424 HTTPS / 48425 sign-in / 48426 pull fallback) instead of the stale "port 48425" text from before the port map existed.
- **[fix] Exit button honors its own label**: `BottomDockPanel`'s confirmation stage showed "Transfer Active! Click to Force Exit" but a plain click only ever cancelled — a plain click now force-exits while a transfer or mirror is live (Shift+Click bypass unchanged; plain click without active work still cancels, WPF parity).
### Changed
- **[minor] JNA services refuse double-starts**: `WiggleToOpenService`, `GlobalShortcutService` and `ClipboardSyncService` no longer stack a second poller/hook/listener on re-entry; `ClipboardSyncService.stop()` clears the dangling `ClipboardHook.onRemoteTextReceived`.
- **[minor] Wiggle poller idles at 4Hz instead of 66Hz while disabled** (full-rate sampling only when enabled; sleep/wake detector unaffected).
- **[minor] Mirror frames decode off the UI thread**: `MirrorWindow` decodes via `produceState` + `Dispatchers.Default` instead of `Image.makeFromEncoded` during composition (jank at phone frame rates).
- **[minor] ADB fallback centralized**: clipboard sync's ADB broadcast goes through a bounded `AdbManager.broadcast()` (bundled platform-tools resolution, 5s watchdog with `destroyForcibly`, exit-code check) instead of a bare PATH `adb` exec that could hang an IO thread forever and leak one Process per copy; `AdbManager.getAdbExecutable()` resolves once per process instead of probing/downloading per connect.
- **[minor] Quit latency capped**: `DeXServer.stop()` stops all listeners concurrently under one 2s deadline (was sequential 1s grace + 2s timeout ×3 ≈ up to ~9s hang); `DiscoveryEngine.stopDiscovery()` cancels its owning scope.
- **[minor] Dead code swept**: unused `coroutineScope`/imports in `BottomDockPanel`, never-called `PostThreadMessageW`/`WM_QUIT` declarations in `GlobalMouseButtonHook`, stale LocalSend-default `53317` display fallback in `MainMenuColumn` (now `DeXPorts.HTTPS`).
- **[minor] Edge-case hardening follow-ups**: explicit quits now hop to a single-flight side thread (`quitDesktopApp`) so the blocking teardown never freezes the EDT (~7s worst case with live connections), with instant dock-hide feedback; the coordinator's DataStore flush moved to the END of the sequence so settings persisted BY teardown itself (e.g. disconnect-time pairing saves) are captured too; the Exit button's force-exit decision re-checks live transfer state at click time instead of trusting paint-time props (an upload settling between render and click can no longer turn a cancel into an exit); a malformed mirror frame keeps the last good bitmap instead of crashing composition.

## [10.1.12.0] - 2026-08-24
### Fixed
- **[major] Trust & pairing deep-audit repairs — credential disclosure, persistence, revocation**:
  - **Auto-trust secrets were publicly broadcast (critical)**: discovery beacons (UDP + jmDNS) and `GET /api/localsend/v2/info` advertised `identityHash` and `googleSub`, which are the exact bearer credentials `resolveHandshakeTrust` and `prepare-upload` accept for full same-account trust — any LAN peer could fetch one request, copy the token, and connect as trusted. Both fields now always advertise as null (`DiscoveryEngine.localInfo`); same-account trust is established instead by a new `identity-challenge` / `identity-proof` HMAC-SHA256 proof-of-possession exchange on `/ws` where the Google sub never crosses the wire. Server-side bearer acceptance of sub/hash remains for legacy peers only; all comparisons are constant-time (`resolveHandshakeTrust`, prepare-upload, hosted downloads share one `tokenEquals`).
  - **Desktop never hydrated or persisted pairing trust**: `DeviceManager.init(dataStore)` existed only in the Android app — on desktop every launch started with empty `AuthState` and `savePairedFingerprint` crashed into an uninitialized DataStore mid-acceptance, silently killing PIN-pair acceptance (swallowed by a catch logging "Failed to parse"). `main.kt` now hydrates before `DeXServer.start()`; the WS error log names the exception class.
  - **PIN pairing minted no shared credential**: the PC stored only the phone's fingerprint, so persisted pairings could not authenticate anything after reconnect (handshake untrusted, `isPaired` impossible) and re-pair attempts deadlocked in a pinless auto-accept → "PIN not proven" rejection loop. A proven pairing now mints a per-device token, stores it server-side, and delivers it via new `pair-accepted{token, fingerprint}`; the client stores it against the connected peer (`MessageHandler.peerFingerprintProvider`). Manual Accept mints through the same seam (`PairingEngine.persistentGrant`), one-time Accept stays session-scoped.
  - **Peer-initiated revocation was unwired**: the legacy WPF handled `{"type":"unpair"}` but the Kotlin dispatch table dropped it, so unpair requests from phones dead-ended. Desktop now handles self-revocation only (the sender's own fingerprint): removes the pairing, downgrades the live session via new `WebSocketConnectionManager.markUntrusted` (prompts stop flowing, recorded identity cleared), and resets the pairing panel.
  - **"Forget device" was cosmetic**: it removed the fingerprint from an in-memory UI set while leaving its paired token intact — the forgotten device stayed fully trusted on reconnect. It now persists removal (`removePairedFingerprint`), notifies the peer with `unpair{fingerprint}`, and downgrades the session. **"Reset Identity & Trust"** likewise only signed out of Google while keeping stored pairings AND the old identity hash: it now revokes every pairing and rotates the identity hash (`DeviceConfig.resetIdentity`, bypassing the email-setter race that would resurrect the old hash).
- **[fix] QR pairing offers never expired**: the TTL sweep only transitioned `PinPhase`; an unscanned `QrPhase` sat forever despite its countdown hitting zero. The sweep now expires both phases.
- **[fix] Punch rendezvous poisoning**: `GET /punch/endpoint` accepted any caller-chosen fingerprint, letting an attacker redirect NAT-punch transfers by registering their IP under a victim's fingerprint; registration is now accepted only from that fingerprint's own TRUSTED session, and `resolve-endpoint` answers only trusted callers (endpoint data no longer leaks to strangers).
- **[fix] `/local/share-target` reachable from the network listeners**: the OS-integration endpoint had no auth and was registered on the TLS 0.0.0.0 listener; it is now refused unless the connection arrived on loopback.
- **[fix] Relay of deduped transfers stalled 60 s then failed**: `relayUploadedSession` waited for `request.files.size` arrivals, but `[SKIP]`-deduped files never upload; it now waits for exactly the minted upload-token count.
- **[fix] Same-account clients conflated identity with pairing storage**: `WebSocketEngine.connectToPC` persisted the googleSub as the paired token on every connect, leaving a stale identity-tier credential behind after sign-out. Pairing tokens are now stored only from explicit grants.

### Changed
- **[minor] Performance/hygiene**: incoming-session TTL sweeper parks itself when idle (RelayService pattern) instead of ticking forever; `DexRequestStore` cancels unanswered requests older than 5 min so vanished peers cannot leak slots. Dead code removed: unused `WebSocketConnectionManager.broadcast()`, `MessageHandler.GRANT_WAIT_MS`, the abandoned salted-hash prototype `security/IdentityHash.kt` (+ test), `DeviceRoutes`' unused `pairingEngine` parameter and stale imports.
- **[docs] PROTOCOL.md documents `pair-accepted`, the challenge/proof handshake, self-revocation semantics for `unpair`, and the never-advertise rule; ARCHITECTURE.md trust model updated to match (deprecated identityHash tier, hydration requirement, punch gates).**

### Added
- **[minor] Tests**: `DeviceManagerPersistenceTest` (hydration across restarts, full-trace revocation, first-pair timestamp stability), `WebSocketConnectionManagerTest` (hijack refusal, PIN upgrade, downgrade semantics, request-store completion), `PairingEngineTest` gains QrPhase expiry + persistent-grant token minting + one-time session-scope cases.

## [10.1.11.1] - 2026-08-24
### Added
- **[minor] Structured logging replaces `println` across the desktop codebase**: Kermit 2.1.0 wired into `composeApp`, `core/network`, `core/data` and `core/designsystem`; all remaining `println` sites in 14 files converted to `Logger.i` (deliberate exception: the user's in-flight `DeXAnimatedIcons.kt`). Console output parity preserved via Kermit's default printer.
- **[minor] CI now gates formatting and library-module tests**: `.github/workflows/validate.yml` runs `spotlessCheck` plus every module's `desktopTest` suite on each push/PR — previously only `composeApp` was built/tested remotely and nothing checked formatting.
- **[docs] `docs/ARCHITECTURE.md` + `docs/PROTOCOL.md`** added: verified system references (module graph, ports, trust priority, pairing state machine, transfer paths) and the canonical WebSocket message contract with exact field names. `AGENTS.md` gained cross-assistant operational rules and a documentation map.
### Changed
- **[minor] Deferred detekt wiring with findings**: default detekt tasks analyze JVM-style `src/main/kotlin` only and registered NO-SOURCE against our KMP layout; a correct rollout needs explicit per-task source overrides (or convention-plugin application inside each module after `kotlin {}`). Removed the half-wiring rather than shipping a silent no-op gate.

## [10.1.11.0] - 2026-08-24
### Fixed
- **[major] Transfer logic deep-audit repairs — all orientations (PC↔Phone, PC↔PC), LAN + WAN**:
  - **PC→Phone LAN was dead by design mismatch**: the phone advertises `download=false` while hosting no receiver, but the desktop ignored that flag and pushed LocalSend v2 directly at a port with no listener, burning 3 retries and failing without fallback. `DesktopFileSendService.resolveDirectTarget` now honors `info.download` (phones excluded), relay candidates include trusted WS-connected peers (not just WAN/roster discoveries), and an exhausted direct push escalates to the pull path before giving up. Core `DiscoveryEngine.localInfo` now advertises `download=true` honestly (the desktop hosts the receiver); manual-probe parsing reads the real flag instead of hardcoding false; both synthetic-WAN-target twins advertise it correctly too.
  - **Phone's raw-TCP pull fallback saved HTTP error pages as "received" files**: desktop port 48426 is plain HTTP Ktor, but `tcpDownload` spoke bare fileId framing at it — EOF-terminated garbage landed as success. Replaced with an OkHttp HTTP pull (`http://ip:48426/download/{fileId}?token=`) plus per-file length verification against Content-Length/manifest size in BOTH transports (QUIC truncation can no longer pass silently). Desktop-side, server3 now exposes ONLY the hosted-download routes over plaintext (no more unauth `/ws`, `/register`, `/upload` on 0.0.0.0:48426).
  - **Phone↔Phone punch/relay was double-unwired**: desktop `WebSocketRoutes` gained the missing handlers — `device-roster` reply (same-account membership derived from handshake-proved identity, never client claims), `resolve-endpoint` → `endpoint-info` from the punch registry (5-min TTL lookup added to DeviceRoutes), `peer-endpoint` forwarding, authoritative `trust-check` correction, and full A→PC→B `relay-transfer` orchestration (`RelayService.relayUploadedSession`: waits until the staged upload fully arrives, hosts it, prompts the target, replies `relay-started`/`relay-error`). The previously write-only `trackRelayFile` registry is now its data source.
  - **PC→PC cross-network pulls hit a stub**: `DesktopPlatformEngine.downloadBatch` ("will go here") is now a real `DesktopPullService` — parallel×3 HTTPS pulls with plain-HTTP fallback, `.part` atomic renames, relative-path reconstruction, free-space precheck, size verification, dashboard progress via TransferStateMonitor, history logging.
  - **Relay "sent" lies removed (H1)**: hosting pushes are tracked (`HostedPush`); `hostAndPushAsync` accepts `onCompleted`/`onExpired` and fires them only when every file was actually pulled or the offer expired. Sender UI now shows "Waiting for <peer>…" after prompt delivery, paints success only on real completion, and reports expired offers as errors instead of fake success. Failed prompt delivery immediately releases hosted slots (no TTL-hanging files).
  - **Receiver dedupe contract wired end-to-end (H2)**: ShareRoutes prepare-upload now answers `[SKIP]` for content already received (size+partialHash index with liveness checks) instead of minting duplicate `"name (1)"` tokens; upload completion registers hashes; per-file query tokens are issued at prepare and enforced (constant-time) on `/upload` so another authenticated peer cannot inject into a session. Senders' existing `[SKIP]` handling finally does something.
  - **Session/dashboard lifecycle (H3)**: failed uploads, cancels, TTL sweeps and disk-space rejections all clear session store + counters + TransferStateMonitor (no phantom incoming transfers forever); capacity check runs BEFORE registration; `/cancel` requires the preparing sender's bearer token.
  - **Control-plane auth + hijack guard (H4)**: `/ws` handshakes resolve trust from the bearer token (googleSub / identityHash / paired-token, constant-time compare); sessions register trusted/untrusted with their proved identity; a duplicate live fingerprint is REJECTED (close 1008) instead of silently hijacked; untrusted sessions can pair but never receive transfer prompts or hosted tokens; PIN-proven pairing upgrades the session in place.
  - **WAN reachability (H5/C2)**: orphaned `DesktopUpnpService` is DI-registered and configured at startup; new `PublicAddressService` (UPnP external IP, ipify fallback, 10-min cache) pushes `public-address` to same-account phones on connect — cellular phones learn how to reach the PC without manual port forwarding.
- **[fix] Explorer phone-pull never uploaded anything**: FileShareManager/PunchSendWorker built `FileDto(id=random)` under map keys the PC answers by — every token lookup missed and the phone logged files as sent while uploading none. IDs now equal map keys (sender-contract parity).
- **[fix] Core `MessageHandler.sendPairResponse` echoes the entered PIN**, matching the Android twin's contract, so PC-to-PC WS pairing can verify the PIN proof instead of always rejecting.
- **[fix] UploadWorker QUIC transport failures fall back to the HTTP/1.1 path once per file** (fresh stream reopen, not unsafe reset); BatchDownloadWorker alternates transports per file before session-level retry.
### Changed
- **[minor] Performance**: receiver upload pump uses 256KB staged reads (was default small chunks); foreground notifications rebuild only when the integer percentage moves (both workers); punch-relay uploads run parallel×3 like every other worker; single consolidated RelayService maintenance loop replaces per-push sweeper coroutines.
- **[minor] Demo slop removed**: `triggerDemo()` hooks (core ClientEngine, Android ClientEngine, TcpDownloadService) and all "Seed/Demo Up/Demo Down" buttons deleted; hardcoded `C:\Users\NicoDex\Desktop\dex_udp_debug.log` writes stripped from DesktopUdpService; duplicate imports in PunchSendWorker and unused import in ClipboardSyncService cleaned.

## [10.1.10.1] - 2026-08-24
### Changed
- **[minor] All library modules renamed their JVM target to `desktop` (`jvm("desktop")`)**: source roots are now uniformly `src/desktopMain` / `src/desktopTest` everywhere (previously only composeApp used that name; library modules used plain `jvm()`, which silently ignored any `desktopMain` content — the root cause of a broken file surviving unnoticed). Module tasks follow: `:module:desktopTest`, `:module:desktopJar`.
- **[minor] Removed all unwired sources surfaced by the lint baseline**: orphan Android-style resources under `core/network/src/main`, duplicate platform actuals in feature history/settings, four empty protocol placeholder files, the dead `TransferDialog`, and the fully unhooked `feature/history` module tree.
- **[fix] PERF-01 resolved at the root**: drag-release detection is event-driven on Windows via a process-global `WH_MOUSE_LL` hook (`platform/GlobalMouseButtonHook`, dedicated daemon pump thread) instead of polling `GetAsyncKeyState`; Explorer-originated drags are caught instantly with zero busy-waiting. macOS and test stubs retain the polling fallback; subscribe/timeout/re-check closes the missed-event race.
### Added
- **[minor] Formatting is now enforced locally**: `.githooks/pre-commit` runs `spotlessCheck` before tests and blocks the commit on drift (auto-fix via `gradlew spotlessApply`).
- **[docs] `docs/ARCHITECTURE.md` + `docs/PROTOCOL.md`**: verified system references (ports, trust priority, pairing state machine, transfer paths; full WS message contract with canonical field names). `AGENTS.md` gained cross-assistant operational rules (no faked success, no simplify-to-fix, investigate-before-delete, 2-strike research breaker) and a documentation map.

## [10.1.10.0] - 2026-08-24
### Added
- **[minor] Received transfers are finally recorded in history**: the `/upload` receiver route logs every successfully persisted file to `TransferHistory` (`direction="received"`, saved absolute path, sender alias as peer). The desktop previously only ever wrote `"sent"` rows, so any direction filter/grouping could never show inbound traffic.
- **[minor] `core/network/server/ReceiveStorage`**: single source of truth for the receive directory (`~/Downloads/DeX`), replacing four independent hardcodings (ShareRoutes prepare-upload + upload, `FileUiUtils.getDeXDownloadDirectory`, SettingsPanel default).
### Fixed
- **[fix] Explorer Send Files / Send Folders buttons were silent stubs**: pickers opened, printed the selection, sent nothing. Both now run EDT-safe native pickers (`EventQueue.invokeAndWait` on `Dispatchers.IO`, under the dock's modal-dialog guard) and hand results to `DesktopFileSendService`. New `sendFolders(folders)` recursively collects a chosen directory's files (LocalSend v2 carries flat names, so structure flattens) and paints a clear error when a folder contains no files instead of failing silently.
- **[fix] SAF "Loading phone storage…" deadlock**: both explorer loaders set `_isLoadingSaf=true`, suspended, then cleared it — any `collectLatest` cancellation in between left the spinner up forever. Flag clears now live in `finally`. Disconnection is detected pre-flight via new `WebSocketConnectionManager.isConnected()/connectedFingerprints()` and surfaces as a dismissible inline error banner instead of a silent empty grid; `activeFingerprint` prefers fingerprints with a live WS session over arbitrary paired ones; blank-fingerprint pulls/grants report the same banner.
- **[fix] Pull-progress pipeline was severed end-to-end**: the phone streams throttled `pull-progress` frames (doneFiles/totalFiles/sentBytes/totalBytes/currentFile/state) which the desktop parsed and threw away behind a `println`. `WebSocketRoutes` now folds them into `FileExplorerService.updatePullProgress` (including terminal `done/cancelled/failed` states so completion is detectable), and `PullProgressDock` renders the active pull (name, percent, file count, bytes) falling back to upload state — matching what `isTransferring` already gated on.
- **[fix] `TransferHistory` lost-update races**: concurrent `log/delete/clear` performed unsynchronized read-modify-write on the in-memory list and launched unordered DataStore writes (last-write-wins could drop records), and `refresh()` could clobber just-logged items. All mutations now serialize through a mutex with one persist point per mutation; new batched `deleteAll(ids)`; disk reload is adopted only while memory is empty.
- **[fix] Explorer scanned the filesystem on the Main thread**: `displayedFiles` ran `File.listFiles()` inside its combine (collected on `viewModelScope`) on every emission of five sources including every debounced keystroke; the whole transform now runs via `flowOn(Dispatchers.IO)`. The DeX download root is computed once per VM instead of `mkdirs()`-ing on every `isAtRoot` evaluation.
- **[fix] Double-click guard never reset after firing**, so a third fast click re-executed the action; it resets on action and selection clears on mode toggle.
- **[fix] Non-portable thumbnail URI sniffing broke macOS**: coil model selection keyed on Windows drive letters (including this dev machine's `W:`); now uses `File.isAbsolute -> toURI()` with content:// pass-through. Base64 micro-thumbnail decode also moved off the UI thread (`produceState` + IO) from composition-time `remember`.
- **[fix] Explorer grid cards no longer fight their cells**: fixed-width 100dp cards inside `GridCells.Adaptive(100dp)` left ragged right gaps; cards fill the cell width.
### Removed
- **[major] `:feature:history` module deleted in full** (user verdict after a live sandbox review of the real `HistoryScreen` rendered on desktop): it was an abandoned mid-port of the Android history screen — never imported anywhere, platform actuals were empty no-op stubs, and it carried demo slop (`Seed Demo Data` / `Demo Up` / dead `Demo Down` buttons). The desktop history surface remains the File Explorer's History tab, which is what the user prefers. Removed the directory and its settings include + composeApp dependency; nothing else referenced it.
- **[minor] Removed the explorer grid's decorative scroll-fade gradient overlay** (repo design rule: no gradients).

## [10.1.9.0] - 2026-08-23
### Added
- **[minor] DX-02 baseline — Spotless 8.10.0 + ktlint 1.8.0 across all 7 desktop modules**:
  - Version catalog entries + root-level `subprojects` wiring (kotlin and kotlinGradle formats); `spotlessApply` / `spotlessCheck` now work repo-wide. Deliberately NOT hooked into `check`, the pre-commit hook or CI yet.
  - Baseline relaxations live in the authoritative `editorConfigOverride` map (mirrored in `.editorconfig` for IDE parity): intellij_idea style, max line length 200; disabled rules each with a written rationale — `no-wildcard-imports` (idiomatic in Compose sources), `no-empty-file` (reserved placeholder namespaces under core/data), `backing-property-naming` (codebase convention is `_xFlow -> xFlow`), `property-naming` (design-token vals), `filename` (camelCase route-file names are deliberate), and `function-naming` ignored for `@Composable`.
  - One-time format pass applied: import ordering + whitespace across ~30 files; zero semantic changes. Full `core:network` and `composeApp` desktop suites green on the formatted tree.
### Fixed
- **[minor] Dead source repair surfaced by the lint baseline**: `feature/history/src/desktopMain/.../HistoryPlatformHelper.desktop.kt` contained orphaned statements (stray `println` + closing brace outside any declaration) committed broken since the archive-promotion commit; the directory is not wired into any compilation, which is why builds never caught it. Removed the orphan block so the file is valid Kotlin.

## [10.1.8.3] - 2026-08-23
### Fixed
- **[fix] Peer PIN echo — server-side PIN proof is now end-to-end**: The Android peer (`DeX/app` `MessageHandler.sendPairResponse`) echoes the entered PIN in `pair-response.data.pin`, so phone-initiated pairing auto-persists on the desktop again when the correct PIN is typed — no manual Accept click needed for the normal flow. The already-paired auto-accept path (Task 5 partial-forget re-pairing) intentionally stays pinless: re-establishing trust after a deliberate desktop-side forget now requires explicit Accept on the pairing panel, which is exactly the assertion the server-side verification is meant to gate.
### Changed
- **[minor] PERF-01 mitigation — adaptive drag-release polling**: `DockedWindowStateController.deferHideOnDragDrop` no longer busy-polls at a fixed 50ms; the interval relaxes to a 250ms cap after the first second of an active drag (~4x lower idle CPU cost, release-detection latency still imperceptible). Full event-driven WH_MOUSE_LL hook remains deferred while `MouseInputProvider.kt` is under active unrelated work.
### Removed
- **[minor] Dead API**: `PairingEngine.markPairingError()` had zero callers anywhere (engine, UI, tests); deleted. The error path is owned by the expiry sweep and `handlePairResponse`.
### Documented
- **[minor] Pairing concurrency model**: `handleInboundPairingRequest` now documents its deliberate last-wins single-offer semantics and why superseded peers can never gain trust (exact-fingerprint PIN proof + TTL).

## [10.1.8.2] - 2026-08-23
### Fixed
- **[fix] Enforced PIN TTL — pairing offers now actually expire**:
  - `PairingState.QrPhase`/`PinPhase` carry an absolute `expiresAtMillis` deadline (60s, centralized as `PIN_TTL_MS` in the engine). `verifyInboundPin` rejects expired PINs, so a PIN observed during one session can never be replayed against a stale pairing later.
  - The engine arms an expiry sweep (on the injected scope) whenever a phase is entered and cancels it synchronously on accept/reject/response/reset, so resolution can never race the sweep. An unresolved offer transitions to `Error("Pairing timed out")`.
  - The `PinPairingPanel` countdown now derives from the engine's enforced deadline instead of a decorative local 60s counter started at composition; the panel therefore shows time the engine will actually honor.
  - Testability: injected `nowMillis` clock (defaults to `getTimeMillis`, matching `MessageHandler`). New tests (13/13 in `PairingEngineTest`): fresh-PIN acceptance vs expired-PIN rejection under a controllable clock, TTL transition to Error under virtual time, and immunity of already-resolved pairings to the sweep.

## [10.1.8.1] - 2026-08-23
### Fixed
- **[fix] Pairing Trust Hardening — PIN proof is now enforced server-side**:
  - `pair-response` on the desktop WebSocket route no longer persists trust on a bare `accepted:true` assertion. The responder must echo the displayed 6-digit PIN (`data.pin`), which `PairingEngine.verifyInboundPin(fingerprint, pin)` checks against the active inbound pairing for that exact fingerprint. Unproven assertions are logged and treated as rejected; the desktop user can still grant access manually via the pairing panel (Accept / Accept Once), keeping peers that do not yet echo the PIN pairable.
  - `PairingEngine.handlePairResponse` is now state-aware: only a pairing still in QrPhase/PinPhase transitions, so stray or duplicate responses (e.g. arriving after the user already accepted locally) can never flip Success back to Error.
  - **Live keystroke telemetry repaired**: the route read top-level `count` while senders emit `data.digitCount`, so remote digit progress never reached the panel; now reads `data.digitCount`.
  - **Placeholder digits removed**: digit telemetry arriving before an inbound pair-request no longer seeds `PinPhase` with fake `000000`; it uses the masked `"------"` convention already used by the Idle panel state.
  - **De-hardcoded alias**: the outbound `pair-prompt` advertises `deviceConfig.alias` (falling back to "DeX Desktop" only when blank) instead of a constant.
  - **Testability**: `PairingEngine` accepts an injected `CoroutineScope` (defaults to `Dispatchers.Default`) so accept/reject paths can run under virtual time.
  - Regression coverage: 5 new `PairingEngineTest` cases — correct-PIN acceptance, wrong/blank/wrong-fingerprint rejection, PIN dead once resolved, stray-response immunity, rejection-while-pending. Full `core:network` and `composeApp` desktop suites green.
  - Build repair (pre-existing working-tree breakage): added the missing `kotlinx.coroutines.flow.asStateFlow` import in `DesktopFileSendService` that broke `composeApp` desktop compilation.

## [10.1.8.0] - 2026-08-23
### Added
- **[TEST-01] Network Engine Test Baseline (`core:network`) — 35 new tests guarding the transfer/network hot zone**:
  - Build wiring: added `ktorServerTestHost` (Ktor 3.5.2) to the version catalog and `core/network` jvmTest dependencies; mockk already present.
  - `ClientEngineAuthMatrixTest` (jvmTest, 7 tests): full trust-priority contract of `authToken` asserted against the REAL unified `AuthState` token store — same-account googleSub wins over identity hash, identity hash wins over pairing token, mismatches fall through correctly, multi-fingerprint lookups resolve independently, empty local googleSub never trusts a wire-claimed sub, unpaired targets yield null.
  - `ClientEngineTransferContractTest` (jvmTest, 13 tests): `prepareUpload` status mapping (200 parses `PrepareUploadResponseDto` + forwards `Bearer` header; non-2xx passes the status through with null body; transport failure reports httpStatus -1); `uploadFile` endpoint/query-parameter/outcome contract incl. 507 mapping and -1 transport failure; QUIC delegation via mocked `IQuicClient` (result/protocol mapping, null-request and missing-engine degradation); upload state machine under virtual time on `Dispatchers.Main` (success auto-resets after exactly 6s, `finishUpload` summarizes "n of m" and resets after 5s, zero-success sets a persistent error without scheduling reset, `cancelUpload` notifies the active worker exactly once).
  - `ShareRoutesTest` (jvmTest, 11 tests): route-level LocalSend v2 baseline via `testApplication` with a Koin-provided mocked `DeviceConfig`. Prepare-upload auth matrix: 403 for missing header and stranger tokens; 200 for auto-trusted identityHash, same-account googleSub, and pairing tokens bound to the sender fingerprint in the real `AuthState`; 507 when the incoming payload exceeds free disk space. Pull-download gates: 400 missing params, 403 wrong token, 200 serves hosted bytes and refreshes sliding-TTL access stamp, 404 vanished path; legacy `/download/{fileId}` keeps its original NotFound-on-mismatch semantics. Upload rejections: unknown session/fileId and Zip-slip relative paths rejected before any write. The upload happy path is intentionally unexercised — it writes to the real user Downloads folder and fires a SystemTray notification.
  - `RelayServiceTest` (jvmTest, 4 tests): relay session bookkeeping (`trackRelayFile`), early-return contracts (empty target/files, nonexistent files), and the happy path asserting hosted pull-token bookkeeping mirrors the advertised `FileDto`s and that the pushed WebSocket frame carries type `prepare-upload`, the sender alias, the `desktop-migration` fingerprint fallback, and correct `relativePath` propagation.
  - Finding surfaced by the baseline: `ClientEngine.prepareUpload` body parsing requires ContentNegotiation on the HttpClient — test clients now mirror production DI wiring explicitly.

## [10.1.7.0] - 2026-08-23
### Fixed
- **[major] External Drag-and-Drop Send Pipeline (was a silent stub)**: The native AWT `DropTarget` on the dock window accepted Explorer file drops and only printed a count — nothing was ever transferred, while the focus-loss guard specifically protected this dead flow. Now:
  - New `desktop/transfer/DesktopFileSendService`, the desktop counterpart of the Android `UploadWorker`: resolves a trusted target (explicit fingerprint → first paired online LAN device → first same-account device; WAN/roster synthetic-IP entries excluded), builds LocalSend v2 `prepare-upload` with sender identity from `DiscoveryEngine.localInfo` and per-file 32KB head+tail partial hashes matching the Android contract, uploads up to 3 concurrent QUIC streams with HTTP/1.1 fallback, handles `[SKIP]` dedupe answers, publishes throttled smoothed-speed progress through `ClientEngine.updateUploadState` (taskbar window progress + telemetry light up automatically), logs every file to `TransferHistory`, retries a whole-session transport failure with capped backoff without painting intermediate failure states, and surfaces precise errors ("No trusted device online", "Could not reach X", "Not authorized", "Cannot read one or more files").
  - `main.kt` drop handler now feeds dropped files into the service and correctly completes the AWT drop protocol (`dropComplete`) on both success and failure paths.
- **[minor] Mirror Window Rotate Control**: Replaced the semantically wrong history glyph (`ic_fluent_history`) on the orientation toggle with the proper Fluent `arrow_rotate_clockwise` icon (registered as `rotate` in `scripts/fluent_icons.json` and synced via `Sync-FluentIcons.ps1`). Landscape window size is now derived from the live stream's aspect ratio (840dp wide, height clamped 320–1200dp) instead of a hardcoded 840x480, so phone video fills without letterboxing.
- **[minor] Test Isolation Hardening**: Controller guard/drag tests injected a deterministic `MouseInputProvider` stub — the exhaustive focus-loss truth table previously read real global mouse state via JNA and failed whenever the physical left button was held during a test run.

## [10.1.6.0] - 2026-08-23
### Fixed
- **[fix] Dock Placement Pipeline Audit — 6 Defects**:
  - **Contracted-width drift (300 vs 320dp)**: Window-placement math used `DEFAULT_CARD_CONTRACTED_WIDTH = 300` while the card renders at `CARD_WIDTH_CONTRACTED = 320.dp`, shifting every horizontal computation (magnetic snap parked the card 20px past work-area edges; expansion nudge, sanity clamps and the drag-drop hit-test were offset by the same amount). Introduced `platform/DockCardMetrics` as the single source of truth for all canvas/card dimensions; `TaskbarWorkAreaProvider`, `DockCardAnimations`, `ExpandedPanel.expandedWidth`, `DockCardPhysics` defaults and the controller now all derive from it.
  - **Concurrent window-animation races**: `animateWindowTo` coroutines (expand/collapse/reset) were never cancelled, so rapid panel toggles or dragging mid-animation let two writers fight over `windowState.position`. All position animations now flow through one cancellable job; drag start, expand, collapse, reset and pin-shake cancel the previous run before reading baselines.
  - **Mixed coordinate spaces on HiDPI**: AWT work areas/cursor coordinates (device px on Windows) were compared directly against dp-space card geometry, breaking snap/clamp/resting math above 100% scaling. Added `platform/DisplayCoordinateSpace` (+ `WorkAreaBounds.toDpSpace`) to normalize native↔dp per platform (Windows/Linux divide by density; macOS points are already logical); the deadzone threshold is now density-aware (5dp everywhere), and the `FloatingDockCard` AWT hit-test shape no longer shrinks by the scale factor on Windows HiDPI.
  - **Cursor-anchored monitor flips mid-gesture**: Snap/clamp reference resolved from the live cursor position each event, so crossing monitors mid-drag changed thresholds under the pointer and end-of-drag clamps could yank the card back. Work area is now captured once at drag start anchored to the window's own content center (`TaskbarWorkAreaProvider.getWorkAreaForPoint`), re-targeting only if the released card fully left the gesture display.
  - **Stale restore + weak validation**: `collapsePanel` restored pre-expansion coordinates without bounds re-checks (monitor change while expanded could strand the card); restore is now re-clamped against the current display. `validateAndSnapToBounds` only tested the raw window origin point; it now validates that the full contracted content rect still intersects its display's work area before falling back to the default dock.
  - **Determinism/hardening**: Magnetic snap when BOTH edges of an axis fall inside the threshold now resolves to the nearest edge (previously the trailing check silently overwrote the leading one); drawer-to-drawer switches compute signed deltas from current content size instead of assuming contraction (Settings→Pairing etc.); the MouseInfo-fallback delta path applies sanity clamping instead of raw writes; `deferHideOnDragDrop` converts the JNA cursor point into dp space and no longer swallows `CancellationException`; removed the stale `- 800` comment rot and duplicated dimension tables in the controller.
- **[minor] Regression coverage**: New `DockCardPlacementRegressionTest` (source-of-truth parity across layers, window↔content round trips, nearest-edge snap conflicts, native↔dp conversion, drawer-switch restore validity, stranded-window recovery, drag-over-animation single-writer guarantee) and adversarial suite updated for the density-scaled deadzone.

## [10.1.5.0] - 2026-08-23
### Changed
- **[minor] FileExplorerPanel Decomposition (TECH DEBT-04)**: Split the 935-line god file into focused units with zero behavior change:
  - `FileExplorerPanel` is now a slim container that renders from the previously-orphaned, unit-tested `FileExplorerViewModel` (scoped via lifecycle `viewModel{}`), deleting ~180 lines of duplicated inline state/logic (SAF loading, debounce, displayed-files derivation, paired-phone detection).
  - New `ExplorerModels.kt` (mode enum + item model), `FileUiUtils.kt` (icons, colors, formatters, dangerous-launch guard, download dir), `FileGridItemCard.kt`, `PullProgressDock.kt`.
  - Public API preserved: `FileExplorerPanel`, `PullProgressDock`, `getDeXDownloadDirectory` signatures unchanged.

## [10.1.4.0] - 2026-08-23
### Fixed
- **[fix] Split-Brain Identity Unification**: Consolidated three diverged `AuthState` singletons into the canonical `com.dexstudios.dex.auth.AuthState`:
  - Added `incomingPairRequest` state to the canonical singleton so `MessageHandler` (writer) and `InboundPairingDialog` (reader) now observe the same object — previously the dialog collected a dead duplicate in the abandoned `com.dexstudios.dex.network` package and could miss inbound PIN prompts.
  - `ClientEngine.authToken`, `WebSocketEngine` token/trust lookups now read the real pairing-token store (`pairedTokens.value`); previously they read an always-empty duplicate map, silently breaking bearer-token auth on PC-initiated requests.
  - `ClientEngineTest` now seeds tokens through the canonical StateFlow API (`updateTokens`) with `@AfterTest` cleanup instead of mutating an orphaned duplicate.
- **[fix] Abandoned Package Tree Removal**: Deleted the unreferenced `com.dexstudios.dex.network` mirror tree (13 files across `core:data` and `core:network`: duplicate ProtocolDto/TokenCodec/PunchState/DeXPorts/HashUtils/TransferState/IDiscoveryService/IQuicClient/ClipboardSyncState/PlatformUtils/DesktopJmDnsService) after grep-proving zero consumers.
- **[fix] Stale Import Compile Hazard**: `SettingsPlatformHelper.desktop.kt` imported `com.dexstudios.dex.network.DeviceConfig`, which no longer exists anywhere; repointed to the canonical `com.dexstudios.dex.core.network.DeviceConfig`.
### Changed
- **[minor] HTTP Client Timeout Hardening**: The shared Ktor `HttpClient` now installs `HttpTimeout` with a 10s connect bound (no global request timeout by design — it streams multi-GB uploads). The manual discovery REST probe overrides per-request with a 3s fail-fast timeout, eliminating the unbounded-hang finding (PERF-01). The Google sign-in trigger in `SettingsPanel` now closes its client via `use {}` with a 5s request timeout instead of leaking an `HttpClient`.

## [10.1.3.0] - 2026-08-22
### Changed
- **[minor] Compose Desktop BubbleFluidity**: Ported the more performant `Modifier.Node` based `BubbleFluidity` implementation from the standalone Android DeX app to the Desktop Compose Multiplatform project (`core/designsystem`), replacing the legacy `composed` API version.

## [10.1.2.0] - 2026-08-19
### Fixed
- **[major] Comprehensive Edge Case Eradication (20 Scenarios)**: Implemented 4 architectural components to resolve 20 window focus and visibility edge cases:
  - **JNA Drag-and-Drop Shield**: Modifies the focus-loss guard to query the global mouse state (`User32.INSTANCE.GetAsyncKeyState`). Defers hiding when dragging external files into DeX, fixing the issue where clicking a file to drag it instantly dismissed the DeX window.
  - **Global Keyboard Hook (`GlobalShortcutService`)**: Binds `Win + Shift + D` using a low-level JNA keyboard hook (`WH_KEYBOARD_LL`) to universally toggle the DeX UI, and binds `Escape` to globally dismiss the window.
  - **Display Bounds Watcher**: Automatically snaps the window back to the primary desktop dock bounds upon `show()` if a monitor disconnect or resolution scaling change stranded it off-screen.
  - **System Power Resume Watcher**: Enhances the `WiggleToOpenService` with a 5000ms loop time-drift detector to auto-hide and reset the UI cleanly when the PC wakes up from sleep or a locked session.

## [10.1.1.0] - 2026-08-19
### Fixed
- **[patch] Tray Icon Focus-Loss Race Condition (Desktop)**: Fixed an issue where clicking the tray icon while the app had focus would cause the app to hide and immediately reappear. This was caused by the window losing focus (triggering an auto-hide) a fraction of a second before the tray click action (which toggled it back to visible). Added a 250ms debounce threshold linking focus loss to the tray click to cleanly suppress the race condition.

## [10.0.0.1] - 2026-08-18
### Fixed
- **[patch] Compose Canvas Transparent Area Click-Through**: Fixed an issue in the Compose Multiplatform desktop application where the large 1100x700 transparent canvas blocked mouse clicks intended for the desktop or applications behind it. Added a dynamic native AWT `java.awt.Window.setShape()` update triggered via `Modifier.onGloballyPositioned` on the `DockCardContent` to restrict the OS hit-test region precisely to the card's bounds, preserving the zero-flicker expansion architecture while enabling true click-through on all transparent areas.

## [10.0.0.0] - 2026-08-18
### Added
- **[major] Compose Multiplatform Migration (Phase 1-4.2)**: Successfully achieved 1:1 parity with the legacy WPF desktop application using Kotlin & Compose Multiplatform.
- **[major] Legacy Protocols Preserved**: Rebuilt the device discovery engine (UDP multicast on 28424/48424) and file transfer server (`DeXServer` on 48426/28425/48424) using Ktor 3, ensuring unbroken backwards compatibility with the existing Android app.
- **[major] System Integrations Parity**: Reimplemented Wiggle-to-Open and mixed-DPI multi-monitor drag scaling using JNA user32 hooks. Implemented seamless PC-to-Device and Device-to-PC clipboard sync.
- **[major] New Compose UI Layer**: Rewrote all UI components (MainMenuColumn, DeviceListPanel, TopActionsPanel, PinPairingPanel, DownloadDockToast, etc.) to Compose, matching WPF animations, shadow properties, and dynamic states exactly. Mock UI data was replaced with live engine state bindings.
## [9.2.1.0] - 2026-08-15
### Fixed
- **[patch] Active Device UI Binding**: Ensured that when a discovered device is successfully paired, it smoothly animates into the 'Your Devices' (Live Peers) list and is immediately and visually selected as the actively connected target. Manually clicking devices in this list now also correctly updates the active target binding behind the scenes.
- **[patch] UI Flicker & Telemetry Sink**: Stripped out hardcoded XAML `Loaded` event triggers in favor of PowerShell-driven selective animations. This eliminates the subtle list flicker and removes the UI-update suppression, allowing device telemetry (Battery %, Wi-Fi Signal) to seamlessly flow into the device list in real-time.
- **[patch] Offline Device Persistence & UI Indicators**: Trusted/paired devices are now retained in the UI list even when they drop off the local network (mDNS) and disconnect from the WebSocket. Such offline devices dynamically fade to a 50% opacity, switch to a hollow grey indicator ring, and replace their battery/Wi-Fi telemetry with an "Offline" label.

## [9.2.0.0] - 2026-08-14
### Changed
- **[major] Comprehensive Trust System & Edge Case Hardening**: Fully addressed 16 distinct pairing and trust edge cases to align with industry-standard P2P security architectures:
  - **Loopback & Malicious Unpair Protection**: Enforced strict `IPAddress.IsLoopback` checks on all control endpoints (e.g., `/local/unpair`) to block unauthenticated LAN exploits.
  - **IP Fallback Deprecation**: Fully purged IP-address fallbacks for authentication in `TrySendDexRequestAsync` and all TCP/HTTP endpoints. Trust now mandates Cryptographic UUID `Fingerprint` matching exclusively, resolving DHCP race conditions, same-IP spoofing, and Cloned App conflicts.
  - **Discovery Storm Cap (DoS)**: Implemented an LRU-style limit of 100 devices on both the Android `DiscoveryEngine` and PC `DiscoveryBackgroundService` to prevent OutOfMemory/CPU crashes during massive mDNS/UDP broadcast storms.
  - **Rate Limiting & Brute Force Prevention**: Added robust `ConcurrentDictionary`-backed rate limiting (5 attempts / 5 mins) to `PushPairPromptAsync` and WebSocket inbound `pair-request` to mitigate PIN guessing and DDoS attacks.
  - **WebSocket Teardown Sweep**: If the socket unexpectedly drops (Wi-Fi loss, background service kill), `PendingPairPins` are instantly cleared on the PC and UI prompts gracefully close.

## [9.1.1.12] - 2026-08-14
### Fixed
- **[patch] Shimmer Animation Limit & Error Fix**: Constrained the typing Shimmer sweep to trigger exactly 2 times and then settle, preventing endless distracting loops while the user considers their next digit. Also resolved a fatal assignment exception that prevented the UI from successfully flashing red and shaking when a rejected/invalid PIN state (`$dc = -1`) was broadcasted from the Android device.

## [9.1.1.11] - 2026-08-14
### Changed
- **[patch] Shimmer PIN & Success Animation**: Replaced the solid green typing border highlight with a subtle sliding gradient 'Shimmer' effect pulsing in the primary text color.
- The solid green border is now strictly reserved for a new 800ms 'Success' animation when the phone officially Accepts the pairing, creating a clear visual distinction between entering and accepted states.

## [9.1.1.10] - 2026-08-14

## [9.1.1.10] - 2026-08-14
### Changed
- **[patch] Shimmer PIN & Success Animation**: Replaced the solid green typing border highlight with a subtle sliding gradient 'Shimmer' effect pulsing in the primary text color.
- The solid green border is now strictly reserved for a new 800ms 'Success' animation when the phone officially Accepts the pairing, creating a clear visual distinction between entering and accepted states.

## [9.1.2.0] - 2026-08-14
### Fixed
- **[patch] UI Device Sorting**: Fixed an issue where newly paired devices did not appear at the top of the "My Devices" list (or did not visibly move). `Connect-Engine.ps1` now explicitly sorts discovered devices by their `lastSeen` timestamp descending before building the device lists so that actively pairing devices immediately jump to the top.

## [9.1.1.9] - 2026-08-14
### Changed
- **[minor] QUIC P2P Pull**: Added backend support in `WebSocketEndpoints.cs` to trigger `QuicP2PClient.ReceiveAsync` when receiving `quic-p2p-pull` websocket messages.
- **[patch] UI Text Update**: Added both Phone (`&#xE8EA;`) and PC (`&#xE7F4;`) Segoe Fluent device icons to the static PIN prompt: `"Enter This Pin On Your Phone <icon> or PC <icon>"`.

## [9.1.1.8] - 2026-08-14
### Changed
- **[patch] Static PIN Prompt**: Completely removed dynamic text swapping ("Waiting for PIN...", "Entering PIN...") and error text ("Incorrect PIN") during pairing. The text is now fully persistent and static: `"Enter This Pin On Your Phone/Pc "` with a Fluent Segoe Device icon (`&#xE8EA;`), matching the user's explicit UX request.

## [9.1.1.7] - 2026-08-14
### Fixed
- **[patch] PowerShell Emoji Parse Error**: Fixed a fatal launch crash in PowerShell 5.1 caused by a raw UTF-8 emoji (`📱`) breaking the AST parser. Replaced it with the `[char]::ConvertFromUtf32(0x1F4F1)` runtime equivalent.

## [9.1.1.6] - 2026-08-14
### Fixed
- **[patch] UI Text Restoration**: Restored the user's custom "Enter This Pin On Your Phone 📱" placeholder text and `SecondaryTextBrush` color that was accidentally overwritten by generic text during the error-state implementation.

## [9.1.1.5] - 2026-08-14
### Fixed
- **[patch] Shake Logic Fix**: Fixed a bug where the PC error shake animation would trigger endlessly because the `-1` state wasn't cleared correctly in the polling loop.

## [9.1.1.4] - 2026-08-14
### Changed
- **[patch] Shake Logic Simplification (/ponytail)**: Removed the over-engineered desktop-side time deduction. The Android app now explicitly sends a `-1` digit count via WebSocket when the local verification fails upon clicking "Confirm", guaranteeing the shake triggers precisely when intended without side effects.

## [9.1.1.3] - 2026-08-14
### Fixed
- **[patch] Shake Logic Fix**: Fixed a bug where the PC error shake animation wasn't triggering because the desktop app didn't correctly detect the Android app instantly resetting the digit count from 5 to 0.

## [9.1.1.2] - 2026-08-14
### Added
- **[minor] Error Shake Animation (Desktop)**: Introduced an iOS-style horizontal shake and red border flash for incorrect PIN entries on the Windows UI, providing instant and unmistakable negative visual feedback before clearing the panel.

## [9.1.1.1] - 2026-08-14
### Fixed
- **[patch] UI Freeze Fix**: Fixed a silent background crash caused by attempting to animate a frozen WPF `ScaleTransform` bound from the DataTemplate, which left the UI stuck on the first digit and "Waiting for the PIN to be entered on the phone...".

## [9.1.1.0] - 2026-08-14
### Changed
- **[patch] Smooth PIN Digit Animations**:
  - Replaced instant border color swapping with hardware-accelerated WPF `ColorAnimation` and `DoubleAnimation` scale pop (`1.15x`).
  - Optimized the polling loop to manipulate existing `Border` UI elements via `ItemContainerGenerator` instead of destroying and rebuilding the `ItemsSource` array, enabling slick, un-interrupted enter and backspace transitions.

## [9.1.0.0] - 2026-08-14
### Added
- **[minor] Real-Time Interactive PIN Digit Sync & Shimmer (Desktop + Mobile)**:
  - Added live keystroke telemetry: when digits are typed into `PinInputField` on the Android phone, `MessageHandler.sendPinDigitEntered` emits `pin-digit-entered` WebSocket frames in real time.
  - Added `PendingPairDigitCount` tracking in C# `LocalSendEndpoints.cs` and exposed `digitCount` via `/local/pair-status`.
  - Upgraded WPF desktop polling cadence to 250ms with dynamic `SecondaryBrush` border highlighting and reactive status text (`Entering PIN on phone (X/5)...` $\rightarrow$ `Verifying PIN...`) on `icPinDigits`.
  - Added unit test coverage for `sendPinDigitEntered` in `MessageHandlerTest.kt`.

## [9.0.0.0] - 2026-08-14
### Added
- **[major] Native HTTP/3 (QUIC) PC-to-PC Transfers & Android Cronet Zero-Copy Optimization**:
  - Eliminated the `thru.exe` external dependency and replaced it with native `System.Net.Http` HTTP/3 over Kestrel `MsQuic` for completely automatic PC-to-PC QUIC transfers via LocalSend mDNS discovery.
  - Eliminated intermediate heap `ByteArray` overhead on Android Cronet download paths by using NIO `WritableByteChannel` direct memory writes from `ContentResolver.openFileDescriptor`.
  - Removed `thru.exe` firewall rules and dropped the 40MB payload from the `.msix` package entirely.

## [8.8.6.0] - 2026-08-13
### Changed
- **[patch] Solid Non-Transparent UI Rendering & Glassmorphism Elimination**:
  - Converted all semi-translucent highlight, hover, and selection accent brushes across `DarkTheme.xaml` and `LightTheme.xaml` to 100% solid, fully opaque hex colors (`SecondaryHoverBrush`, `SecondarySelectedBrush`, `SecondarySelectedHoverBrush`, `SecondarySelectedBorderBrush`).
  - Disabled `DropShadowEffect` card shadows (`MainShadow` Opacity=0, BlurRadius=0) to remove blur and glassmorphism styling.
  - Re-packed, signed, and installed `CodeDeX.DeX 8.8.6.0` to local machine.

## [8.8.5.0] - 2026-08-13
### Fixed
- **[fix] Universal Dynamic WPF Element Cache & PIN CODE Pairing Fix**:
  - Re-engineered the WPF element resolution pipeline by implementing `[DeX.Wpf.ElementCache]` (compiled C# `IDictionary` provider) in [Connect-Engine.ps1](file:///w:/CodeDeX/DeX/MSIX_Source/bin/Connect-Engine.ps1).
  - Resolved an issue where clicking **"PIN CODE"** on a discovered device did nothing because `$qrCodeContent` evaluated to `$null` due to missing entry in static hashtable `$initElements`, triggering an unintended cancel/re-QR fallthrough.
  - Eliminated manual `$initElements` maintenance; element lookups via `$script:ce["name"]`, `$script:ce.name`, and `dxEl "name"` now dynamically resolve and cache controls on first touch with $O(1)$ case-insensitive lookup.
  - Resolved 15+ other potential `$null` element lookups across FileBrowser, Settings, and Pairing modules (`pinViewPanel`, `txtPinTimeout`, `menuViewsContainer`, `dockPullProgress`, `prgPullProgress`, `txtPullTitle`, `badgeAutoConnect`, `badgeDnd`).
  - Passed target device IP directly from active selection in [Bindings_Settings.ps1](file:///w:/CodeDeX/DeX/MSIX_Source/bin/Modules/Bindings_Settings.ps1) to `Start-PinPairing` for instant resolution.
  - Verified with `Connect-Engine.ps1 -SelfTest` on PowerShell 5.1 and full automated packaging pipeline.

## [8.8.4.0] - 2026-08-13
### Fixed
- **[fix] Comprehensive Process & Service Graceful Shutdown Architecture**:
  - Restored correct brace structure in mDNS timer loop and enforced UTF-8 BOM encoding across PowerShell modules to guarantee 100% AST parse fidelity.
  - Eliminated re-entrant shutdown recursion between `ApplicationExit`, `cleanExitBlock`, and `Invoke-ExitEngine` with dedicated re-entrancy flags.
  - Replaced abrupt `Environment.Exit(0)` with ASP.NET `IHostApplicationLifetime.StopApplication()` and in-process WPF `Application.Shutdown()` on `/local/shutdown`.
  - Added `/local/transfer-status` check on desktop exit with a modal prompt to prevent active file transfer data corruption.
  - Added UI crash watchdog (`_childPsProc.Exited`) in C# backend preventing ghost/zombie background processes if the PowerShell frontend crashes.
  - Implemented surgical ADB process filtering (`$_.MainModule.FileName -like "*$dexBinPath*"`) ensuring global/Android Studio ADB instances survive DeX exit.
  - Added automated Task Scheduler cleanup migration removing legacy `AutoConnectADB_Hotspot` task.
  - Added WebSocket disconnection broadcast (`server-shutdown`) and unregistering of `NetworkChange.NetworkAddressChanged`.
  - Verified across automated test harness with 100% passed validation gates and live process lifecycle tests.

## [8.8.3.0] - 2026-08-13
### Fixed
- **[fix] PowerShell Parser Recovery & Engine Initialization**:
  - Cleaned up orphaned code snippet leftovers on lines 49-59 in [EngineUtils.ps1](file:///w:/CodeDeX/DeX/MSIX_Source/bin/Modules/EngineUtils.ps1#L49-L59) caused by previous clipboard worker modularization.
  - Resolved `Unexpected token '}'` parser exception, restoring clean dot-sourcing of `EngineUtils.ps1` during engine boot.
  - Fixed `Write-Trace: The term 'Write-Trace' is not recognized` downstream errors across `Bindings_Tray.ps1` and `Bindings_Window.ps1` by ensuring `global:Write-Trace` is reliably parsed and registered.

## [8.8.2.0] - 2026-08-13
### Fixed
- **[fix] Clipboard Service Edge-Case Hardening & Pipeline Safety**:
  - Restored initial default `IsSyncEnabled = false` in `ClipboardService.cs` to match desktop toggle state before startup sync initialization.
  - Added explicit `-Sta` CLI flag to PowerShell child processes in `SetWindowsClipboardImageAsync` to guarantee STA apartment state for Win32 clipboard API calls across Windows PowerShell 5.1 and PowerShell 7.
  - Restored robust 2-second async pipeline wait handle & `.Stop()` termination sequence in `Stop-ClipboardSyncWorker` ([ClipboardManager.ps1](file:///w:/CodeDeX/DeX/MSIX_Source/bin/Modules/ClipboardManager.ps1)) to prevent runspace disposal thread blocks on app exit.

## [8.8.1.0] - 2026-08-13
### Refactored
- **[fix] Modularization & Centralization of Cross-Device Clipboard Engine**:
  - Implemented dedicated C# service `ClipboardService.cs` ([DeXShareTarget/Services/ClipboardService.cs](file:///w:/CodeDeX/DeX/DeXShareTarget/Services/ClipboardService.cs)) to centralize rich-media payload parsing, image decoding, loopback tracking, and STA Windows Clipboard injection.
  - Refactored `LocalSendEndpoints.Control.cs` to delegate all clipboard routes (`/api/dex/clipboard`, `/local/clipboard-push`, `/local/clipboard-sync`, `/local/clipboard-state`) into single-line service calls.
  - Created dedicated PowerShell module `ClipboardManager.ps1` ([MSIX_Source/bin/Modules/ClipboardManager.ps1](file:///w:/CodeDeX/DeX/MSIX_Source/bin/Modules/ClipboardManager.ps1)) encapsulating `Get-DeXClipboardContent`, `Set-DeXClipboardContent`, `Start-ClipboardSyncWorker`, and `Stop-ClipboardSyncWorker`.
  - Removed duplicate inline worker code from `EngineUtils.ps1` and dot-sourced `ClipboardManager.ps1` in `Connect-Engine.ps1`.

## [8.8.0.0] - 2026-08-13
### Added
- **[minor] Rich-Media Cross-Device Shared Clipboard (Images & File Blobs)**:
  - Enhanced `Start-ClipboardSyncWorker` in `EngineUtils.ps1` to detect Windows Clipboard images (`System.Windows.Forms.Clipboard.ContainsImage()`), convert them to Base64 PNG payloads, and compute SHA256 content hashes for loopback prevention.
  - Upgraded `/api/dex/clipboard` and `/local/clipboard-push` endpoints in `LocalSendEndpoints.Control.cs` to ingest structured JSON payloads (`image/png`, `image/jpeg`).
  - Added native Windows Clipboard image injection (`[System.Windows.Forms.Clipboard]::SetImage`), allowing instant `Ctrl+V` pasting of copied Android images directly into Photoshop, Word, Paint, Discord, or web browsers.

## [8.7.1.0] - 2026-08-13
### Fixed
- **[fix] SpatialListItem ControlTemplate Click Hit-Test Resolution**:
  - Stabilized `TranslateTransform.X` displacement during `PreviewMouseDown` in `SpatialListItem` control template (`AppStyles.xaml`), preventing WPF from invalidating mouse capture and dropping physical mouse clicks on Settings panel buttons.
  - Set `ScrollViewer` `PanningMode="None"` in `MainWindow.xaml` to prevent Windows mouse/touch manipulation from swallowing button click events inside the settings container.

## [8.8.0.0] - 2026-08-13
### Added
- **[minor] Modern Aesthetic ContextMenu UI/UX Redesign**:
  - Implemented implicit global WPF `ContextMenu`, `MenuItem`, and `Separator` design system styles in `AppStyles.xaml`.
  - Added heavy rounded corners (`CornerRadius="16"` on menu container, `CornerRadius="10"` on menu items).
  - Integrated smooth entrance scale (`0.93` -> `1.0`), fade (`0` -> `1.0`), and slide (-4px -> 0px) storyboard animations (`0.18s` `CubicEase` `EaseOut`).
  - Added micro-interaction hover shift transitions (`TranslateX` 2px) and background highlights on `MenuItem` hover (`SecondaryHoverBrush`) and press (`SecondarySelectedBrush`).
  - Refactored `MainWindow.xaml` context menus (`TransferContextMenu`, `icUdpPeers`, `RadioButton`) to consume implicit global styles.
  - Eliminated hardcoded hex colors (replaced `#FF6B6B` with `{DynamicResource DangerBrush}`), gradients, and glows.

## [8.7.0.0] - 2026-08-13
### Added
- **[minor] Settings Persistence & Windows Registry Sync Module**:
  - Implemented `SettingsManager.ps1` to serialize user preferences (`CurrentTheme`, `AppThemeMode`, `DndEnabled`, `AutoConnect`, `WiggleEnabled`, `DownloadPath`) to `%LOCALAPPDATA%\DeX\settings.json`.
  - Added real-time mirror sync to Windows Registry (`HKCU:\SOFTWARE\CodeDeX\DeX`).
  - Integrated `Apply-DeXSettingsToUI` into `Connect-Engine.ps1` to automatically restore all visual badges, toggle switches, and theme preferences at application startup.
- **[fix] QR View Switch Null Property Exception**:
  - Added `'txtPinSubtitle'` to `$initElements` in `Connect-Engine.ps1` and added safe null-guards to `Bindings_Settings.ps1`, eliminating runtime property exceptions when returning to QR view.

## [8.6.7.0] - 2026-08-12
### Fixed
- **[fix] PowerShell UI Toast & Copy IP Animation Closure Scoping**:
  - Bound `.GetNewClosure()` and added `$null` checks to `$fadeOut.Add_Completed` in `UIComponents.ps1` and `$timer.Add_Tick` in `Bindings_Settings.ps1`, preventing `$null` variable dereference exceptions on dispatcher callback execution.
- **[fix] Resilient MSIX Packaging Build Lock Recovery**:
  - Enhanced `PackMSIX.ps1` to gracefully handle locked static dependency DLLs during packaging when background engine instances are active.
- **[fix] Mobile Hotspot & Ephemeral Socket Discovery Resilience**:
  - Ensured DiscoveryBackgroundService.cs maintains active UDP packet listening (canReceiveMain = true) when falling back to ephemeral sockets.
  - Added Hotspot gateway unicast delivery for UDP discovery datagrams over Android Mobile Hotspot networks.

## [8.6.6.0] - 2026-08-12
### Fixed
- **[fix] 60-Scenario Discovery Matrix Resilience**: 
  - Wrapped mDNS service start (mdns.Start()) in a 	ry-catch block inside DiscoveryBackgroundService.cs so mDNS port 5353 socket locks (e.g. Apple Bonjour / iTunes / Avahi) do not halt UDP discovery.
  - Updated TryPort in LocalSendServer.cs to test IPAddress.Any instead of IPAddress.Loopback, preventing startup crashes when TCP port 48424 is bound on external interfaces.
  - Expanded /api/localsend/v2/info endpoint (LocalSendEndpoints.Share.cs) to return the full RegisterDto JSON payload.
  - Upgraded Android sendManualDiscovery() (DiscoveryEngine.kt) to fire dual-port UDP probes (48424 + dynamic port) and execute an HTTP REST GET probe fallback to /api/localsend/v2/info, guaranteeing instant device discovery on AP-isolated Wi-Fi and strict corporate networks.
## [8.6.5.0] - 2026-08-12
### Added
- **[minor] Multi-Adapter QR Code Payload**: Rewrote the pairing QR code generator to encode every active IPv4 address on the PC into a single JSON-like query payload (?ips=...). Android devices scanning the code will now extract all available IPs and fire discovery probes concurrently to all of them. This permanently solves the edge case where the QR code picks an unreachable IP (e.g. VirtualBox/Hyper-V/VPN) over the valid Wi-Fi IP, ensuring immediate pairing resilience regardless of active network adapters.
## [8.6.4.0] - 2026-08-12
### Fixed
- **[fix] Resilient UDP Discovery Binding**: Made the primary UDP socket binding resilient against OS-level hypervisor port locks (e.g., WinNAT AccessDenied/AddressAlreadyInUse exceptions). DiscoveryBackgroundService now cleanly catches native socket exceptions and falls back to a random ephemeral port for broadcasting outbound UDP advertisements, ensuring the mDNS and legacy port listeners remain perfectly functional instead of crashing the entire background discovery thread.
## [8.6.3.0] - 2026-08-12
### Fixed
- **[fix] Bulletproof Discovery on Mobile Hotspot & Public Networks**: 
  - Unified UDP multicast discovery port across both platforms (`28424` -> `48424` in `DeXConstants.cs`) to eliminate port mismatch and enable direct hotspot gateway unicast resolution.
  - Implemented prefer-fixed-port-then-fallback logic in `LocalSendServer.cs` (`TryPort(48424)`), resolving `SocketTimeoutException` on dynamic ephemeral ports and ensuring the Android default port assumption holds true for 99% of deployments.
  - Enhanced Android QR code scanner (`MainScreen.kt`) to extract the exact dynamic port from the URL payload and inject it into `sendManualDiscovery()`, handling the rare 1% occupied-port scenario.
  - Deployed a permanent, zero-cost legacy UDP listener on port `28424` (`DiscoveryBackgroundService.cs`) to guarantee backwards compatibility with older Android APKs during fleet transition.
  - Added a silent startup diagnostic (`CheckFirewallAccess()`) to verify discovery port binding against Windows Public network profile firewall restrictions.

## [8.6.2.0] - 2026-08-12
### Fixed
- **[fix] Dynamic Storyboard Children Pruning in `TrayUIHandlers`**: Replaced fixed array index loop (`15, 14... 7`) with a dynamic bounds-checked reverse loop (`for ($i = $sb.Children.Count - 1; $i -ge 7; $i--)`). Eliminates `ArgumentOutOfRangeException: Specified argument was out of the range of valid values` when swapping panels on storyboards with fewer than 16 elements (such as `ExpandSettings`).
### Added
- **[minor] Automated AST Argument Guard in `Validate-Build.ps1`**: Integrated Section 10 AST static analysis gate into the 18-gate pre-flight build check. Automatically scans all module scripts (`*.ps1`, `*.psm1`) for unparenthesized type accelerators in parameter argument mode, preventing argument parsing regressions from entering production builds.

## [8.6.1.0] - 2026-08-12
### Fixed
- **[fix] PowerShell Argument Mode Evaluation in `Bindings_Core`**: Enclosed `[bool]$this.IsChecked` in parentheses `([bool]$this.IsChecked)` when invoking `Set-DndMode -Enable`. Resolves PowerShell argument mode parsing error (`Cannot convert value "System.String" to type "System.Boolean"`) caused by unparenthesized string interpolation `[bool]@{IsChecked=True}.IsChecked`.

## [8.6.0.0] - 2026-08-12
### Added
- **[minor] 7-Branch Security & Capability Matrix (`LocalSendEndpoints`)**: Enforced pairing authorization on `/api/dex/wallpaper` and `/api/localsend/v2/wallpaper` endpoints. Unpaired devices are denied live 480p desktop wallpaper access (returning HTTP 401) and display default fortress artwork.
- **[minor] Paired Telemetry & WebSocket Push Scoping (`WebSocketConnectionManager`)**: Restricted live WebSocket event broadcasts (`wallpaper-updated`, `telemetry-updated`) strictly to verified paired sockets (`requireVerified: true`). Unpaired device cards render standard `"Nearby"` tags, unlocking real PC battery percentage, AC charging bolt icons (`BatteryCharging`), and Wi-Fi band tags ONLY upon successful PIN pairing. Enabled WAN/cellular wallpaper streaming for paired devices.
- **[minor] Active Transfer UI Progress Reveal on Exit**: Integrated active file transfer detection (`$script:activePulls` / `$script:mirrorProc`) into the 'Exit Engine' click workflow. Automatically restores window focus, expands the File Explorer panel, reveals `dockPullProgress`, and highlights real-time progress before allowing a confirmation exit.
- **[minor] Surgical ADB Process Cleanup Scoping**: Updated `Invoke-ExitEngine` to inspect process `MainModule.FileName` on `adb.exe` instances, exclusively terminating ADB processes running from DeX's own binary directory while preserving external Android Studio and CLI ADB daemons.
- **[minor] Session State Snapshot Persistence (`Save-EngineState` / `Restore-EngineState`)**: Implemented registry-backed session state snapshots (`HKCU:\Software\DeX`) saving active directory paths (`LastFolder`) and desktop window coordinates (`WindowLeft`, `WindowTop`) for instant context recovery on next launch.
- **[minor] Non-Blocking WPF Exit Fade-Out**: Added a 150ms WPF DoubleAnimation opacity fade-out sequence to `$script:wpfWindow` upon exit before triggering background process and runspace teardown.

## [8.5.0.0] - 2026-08-12

### Added
- **[minor] Adaptive Chunked Range Resuming (`VStream-AutoResume`)**: Implemented `/api/localsend/v2/vstream-progress` and `Range: bytes={offset}-` HTTP header seeking in `LocalSendEndpoints.Share.cs`. Automatically detects partially transferred byte offsets after network interruptions and resumes streaming directly from the last received byte, guaranteeing 100% SHA256 byte-hash integrity without restarting folder transfers from scratch.
- **[minor] DeX-VStream Virtual Directory Manifest Streaming Protocol**: Implemented high-speed virtual directory manifest streaming (`DeX-VStream`) inspired by Blip architecture. Replaced legacy per-file HTTP POST handshakes with a single continuous manifest stream (`vstream-prepare` and `vstream-data`), preserving relative folder trees directly on destination disks without pre-zipping or extra temporary storage overhead.
- **[minor] C# PC Engine & Android Integration**: Added `VStreamManifestDto` models, registered `/api/localsend/v2/vstream-prepare` and `/api/localsend/v2/vstream-data` endpoints in `LocalSendEndpoints.Share.cs`, added `HostAndPushVStreamAsync` in `RelayService.cs`, updated `TransferWindow.cs`, and added Kotlin `VStreamPrepareRequestDto` and `handleVStreamPrepare` in `MessageHandler.kt`.
- **[minor] Live Windows PC Battery & Wi-Fi Telemetry Synchronization (`PcTelemetryService`)**: Implemented `PcTelemetryService` in `DeXShareTarget` using Win32 `GetSystemPowerStatus` and `NetworkInterface` APIs with a 2-second in-memory TTL cache to query live Windows battery percentage (0–100%), AC power charging status, and Wi-Fi band (`5GHz`, `2.4GHz`, `6GHz`, or `LAN`).
- **[minor] Android Card Telemetry Integration (`DeviceListItem`)**: Extended `RegisterDto` on PC and Android to transport live power and network telemetry. Replaced simulated random battery placeholders in Android's `DeviceListItem` card UI with real PC battery percentages, AC charging bolt icons (`BatteryCharging`), and actual Wi-Fi band tags.

## [8.4.0.0] - 2026-08-12
### Added
- **[minor] Live Debounced WebSocket Wallpaper Watcher (`WallpaperWatcherService`)**: Created a background file monitor on Windows using `FileSystemWatcher` targeting `TranscodedWallpaper` changes with 1-second debouncing and a 500ms post-write buffer safeguard. Broadcasts `wallpaper-updated` WebSocket messages to paired mobile devices when the desktop wallpaper changes.
- **[minor] Mobile Lifecycle & ETag Invalidation (`WallpaperState`)**: Created `WallpaperState` in the Android app to collect WebSocket `wallpaper-updated` signals and invalidate local image keys (`?rev=<revision>`). Triggers smooth Coil crossfade transitions to the new 480p desktop wallpaper in real time.

## [8.3.1.0] - 2026-08-12
### Fixed
- **[fix] Phase 2 Edge Case Optimizations & PoC Suite**: Implemented Windows environment path variable expansion (`%USERPROFILE%`, `%SystemRoot%`) for active wallpaper candidate paths. Added HTTP `ETag` generation (`W/"<ticks>-<size>"`) and HTTP `304 Not Modified` validation to `/api/dex/wallpaper` endpoints. Protected Large Object Heap (LOH) RAM allocations when processing 4K/8K images. Wrapped WPF bitmap decoding in isolated `FileFormatException`/`COMException` WIC exception guards for Windows 11 HDR image safety. Bracketed IPv6 host URLs (`[fe80::1]`) in Android `DeviceListItem` to prevent OkHttp URL parser crashes.

## [8.3.0.0] - 2026-08-12
### Changed
- **[minor] Replaced 'Connect ADB' Quick Action with 'Do Not Disturb' (`btnQADnd`)**: Replaced the legacy `btnQAConnect` button in the spatial menu quick action bar with a native Do Not Disturb toggle (`btnQADnd`).
- **[minor] Synchronized DND State Management**: Created `Set-DndMode` in `Bindings_Settings.ps1` to keep both the spatial menu quick action toggle and the Settings panel badge in 100% two-way sync, firing toast notifications and updating the local engine `/local/dnd` endpoint on toggle.

## [8.2.0.0] - 2026-08-12
### Changed
- **[minor] Decouple ADB from Core Architecture**: Completely removed ADB as a mandatory dependency for ordinary consumers. ADB is no longer started at launch, polled in the background (`adb devices -l` / `adb mdns services`), or used as a clipboard broadcast fallback. Primary device discovery and status indicators now rely strictly on DeX's native C# network engine (WebSockets/mDNS/UDP).
- **[minor] Developer Tools & On-Demand ADB Provisioning**: Reframed ADB into an optional power-user utility under a dedicated "Developer Tools" section in Settings and device context menus (`Developer: Connect ADB`). Unbundled `adb.exe` from mandatory startup and implemented dynamic background downloading of official Google platform-tools `adb.exe` on demand when power-user features are accessed.

## [8.1.0.0] - 2026-08-12
### Added
- **[minor] Live 480p Windows PC Wallpaper Streaming to Android Cards**: Replaced static placeholder drawables on Android device cards with real-time PC Windows desktop wallpaper streaming.
- **[minor] Windows Wallpaper Extractor (`WallpaperService`)**: Created a high-performance wallpaper extraction service in `DeXShareTarget` that reads active desktop wallpaper from Windows Shell (`%APPDATA%\Microsoft\Windows\Themes\TranscodedWallpaper`) with non-exclusive `FileShare.ReadWrite` streams, multi-tier fallbacks (Win32 `SPI_GETDESKWALLPAPER`, Registry `HKCU\Control Panel\Desktop\Wallpaper`, and cached theme files), and auto-detects magic bytes (`JPEG`/`PNG`).
- **[minor] 480p Ultra-Lightweight Downscaling**: Downscales high-res 4K/8K PC wallpapers to 480p JPEG (~120KB) in memory using WPF's `TransformedBitmap` and `JpegBitmapEncoder`, eliminating Wi-Fi latency and memory overhead.
- **[minor] Endpoint & Android Integration**: Added `/api/dex/wallpaper` and `/api/localsend/v2/wallpaper` endpoints with 5-second server-side TTL caching and HTTP `Cache-Control`. Updated Android `DeviceListItem` and `AsyncImage` with Coil `crossfade` and `placeholder`/`error` fallbacks. Enabled local subnet cleartext permits in `network_security_config.xml`.

## [8.0.4.0] - 2026-08-12
### Fixed
- **[fix] ADB Connection Freeze**: Resolved a severe 30-second UI freeze when connecting ADB. The issue was caused by a known Windows `WinNAT` bug (triggered by Hyper-V/WSL) silently hijacking the `44000-48999` port range, instantly crashing the isolated ADB daemon on port 48427. Fixed by dynamically allocating the ADB daemon port (`Get-FreePort`) at startup, completely eliminating port collisions.
- **[fix] Port Range Shift**: Shifted the remaining static ports (`DiscoveryPort` and `LocalApiPort`) down to the safe `28xxx` block (`28424`, `28425`) to permanently evade the Windows dynamic port exclusion blast radius.
- **[fix] ADB Fast TCP Ping**: Restored the Fast TCP Ping timeout to a highly aggressive `400ms` and removed the 15-second fallback ADB daemon restart block to ensure instant failure feedback.

## [8.0.1.0] - 2026-08-12
### Fixed
- **[fix] UPnP and PC mDNS Dynamic Port Omissions**: Added UPnP IGD port mapping logic for the newly dynamic `TcpFallbackPort` to ensure WAN connections continue to work even when QUIC is blocked. Updated `RelayService.cs` to correctly pass the `quicPort` and `tcpFallbackPort` properties inside the `prepare-upload` WebSocket payload by using the `RegisterDto` instead of an anonymous object, fixing a bug where Android clients would fall back to static ports during PC-to-Android transfers. Additionally, patched the PC's mDNS `DiscoveryBackgroundService` to correctly parse `quicPort` and `tcpFallbackPort` from TXT records when discovering other PCs.

## [8.0.0.0] - 2026-08-11
### Changed
- **[major] Dynamic Port Allocation & ADB Isolation**: Completely resolved port collisions for multi-instance Fast User Switching. The C# background server now dynamically allocates its HTTPS and QUIC ports at startup and updates Android peers via UDP Multicast and WebSocket broadcasts. Android app logic (including UDP Discovery, WebSocket Service, and UPnP WAN handling) was overhauled to read, persist, and utilize these dynamic PC ports natively. Additionally, the internal ADB daemon is now securely isolated to port `48427` to prevent conflicts with Android Studio and other developer tools.
- **[fix] Dynamic Port Edge Cases (Android)**: Patched `UdpMulticastManager` and `DiscoveryEngine` to properly deserialize and construct `RegisterDto` with the newly assigned dynamic QUIC and TCP Fallback ports from the UDP payload. Updated `WebSocketClientService.wanTarget()` to dynamically route WAN connections to the persisted `PcMemory.port` rather than hardcoding the fallback constant, ensuring seamless compatibility with UPnP dynamic port forwarding.

## [7.9.13.0] - 2026-08-11
### Fixed
- **[fix] Menu content shrinks abruptly during contraction**: Fixed a 66px gap appearing at the top of the menu during contraction. The issue occurred because a DataTrigger instantly snapped the container's MaxHeight back to 352px the moment the inner panels (FileExplorer/Settings) started fading out, while the main border was still animating its height. Removed the DataTriggers and integrated synchronized `MaxHeight` double animations directly into the `ExpandMenu` and `ContractMenu` storyboards.

## [7.9.12.0] - 2026-08-11
### Fixed
- **[fix] Close button disappears after first use in Expand Menu**: Fixed an issue where the `btnCloseMenu` button would remain permanently shrunk (0 width/margin) after the first menu contraction. Added explicit zero-duration reset animations in the `ExpandMenu` storyboard to restore its width and margin whenever the menu expands.

## [7.9.11.0] - 2026-08-11
### Changed
- **[minor] Removed legacy ADB connections from UI device clicks**: Left-clicking a device now exclusively interacts with the WebSocket/File Explorer subsystem. ADB connections are now strictly opt-in via a new dynamic "Connect ADB" / "Disconnect ADB" context menu item.

## [7.9.10.0] - 2026-08-11
### Fixed
- **[fix] Desktop UI freezes when clicking a paired device**: Fixed a severe UI freeze caused by `Invoke-AdbConnect` being run synchronously on the WPF dispatcher thread when tapping a device. The connection sequence (TCP ping, `adb start-server`, and `adb connect`) has been moved to an asynchronous background job, keeping the spatial menu responsive even when the ADB daemon or the target device hangs.

## [7.9.6.0] - 2026-08-11
### Changed
- **[minor] Moved extended nearby users**: The extended nearby users dummies (Akua Donkor, Kwame Asante, Ama Serwaa) have been moved into the main 'My Devices' list and the 'Extended nearby users' section/animations have been entirely removed.

## [7.9.5.0] - 2026-08-11
### Fixed
- **[fix] Tofu box characters in device list SubText (Desktop)**: Fixed an issue where the device model and battery percentages were rendering as missing glyph boxes ("tofu"). The XAML `FontFamily` declaration order in the UI incorrectly prioritized icon fonts (`Segoe Fluent Icons`) ahead of the standard `Segoe UI`, breaking WPF's character-by-character fallback for standard text.

## [7.9.4.0] - 2026-08-11
### Fixed
- **[fix] QR Code UI left clipping on outbound pairing (Desktop)**: Fixed an issue where the QR code was shifted to the left and clipped out of bounds upon opening the pairing panel. The `qrContentTrans` X translation is now explicitly reset to 0 (and `pinContentTrans` to 140) whenever the QR view initializes.

## [7.9.3.0] - 2026-08-11
### Fixed
- **[fix] Click-outside no longer hides the spatial menu after a pairing (Desktop)**: Once any pairing session had run, the window could never be dismissed by clicking outside in the contracted state. The stopped `pairWaitTimer` (never nulled on completion/cancellation) made the Deactivated guard's truthy check permanently block the hide. The guard now only keeps the window while the poll timer is actually running, and the timer is nulled when pairing state is cleared.

## [7.9.2.0] - 2026-08-11
### Fixed
- **[fix] PIN UI 164px gap on inbound request (Desktop)**: Fixed an issue where the PIN code content was offset to the right by 164px during the initial slide-in animation. The `pinContentTrans` X translation (initialized to 140 for switch animations) is now properly reset to 0 when the pairing panel first appears.

## [7.9.1.0] - 2026-08-11
### Fixed
- **[fix] Logo background color (Desktop)**: Changed the Start Menu and App List logo background color for DeX from transparent to black.

## [7.7.0.0] - 2026-08-11
### Fixed
- **[fix] QR code not appearing on discovered-device click (Desktop)**: `Show-QrCode` used a `[System.Action]` + `BeginInvoke` delegate that throws under Windows PowerShell 5.1 ("The object must be a runtime Reflection object."), aborting the pairing slide-in; the fetch also used `Invoke-RestMethod`, which decodes `image/png` to a String so the byte[] check never matched. The QR PNG is now fetched in a background job via `HttpWebRequest` (raw bytes) and applied on the UI thread.
- **[fix] PIN / QR / Cancel switching edge cases (Desktop)**: Escape now cancels the pairing (was a swallowed no-op); "QR CODE" back-switch uses `pair-cancel` instead of `unpair`; the PIN countdown actually expires (was stuck on "Expires in 0s"); stale poll ticks and in-flight pair requests can no longer resurrect over a newer session; duplicate "Request PIN" clicks are guarded; the idle QR phase auto-expires after 60s; switching devices cancels the previous session; stale QR bitmaps are cleared.
- **[fix] Cancel no longer revokes trust (Desktop)**: `/local/pair-cancel` no longer removes the device from the trusted list — cancelling a re-pair (or it timing out) keeps existing trust intact. Explicit revocation is still `/local/unpair` ("Forget Device") or a phone-initiated unpair.
- **[fix] Pairing token saved only on acceptance**: `PushPairPromptAsync` no longer persists the pairing token upfront, which could clobber a trusted device's valid token on a re-pair that was then cancelled — silently de-trusting it. The token is stored on the pending attempt and persisted in the `pair-response` accepted path.
- **[fix] Android PIN dialog shows the expiry countdown**: mirrors the PC's 60s window, driven by the prompt's actual deadline (so a dialog opened late from a notification shows the true remaining time), turns red at ≤10s, and auto-dismisses at zero.
- **[fix] Android "Connect" now pairs with the tapped PC**: the phone previously failed silently when the tapped PC differed from the auto-connected target; it now connects to the tapped PC first, then sends the pair request (with a 6s cap).
- **[fix] PC cancel dismisses the phone's PIN dialog immediately**: the PC pushes a `pair-cancelled` message over the WebSocket instead of letting the phone count down its own 60s.
- **[fix] Pairing state keyed by fingerprint instead of IP**: pending-pair and pair-status are no longer broken by a phone IP change mid-pairing (DHCP), and phones behind the same NAT cannot collide.
### Hardening
- **[fix] Certificate lifecycle (Desktop)**: server certificates are validated with the exact TLS API Kestrel uses (a keyless/corrupt PFX is regenerated instead of crashing startup), persisted atomically, fall back to self-signed if the embedded root CA is unavailable, renew live on public/LAN IP changes via a per-connection selector, and log lifecycle events to `%APPDATA%\DeX\cert.log`.

## [7.6.0.0] - 2026-08-11
### Added
- **[minor] Dynamic Island UI/UX Upgrade (Android)**: Rebuilt the top navigation bar into an iOS-style Liquid Glass Dynamic Island. Features smooth cross-fading avatars, bubble fluidity physics on the brand logo, and a full-screen 85% dim overlay that natively covers the system status bar and bottom navbars.
- **[minor] Glass Transfer Overlay**: Upgraded the file `TransferProgressOverlay` to utilize the native `LiquidGlassPanel` with backdrop sampling, removing flat material surfaces for a completely cohesive glassmorphism aesthetic.
- **[minor] UX Refinements**: Removed the exposed sign-out button from the expanded profile island to align with standard UX best practices, converting the island into a clean profile status pill.

## [7.5.2.15] - 2026-08-10
### Fixed
- **[fix] Missing Pairing UI Transitions (Desktop)**: Fixed a regression where closing the PIN or QR pairing screen caused the main "Discovered Devices" spatial menu content to permanently disappear. Restored the missing `SlideOutPinAnim`, `SlideInPinAnim`, and `Switch` storyboards in XAML so the menus reliably slide and crossfade back into view.

## [7.4.2.14] - 2026-08-10
### Added
- **[minor] PIN screen UI/UX redesign (Desktop)**: Revamped the Pairing PIN screen to use OTP-style segmented digit boxes, a pulsing dot for the "Waiting for acceptance" status, and a modern "Expires in (X)s" text display replacing the old flat progress bar.

## [7.4.2.13] - 2026-08-10
### Fixed
- **[fix] Button alignment and padding (Desktop)**: Corrected the alignment of the text inside the QR Code/Request PIN button when the icon is hidden, and added standard horizontal padding to `AnimatedActionBtn` so text doesn't touch the edges of the button.

## [7.4.2.12] - 2026-08-10
### Fixed
- **[fix] Spatial menu layout deformation (Desktop)**: The spatial menu content panel is now hidden with `Visibility.Hidden` instead of `Visibility.Collapsed` when opening the QR Code or PIN screens. This preserves the layout constraints and prevents the main container from abruptly shrinking and compacting the UI.
### Added
- **[minor] Pairing Request micro-animations (Desktop)**: Added subtle scale-in animations (95% to 100%) for both the QR Code and PIN displays when transitioning between them or opening the screens, providing a more physical and polished feel without relying on heavy gradients or glow effects.

## [7.0.0.0] - 2026-08-09
### Added
- **[minor] iOS-style navigation transitions (Android)**: Centralized motion language (`NavigationTransitions.kt`) — tab switches crossfade with a subtle scale, push/pop slides (400ms/350ms with UIKit cubic-bezier curves, 1/3 parallax, 96% scale, 70% dim) are wired for future detail screens. Tabs are siblings on one `AnimatedContent` (no back-stack traversal), and each tab's UI state (scroll position) survives switching via `SaveableStateHolder`.
- **[minor] File Explorer drill-down push/pop (Desktop)**: Entering/leaving folders now animates with the same iOS curves (`KeySpline`-driven), with a snapshot layer for the outgoing listing; Transfer History ↔ Phone Folders mode toggle crossfades.
- **[minor] Cross-platform auto sign-in removed**: The phone's Google sign-in no longer propagates to the PC (`set-email` handler and `pushIdentityToPc` removed on both sides). Each platform signs in manually — the PC profile only ever shows the PC's own account.
### Fixed
- **[fix] Spatial menu lag (Desktop)**: Wiggle detector timer corrected from 20ms to the intended 50ms sampling (removes constant 50Hz UI-thread load that fought PopIn/Expand tweens).
- **[fix] Startup freeze (Desktop)**: Google profile fetch + startup retry moved off the UI thread (was up to 42s of blocked window); profile/sign-out/sign-in clicks are non-blocking; sign-out POST hardened with a 5s timeout.
- **[fix] Avatar/settings load chain hardening (Desktop)**: All 12 unguarded `FindName(...).Add_Click()` call sites across the binding chain now null-guarded — a missing button can no longer abort module load and silently kill the avatar → settings wiring.

## [1.1.0.0] - 2026-08-08
### Added
- **[minor] Trusted Devices Manager**: In-layout dialog with unpairing support (`DeviceManager.removePairedFingerprint`).
- **[minor] Manage Shared Folders**: In-layout dialog with SAF access revocation support (`SafStorage.removeGrantedFolder`).
- **[minor] Connection Handshake & Untrusted Device Pairing**: Interactive pairing flow (`ClientEngine.registerDevice`, Compose `SnapshotStateSet` reactivity for `AuthState.pairedFingerprints`, double-tap race condition prevention).
- **[patch] Localized Resources**: Added localized Toast feedback resources in `strings.xml`.
- **[minor] Unit Test Suite**: Comprehensive test suite (16/16 tests passing across `DeviceManagerTest`, `SafStorageTest`, `MainScreenViewModelTest`).

### [patch] UI Font Color Fix (v6.6.58.0)
- **[fix]** Set the foreground of the 'Request PIN' / 'QR CODE' button to Black as requested by the user, overriding the default secondary text brush.

- **[fix]** Replaced `HttpClientHandler` with `SocketsHttpHandler` in `LocalSendEndpoints.cs` and `TransferWindow.cs` to accurately enforce HTTP/1.1 ALPN negotiation and resolve silent TLS handshake crashes with the Android server.

### [patch] HTTP/2 ALPN Pairing Fix (v6.6.56.0)
- **[fix]** Forced HTTP/1.1 for outbound pairing requests in the C# `LocalSendEndpoints.cs` to prevent Ktor Netty on Android from crashing during ALPN negotiation when attempting to use HTTP/2.
### [patch] Android Plurals & Dependency Hardening (v6.6.55.0)
- **[patch]** Bumped Gradle wrapper to 9.7.0 and consolidated dependency versions in `libs.versions.toml`. Separated BouncyCastle `bcpkix-jdk18on` and `bcprov-jdk18on` versions to correctly pull the latest artifacts and resolve Gradle configuration failures.
- **[patch]** Fixed duplicate `META-INF/LICENSE.md` build failure caused by BouncyCastle by adding a `packaging` block exclusion in `app/build.gradle.kts`.
- **[fix]** Converted static `strings.xml` strings containing quantities to native `<plurals>` resources (`toast_sending_files`, `notif_incoming_desc`, `uploading_progress`) and integrated `pluralStringResource` directly into Compose UI to resolve Android lint warnings.
- **[fix]** Refactored redundant null-checks across Ktor network modules (`DeviceApi.kt`, `FileTransferApi.kt`) and switched obsolete `Uri.parse()` to Kotlin's robust `.toUri()` extension function across the app.
- **[fix]** Suppressed intentional `TrustAllX509TrustManager` warnings in `ClientEngine.kt` as local P2P TLS connections rely on self-signed certificates over the LAN.
- **[fix]** Removed obsolete `SDK_INT` version checks in WorkManager notification builders now that `minSdk` enforces API 26+ minimums.
- **[fix]** Cleaned up unused resources and layout XMLs (`backup_rules.xml`, `data_extraction_rules.xml`) flagged by the linter.
### [patch] PC-Initiated Pairing Overhaul (v6.6.54.0)
- **[fix]** Removed redundant UDP multicast discovery loop from the Android app, establishing a strict "PC-discovers-Android" architecture for better reliability and lower battery usage.
- **[fix]** Fixed a bug on the PC side where clicking a discovered device in the UI would fail to initiate pairing due to an improperly scoped click handler.
- **[fix]** Aligned pairing timeout on both PC and Android to 60 seconds (with UI countdown animation) to prevent phantom paired states.
- **[minor]** Modified Windows app pairing UI to show the QR code initially instead of the PIN when connecting to a newly discovered device. This streamlines the flow for users wanting to quickly scan the QR code to connect.
### [major] Play-Store-Compliant SAF Storage + Trust Overhaul (v6.5.0.0)
- **[major]** Removed `MANAGE_EXTERNAL_STORAGE` from Android — DeX is now Play-Store compliant. All incoming transfers write to a user-granted `Downloads/DeX` folder via SAF with persisted URI permissions.
- **[feature]** Added SAF storage layer (`SafStorage.kt`) with persisted `Downloads/DeX` folder grant + opt-in file-explorer folder grants (DCIM, Pictures, Downloads, etc.) via the system folder picker.
- **[feature]** Reworked `/api/dex/browse` + `/api/dex/pull` to be SAF-backed — the desktop can only browse/pull within folders the Android user explicitly granted.
- **[feature]** Desktop explorer panel now shows **transfer history** (local `Downloads\DeX` files) by default, with a new toggle button beside the search bar to switch into File Explorer mode (SAF-granted phone folders).
- **[feature]** Unified all DeX transfer destinations to `Downloads/DeX` on both PC and Android (was `Downloads` root on PC, `Downloads\dex` lowercase in PowerShell).
- **[fix]** Fixed hardcoded `"dex-fingerprint"` in `UploadWorker.kt` — Android now sends its real fingerprint + identityHash, unbreaking Android→PC transfers.
- **[fix]** Fixed `IdentityManager.Initialize()` early-return that forgot all paired devices + aliases on every restart.
- **[fix]** Fixed desktop auto-trust: UDP/mDNS discovery now parses `identityHash` (was always false), and `/info` now includes it on both sides.
- **[fix]** Fixed Android `DeviceConfig` email-clear bug that regenerated a new identity hash, breaking trust.
- **[fix]** Fixed Android `notify-download` writing to tmp dir — now goes to `Downloads/DeX`.
- **[fix]** Fixed Android `pair-prompt` single-slot race + infinite await (added busy rejection + 60s timeout).
- **[fix]** Fixed desktop `pair-prompt` TCS/PendingPairs leak on client disconnect.
- **[fix]** Fixed PC→PC transfer: added missing `/notify-download` endpoint to the desktop server.
- **[fix]** Fixed Android `verifyToken` vulnerability — the publicly-advertised fingerprint is no longer accepted as a Bearer token; replaced with per-pairing shared secrets.
- **[fix]** Added auth to desktop `/api/dex/clipboard` (was open to any LAN device).
- **[fix]** Removed hardcoded OmniMesh trust hash `"dex_static_placeholder_hash_123"`.
- **[fix]** Fixed Android→Android UDP discovery (Android now replies to all devices, not just desktops).
- **[fix]** Fixed desktop device-list duplicate keys (ping stored by IP, discovery by fingerprint).
- **[fix]** Fixed `HostedFiles.Clear()` breaking in-progress transfers (now removes only this window's fileIds).
- **[fix]** Fixed Android `prepare-upload` infinite await + never-expiring sessions (60s timeout + 10min cleanup).
- **[fix]** Android 15 `dataSync` FGS 6-hour timeout: added `onTimeout()` + `stopSelf()` in `DexService`.
- **[fix]** Android 14 FGS type enforcement: combined `connectedDevice|dataSync` types + `tools:node="merge"` on WorkManager's `SystemForegroundService`.
- **[fix]** Added `NEARBY_WIFI_DEVICES` (neverForLocation) + `ACCESS_FINE_LOCATION` (maxSdk 32) permissions with runtime requests.
- **[upgrade]** Ktor 3.0.1 → 3.5.1, kotlinx.coroutines 1.10.2 → 1.11.0, WorkManager 2.10.0 → 2.11.2, DataStore 1.1.1 → 1.2.1, Compose BOM 2026.03.01 → 2026.06.01, Lifecycle 2.10.0 → 2.11.0.
### [patch] Android 14+ Foreground Service Hardening
- **[patch]** Hardened `DexService` with explicit `ServiceCompat.startForeground` typing to prevent silent API 34+ crashes.
- **[patch]** Added dynamic Android 13 `POST_NOTIFICATIONS` permission request to guarantee transfer progress bar visibility.
### [minor] DataStore & Structured Logging Migration
- **[minor]** Migrated legacy SharedPreferences to modern Jetpack Preferences DataStore for asynchronous, non-blocking storage.
- **[minor]** Integrated Timber structured logging globally, replacing legacy Log dumps across all network and UI tiers.
### [major] Android App Architecture Modernization
- **[major]** Refactored DeX Android App to decouple networking and UI utilizing Koin (Dependency Injection) and Ktor (HTTP client).
- **[feature]** Extracted hardcoded Android UI strings into robust localized resources (strings.xml).
- **[feature]** Handled networking edge-cases on Android with modernized Compose Error Dialogs and resilient state resets.
### [patch] UI Refinements (v5.4.1.0)
- **[patch]** Moved the QR Code pairing button from the settings menu to the PIN code overlay next to the 'Cancel' button.
### [minor] Seamless Bi-Directional Clipboard Sync (v5.4.0.0)
- **[feature]** Implemented PC -> Android clipboard sync over ADB Broadcast intents via the existing \tnQAClipboard\ in the Tray UI.
- **[feature]** Implemented Android -> PC clipboard sync by extending the PC LocalSend server with a lightweight \/api/dex/clipboard\ endpoint that leverages PowerShell to set the Windows clipboard without extra C# dependencies.
- **[feature]** Added a dedicated Clipboard send button to discovered Android devices in the Android App UI.
### [patch] UI Refinements (v5.3.5.2)
- **[patch]** Added smooth expand/collapse animations for the ADB status row, utilizing the existing animation engine to smoothly push the device list down without increasing the spatial menu's overall height.
- **[patch]** Removed the IP address display from Discovered Devices on the UI to keep the list clean.
### [patch] UI Refinements (v5.3.5.1)
- **[patch]** Switched ScrollViewer Height to MaxHeight to eliminate empty space below devices while keeping the list area scrollable when new devices are discovered.
### [patch] UI Refinements (v5.3.5.0)
- **[patch]** Hid the ADB status row by default to declutter the spatial menu, now only displaying when an ADB connection is active or attempted.
- **[patch]** Constrained the spatial menu's device list ScrollViewer to a fixed height (300px) so the menu's overall height no longer incorrectly expands when a new 'Discovered Device' appears.
### [patch] Fix Discovered Devices Clipping (v5.3.4.0)
- **[patch]** Increased the load height animation target for discovered UDP peers from `42` to `64` to prevent clipping the device icon and model name text.
### [patch] Clarify ADB Status UI (v5.3.3.0)
- **[patch]** Renamed 'Status' and 'Connected' text in the quick actions menu to 'ADB Status' to unambiguously clarify it represents the ADB connection state.
### [minor] PC-Initiated Guest Pairing (v5.3.1.0)
- **[feature]** Added a /local/pair-initiate endpoint to the LocalSend C# server to allow the PC to initiate outbound pairing requests to discovered guest devices on the LAN.
- **[feature]** Rewrote the Windows Tray UI (icUdpPeers) click handler. Clicking an untrusted discovered device now automatically generates a PIN, drops down the sleek XAML PIN overlay ("Waiting for remote acceptance..."), and seamlessly transmits the PIN to the target device via the LocalSend V2 protocol.


### [patch] Robustify Pairing & Identity Concurrency (v4.15.2.0)
- **[fix]** Hardened `IdentityManager` local JSON storage against `IOException` (Sharing Violations) during concurrent `SavePairedDevice` invocations by implementing a static reader/writer lock.
- **[fix]** Addressed orphaned task leaks in the `/api/localsend/v2/pair-prompt` endpoint: incoming pairing requests now properly cancel any pre-existing dangling `TaskCompletionSource` objects tied to the same fingerprint.
- **[fix]** Improved long-polling resilience by linking the pairing TCS to `HttpContext.RequestAborted`, ensuring resources are freed immediately if the initiating device disconnects prematurely.
- **[fix]** Enforced `TaskCreationOptions.RunContinuationsAsynchronously` to prevent synchronous blocking on background thread resolution.

### [patch] Constrain Drag Area to Pill Indicator (v4.15.2.0)
- **[patch]** Constrained window drag handle to only the pill indicator to prevent accidental dragging from the rest of the window.

### [patch] Enforce Device Trust on File Transfers (v4.15.1.0)
- **[patch]** Updated `/api/localsend/v2/prepare-upload` API to forcefully reject (`403 Forbidden`) inbound transfer requests originating from fingerprints that are neither Paired nor Auto-Trusted. This effectively blocks untrusted guests from interrupting the user with file drop prompts.

### [minor] Implement Device PIN Pairing Workflow (v4.15.0.0)
- **[minor]** Added PIN pairing system: clicking an untrusted "Discovered Device" generates a random 6-digit PIN and initiates a pairing request to the target device.
- **[minor]** Renamed "Nearby Users" section to "Your Devices" in the main UI to separate trusted vs untrusted devices.
- **[minor]** Implemented `/api/localsend/v2/pair-prompt` and `/api/localsend/v2/pair-verify` logic in C# `LocalSendServer`.
- **[minor]** Added a polished overlay dialog for PIN pairing (both for incoming requests and outgoing verification).
- **[minor]** Discovered Devices (UDP poll) are now automatically filtered out and moved to "Your Devices" once paired or auto-trusted.
- **[minor]** Persists pairing trust natively via `paired_devices.json` fingerprint hashing.

### [minor] Fix Device Discovery: UDP Poll Gated Behind mDNS (v4.12.2.0)
- **[fix]** **ROOT CAUSE**: The UDP `/local/devices` poll was nested inside `if ($received.Count -gt 0)` — the mDNS results guard. On a phone hotspot where `adb mdns services` returns nothing, `$received` is always empty, so the UDP discovery block **never executed**. Moved it outside the guard so it runs every 2s tick unconditionally.
- **[fix]** Changed `$liveUdp` items from `[PSCustomObject]` to `Hashtable` and updated WPF XAML bindings to use indexer syntax (`{Binding [Alias]}`). Verified working via standalone WPF ItemsControl test.
- **[fix]** `DeXShareTarget.exe` crashed immediately on startup with `COMException 0xD0000225` at `AppInstance.GetActivatedEventArgs()` when launched outside an MSIX package context. Wrapped in try-catch so it degrades gracefully and always reaches `LocalSendServer.StartAsync()`.
- **[fix]** Removed `Start-OmniTransferServer` from `AdbManager.psm1` and its call in `Connect-Engine.ps1`. This PowerShell raw-TCP listener was binding port 53318 before `DeXShareTarget.exe` started, causing `LocalSendServer`'s HTTP API (`/local/devices`) to fail with "address already in use" — the API that powers the Discovered Devices UI list.
- **[fix]** Moved `icUdpPeers` `ItemsControl` inside the `ScrollViewer` to render correctly within the spatial menu layout.
- **[fix]** Added a "Discovered Devices" header that auto-hides when the list is empty.
- **[fix]** Flattened PSCustomObject property names (`Alias`, `DeviceModel`, `Ip`) to match XAML `{Binding}` paths exactly (WPF binding is case-sensitive on PSCustomObject).

### [fix] Enable HTTP/3 (QUIC) without Blocking Discovery (v4.11.8.0)
- **[fix]** Restored HTTP/3 capabilities on the Kestrel server without compromising background discovery. Split the Kestrel endpoints to host HTTP/1.1 and HTTP/2 on TCP 53317, while hosting HTTP/3 (QUIC) on UDP 53316.
- **[fix]** Injected a custom middleware to rewrite the `Alt-Svc` HTTP header to advertise the dedicated HTTP/3 port (53316) to compliant clients. This resolves the `WSAEACCES` socket conflict with the OmniMesh UDP multicast beacon logic on port 53317.

### [fix] Resolve Discovery Daemon Crash & Kestrel Port Conflict (v4.11.7.0)
- **[fix]** Disabled HTTP/3 (QUIC) in Kestrel, which was implicitly binding to UDP 53317 and causing the DiscoveryBackgroundService to crash with Access Denied (10013), crashing the entire app instance.
- **[fix]** Program.cs now waits infinitely, keeping DeXShareTarget alive for continuous background discovery.
- **[fix]** Desktop UDP discovery (OmniMesh beacons) now starts unconditionally instead of being gated behind the Auto-Connect toggle. Auto-Connect still only gates automatic ADB connections — the PC is now always visible on the local network.
- **[fix]** Changed Android `MainActivity` to use `startForegroundService()` instead of `startService()`, preventing Samsung's `FreecessHandler` from freezing the DeX companion process when backgrounded.
- **[fix]** Added unicast UDP reply in `DiscoveryEngine.kt` to bypass Android Hotspot AP client isolation that drops multicast responses.
- **[fix]** Unified the PC's UDP sender and listener into a single socket in `AdbManager.psm1` for cleaner resource management.

### [minor] Dynamic UDP Device UI & Hotspot Bypass (v4.10.0.0)
- **[minor]** Bridged the robust UDP discovery backend (`LocalSendServer.cs`) with the PowerShell UI (`Connect-Engine.ps1`) to dynamically render newly discovered local devices.
- **[minor]** Added a smooth WPF expand/fade-in animation for dynamic UDP devices so they beautifully slide in above the "Nearby Users" section, shifting the static scaffolding down.
- **[minor]** Implemented Gateway Unicast fallback in C# `LocalSendServer.cs` to reliably penetrate Android Hotspot (SoftAP) packet filters that block conventional multicast/broadcast traffic.

### [minor] Async File Thumbnails in Transfer History (v4.8.0.0)
- **[minor]** Replaced static generic document icons with rich, async-loaded thumbnails in the local File Explorer / Transfer History. 
- Implemented a high-performance Hybrid loading strategy: standard images use ultra-fast WPF decoding, while videos and documents utilize native Windows IShellItemImageFactory via dynamic C# injection.
### [fix] New vs Trusted Device Connect UX (v4.7.1.0)
- **[fix]** Fixed the connection UX so that connecting to a previously paired or Auto-Trusted device successfully auto-expands the Transfers panel, while connecting to a freshly paired Guest device just shows a "Paired & Connected" toast without aggressively opening the panel.
### [minor] Transfer History UX Enhancements (v4.7.0.0)
- **[minor]** Added a right-click Context Menu to local transfer history items matching the modern rounded-corner aesthetics. Includes 'Open', 'Open Containing Folder', 'Copy Path', and a red 'Delete' action.
- **[minor]** Added rich multi-line ToolTips on hover for file and folder items, displaying the full item name and its size/date metadata, which is extremely useful for truncated filenames.
- **[minor]** Fixed a UX regression where connecting to a new or existing device via the tray menu would awkwardly auto-open the local Transfer History folder instead of quietly connecting. Device connects now simply show a success toast.
- **[fix]** Fixed a stale search filter condition where the search box wouldn't clear automatically because it was still checking for the old "search files..." placeholder instead of "search transfers...".
### [fix] Transfer History Edge Case Hardening (v4.6.1.0)
- **[fix]** Fixed a crash vector where removing missing-file items during a `foreach` loop over `SelectedItems` would throw `InvalidOperationException: Collection was modified`. Now collects missing items into a separate array and removes them after the loop completes.
- **[fix]** Blocked direct execution of dangerous file types (`.exe`, `.bat`, `.cmd`, `.ps1`, `.vbs`, `.msi`, `.scr`, etc.) when double-clicked in the Transfers panel. These files are now safely revealed in Windows Explorer (`/select`) instead of executed.
- **[fix]** Guarded the `Alt+Up` / `Backspace` keyboard shortcut to only fire when browsing a remote phone directory, preventing a silent `RaiseEvent` on the now-collapsed `btnUpDir` button during local Transfer History mode.
- **[fix]** Changed the stale `` initializer from `/sdcard/` to an empty string, ensuring the auto-refresh guard in `Connect-Engine.ps1` correctly detects local mode on the first `TransferComplete` event.
### [minor] Repurposed File Explorer to Transfer History (v4.6.0.0)
- **Lazy Refactor**: Seamlessly repurposed the existing WPF File Explorer panel into a fully functional local Transfer History viewer pointing at Downloads\dex.
- **UI Enhancements**: Renamed 'Phone Files' to 'Transfers', updated search placeholders, and hid remote directory navigation controls.
- **Smart Double-Click**: Changed double-click behavior to launch the downloaded file natively in Windows instead of triggering a redundant ADB pull.
- **Missing File Edge Case**: Added proactive Test-Path checks; if a user tries to open a file they've deleted externally, DeX intercepts it, safely removes the ghost entry from the list, and toasts "File missing" instead of failing silently.
- **Live Auto-Refresh**: Piggybacked on the mDNS polling timer so that when a new file arrives via the OmniTransfer server, the Transfers UI auto-refreshes instantly without needing to close and reopen the panel.
- **Rich Metadata**: Upgraded the file grid UI to display formatted file sizes (KB/MB/GB) and exact transfer timestamps (e.g., 2.4 MB · Aug 2, 4:30 PM) using a 50-item performance cap.
## [4.3.0.0] - 2026-08-02
### Added
- **[minor]** Added "Send Files" and "Send Folder" floating action buttons to the PC Tray UI's File Explorer panel, enabling native PC-to-Android reverse transfers.
- **[minor]** Added Drag and Drop support to the PC Tray UI File Explorer panel. You can now drag files from Windows desktop and drop them onto the tray window to instantly transfer them to the connected Android device.
## [4.2.0.0] - 2026-08-02
### Added
- **[minor]** Upgraded Android file picker from `GetContent()` to `GetMultipleContents()` to support batch sending multiple files at once.
- **[fix]** Resolved a silent compile failure in `Navigation.kt` by correctly implementing `NavKey` and `@Serializable` on `Settings` object for Jetpack Compose Navigation 3.

## [4.1.0.0] - 2026-08-01
### Added
- [minor] Implemented secure "Gmail-based" shared trust via SHA-256 identity hashing.
- [minor] Added Settings UI to Android app for configuring identity email.
- [minor] Added local API endpoint on PC for configuring identity email.
### Security
- [minor] Auto-Trusted mode now cryptographically tied to the SHA-256 hash of the configured email address, maintaining Guest separation for unknown devices.

## [4.0.2.0] - 2026-08-01
### Fixed
- **[fix]** Replaced hardcoded `"dex_static_placeholder_hash_123"` with persistent, per-device UUID generation for `identityHash` and `fingerprint` on both Android and PC to establish genuine device identity and trust levels.

## [4.0.1.0] - 2026-08-01
### Fixed
- **[fix]** Resolved critical data loss bug in LAN file transfer by replacing silent overwrites with `(n)` counter renaming mechanism for both PC and Android receivers.
- **[minor]** Implemented size-based deduplication on prepare-upload to intelligently skip redundant LAN transfers, saving bandwidth.

## [4.0.0.0] - 2026-08-01
### Changed
- **[major]** Completely rebranded the project identity from **Connect-Phone-ADB** to **DeX**.
- **[major]** Updated all metadata, AppInstaller references, Git configurations, C# project spaces, and source identifiers to reflect the new `DeX` identity.

## [3.6.13.0] - 2026-07-31
### Fixed
- **[patch]** The "Pin to Top" button now properly prevents the tray menu from auto-hiding when clicking outside the window, ensuring the menu remains securely anchored to its physical screen location.

## [3.6.11.0] - 2026-07-31
### Changed
- **[patch]** The spatial menu drag handle now strictly ties its active color state to physical mouse interaction. It will only illuminate with the secondary theme color while actively clicked and held, smoothly fading back to its subtle state the moment the mouse is released.

## [3.6.11.0] - 2026-07-31
### Changed
- **[patch]** Eliminated the 40MB `thru_linux` executable bloat from the repository.
- **[patch]** Replaced `Invoke-RestMethod` with `System.Net.WebClient` for batch file pulls to permanently resolve `System.OutOfMemoryException` memory leaks when transferring multi-gigabyte files.

## [3.6.10.0] - 2026-07-31
### Changed
- **[patch]** The "Pin to Top" icon now elegantly fades to the accent color on hover, and permanently fades to the secondary theme color when checked. The slide-out tray will also remain securely visible as long as the window is pinned.

## [3.6.9.0] - 2026-07-31
### Added
- **[patch]** Added smooth XAML Storyboard animations for the spatial menu drag handle. The slide-out pin toggle now fluidly expands into view, and the pill indicator seamlessly cross-fades its background color.
- **[patch]** The "Pin to Top" toggle icon now highlights using the active theme's accent color when checked, instead of the primary text color.

## [3.6.8.0] - 2026-07-31
### Changed
- **[patch]** The spatial menu drag handle now dynamically changes its color to the theme's secondary accent brush when active.
- **[patch]** Reduced the slide-out pin toggle size to fit cleanly within the 16px hit area, preventing layout shifting/stretching when revealed.

## [3.6.7.0] - 2026-07-31
### Added
- **[patch]** The spatial menu drag handle is now fully interactive. Double-clicking it snaps the menu back to the center of the primary screen. Single-clicking it reveals a sliding "Pin to Top" toggle that automatically fades out after 3 seconds to keep the UI clean.

## [3.6.3.0] - 2026-07-31
### Added
- **[patch]** Added a pill-shaped drag handle indicator above the quick action buttons to visually communicate that the spatial menu can be dragged.

## [3.5.0.0] - 2026-07-31
### Added
- **[major] OmniMesh File Explorer:** Completely rewired the WPF File Explorer to use the blazing fast OmniMesh Ktor HTTP REST API (`/api/dex/browse` and `/api/dex/pull`) instead of sluggish `adb shell ls` and `adb pull` commands.
- **[minor]** Android Ktor Server now exposes `/api/dex/browse` and `/api/dex/pull` for direct native file streaming to PC.


## [3.2.0.0] - 2026-07-31
### Added
- **Wiggle-to-Open Feature:** Users can now rapidly move their mouse back and forth ("wiggle") while holding a file (during a drag operation) to instantly summon the Connect-Phone-ADB drop menu at the cursor's location. This feature can be toggled via the new Interaction section in the Settings panel.


## [3.1.8.8] - 2026-07-31
### Changed
- **[patch]** Optimized system theme listener: replaced the 2-second background `DispatcherTimer` polling loop with `UserPreferenceChanged` native event handler, eliminating idle timer overhead.
- **[patch]** Centralized theme UI label binding directly inside `Set-AppTheme`, removing duplicate text updating logic across settings handlers.

## [3.1.8.7] - 2026-07-31
### Fixed
- **[patch]** Fixed light mode theme transparency bug in `Set-AppTheme`. Removed over-engineered `ColorAnimation` loop targeting freezable `SolidColorBrush` resource objects (which failed silently in WPF causing transparent UI rendering) and replaced it with direct, native `MergedDictionaries` dictionary replacement.

## [3.1.8.6] - 2026-07-31
### Fixed
- **[patch]** Eliminated the ~1-second UI freeze when opening the Settings panel by replacing the sluggish `Get-ScheduledTask` cmdlet with the native `Schedule.Service` COM object for Auto-Connect status checks, allowing the animation to run instantly without dropping frames.

## [3.1.8.5] - 2026-07-31
### Fixed
- **[patch]** Fixed system tray menu double-opening flash bug caused by a tri-fold race condition: (1) Windows 11 tray focus shifts triggering `Deactivated` mid-animation were suppressed with an 800ms `isShowingMenu` guard flag, (2) stale `PopIn` animation fill clocks were cleared before hiding to prevent property override glitches, and (3) WinForms `NotifyIcon.MouseUp` double-fire events from single physical clicks were debounced.

## [3.1.8.4] - 2026-07-30
### Fixed
- **[patch]** Prevented the Exit button from needlessly animating its margin leftward when the menu is in the expanded state, as the avatar is already collapsed and the button natively occupies the full layout width.

## [3.1.8.3] - 2026-07-30
### Added
- **[feature]** Restored fluid animations to the Exit Engine sequence while strictly enforcing layout stability. The Exit button now animates its margin to slide left, while the parent grid width is explicitly locked to perfectly prevent any window-resizing pops. The avatar image subtly shrinks and scales behind the expanding solid AccentBrush overlay, creating a premium visual effect.

## [3.1.8.2] - 2026-07-30
### Fixed
- **[patch]** Corrected the negative margin calculation for the expanded Exit Engine button (`-62` instead of `-46`) to account for internal padding offsets inside the `SpatialListItem` control template, perfectly aligning it with the avatar's left edge.
- **[patch]** Fixed a variable scoping issue inside the PowerShell `DispatcherTimer` scriptblock that prevented the button from reverting to its initial state after 3 seconds.

## [3.1.8.1] - 2026-07-30
### Fixed
- **[patch]** Fixed a toggle-loop edge case where clicking the Start Menu shortcut while the main UI was already visible would hide it instead of focusing it.
- **[patch]** Suppressed the redundant "Connect ADB Active" startup toast notification during explicit launches, as the main UI now opens instantly instead.
- **[patch]** Refactored the exit button overlapping logic to strictly follow ponytail protocol: removed the `ThicknessAnimation` entirely as it caused brief UI stretch-and-contract artifacts due to width recalibrations. The button now instantly overlaps the avatar using native negative margins and locks onto the solid `AccentBrush` background fill, perfectly hiding the avatar without opacity animations and completely preventing any window resizing bugs.

## [3.1.8.0] - 2026-07-30
### Added
- **[minor]** Launching the app explicitly from the Start menu now immediately displays the main UI instead of just starting silently in the system tray. This works seamlessly for both cold starts and warm starts (when the engine is already running in the background), achieved efficiently using `EventWaitHandle` IPC and Windows Startup Task activation context detection.

## [3.1.7.3] - 2026-07-30
### Added
- **[feature]** Added fluid WPF `ThicknessAnimation` and `DoubleAnimation` to the Exit Engine sequence. The exit button now smoothly sweeps left to cover the avatar's space, while the avatar elegantly fades out, fulfilling the original overlapping design intention without triggering any abrupt layout reflows or snap-shifts.

## [3.1.7.2] - 2026-07-30
### Fixed
- **[patch]** Completely removed the profile avatar visibility toggling logic during the exit sequence to eliminate all visual layout shifting. The new compact text ("Cancel / Shift+Click Exit") fits seamlessly into the existing button space, ensuring zero snapping or popping when the exit sequence resets.

## [3.1.7.1] - 2026-07-30
### Changed
- **[patch]** Shortened the exit cancellation text to "Cancel / Shift+Click Exit" for a cleaner appearance when expanded.

## [3.1.7.0] - 2026-07-30
### Fixed
- **[patch]** Fixed a UI distortion issue where clicking 'Exit Engine' forced the menu to expand horizontally off-screen. The root cause was a storyboard animation `HoldEnd` on the Profile Avatar's Visibility preventing it from collapsing. The fix explicitly clears the animation hold via `BeginAnimation` before applying the `Collapsed` state, allowing the Exit button to properly overlap into the avatar's freed space.

## [3.1.6.0] - 2026-07-30
### Fixed
- **[patch]** Restored WPF Storyboard `.Begin($true)` and `.Pause()` initialization prior to `Show()` to definitively resolve the spatial menu 1-frame pop-in flash. This mathematically locks the DWM composite frame to the absolute start state of the `PopIn` animation sequence before rendering occurs.

## [3.1.5.0] - 2026-07-30
### Fixed
- **[patch]** Resolved the root cause of the WPF menu flash. Storyboard `HoldEnd` precedence was overriding local property assignments on `Reset-SpatialPanels`. The engine now correctly calls `.Stop()` on all active storyboards when the window hides, releasing the layout holds so that local properties (Opacity 0) correctly apply on the next `Show()` invocation.

## [3.1.4.0] - 2026-07-30
### Fixed
- **[patch]** Completely eliminated the residual 1-frame visual pop-in (visible before animation) when opening the spatial menu by utilizing WPF Storyboard `.Begin($true)` and `.Pause()` directly prior to `Show()`. This mathematically locks the DWM composite frame to the absolute start state of the `PopIn` animation sequence, bypassing previous storyboard `HoldEnd` precedence.

## [3.1.2.0] - 2026-07-30
### Fixed
- **[patch]** Added missing `-STA` flag to the `powershell.exe` launch arguments inside the C# `ConnectPhoneShareTarget` wrapper. Without this flag, the engine launched from the Start Menu in MTA mode, which caused WPF's `XamlReader::Load` to crash instantly and silently.
- **[patch]** Fixed spatial menu flashing animation (double-animation jump) by pre-setting scale and translation explicitly before the window executes its first render frame.
- **[patch]** Fixed 'Phone Files' quick action button becoming out-of-sync (unchecked when open) when the menu is collapsed via the Close button or click-outside.

## [3.1.1.0] - 2026-07-30
### Fixed
- **[patch]** Fixed spatial menu double-animation glitch (1-frame pop-in flash) by pre-zeroing window opacity right before display.
- **[patch]** Fixed static elements (close button, profiles, nearby users panel) improperly re-animating when swapping directly between the File Explorer and Settings panels.
- **[patch]** Fixed quick action buttons staying highlighted by ensuring the Pull button is explicitly unchecked when the Settings panel is opened.

## [3.1.0.0] - 2026-07-30
### Added
- **[minor]** Live device telemetry on OmniMesh peer buttons. When a nearby phone broadcasts its UDP beacon, the engine now queries `adb` for `ro.product.model` and battery level. Peer slots now display `📱 Samsung Galaxy S21 • 🔋 84%` instead of the plain `OmniMesh (IP)` string. Gracefully falls back to IP when the device isn't yet ADB-connected.

### Changed
- **[minor]** Ponytail audit cleanup: removed 4 unused `PSDataCollection` allocations from Runspace factories, deduplicated identical storyboard-clone blocks in `$actionSettings` and `$actionPull`, extracted `Invoke-ExitEngine` to eliminate duplicate exit sequences across button and keyboard handlers, and merged the redundant double-mutex into a single engine guard.
- **[minor]** Clarified intentional UI scaffold comment blocks in `EngineUtils.ps1` and `TrayUIBindings.ps1` with prominent boxed banners so no future contributor accidentally "fixes" them.

## [3.0.0.0] - 2026-07-30
### Changed
- **[major]** Refactored background tasks (mDNS polling and Omni-Mesh transfer server) to use raw, in-process `.NET` PowerShell Runspaces (`[powershell]::Create()`) instead of `Start-Job`.
  - Eliminates the 30-second initialization delay and completely resolves the random console window flashes on startup.
  - Implements a thread-safe `ConcurrentQueue` for nanosecond-fast inter-thread communication.
  - Fixes notorious infinite-loop Runspace memory leaks by aggressively piping internal output streams to `[void]` and ensuring the UI explicitly disposes of unmanaged `Runspace` resources via a robust application-exit hook.

## [2.7.18.0] - 2026-07-30
### Fixed
- **[fix]** Reverted the spatial menu `menuTrans` parallax exit animation introduced in v2.7.15.0. It caused severe visual clipping on the left edge of the main menu during window contraction because the `To="-30"` X-axis translation collided with the shrinking Win32 window bounds.

## [2.7.17.0] - 2026-07-30
### Fixed
- **[fix]** Restored absolute height constraint logic in `TrayUIHandlers.ps1` that was lost during a previous refactoring. This completely resolves the bug where rapidly swapping between the Settings and File Explorer panels caused the spatial menu contents to shift upward off-screen due to relative height accumulation (`By="195"`).

## [2.7.15.0] - 2026-07-30
### Added
- **[patch]** Added reciprocal 3D parallax depth to the `ContractMenu` and `ContractSettings` exit animations. The spatial menu now subtly slides back out of frame (`X=-30`) as the window contracts, perfectly matching the physics of the `ExpandMenu` entrance.

## [2.7.14.0] - 2026-07-30
### Fixed
- **[patch]** Fixed spatial menu fluidity and opening lag. `Update-WpfUI` now fetches connected `adb devices` asynchronously via a background process instead of blocking the UI thread before the entrance animation.
- **[patch]** Fixed micro-stutter when opening the File Explorer or Settings panels by running `Load-Directory` asynchronously (`InvokeAsync`), ensuring the `ExpandMenu` animation triggers instantly without dropped frames.

## [2.6.10.0] - 2026-07-30
### Fixed
- **[fix]** Resolved severe UI expansion bug where rapidly swapping between File Explorer and Settings Panel caused the window to infinitely grow vertically off-screen. (The `ExpandMenu` and `ExpandSettings` height animations are now strictly constrained to absolute values instead of relative accumulation).

## [2.6.9.0] - 2026-07-30
### Added
- **[minor]** Added a secondary inner-parallax animation to the spatial menu's child content (`menuContentTrans`). The content now slides up from a deeper offset (`Y=35`) and fades in slightly slower than the menu container, creating a beautiful staggered 3D depth effect during the `PopIn` sequence.

## [2.6.8.0] - 2026-07-30
### Fixed
- **[fix]** Resolved UI overlap bug where rapidly switching between File Explorer and Settings Panel caused both grids to render on top of each other due to lingering XAML storyboard state.

## [2.6.6.0] - 2026-07-30
### Added
- **[minor]** Added a dynamic Y-axis parallax slide-up effect to the spatial menu container (`menuTrans`) during the initial system tray `PopIn` sequence, giving it an elastic bouncy entrance distinct from the main window scaling.

## [2.6.5.0] - 2026-07-29
### Removed
- **[minor]** Reverted dynamic Windows System Accent Color adaptation to lock in the signature Green \#0AE66D\ as the permanent \SecondaryBrush\.

## [2.6.4.0] - 2026-07-29
### Fixed
- **[fix]** Resolved WPF DoubleAnimation stacking bugs when switching between Settings and File Explorer.
- **[fix]** Prevented fatal boot crashes by purging dead UI event bindings from the deprecated avatar popup.

## [2.6.3.0] - 2026-07-29
### Added
- **[minor]** Integrated native Windows 11 Accent Color syncing. The \SecondaryBrush\ now dynamically inherits the user's active DWM ColorizationColor (with our smooth 300ms fallback crossfade intact).

## [2.6.2.0] - 2026-07-29
### Added
- **[fix]** Implemented \AppThemeMode\ state manager to resolve a bug where the automatic background OS theme listener would forcefully override a user's manual theme toggle selection.

## [2.6.1.0] - 2026-07-29
### Added
- **[fix]** Unified the \SecondaryBrush\ to identically use the signature Green (#0AE66D) across both Light and Dark themes for consistency. \SecondaryForegroundBrush\ in Light mode is also synced to absolute black to maintain high contrast.

## [2.6.0.0] - 2026-07-29
### Added
- **[minor]** Injected a WPF \ColorAnimation\ storyboard into the theme-swapping engine, enabling a premium 300ms smooth crossfade for all backgrounds, text, and surfaces when toggling between Light and Dark mode.

## [2.5.2.0] - 2026-07-29
### Added
- **[fix]** Set \SecondaryForegroundBrush\ to absolute black (#000000) in dark theme and updated Quick Action buttons to utilize this dynamic brush for maximum contrast when active.

## [2.5.1.0] - 2026-07-29
### Added
- **[fix]** Added `SecondaryForegroundBrush` to ensure device avatars maintain high visual contrast against the dynamic `SecondaryBrush` background in both Light and Dark modes.

## [2.5.0.0] - 2026-07-29
### Added
- **[major]** Refactored local network discovery to use standard mDNS (Multicast DNS) natively via `Makaretu.Dns` and Android's `NsdManager`, entirely bypassing raw UDP broadcast storms and ensuring enterprise router compatibility.
- **[major]** Enabled `HttpProtocols.Http1AndHttp2AndHttp3` in the Kestrel server to natively support QUIC transport streams for P2P transfers.
- **[patch]** Added automatic native Windows Firewall Rules for `ConnectPhoneShareTarget.exe` inside the AppxManifest to silently allow mDNS and QUIC connections without triggering UAC blocks.

## [2.4.0.0] - 2026-07-29
### Added
- **[minor]** Integrated an automatic Windows System Theme Listener. The UI dynamically detects the \AppsUseLightTheme\ registry key and instantly syncs its XAML theme (Light/Dark) to match the host OS without requiring restarts.
- **[minor]** Streamlined the core UI Semantic Color Dictionary down to a strict 3-color base (\PrimaryBrush\, \SecondaryBrush\, \AccentBrush\), completely eliminating redundant tags like \SuccessBrush\ and \TertiaryBrush\ to perfectly align with the project design system.

## [2.2.4.0] - 2026-07-28
### Added
- **[patch]** Constrained the spatial menu's contracted layout to a minimum width of 335px.
- **[patch]** Implemented a dynamic layout animation engine in `Update-WpfUI` that provides a fluid overshoot (bouncy) transition when the menu expands to accommodate new elements (like the IP copy button), eliminating abrupt snapping.

## [2.2.3.0] - 2026-07-28
### Added
- **[minor]** Updated the Connect Quick Action into a seamless ToggleButton that persists the active state (highlighted in accent color) when connected. Consolidated Connect and Disconnect into a single intuitive toggle.
- **[minor]** Added a new Clipboard Quick Action icon (currently un-wired).
- **[minor]** Updated the Close menu (X) button to utilize a new Danger style for destructive action signaling.

## [2.2.2.0] - 2026-07-28
### Added
- **[minor]** Reassigned the power-switch icon to the Exit Engine button and updated the Disconnect button icon. Added an active/pressed light-green accent state to all Quick Action icons.

## [2.2.1.0] - 2026-07-28
### Added
- **[minor]** Repositioned the menu Close (X) button directly into the Quick Actions strip when expanded to visually streamline the interface and fill the layout gap.

## [2.2.0.0] - 2026-07-28
### Added
- **[minor]** Added a native WPF popup flyout card attached to the Gmail profile avatar. Clicking the avatar now displays a floating card showing user details.
- **[minor]** Moved the Theme Toggler out of a standard context menu and integrated it into the new profile flyout card to match the project's spatial aesthetics.
- **[minor]** Relocated the "Auto connect ADB" quick action button into the profile flyout card to de-clutter the main quick actions strip.

## [2.1.1.5] - 2026-07-28
### Hotfix: File Explorer UI Scope Isolation
- **[fix]** Fixed the File Explorer logic (double-clicking to load directories) which was silently failing. This was caused because `EngineUtils.psm1` was still loaded as an isolated module, preventing its `Load-Directory` function from accessing the UI elements in `Connect-Engine.ps1`. Converted `EngineUtils` to a dot-sourced script to perfectly unify the UI scope.
## [2.1.1.4] - 2026-07-28
### Hotfix: Silent Failure on mDNS Discovered Devices
- **[fix]** Fixed a major logic regression where clicking on a discovered device via the mDNS 'Nearby' menu would silently fail. The `Invoke-AdbConnect` function was never updated to accept the `-Target` parameter passed to it by the mDNS menu, causing it to ignore the selected device and default back to calculating the local Hotspot Gateway IP. The function signature has been fixed to fully accept and prioritize targeted connections.
## [2.1.1.3] - 2026-07-28
### Hotfix: Major Event Registration Duplication
- **[fix]** Surgically removed a massive 163-line duplicated event block in `TrayUIBindings.ps1` that was incorrectly pasted during the v2.0.0.0 monolithic script decoupling. This bug caused `Add_KeyDown`, `btnExit.Add_Click`, `wpfWindow.Add_KeyDown`, and `Add_Deactivated` to register and fire twice, creating ghost timers, doubling UI operations, and causing massive application state race conditions.
## [2.1.1.2] - 2026-07-28
### Hotfix: System Tray Icon Image Loss (Colored Dot Bug)
- **[fix]** Resolved a relative pathing issue where `$PSScriptRoot` was resolving to `MSIX_Source\bin\Modules` instead of `MSIX_Source\bin` due to the recent architectural decoupling. This caused `app-icon.ico` to fail to load, resulting in the System Tray falling back to generating a blank 16x16 image with just a colored status dot.
- **[fix]** Fixed broken `ToastNotification` icon paths and `Themes` directory paths in `UIComponents.ps1` caused by the same `$PSScriptRoot` module context shift.
## [2.1.1.1] - 2026-07-28
### Hotfix: System Tray Icon Unresponsiveness
- **[fix]** Restored the missing `Dispatcher.BeginInvoke([System.Windows.Threading.DispatcherPriority]::ApplicationIdle)` wrapper for the System Tray `MouseUp` event handler in `TrayUIBindings.ps1`. This fixes a critical UI regression (race condition) that caused tray icon clicks to instantly deactivate and swallow the main window.
- **[fix]** Removed redundant, corrupted duplicate block of `MouseUp` and `KeyDown` bindings left over from the v2.0.0.0 architecture decoupling refactor.
## [2.1.0.0] - 2026-07-28
### Features & UX Overhaul
- **[minor] Intelligent Pairing & mDNS Overhaul**: 
  - Upgraded mDNS parsing regex to cleanly extract IP, Port, Type, and GUID.
  - Added robust Wi-Fi pairing natively using a custom decoupled WPF prompt (`Show-PairingPrompt`) that dynamically merges the active app themes (`DarkTheme.xaml` / `LightTheme.xaml`) for 100% aesthetic parity.
  - Built a CI Pester testing suite (`AdbManager.Tests.ps1`) to strictly validate connect and pairing flows via `Validate-Build.ps1`.
- **[minor] Share Target UX Modernization**: 
  - Overhauled the C# Share Target (`TransferWindow.cs`) to drop rigid C# grid construction in favor of an injected, deeply styled XAML layout.
  - Added Fluent Windows 11 aesthetics: `CornerRadius=12`, native DropShadows, Acrylic transparency illusions, and seamless `DoubleAnimation` for smooth progress bar gliding instead of abrupt snapping.
  - Fully mapped to the Vibrant Green (`#00E676`) success accent.
## [2.0.0.0] - 2026-07-28
### Major Architecture Overhaul (Part 2)
- **UI Decoupling**: Completely extracted the raw XAML overlay from `Connect-Engine.ps1` into `MSIX_Source\Themes\MainWindow.xaml`.
- **UI Bindings**: Moved ~600 lines of WPF UI events into `MSIX_Source\bin\TrayUIBindings.ps1`. `Connect-Engine.ps1` is now purely an orchestrator script under 250 lines.
- **C# Refactoring**: Decoupled `TransferWindow.cs` from `Program.cs` within the Share Target, keeping all files lean (<1,000 lines).
- **Intelligent Connectivity**: Added `Start-MdnsDiscovery` to `AdbManager.psm1`. Android 11+ devices broadcasting `_adb-tls-connect._tcp` are now automatically discovered and connected in the background.

## [v2.0.0.0]
- **[major]** Architecture Overhaul: Refactored the monolithic `Connect-Engine.ps1` (~1,900 lines) into modern PowerShell modules (`.psm1`).
- Extracted ADB logic into `AdbManager.psm1`.
- Extracted UI/WPF generation functions into `UIComponents.psm1`.
- Extracted Task Scheduler bindings into `TaskScheduler.psm1`.
- Extracted common utilities into `EngineUtils.psm1`.
- Rebuilt and signed MSIX package. Removed old 70KB temporary scripts (`temp.ps1`, `temp2.ps1`).
## [v1.9.4.1]
- **[fix]** Restored true fix for swallowed tray clicks (previously documented in v1.7.0 but reverted): wrapped `Show()`, `Activate()`, and `PopIn` inside `$wpfWindow.Dispatcher.BeginInvoke([System.Windows.Threading.DispatcherPriority]::ApplicationIdle)` to prevent `Deactivated` race condition. Reverted `MouseClick` back to `MouseUp`.


## [v1.9.3.0]
- **[minor]** Hid bulky vertical WPF scrollbars in both the Nearby Users panel and File Explorer list (`VerticalScrollBarVisibility="Hidden"`) for a cleaner, modern aesthetic while fully retaining mouse-wheel scrolling capability.

## [v1.9.6.5]
- **[fix]** Resolved application launch failure caused by string encoding corruption (`"✓"`) and ampersand entity parsing in PowerShell by using safe character literals `[char]0x2713` and `[char]0xE8C8`. Verified AST parse with 0 syntax errors.

## [v1.9.6.0]
- **[fix]** Added 5-second process execution timeout guard to `Load-Directory` to prevent hanging ADB processes on unreachable phone daemons.
- **[minor]** Added middle-ellipsis path truncation to floating download dock text when path length exceeds 35 characters while preserving full path in ToolTip.
- **[minor]** Added `Alt + Up Arrow` and `Backspace` keyboard navigation shortcuts for parent directory navigation (`btnUpDir`).
- **[fix]** Implemented dynamic screen working area bounds clipping protection to ensure spatial menu never gets cut off by taskbars docked on top, left, right, or bottom.
- **[fix]** Added explicit window activation and focus synchronization on tray icon clicks.

## [v1.9.5.0]
- **[minor]** Added `Ctrl+A` Select All (visible items only) and `Escape` deselect support to `lbFiles`.
- **[minor]** Added 400ms double-click speed thresholding guard (`$script:lastDoubleClickTime`) to prevent rapid accidental triple-click job duplication.
- **[minor]** Added floating dock auto-hide pause on mouse hover (`MouseEnter`/`MouseLeave`).
- **[fix]** Wired `btnProfileTop` click handler to open profile ContextMenu directly when expanded.
- **[fix]** Added application exit job & process cleanup (`Stop-Job`, `Remove-Job`, `adbLsProc.Kill()`).

## [v1.9.2.8]
- **[minor]** Changed the background fill color of the 'Windows' and 'Galaxy S21' device avatars from `PrimaryBrush` (Purple) to `SecondaryBrush` (Light-Green) for a more unified status indicator aesthetic.

## [v1.9.4.0]
- **[minor]** Enabled `SelectionMode="Extended"` on `lbFiles` to support Shift+Click range selection and Ctrl+Click multi-selection with persistent green highlight across all selected items.
- **[minor]** Upgraded `MouseDoubleClick` to support batch multi-file pulling into `Downloads\dex` (or custom directory) with dynamic notification count ("Saved X files to Downloads\dex").
- **[fix]** Added `emptyFolderState` overlay to display clean visual feedback when a directory contains zero files/folders.
- **[fix]** Implemented in-flight lock guard (`$script:isLoadingDir`) on `Load-Directory` to prevent rapid re-click process collisions.
- **[minor]** Added visual checkmark confirmation on `btnCopyIP` button icon upon copying IP address to clipboard.

## [v1.9.3.5]
- **[fix]** Replaced hardcoded status indicator dot colors (`#1D1226` and `#4CAF50`) in Nearby Users list with dynamic `{DynamicResource SecondaryBrush}` and `{DynamicResource SecondaryBackgroundBrush}` tokens for 100% theme compliance.
- **[minor]** Upgraded floating download dock entrance animation to a springy `BackEase` overshoot effect and exit to a 0.35s `CubicEase` slide-down.

## [v1.9.3.0]
- **[minor]** Added springy `BackEase` overshoot pop-in entrance animation and smooth scale/translate slide-down exit animation to floating download dock (`dockDownloadToast`).
- **[fix]** Added root directory detection to `btnUpDir`: automatically dims `btnUpDir` (Opacity 0.4, Arrow cursor) when at `/sdcard/` root and activates (Opacity 1.0, Hand cursor) in subdirectories.
- **[fix]** Added directory creation fallback logic to `Downloads\dex` pulling so restricted/locked paths fall back to `$env:TEMP\dex` without failing.

## [v1.9.2.6]
- **[fix]** Removed redundant hardcoded color logic for the 'Exit Engine' confirmation state to ensure it exclusively pulls from the dynamic `AccentBrush` theme resource.

## [v1.9.2.5]
- **[fix]** Filtered out ADB error outputs (`ls:`, `error:`, `Permission denied`) to prevent invalid items from being parsed into the File Explorer grid.
- **[fix]** Auto-reset search bar filter text upon subfolder navigation so subfolder contents are never hidden by stale parent query strings.
- **[fix]** Stopped pending search debouncer timers before navigating directories to eliminate cross-directory item mutation conflicts.

## [v1.9.2.0]
- **[minor]** Implemented dual highlighters for File Explorer items: persistent greenish highlight for single-clicked `IsSelected` items and a separate active hover highlight for `IsMouseOver` items.
- **[minor]** Calibrated Light Mode highlight brushes (`ItemHoverBrush`, `ItemSelectedBrush`, `ItemSelectedHoverBrush`, `ItemSelectedBorderBrush`) with deeper green shades (`#34C759`) for crisp visibility against light backgrounds.
- **[minor]** Enhanced floating download dock with smooth 0.2s `FadeIn` and 4-second auto-hide `FadeOut` animations.
- **[fix]** Ensured zero hardcoded colors in floating dock layout; fully compliant with dynamic theme tokens (`{DynamicResource}`).

## [v1.9.1.0]
- **[minor]** Updated File Explorer download destination path to `Downloads\dex`.
- **[minor]** Added a subtle floating dock notification banner ("Saved to Downloads\dex") with an interactive `Change` button to choose a custom save directory.
- **[fix]** Removed WPF's default blueish highlighter border/background when hovering over or selecting files and folders in the ListBox.

## [v1.9.0.6]
- **[minor]** Added 150ms search debouncing using `DispatcherTimer` to ensure 60 FPS ultra-smooth real-time filtering in large directories without CPU spikes.
- **[minor]** Added Escape key quick-clear logic to reset active search query before unfocusing or contracting the menu.

## [v1.9.0.5]
- **[fix]** Fixed searchbar text input and accidental disconnection bug: WPF `TextBox.IsFocused` evaluated to false when keyboard focus was active in `txtSearch`, causing top-level hotkeys ('D' for disconnect, 'C' for connect, 'P' for pull, 'M' for mirror, 'Q' for quit) to hijack typing and swallow characters.
- **[fix]** Implemented multi-layered focus and `OriginalSource` detection (`IsKeyboardFocused`, `IsKeyboardFocusWithin`, `OriginalSource -match "TextBox"`) so search terms like 'DCIM', 'Downloads', 'Documents', 'Pictures', 'Movies' type smoothly without triggering shortcuts or disconnecting.
- **[fix]** Added dynamic `CaretBrush="{DynamicResource PrimaryTextBrush}"` for clean cursor visibility in both Light and Dark themes.

## [v1.9.0.4]
- **[fix]** Removed explicit width and height constraints on profile avatars, allowing them to size naturally within the list item container margins and preventing horizontal clipping.

## [v1.9.0.3]
- **[fix]** Adjusted the margins of the Profile Avatars to prevent them from being clipped by the main window's rounded corners or overlapping with the spatial menu borders.

## [v1.9.0.2]
- **[fix]** Restored the Profile Avatar to the bottom-left 'Exit Engine' area when the menu is contracted, and animated it to instantly jump to the top right of the File Explorer search bar only when the menu is expanded.
- **[minor]** Replaced the Exit button's 'bin' icon with the avatar and tightened the spacing.
- **[minor]** Made the ScrollViewer scrollbar even slimmer and shorter.

## [v1.8.9.3]
- **[minor]** Replaced the MessageBox exit dialog with an inline double-click state on the Exit Engine button itself to match the application aesthetic minimally.

## [v1.8.8.3]
- **[minor]** Made the ScrollViewer scrollbar significantly thinner and shorter for a cleaner look.
- **[minor]** Relocated the Profile Avatar button to sit directly to the right of the File Explorer searchbar when the spatial menu is expanded.

## [v1.8.7.3]
- **[fix]** Reverted Nearby Users list from a virtualized ListBox back to a hardcoded StackPanel wrapped in a single auto-scrollbar per user preference.

## [v1.8.6.3]
- **[minor]** Added a confirmation dialog prompt to the 'Exit Engine' button to prevent accidental exits.

## [v1.8.5.3]
- **[minor]** Added a generic profile avatar button to the left of the Exit Engine button to prepare for Google Sign-in and premium gating.

## [v1.8.4.3]
- **[minor]** Re-introduced a sleek, slim scrollbar to the Nearby Users list and fully virtualized the user data structure using a dynamically populated `ListBox` and `VirtualizingStackPanel` for robust rendering performance.

## [v1.8.3.3]
- **[fix]** Made the "Nearby Users" list scrollable by replacing the static `StackPanel` container with a `DockPanel` and a `ScrollViewer` (with hidden scrollbars) to prevent the user list from overflowing on smaller screens.
## [v1.8.2.3]
- **[fix]** Fixed silent WPF data-binding failure by changing the File Explorer data items from `Hashtable` to `PSCustomObject`, resolving an issue where the file list rendered completely blank.
- **[minor]** Re-arranged the Top Bar UI so the Up/Back arrow is outside the rounded search bar, using a modern fluent icon.

## [v1.8.2.2]
- **[fix]** Fixed a long-standing bug where the File Explorer would fail to load files when the app was launched via the MSIX Start Menu shortcut due to a hardcoded relative path to `adb.exe`.
- **[minor]** Updated the File Explorer top bar to an editable `TextBox` (Search/Path bar) and changed the navigation icon to an Up Arrow to match typical folder navigation.

## [v1.8.2.1]
- **[fix]** Fixed a critical layout bug where the custom ScrollBar template was missing orientation triggers and repeat buttons, causing the `ScrollViewer` layout engine to silently fail and the `ListBox` to render completely blank.

## [v1.8.2.0]
- **[minor]** Redesigned the File Explorer UI to be sleek and premium.
- **[minor]** Added a custom, slim, rounded ScrollBar style to match the modern spatial UI.
- **[minor]** Rebuilt the top navigation bar into a modern padded capsule with the current path and Up button.
- **[minor]** Enhanced `FileGridTemplate` and `FolderGridTemplate` with soft CornerRadius, updated fonts, adjusted opacity, and responsive hover/press backgrounds that automatically adapt to light/dark themes.
- **[fix]** Increased inner margins of the File Explorer grid to completely prevent contents from clipping over the rounded corners of the main menu border.

## [v1.8.1.0]
- **[fix]** Close button now only appears when menu is expanded (hidden when contracted).
- **[fix]** Restored click-outside-to-close for the contracted menu state; only blocked when expanded.
- **[fix]** Galaxy S21 reverted to original phone-icon avatar instead of photo replacement — only `Visibility="Collapsed"` was removed to unhide it.
- **[fix]** 3 nearby users (Ama, Akua, Kwame) now wrapped in `NearbyExpandPanel` — hidden when contracted, stagger-in with fade animation when expanded into the gap between existing users and Exit Engine.
- **[fix]** ExpandMenu/ContractMenu storyboards now animate `btnCloseMenu` and `NearbyExpandPanel` visibility/opacity in sync.

## [v1.8.0.0]
- **[minor]** Menu UX overhaul: clicking outside the menu no longer closes it — added an animated close button (✕) at the top-right corner instead.
- **[minor]** Reduced the expanded menu size by 35% (width 1160→754px, height 300→195px) for a tighter footprint.
- **[minor]** Pinned 'Exit Engine' to the bottom of the menu using a DockPanel layout, so it no longer shifts upward when the menu expands.
- **[minor]** Added 3 nearby user placeholders (Ama Serwaa, Akua Donkor, Kwame Asante) with real avatar photos and online status indicators, staggered into the gap above Exit Engine.
- **[minor]** Enabled the previously hidden Galaxy S21 device entry with a real avatar and "CodeDeX · This device" subtitle.
- **[fix]** Escape key now properly resets expanded menu state (border dimensions, FileExplorer visibility, transforms) instead of just hiding.

## [v1.7.5.5]
- **[minor]** Upgraded the 'Phone Files' button into a seamless toggle! Built a brand new `ContractMenu` animation storyboard. If the menu is currently expanded, clicking 'Phone Files' will now gracefully reverse the animation, sliding the File Explorer away and shrinking the UI back to its compact state, rather than just doing nothing.

## [v1.7.5.4]
- **[major]** Completely decoupled WPF animations from Win32 Window bounds! Created a massive invisible 1420x760 static Window canvas, and shifted the expansion animations strictly to the inner WPF Grid container. This completely eliminates the Win32 transparent window resizing stutter and jitter, mathematically ensuring a flawless 60fps expansion, and instantly fixes the right-edge white space padding bug.

## [v1.7.5.3]
- **[fix]** Fixed the root cause of the "disappearing to the left" bug. PowerShell was dynamically injecting `SizeToContent = 'WidthAndHeight'` when the window was dismissed, instantly breaking the previous `CanResize` fix for the next launch. Replaced the runtime `SizeToContent` injection with explicit `Width=290` and `Height=460` resets to preserve OS animation support.

## [v1.7.5.2]
- **[fix]** Fixed the "disappearing to the left" animation glitch. Changed WPF `ResizeMode` to `CanResize`, allowing the OS to actually process the `DoubleAnimation` on the Window's `Width` and `Height` dimensions, instead of silently dropping them while still animating `Left` and `Top`.

## [v1.7.5.1]
- **[fix]** Fixed a bug where clicking 'Phone Files' caused the spatial menu to fly off-screen instead of expanding. Removed the conflicting `SizeToContent="WidthAndHeight"` property from the WPF Window and restored explicit `Width` and `Height` boundaries, allowing the `ExpandMenu` DoubleAnimations to properly scale the window bounds.

## [v1.7.5.2]
- **[minor]** Replaced the manual Theme toggle button with an automatic OS Theme Synchronization system. 
- The WPF engine now seamlessly queries the Windows 11 `AppsUseLightTheme` registry key at startup and instantly applies `LightTheme.xaml` or `DarkTheme.xaml` based on your global OS preferences.

## [v1.7.5.0]
- **[major]** Architectural refactor of the WPF rendering engine to support dynamic theming.
- Decoupled all hardcoded hex values in `Connect-Engine.ps1` into semantic `DynamicResource` tokens.
- Introduced `Themes/DarkTheme.xaml` and `Themes/LightTheme.xaml` as standalone dictionaries.
- Built a seamless runtime theme swapper (`Set-AppTheme`) utilizing XAML merged dictionary replacement.
- Added a "Toggle Theme" quick action button to the spatial menu UI to switch between Light and Dark mode instantly.

## [v1.7.4.9]
- **[fix]** Declared `<desktop2:FirewallRules>` in `AppxManifest.xml` to automatically provision Windows Defender Firewall rules for `adb.exe` during MSIX installation. This permanently prevents the UAC/Firewall prompt that was appearing after every update due to path changes and mDNS UDP listeners.

## [v1.7.4.8]
- **[minor]** Reverted the menu opening (`PopIn` and `ExpandMenu`) to use the original `ElasticEase` ("BouncyEase") with a starting scale of `0.85`, preserving the new dramatic `BackEase` overshoot/undershoot exclusively for the hover/leave interactions.

## [v1.7.4.7]
- **[minor]** Split global UI physics into two distinct resources (`HoverEase` Amplitude 1.22 and `PopInEase` Amplitude 3.53) to exactly target scale curves.

## [v1.7.4.6]
- **[minor]** Split global UI physics into two distinct resources: `HoverEase (Amplitude=1.22)` and `PopInEase (Amplitude=3.53)`. This forces the hover-exit to shrink exactly to `0.96` (from `1.08`) before snapping back to `1.0`, and the spatial menu pop-in to start from `0.90` and explode outward to `1.18` before settling to `1.0`, matching the desired bespoke physics curves perfectly.

## [v1.7.3.1]
- **[fix]** Critical app startup failure where the tray icon would load but the WPF window would fail to parse entirely (making all menu items null) because the `JoeAvatar.jpg` image path incorrectly referenced `bin/Assets` instead of `Assets/`. 

## [v1.7.3] - 2026-07-28

## [v1.7.2] - 2026-07-28

### [fix] Spatial Menu Tray Click — Duplicate Deactivated Handler (v1.7.2)
- **Root Cause:** Two separate `Add_Deactivated` handlers were registered on the WPF window. The first (line 773) fired unconditionally — no debounce guard — hiding the window instantly on any focus loss. The second (line 993) had the 200ms debounce but was useless because the first handler already killed the window before it could act. When `Show()` + `Activate()` ran from the tray click, WPF's focus transfer briefly triggered `Deactivated`, and the unguarded handler won the race every time.
- **Fix:** Removed the unconditional handler; merged its state-reset logic (Width/Height/FileExplorer collapse) into the single debounced handler. One handler, one code path, zero race.
- **Project Rules:** Added version bump rule to `GEMINI.md` — all versions must be bumped in `AppxManifest.xml` before build/sign/push.

## [v1.7.1] - 2026-07-27

### [fix] Spatial Menu Tray Click Debouncer (v1.7.1)
- **Root Cause:** The `ApplicationIdle` dispatcher queue was being starved by the WinForms message pump, preventing the menu from opening.
- **Fix:** Implemented a robust 200ms Deactivation Debouncer that ignores spurious `Deactivated` events firing immediately after `Show()`.


## [v1.7.0] - 2026-07-27

### [fix] Spatial Menu Tray Click — Dispatcher ApplicationIdle Fix (v1.7.0)
- **True Root Cause:** When clicking a `NotifyIcon`, Windows queues a WM_ACTIVATE/Deactivate message to the WPF window as part of the tray click sequence. Calling `Show()` synchronously inside `MouseUp` races against this queued message — `Deactivated` fired *after* `Show()`, calling `Hide()` before the user ever saw anything. Neither `AppActivate` nor `Activate()` resolved this because the problem was message ordering, not focus ownership.
- **Fix:** Wrapped `Show()` + `Activate()` + `PopIn` inside `$wpfWindow.Dispatcher.BeginInvoke(ApplicationIdle)`. This defers the open path until all pending WM_ACTIVATE/Deactivated messages have drained from the WPF Dispatcher queue, guaranteeing `Deactivated` fires *before* `Show()`, not after.


## [v1.6.9] - 2026-07-27

### [fix] Spatial Menu Tray Click — Deactivated Race Fix (v1.6.9)
- **Root Cause Identified:** `AppActivate` was called on the PowerShell *process*, not the WPF window. This gave OS focus to the wrong target, causing `Deactivated` to fire on the WPF window the instant it became visible, which called `Hide()` before the user ever saw it.
- **Fix:** Replaced `AppActivate` with `$wpfWindow.Activate()` called immediately after `Show()`. This issues `SetForegroundWindow` on the WPF window's own HWND — correct window gets focus, `Deactivated` only fires when the user genuinely clicks away.


## [v1.6.8] - 2026-07-27

### [fix] WorkArea-Anchored Positioning & Tray Click Race Fix (v1.6.8)
- **WorkArea Anchor (Windows 11 UX):** Replaced cursor-follow positioning with `SystemParameters.WorkArea`-anchored placement. The spatial menu now always opens flush against the taskbar corner (bottom-right by default), matching the Windows 11 Fluent Design language used by Volume, Quick Settings, and Clock flyouts.
- **Tray Click Race Condition:** Fixed the spatial menu silently failing to open. The root cause was a double Visibility guard — `Update-WpfUI` blocks on `adb devices` while the second `Visibility` check ran immediately after and could see a stale Collapsed state. Removed the redundant inner check; `IsVisible` is now the single gatekeeper, and `Show()` is called unconditionally on the open path.
- **Removed Unnecessary Measure:** Cut the `Measure(Infinity)` call that was called on a hidden window before layout; the window has fixed dimensions so `Width`/`Height` are directly usable for positioning.

## [v1.6.7] - 2026-07-27

### [feature] Spatial Menu Bouncy Entrance (v1.6.7)
- **Fluid Animation Physics**: Integrated the signature `BouncyEase` (ElasticEase overshoot-with-reverse-subtle-overshoot) physics directly into the spatial menu's opening sequence. The main window now seamlessly scales up from 85% and glides upwards into position natively using WPF Storyboards when clicking the tray icon.
## [v1.6.5] - 2026-07-27

### [minor] Embedded Avatar Asset (v1.6.5)
- **Asset Integrity Verification**: Copied the explicitly provided user picture directly into the `MSIX_Source\Assets` payload as `JoeAvatar.jpg`. This inherently avoids missing file WPF parsing errors (`XamlParseException`) upon initialization and successfully complies with the zero placeholder asset project rule (`@GEMINI.md`).

## [v1.6.6] - 2026-07-27

### [fix] Spatial Menu Opening Lag (v1.6.6)
- **UI Responsiveness:** Refactored the System Tray click handler (`Connect-Engine.ps1`) to consolidate redundant `adb devices` calls and cache the `Get-AutoConnectStatus` Task Scheduler query. This eliminates UI thread blocking and noticeable opening lag caused by synchronously querying COM objects and spawning external processes on every single click.

## [v1.6.5] - 2026-07-27

### [minor] Staggered Physics Cascades & DRY Architecture (v1.6.5)
- **Centralized Animation Physics:** Extracted duplicated inline `ElasticEase` overshoot definitions across dozens of XAML elements into a single, highly refined `StaticResource` (`BouncyEase`), cutting massive code bloat and strictly enforcing DRY (Don't Repeat Yourself) architecture.
- **Cascading Grid Entrance:** Programmatically injected index-based staggering to the File Explorer grid! When loading phone directories, folders and files now gracefully cascade upwards sequentially with a 35ms stagger, dynamically inheriting the global `BouncyEase` physics curve for a breathtaking load-in effect.

## [v1.6.4] - 2026-07-27

### [feature] Spatial Menu User List & Devices (v1.6.4)
- **Profile Customization**: Refined the User List UI to display `joe.belfiore@dex.net` as the subtext and bound the avatar to a real image placeholder (`Assets/JoeAvatar.jpg`).
- **Device Ecosystem Integration**: Replaced the placeholder "Bill Gates" entry with a sleek, multi-platform device list. Added a `Galaxy S21` mobile node and a `Windows` laptop node, both styled with vibrant purple (`#6200EE`) backgrounds and matching `Segoe Fluent Icons` device glyphs (`&#xE8EA;` and `&#xE7F8;`).

## [v1.6.3] - 2026-07-27

### [fix] WPF ShowDialog Deadlock (v1.6.3)
- **Tray Icon Unresponsiveness**: Replaced `$script:wpfWindow.ShowDialog()` with `$script:wpfWindow.Show()`. Since the Spatial Menu is repeatedly hidden using `.Hide()` on deactivation, `ShowDialog()` was leaving the window stuck in a hidden modal loop, preventing the menu from re-opening on subsequent tray icon clicks and locking users out of the UI.

## [v1.6.2] - 2026-07-27

### [feature] Spatial Menu User List (v1.6.2)
- **UI Overhaul**: Replaced the redundant legacy text buttons (Connect, Mirror, Pull) with a beautifully animated `Nearby Users` list for upcoming local/global file sharing features.
- **Premium Aesthetics**: Implemented fluid floating parallax micro-animations, vibrant online presence badges with stroke cutouts, and 34px corner-radii matching the primary app window.
- **Shortcut Hardening**: Migrated keyboard shortcuts (`Ctrl+C`, `Ctrl+D`) to depend on the Quick Action icons' visibility, guaranteeing shortcuts continue to function flawlessly despite UI restructuring.

## [v1.6.1] - 2026-07-27

### [minor] Ponytail Cuts (v1.6.1)
- **Removed Dead Code**: Eliminated `dwmapi.dll` PInvoke hook and `System.Runtime.InteropServices` type definitions since dark mode is already forced via solid dark background and WPF `AllowsTransparency="True"`.
- **Removed Legacy Fallbacks**: Cut out the WinForms BalloonTip fallback in `Show-Toast` (YAGNI on Windows 10+).
- **Simplified ADB Paths**: Centralized `$global:AdbExePath` resolution at the root scope, eliminating duplicate `Split-Path`/`Join-Path` logic inside the Async Pull worker job.

## [v1.6.1] - 2026-07-27

### [minor] Massive Diagonal Expansion & Fly-Off Fix (v1.6.1)
- **Massive Spatial Expansion:** Dramatically increased the `ExpandMenu` animation target size (Width expands `By=1160` up to `1450px` total width, Height `By=300`), resulting in a sweeping diagonal (top-left) flyout effect that gives you enormous visual space to explore the Phone Files grid view.
- **State Constraint Fix:** Fixed a critical animation flaw where repeatedly clicking "Phone Files" would cumulatively push the window's spatial coordinates permanently off-screen.
- **Deactivated Reset:** The menu now flawlessly collapses back to its default compact 290x460 size whenever you click away (losing focus), ensuring a fresh state every time it's reopened.

## [v1.6.0] - 2026-07-27

### [major] Purple-Black Gradient Restoration & Mica Purge (v1.6.0)
- **Gradient Background Restored:** Re-introduced the signature deep purple-to-black linear gradient (`#1D1226` to `#09090D`) as the primary background for the entire unified Spatial Menu.
- **Glassmorphism Purged:** Completely stripped all traces of Windows 11 Mica, acrylic blur, and transparent glass backdrop styling from the visual tree to ensure the gradient perfectly renders as a solid, sleek 34px rounded spatial shape.

## [v1.6.1] - 2026-07-27

### [hotfix] XAML UI Tree Syntax Repair (v1.6.1)
- **NotifyIcon Crash Resolved:** Fixed a critical regression where the UI would silently fail to parse its XAML due to an unmatched `<Border>` tag generated during the Parallax upgrade. This previously caused `FindName` bindings to remain null, resulting in the `Text` property exception when clicking the tray icon.

## [v1.5.8] - 2026-07-27

### [fix] Hardened Connections & File Explorer UX (v1.5.8)
- **Zombie Process Prevention**: Optimized the Async File Explorer (`Load-Directory`) to explicitly kill previously spawned `adb shell ls` processes before generating new ones, preventing background CPU bloat during rapid folder navigation.
- **WPF Close() Crash Fix**: Fixed a fatal bug in the File Explorer where double-clicking a file to pull it would call `$script:wpfWindow.Close()`, permanently destroying the WPF object and crashing the app upon subsequent tray clicks. Now uses `.Hide()`.
- **Target Connection Hardening**: Refactored device parsing logic across `Sync-AdbStatus`, `Mirror`, and `Pull` actions to strictly prioritize wireless connections (`*:5555`) over USB or emulators.

## [v1.5.7] - 2026-07-27

### [minor] Spatial Menu Visual Revert (v1.5.7)
- **Reverted Mica & Restored 34px Corners**: Dropped the Windows 11 Mica backdrop (`DWMWA_SYSTEMBACKDROP_TYPE`) due to fundamental DWM incompatibility with custom corner geometries. 
- Restored `AllowsTransparency="True"` and a solid `#1C1C1E` background to guarantee pixel-perfect 34px rounded corners.
- **Process Reaping**: Exiting the engine (`btnExit` or `Q`) now forcefully reaps any stray `adb.exe` and `scrcpy.exe` background processes.

## [v1.5.7] - 2026-07-27

### [minor] Global UI Spring Physics & Parallax (v1.5.7)
- **Universal ElasticEase:** Applied the advanced WPF `ElasticEase` (Oscillations=1, Springiness=4/5) to absolutely every interactive element in the app. This creates that highly-requested organic, physical bouncy feel (overshoot with a subtle reverse-overshoot recoil).
- **Parallax Translations:** Upgraded every single button hover, press, and menu expansion state to include subtle spatial `TranslateTransform` parallax shifts. Elements now physically move and scale organically on hover and click rather than just instantly snapping states.

## [v1.5.6] - 2026-07-27

### [fix] Absolute Compilation Cleanup & MSIX Packaging Pipeline (v1.5.6)
- **Compiler Purge:** Triggered a hard re-compile (`dotnet build`) to physically obliterate the deprecated `PickerWindow` from the underlying `ConnectPhoneShareTarget.dll` assembly. The previous MSIX build only contained the source deletions without recompiling the binary.
- **Automated Pipeline Fix:** Updated `PackMSIX.ps1` to actively trigger `dotnet build -c Release` prior to packaging, ensuring the compiled C# binaries and MSIX payload are fundamentally permanently synced.

## [v1.5.5] - 2026-07-27
### [major] Unified Spatial File Explorer & Overshoot UI Rewrite (v1.5.5)
- **Nuked PickerWindow:** Eliminated the standalone C# File Picker EXE (`PickerWindow.xaml`), consolidating everything back into the core PowerShell engine to honor the strict minimalist protocol.
- **Fluid Overshoot Shape-Shifting:** Clicking 'Phone Files' now triggers a gorgeous `BackEase` WPF DoubleAnimation that dynamically scales the Spatial Menu diagonally to reveal a nested phone grid-view directly within the Mica surface.
- **Async ADB Runspace Bypass:** Engineered a raw `OutputDataReceived` pipeline in PowerShell to scrape directories from `adb` asynchronously in the background. Completely negates UI freezing without needing external C# assemblies.

## [v1.5.4] - 2026-07-27
### [fix] Spatial Menu Focus & Hide Reliability (v1.5.4)
- **ShowDialog Crash Fix**: Fixed a bug where clicking the tray icon when the spatial menu was already active would throw an `InvalidOperationException` due to re-invoking `ShowDialog()`. The tray icon now properly toggles visibility.
- **Deactivated Event Reliability**: Forced the underlying PowerShell process to gain OS-level foreground lock (`AppActivate`) before showing the WPF overlay. This guarantees that clicking outside the spatial menu reliably fires the `Deactivated` event to auto-hide it.

## [v1.5.3] - 2026-07-27
### [minor] Spatial Menu Mica Integration (v1.5.3)
- **Mica Backdrop**: Applied native Windows 11 Mica Glass (`DWMWA_SYSTEMBACKDROP_TYPE = 2`) to the Spatial Menu (Tray UI), stripping away the solid black background via `WindowChrome` while retaining the native floating UI characteristics.

## [v1.5.2] - 2026-07-27
### [fix] Dynamic Connection Syncing & Auto-Connect Fallback (v1.5.2)
- **Auto-Connect Fallback:** Clicking 'Phone Files' when no device is connected now automatically attempts to connect using the supplied IP Address before pulling.
- **Dynamic Connection Syncing:** Refactored the Tray Menu connection logic to actively resync and extract the `<ip:port>` natively every time the menu is opened, addressing edge-cases where background connections didn't update the UI.

## [v1.5.2] - 2026-07-27
### [minor] Mirror Phone Quick Action & Shortcut (v1.5.2)
- **CellPhone Segoe Fluent Icon**: Added Phone icon button (`&#xE8EA;`) to the top spatial quick action bar and spatial menu list item (`Mirror Phone`).
- **Scrcpy Auto-Detection & Launch**: Integrated zero-latency screen mirroring launcher via `scrcpy.exe -s <target>`. Auto-detects `scrcpy` in system `PATH` or local `bin` folder, and gracefully prompts if missing.
- **Keyboard Shortcut**: Bound key `M` (`⌘M`) to trigger Mirror Phone instantly.

## [v1.5.1] - 2026-07-27

### [minor] Spatial Menu Folder Icon & Persist Open (v1.5.1)
- **Segoe Fluent Folder Icon**: Replaced `Phone Files` icon (`&#xE896;`) in spatial menu with official Segoe Fluent Icons / Segoe MDL2 Assets Folder glyph (`&#xE8B7;`).
- **Persistent Spatial Menu**: Removed auto-hide behavior on item click (`Connect`, `Disconnect`, `Phone Files`, `Toggle Auto-Connect`). The spatial menu remains open for multi-action execution with live UI state updates.
- **Keyboard Shortcut Acceleration**: Added `Esc` to instantly dismiss spatial menu overlay, alongside key handling (`C`, `D`, `P`, `Q`).

## [v1.4.5] - 2026-07-27

### [fix] GitHub Action Release Workflow Fixes (v1.4.5)
- **.NET 10 Prerelease Setup**: Added `include-prerelease: true` to `actions/setup-dotnet@v4` so GitHub Actions runner resolves `.NET 10` preview builds on `windows-latest`.
- **Manual Trigger Support**: Added `workflow_dispatch` to allow manual execution of build & release pipeline from GitHub Actions web UI.
- **Isolated Release Notes Extractor**: Enhanced regex parsing in PowerShell step to capture the exact top tag heading and notes verbatim into `RELEASE_NOTES.md` without pulling trailing historical changelog entries.

## [v1.5.1] - 2026-07-27

### [fix] Execution Path Bug & Acrylic Aesthetics (v1.5.1)
- **Execution Fix:** Fixed a silent crash where the System Tray `Connect-Engine.ps1` was resolving `ConnectPhoneShareTarget.exe` inside the `bin` directory instead of the application root.
- **Acrylic Aesthetics:** Wired in `dwmapi.dll` P/Invoke calls to inject native Windows 11 Acrylic (`DWMWA_SYSTEMBACKDROP_TYPE = 3`) into the WPF window background for a gorgeous translucent glass effect.

## [v1.5.0] - 2026-07-27

### [major] Native C# File Picker (v1.5.0)
- **UI Overhaul:** Completely ripped out the primitive PowerShell `TreeView` file picker and replaced it with a gorgeous, natively compiled C# WPF `PickerWindow`.
- **Segoe Fluent Icons:** Added native support for `&#xE8B7;` (Folder) and `&#xE7C3;` (File) modern glyphs, leveraging system-level Segoe Fluent UI rather than bringing in bloatware external dependencies.
- **Performance:** Migrated the ADB folder scraping logic (`adb shell ls -1aF`) to run entirely asynchronously on native C# thread pools for zero UI lag.
- **Glassmorphism Base:** Laid the architectural groundwork for standard WPF blurring and acrylics without needing heavy toolkits like Tauri or WPF-UI.

## [v1.4.4] - 2026-07-27

### [fix] Deep Edge-Case Audit (v1.4.4)
- **UI Responsiveness:** Fixed a bug where polling the remote file size blocked the WPF UI thread, causing the transfer window to temporarily hang before the transfer started.
- **ADB Path Escaping:** Fixed a critical bug where transferring files with single quotes (e.g. `O'Brian.mp4`) would completely crash the ADB shell syntax during standard input streaming.
- **Missing Binaries:** Added explicit verification for `adb.exe` presence before executing streams.

## [v1.4.3] - 2026-07-27

### [fix] TreeView Scope Crash (v1.4.3)
- Fixed a fatal scoping bug where PowerShell's `.add_Expanded()` threw a silent `MethodNotFound` exception on the WPF TreeView because `TreeView` does not expose `Expanded` directly. Refactored to use standard WPF `AddHandler` for `TreeViewItem::ExpandedEvent`.

## [v1.4.2] - 2026-07-27

### [fix] WPF Threading & Installation Bump (v1.4.2)
- Fixed a bug where `Phone Files` would crash instantly due to calling `.Show()` instead of `.ShowDialog()` inside a WinForms thread.
- Bumped AppxManifest version to `1.4.2.0` to resolve Windows package identity installation blocks.

### [major] The Blip Engine Rewrite (v1.4.0)
- **Hardcore C# Transfer Engine**: Completely retired `Send-To-Phone.ps1`. The C# `ConnectPhoneShareTarget` application is now a fully-fledged WPF streaming engine.
- **Byte-Level Auto-Resume**: The engine now polls the Android device for existing file sizes and streams bytes directly via `adb shell cat >>`, enabling seamless mid-byte resume if a transfer fails or network drops.
- **Live Progress UI**: Replaced standard Toast notifications with a beautiful, floating WPF window that displays a live progress bar, precise megabytes-per-second (MB/s) speed tracker, and taskbar progress states.

### [major] TreeView File Explorer (v1.3.18)
- **Dynamic Phone Files**: Replaced the static, path-restricted ListBox file picker with a dynamic, lazy-loading WPF `<TreeView>` file explorer.
- **Zero-Lag Loading**: Introduced a "Dummy Node" pattern that only queries the Android filesystem via `adb shell ls` when a folder is actively expanded, enabling instantaneous UI responsiveness.
- **Recursive Directory Pulling**: Users can now select an entire directory in the TreeView and download it recursively in the background.

### [fix] MSIX Deployment and AppExecutionAlias Syntax (v1.3.19)
- **Alias Registration Crash**: Fixed `0x8007007E` MSIX deployment failure by correctly defining the `Executable` and `EntryPoint` attributes in the `<uap3:Extension Category="windows.appExecutionAlias">` tag for `adb.exe`.

### [fix] UTF-8 Mojibake Crash (v1.3.20)
- **Silent Background Crash**: Resolved an issue where literal folder (📁) and file (📄) emojis in the PowerShell script caused a fatal `XmlNodeReader` parse exception under certain encoding environments. Replaced with robust `[DIR]` text prefixes.

### [fix] WPF Icon Decoder Crash (v1.3.21)
- **WPF BitmapFrame Bug**: Wrapped the `BitmapFrame::Create` icon assignment for the TreeView window in a `try/catch` block to prevent silent execution termination when Windows Presentation Foundation fails to decode `app-icon.ico`.

### [fix] ShareTarget Batching and Disconnection Edge-Cases (v1.3.22)
- **CPU/Memory Resource Bomb**: Completely rewrote the C# `ConnectPhoneShareTarget` application to batch multiple shared file paths into a temporary text file, preventing the app from spawning dozens of concurrent PowerShell background instances when sharing multiple files.
- **Disconnected ADB Ghost Files**: Implemented offline detection in the TreeView parser. If ADB is disconnected silently in the background, the UI now displays `(Disconnected)` instead of parsing `error: device offline` into fake UI file nodes.
- **Task Scheduler UAC Audit**: Verified the Auto-Connect Task Scheduler logic natively executes under `TASK_LOGON_INTERACTIVE_TOKEN`, confirming standard non-elevated users can correctly toggle the functionality.

### [minor] Spatial Menu Icon & Persistent Interaction Enhancements
- **UI Glyph Update**: Replaced `btnQAPull` icon with official Segoe Fluent Icons / Segoe MDL2 Assets **Folder** glyph (`&#xE8B7;`).
- **Persistent Spatial Menu**: Removed auto-hiding behavior on `Connect`, `Disconnect`, `Phone Files`, and `Auto-Connect` menu actions so the menu stays open for interactive use.
- **Dynamic UI State Sync**: Added immediate `Update-WpfUI` triggers on menu actions to update connect/disconnect states and auto-connect highlights live.
- **Project Rule Protocol**: Configured workspace rules enforcing `/ponytail` ladder, deep edge-case resolution, MSIX build & signing pipelines, and automated release commits.







