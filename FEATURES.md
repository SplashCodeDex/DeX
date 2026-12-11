# DeX — Feature Reference

> Source of truth for the product's feature surface. Verified against the live shared core,
> native Rust/Swift crates, cloud server, and documentation (master @ `f9f51c4` + Phase 0/9
> audit). Companions to this file: [ROADMAP.md](docs/ROADMAP.md) (product blueprint & Free/Pro
> split), [IMPLEMENTATION_PLAN.md](docs/IMPLEMENTATION_PLAN.md) (phased build plan),
> [ARCHITECTURE.md](docs/ARCHITECTURE.md) (module graph, ports, trust model, pairing state
> machine), and [PROTOCOL.md](docs/PROTOCOL.md) (WebSocket wire contract). If code and this
> document disagree, **the code wins** — update this file.

## Product scope

| Component | Location | Status |
|-----------|----------|--------|
| Shared KMP Core (`protocol`, `domain`, `data`, `sync`, `network`, `designsystem`) | `core/*` | Active — wire contract, `FeatureGate`, domain use cases, DataStore stores, Ktor/QUIC services, shared Compose UI tokens |
| DeX Desktop (Compose Multiplatform, Windows + macOS) | `composeApp/` | Active — floating glass dock UI & desktop platform adapters (Wave 3 UI integration tracked separately) |
| DeX Android app | `DeX/` | Active — Play-Store-safe companion app + `scripts/play_preflight.sh` gate (Wave 3 UI integration tracked separately) |
| Native Rust Crates (`dex-quic`, `dex-media`, `dex-store`, `dex-win-bridge`) | `native/` | Active — HTTP/3 QUIC (`dex-quic`), BLAKE3/NAL/jitter pacer/MP4 muxer (`dex-media`), AEAD WAL+FTS5 store (`dex-store`), Win32/WinRT bridge (`dex-win-bridge`) |
| macOS Native Bridge (Swift `.dylib` C ABI) | `native/dex-mac-bridge/` | Active — AppKit pasteboard privacy, CoreBluetooth rotating beacon, IOKit battery, ScreenCaptureKit, Network/Firewall probes |
| DeXShareTarget (Rust `windows-rs` MSIX Share Target shim) | `DeXShareTarget/` | Active — zero-.NET native WinRT shim |
| DeX Cloud Relay & Sync Host (Rust `axum`/`tokio`) | `server/rust/` | Active — streaming E2EE relay, E2EE offline mailbox, punch rendezvous, multi-device roster, HLC sync, entitlement checks |
| Product Website (Astro static site) | `website/` | Active — aligned with `docs/ROADMAP.md` (`$0` Free vs `$29` one-time Pro) |
| Legacy WPF/C#/PowerShell implementation | `Archived_Legacy_WPF/` | Retired, read-only archive |

## Network surface

| Port | Protocol | Binding | Purpose |
|------|----------|---------|---------|
| 48424 | HTTPS + WSS (`/ws`) | 0.0.0.0 | Primary: discovery info, LocalSend v2 control/fallback transfers, authenticated media range streaming (`/api/dex/media/stream/{token}`), WebSocket control channel (`Alt-Svc` advertises HTTP/3 on 48423) |
| 48423 | HTTP/3 (QUIC) | 0.0.0.0 | High-speed transfer, thumbnail batch, and media streams (`DeXPorts.QUIC`, unified Rust `dex-quic` `quinn`+`h3`+`rustls` with SHA-256 leaf-cert TOFU pinning on Desktop & Android, allowlisted LAN routes only) |
| 48426 | HTTP | 0.0.0.0 | TCP fallback pull — downloads only on transient transport failure, never downgraded on TLS pin mismatch (`DeXPorts.PULL`) |
| 48425 | HTTP | 127.0.0.1 | Loopback-only: Google OAuth browser-redirect listener + control plane (`DeXPorts.OAUTH_CALLBACK`) |
| 28425 | HTTP | 127.0.0.1 | Loopback-only control endpoints (settings/sign-in triggers and Share Target intake on `/local/*`) |

Server wiring: `core/network/src/desktopMain/.../server/DeXServer.kt`; route groups under
`server/routes/` (`device`, `share`, `control`, `webSocket`, `fileExplorer`, `clipboard`,
`settings`, `wallpaper`, `mediaStream`).

Cloud host endpoints (`server/rust/`): `GET /healthz`, `POST /sync/v1/exchange`,
`GET /punch/register` & `GET /punch/resolve`, `POST/GET /relay/v1/session/...` (Pro-gated),
`POST/GET/DELETE /mailbox/v1/*` (Pro-gated E2EE offline queue), and `/roster/v1/*`.

---

## 1. Device discovery

- **UDP multicast beacon** — periodic discovery announcements on the LAN.
- **mDNS / Bonjour** — `DesktopJmDnsService` (jmDNS) resolves peers and advertises `quicPort`.
- **LocalSend v2 compatibility** — `GET /api/localsend/v2/info` and `POST /api/localsend/v2/register`
  (`DeviceRoutes.kt`); beacons and info responses always send `identityHash=null, googleSub=null`
  (identity material is never advertised).
- **WAN roster devices** — same-account devices discovered via the account roster rather than the
  LAN (`DiscoveredDevice.viaWan` / `viaRoster` flags), enabling cross-network awareness.
- **Last-PC memory** — `PcMemory` (DataStore) persists the last PC's fingerprint, IP, HTTP port and
  QUIC port for fast reconnect.

## 2. Trust model

Strict priority, highest wins (owner: `ClientEngine.authToken`, `WebSocketEngine.connectToPC`):

1. **googleSub** — same signed-in Google account on both sides = instant mutual trust.
2. **identityHash** — SHA-256 of the verified email. DEPRECATED tier, retained for legacy peers only.
3. **Paired token** — per-fingerprint token minted by a completed PIN pairing.

- Same-account trust for peers without a bearer is established live via the
  `identity-challenge` / `identity-proof` HMAC-SHA256 nonce exchange on `/ws`; the match upgrades
  only that session and is constant-time.
- Trust can be downgraded remotely: `trust-check`, `unpair`, and the UI's "Forget device" /
  "Reset Identity & Trust" actions (all route through `DeviceManager.removePairedFingerprint`).
  Reset additionally rotates the identity hash (`DeviceConfig.resetIdentity`).
- Persistence: `DeviceManager` (DataStore) → `paired_fingerprints`, `paired_tokens` (`TokenCodec`),
  `paired_times` (first-pair epoch, never overwritten). Desktop startup hydrates via
  `DeviceManager.init(dataStore)` in `main.kt` BEFORE `DeXServer.start()`.

## 3. Pairing

State machine owner: `com.dexstudios.dex.auth.PairingEngine` (single offer at a time, last-wins).

- **QR pairing** — desktop shows a QR payload (`QrPayloadGenerator`); phone scans and pairs.
- **Inbound PIN pairing** — `InboundPairingDialog` / `PinPairingPanel` with a 60-second TTL in both
  phases (`PIN_TTL_MS`); expired PINs never verify.
- **PIN proof invariant** — a `pair-response accepted=true` is honored ONLY when the responder
  echoes the displayed PIN (`verifyInboundPairing`); bare assertions are rejected, but the desktop
  user may still accept manually.
- **Token minting** — a proven pairing mints a fresh per-device token, stores it server-side, and
  delivers it via `pair-accepted{token, fingerprint}` so BOTH sides can re-authenticate later.
- Already-paired auto-accept (re-pair after partial forget) stays pinless and therefore requires
  explicit desktop-side Accept.
- **Punch rendezvous security** — `GET /punch/endpoint` registration is accepted only from the
  registered fingerprint's own TRUSTED session; `resolve-endpoint` is answered only to trusted
  callers (prevents rendezvous-table poisoning, 5-minute entry TTL).

## 4. File transfer (receiving and sending paths)

Sender-perspective paths, in priority order:

1. **LAN primary** — LocalSend v2 `prepare-upload` (HTTPS 48424) → per-file upload, QUIC 48423
   preferred with HTTP fallback. Auth via bearer token from the trust model.
2. **NAT punch** — same-account roster devices without LAN reachability: UDP endpoint exchange
   (`/punch/endpoint`, `endpoint-info`, `peer-endpoint`) then a direct `PunchSession`.
3. **Relay fallback** — PC relays via WebSocket `prepare-upload` push when punch fails
   (`relay-started` / `relay-error` acks) through `RelayService`.

Additional transfer features:

- **Session cancellation** — `POST /api/localsend/v2/cancel` with owner-token authorization; only
  the sender that prepared the session may cancel it (`ControlRoutes.kt`).
- **Receive storage** — incoming files persist under `~/Downloads/DeX` via `ReceiveStorage`
  (single source of truth for the path).
- **UPnP port mapping** — `DesktopUpnpService`; always on by design, no settings surface.
- **Public address resolution** — `PublicAddressService` for WAN reachability advertisement.
- **Progress state** — `TransferStateMonitor` / `TransferState` feed the Active Transfer Dashboard
  and `PullProgressDock`.

## 5. Desktop sending, drag-and-drop

- **`DesktopFileSendService.sendFiles()`** — transmits files to a connected device.
- **Device column drop target** — external files dragged from Windows Explorer / macOS Finder onto
  the Device section (hover lift with accent border, immediate send on drop, warning toast when no
  device is connected). While dragging, the expanded History canvas blurs with a centered
  "Drop on a device to send" badge.
- **Native OS drag-out** — `dragAndDropSource` with `FileListTransferable` (`javaFileListFlavor` +
  `stringFlavor`); dragging history files out of DeX drops real files into Explorer / Finder /
  external apps.

## 6. Transfer history

- Grid view with thumbnails, skeleton loading states, `Open Downloads Folder`, refresh (F5,
  re-scans the directory and clears thumbnail caches).
- **Multi-selection engine**:
  - Single click — focus and highlight one card.
  - Ctrl/Cmd + click — toggle individual items in/out of the selection.
  - Shift + click — contiguous range from the active anchor item.
  - Rubberband marquee drag on the empty canvas (Ctrl/Cmd unions with previous selection).
  - Keyboard: Ctrl/Cmd + A select all, Escape or empty-canvas click clears, Delete/Backspace opens
    a count-guarded confirmation dialog.
- **Context menus** — item menu with batch-adaptive titles (`Open (N items)`, `Send N items to
  Phone`, `Delete (N items)`); canvas menu with `Open Downloads Folder`, `Refresh Listing` (F5),
  `Clear All History` (destructive, confirmed).
- **Deletion semantics** — removes DataStore records only; physical files stay on disk.

## 7. Remote file explorer (phone browsing the PC, over WebSocket)

- `list-shared-folders` / `browse-folder` / `pull-files` / `grant-shared-folder`
  (`FileExplorerRoutes` + `FileExplorerService`), request-scoped replies carrying `requestId`
  resolved via `DexRequestStore`.
- UI: `FileExplorerPanel` / `FileExplorerViewModel` with skeleton placeholders and grid items.
- **Reverse pull** — the desktop can request the phone to push specified files back via standard
  LocalSend upload; progress surfaces in `PullProgressDock`.

## 8. Screen mirroring (view-only, Play-Store-safe)

- `mirror-start` / `mirror-config` / `mirror-stop` over `/ws` (strictly trust-gated;
  `PausedFeatures.SCREEN_MIRROR_ENABLED = true`); video/audio payload metadata advertises QUIC
  port (`48423`), H.264/HEVC codec, and Opus audio, while binary `/ws` frames enforce
  `IMirrorEngine.MAX_MIRROR_FRAME_BYTES`.
- `native/dex-media` supplies H.264/HEVC NAL depacketization, adaptive frame pacing/jitter
  buffering, and zero-copy MP4 muxing for local recordings.
- `MirrorWindow` — portrait/landscape rotation toggle; incoming frames decode off the UI
  thread (malformed frames keep the last good bitmap instead of crashing composition).

## 9. Clipboard Hub & Privacy Guard

- `clipboard-push` v2 (text + `imageTransferId` image clips up to 15 MB) and backward-compatible
  `set-clipboard` in `ClipboardHubService` + `ClipboardHistoryEngine`.
- **Automatic privacy guard** (`ClipboardPrivacyPolicy`, `OtpDetector`): blocks syncing/saving
  password-manager sensitive flags (`ExcludeClipboardContentFromMonitorProcessing` /
  `CanIncludeInClipboardHistory` on Windows via `dex-win-bridge`, `org.nspasteboard.ConcealedType`
  / `TransientType` on macOS via `dex-mac-bridge`, `EXTRA_IS_SENSITIVE` on Android 13+),
  never saves 6–8 digit OTP codes in history, supports per-app exclusions, Incognito pause,
  content-hash + TTL echo loop prevention, and `SmartContextChipParser` (URLs, addresses/`geo:`,
  emails, UPS/FedEx/USPS/DHL tracking).
- **Tier split** (`FeatureGate`): Free retains up to 10 recent local clips; Pro unlocks unlimited
  searchable history and pinned clips.

## 10. Google account (desktop)

- **Browser OAuth sign-in** — Google sign-in with the redirect routed through the app's loopback
  listener on port 48425; the verified email becomes the desktop's identity (identity hash).
- **`LoopbackControlApi`** — one lazy in-process HTTP client for sign-in / email / sign-out calls
  against the app's own loopback control plane (28425).
- **Profile header** — renders the real Google avatar (fetched and decoded off the UI thread) with
  a bundled placeholder fallback; honest signed-out state, no fabricated fallbacks.

## 11. Desktop shell and UX

- **Floating dock card** — `DockedWindowStateController` with placement kinematics, magnetic
  snapping, focus-loss guard, and drag-release detection via the low-level `WH_MOUSE_LL` mouse hook
  (`GlobalMouseButtonHook`) on Windows with a polling fallback on macOS.
- **Wiggle-to-open** — `WiggleToOpenService`: shake the mouse while holding a button to re-show the
  dock (reversal-threshold based, false-trigger resistant).
- **Global shortcut** — `Win+Shift+D` toggles the dock card (`GlobalShortcutService`,
  `WH_KEYBOARD_LL` hook, single-hook guard, Windows only).
- **Corner overlay host** — `CornerOverlayHost` + `OverlayManager`: notification banners, message
  toasts, transfer overlays, live incoming phone call alerts (`CallOverlayBridge` +
  `CallSyncState` + `call-state`/`call-action` over trusted `/ws` with Decline, Answer, Silence,
  End, looping in-memory ringtone, and DND mute semantics), overlay sound service
  (`OverlaySoundService`), with Do-Not-Disturb semantics (DND suppresses; full silence means
  closing the app).
- **In-app panels** — Main Menu Column, Top Actions Panel, Quick Action Bar, Device List Panel
  (animated connect sequence), Device Status Panel, Bottom Dock Panel, drag pill handle.
- **Inbound pairing dialog** — AirDrop-style modal alert with Decline/Accept pills.
- **Desktop shutdown coordination** — `DesktopShutdownCoordinator` sequences teardown with a
  bounded pending DataStore flush.
- **Overlay testing playground** — internal dev surface for overlay previews.

## 12. Settings panel

1. **Connection** — Do Not Disturb switch, UPnP port forwarding toggle.
2. **Dev Tools** — ADB connect and auto-connect hotspot.
3. **Account** — Google sign-in state, profile, sign-out.
4. **Appearance** — theme: System / Dark / Light.
5. **Interaction** — Wiggle-to-Open toggle plus a read-only global shortcut reference card.

## 13. Design system (`core/designsystem`)

- Theme with neutral large-area surfaces (offwhite #F2F2F7 light / #111318 dark; surfaceContainer
  ladder #111318 / #1E1E20 / #2F3033) and chromatic roles mapped from the shared Apple palette in
  `DeXColors.kt` (primary blue, secondary indigo, tertiary purple, error red, toggle green).
- Frosted-glass surfaces (`frostedSurface` with directional shiny glare rim), `bubbleFluidity`
  physics, glass overlay components (alert dialogs, confirmation popups, stacked screens,
  notification stack, message toasts).
- Ambient smoke haze background (`AmbientSmokeBackground`, static composition ported from Android).
- Fluent icon set (generated from `scripts/fluent_icons.json`) and Lottie device-connected
  animations (`device_connected.json`, `watch_connected.json`).

## 14. Persistence (`core/data`, DataStore) & Shared Domain (`core/domain`, `core/network`)

- `DeviceConfig` — identity (fingerprint, email, googleSub, identity hash rotation), DND state.
- `DeviceManager` — paired fingerprints, tokens (`TokenCodec`), first-pair times.
- `TransferHistory`, `PcMemory`, `WallpaperState` (consumed by `DesktopWallpaperService` /
  `DesktopWallpaperWatcherService` in `core/network`), `PunchState`, `TransferState`, `ProtocolDto`,
  `DeXPorts`, `HashUtils`.
- **Wave 1–2 DataStores & Native Bindings**: `BatteryAlertPrefsStore`, `ClipboardHistoryDataStore`,
  `DataStoreEntitlementStorage`, `DataStoreOfflineQueueStorage`, `DataStorePhotoBackupIndexStorage`,
  `HandoffHistoryStore`, `NotificationPrefsStore`, `RotatingBleBeacon` (HMAC-SHA256 rotating UUID),
  and `NativeBridgeBindings` (`dex-media`, `dex-store`, `dex-win-bridge`, `dex-mac-bridge` with
  pure-Kotlin/JVM fallbacks).
- **Capability Negotiation & Entitlements**: `hello-caps` (`Capabilities` in `core/protocol`,
  `CapabilityRegistry` in `core/domain`) and single-policy `FeatureGate` (`FREE` `$0` vs `PRO`
  `$29` one-time aligned with `docs/ROADMAP.md` Section 4).
- **Shared Continuity Services (`core/domain` + `core/network`)**:
  - `ConnectionDoctorEngine` / `ConnectionDoctorService` (firewall, VPN, network profile, local
    network/mDNS diagnostics).
  - `MultiDevicePolicy` (PC-to-PC and Phone-to-Phone parity; Free allows 1 active pair, Pro unlocks
    unlimited pairs and PC-to-PC).
  - `OfflineQueueEngine` / `OfflineQueueCoordinator` (dual CONTROL/DATA lanes, 24h link / 7d file
    expiry, mtime+size integrity checks, LAN auto-drain in Free vs E2EE WAN relay in Pro).
  - `HandoffParser` / `HandoffService` (web/map/video timestamp extraction with strict
    `http`/`https`/`geo` scheme allowlist) & `TimelineAggregator` / `TimelineRepository`.
  - `BatteryAlertEngine` / `BatteryMonitorService` (two-way low-battery & unplug-target hysteresis
    alerts + quiet hours).
  - `NotificationMirrorEngine` / `NotificationMirrorService` (per-app mute, 1–30d dismissed
    retention, call-ring auto-pause, rotating BLE / LAN proximity hold state).
  - `PhotoGalleryService`, `PhotoBackupPlanner` / `PhotoBackupService` /
    `DesktopPhotoBackupFileWriter` (BLAKE3 dedup index + `YYYY/MM` backup storage, Wi-Fi-only
    toggle, Pro-gated).
  - `PlayOnPhoneRouter` / `MediaContinuityService` / `MediaStreamRegistry` / `MediaStreamRoutes`
    (two-way Now Playing transport control + 3-path Pro Play on Phone routing).

## 15. Platform layer (`composeApp/.../platform`)

- `DesktopEnvironment` — centralized OS detection (Windows / macOS).
- `DisplayCoordinateSpace`, `DockCardMetrics`, `TaskbarWorkAreaProvider` —
  multi-display geometry and dock placement.
- `GlobalMouseButtonHook` (WH_MOUSE_LL), `MouseInputProvider`, `ShiftKeyState` — native input.
- `KermitSlf4jBridge` — logging (Kermit over slf4j).
- `AdbManager` — resolves adb from PATH, else downloads and extracts Google platform-tools
  (Windows/macOS), cached for the process lifetime.

## 16. Security hardening (as implemented)

- TLS certificate generation for the HTTPS listener (`core/network/.../security`).
- Punch rendezvous restricted to trusted sessions; constant-time token and nonce comparisons.
- Every Wave 1–2 WebSocket message (`hello-caps`, `clipboard-push`, `handoff-open`, `notif-*`,
  `proximity-state`, `photos-*`, `media-*`, `play-on-phone-*`, `mirror-*`) is trust-gated in
  `WebSocketRoutes` and `MessageHandler`.
- Loopback-only control plane: `/local/settings/*` and `/local/share-target` are served only on
  `127.0.0.1` (28425/48425), never on the LAN-facing listener.
- Authenticated `/api/dex/media/stream/{token}` serves only token-registered files with canonical
  path confinement; plaintext HTTP fallback (48426) serves downloads only.
- Session maps bounded against unbounded-growth DoS (advisor-plan hardening, all DONE).

## 17. Companion projects & native crates

- **DeX Android app** (`DeX/app`) — standalone Gradle build (`DeX/`), LocalSend-compatible receiver,
  discovery (NSD + UDP multicast), WebSocket client, background upload/download/punch workers,
  view-only `MediaProjection` + `AudioPlaybackCapture` screen mirroring, Google Credential Manager
  sign-in, share target + `PROCESS_TEXT`, prominent disclosures (Notification Access, Photo/Video),
  and Play Store pre-flight gate (`scripts/play_preflight.sh` — zero banned permissions, 16 KB `.so`).
- **DeXShareTarget** (`DeXShareTarget/`, Rust `windows-rs`) — zero-.NET Windows WinRT Share Target
  executable (`ShareTargetActivatedEventArgs` -> loopback `POST 127.0.0.1:28425/local/share-target`).
  The retired C#/.NET implementation lives read-only in `Archived_Legacy_WPF/`.
- **Native Rust & Swift crates** (`native/`, `native/dex-quic/`, `native/dex-mac-bridge/`) —
  `dex-quic` (HTTP/3 QUIC transport + media/thumbnail codecs), `dex-media` (BLAKE3, NAL framing,
  jitter pacer, MP4 muxer), `dex-store` (AEAD WAL + FTS5 index), `dex-win-bridge`, and
  `dex-mac-bridge` (Swift package validated on `macos-14` CI).
- **Cloud Relay & Sync Host** (`server/rust/`) — Rust `axum`/`tokio` service (`dex-server`)
  implementing HLC delta sync, punch rendezvous, E2EE streaming relay, E2EE offline mailbox, and
  multi-device roster presence.
- **Website** (`website/`) — Astro + Tailwind static site aligned with `docs/ROADMAP.md`.

## 18. Engineering

- `core/*` modules are Kotlin Multiplatform (`jvm("desktop")` + `android` targets); `composeApp` is
  `jvm("desktop")`; `DeX/` is the standalone Android Gradle build (`ANDROID_HOME`).
- Quality gates: `spotlessCheck` formatting, Kotlin desktop test suites (`:core:*:desktopTest`,
  `:composeApp:desktopTest`), Rust checks (`cargo fmt --check`, `cargo clippy -- -D warnings`,
  `cargo test`), Swift checks (`swift build && swift test` on macOS), Astro `npm run check &&
  npm run build`, and `scripts/play_preflight.sh`.
- Packaging: MSIX/MSI/DMG packaging pipeline (`composeApp/packaging/windows/`, `.github/workflows/release-desktop.yml`),
  Android NDK r28 16 KB `.so` build (`scripts/build-android-quic.sh`), and `.github/workflows/validate.yml`.
- Process: `advisor-plans/` ledger, `docs/` references (`ROADMAP.md`, `IMPLEMENTATION_PLAN.md`,
  `PROTOCOL.md`, `ARCHITECTURE.md`), and `CHANGELOG.md`.

## Canonical verification commands

```bash
# Shared core modules (JVM desktop)
./gradlew :core:data:desktopTest :core:designsystem:desktopTest :core:network:desktopTest :core:protocol:desktopTest :core:domain:desktopTest :core:sync:desktopTest --console=plain
./gradlew spotlessCheck --no-configuration-cache --console=plain

# Desktop app
./gradlew :composeApp:desktopJar :composeApp:desktopTest --console=plain

# Rust crates
(cd native && cargo fmt --check && cargo clippy --workspace --all-targets -- -D warnings && cargo test --workspace)
(cd native/dex-quic && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test && cargo clippy --no-default-features --all-targets -- -D warnings && cargo test --no-default-features)
(cd server/rust && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test)
(cd DeXShareTarget && cargo fmt --check && cargo clippy --all-targets -- -D warnings && cargo test)

# macOS Swift bridge (macOS 13+ / CI macos-14)
(cd native/dex-mac-bridge && swift build && swift test)

# Android app + Google Play pre-flight audit
(cd DeX && sh ./gradlew :app:assembleDebug :app:testDebugUnitTest --console=plain)
bash scripts/play_preflight.sh --apk DeX/app/build/outputs/apk/debug/app-debug.apk

# Website
(cd website && npm ci && npm run check && npm run build)
```

