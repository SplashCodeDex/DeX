# DeX — Feature Implementation Plan & Rust Architecture Guide

> Companion to [ROADMAP.md](ROADMAP.md), [ARCHITECTURE.md](ARCHITECTURE.md), and [PROTOCOL.md](PROTOCOL.md).
> Every design choice here respects DeX's live module layout (`core/*`, `composeApp`, `DeX/app`, `native/dex-quic`, `DeXShareTarget`, `server/rust`) and MIT / commercial Pro licensing.

---

## 1. Clean-Room Policy: Why We Cannot Copy-Paste NectarLink

Before writing code, two hard facts apply to referencing `thtbee/nectarlink`:

1. **License incompatibility (legal blocker):**
   - DeX is **MIT-licensed** and ships a commercial **\$29 Pro** product (with an upcoming iOS App Store release).
   - NectarLink's `android/` and `desktop/` apps are **GPL-3.0-or-later** (strong copyleft) and its `core/` crates are **MPL-2.0** (file-level copyleft).
   - Copy-pasting GPL-3.0 code from NectarLink into DeX would legally require releasing the entire combined DeX app under GPL-3.0 (breaking MIT and letting anyone redistribute Pro for free). Even MPL-2.0 files require keeping those files publicly licensed under MPL-2.0 with attribution.
2. **Stack mismatch (technical blocker):**
   - NectarLink is **Qt Quick / QML + C++ (`cxx-qt`) + Rust `iroh` + CBOR + UniFFI + SQLite**.
   - DeX is **Kotlin Multiplatform (`core/*`) + Compose Multiplatform Desktop + Jetpack Compose Android + Rust `quinn`/`h3` (`native/dex-quic`) + WebSocket JSON + LocalSend v2 + Rust `axum` Cloud Relay**.
   - Even if the licenses matched, Qt/QML UI and `iroh`/CBOR/UniFFI glue cannot drop into Compose Multiplatform and `core/protocol`.

**What we DO instead (clean-room engineering):**
Use NectarLink purely as public domain inspiration for **UX ideas and OS lessons learned** (e.g., Android 13+ `EXTRA_IS_SENSITIVE`, Windows SMTC media session handling, BLE proximity behavior, Play Store policy boundaries), and write **100% original MIT code** tailored directly to DeX's architecture.

---

## 2. Rust vs Kotlin vs Swift — Placement & Honest Trade-Offs

DeX already compiles Rust for Desktop (Windows/macOS) and Android (`cargo-ndk`, 16 KB page-aligned `.so` via `native/dex-quic`), plus `DeXShareTarget` (`windows-rs`) and `server/rust` (`axum`). Here is exactly where Rust gives maximum speed with zero/minimal trade-off — and where forcing Rust would introduce real trade-offs:

### Where Rust Wins (Build in Rust)

| Crate / Location | Responsibilities | Why Rust | Honest Trade-Off |
| :--- | :--- | :--- | :--- |
| **`native/dex-quic`** *(extend existing)* | HTTP/3 QUIC file transfers, batch thumbnail streaming, offline queue streaming, direct byte-range video streaming for *Play on Phone* | Already built & unified on Desktop + Android; saturates Wi-Fi with zero JVM buffer bloat | Minimal — just adding stream endpoints alongside existing QUIC client/server |
| **`native/dex-media`** *(new workspace crate, linked into `dex-quic` or standalone `.so`/`.dll`/`.dylib`)* | 1. **BLAKE3 fast file & photo hashing** (Photo Backup dedup)<br>2. **H.264/HEVC NAL depacketizer, frame pacer & jitter buffer** (Screen Mirroring + Play on Phone)<br>3. **Zero-copy MP4 recording muxer** (Mirroring recordings) | 5–10× faster hashing than JVM; eliminates JVM GC pauses that cause micro-stutters in 60–120 fps video streams; shared identically across Windows, macOS, Android, and future iOS | Hardware video decode/encode still calls OS codecs (MediaCodec on Android, Media Foundation on Windows, VideoToolbox on macOS); Rust handles framing, pacing, hashing, and MP4 muxing |
| **`native/dex-store`** *(new Rust crate: `rusqlite` + FTS5 + AEAD encryption)* | Encrypted local database & sub-millisecond full-text search for **Unified Timeline**, **Clipboard History + Pins**, **Offline Send Queue**, and **Photo Backup dedup index** | Instant FTS5 search over tens of thousands of entries; single audited encryption layer (`chacha20poly1305` / `aes-gcm`) shared across Windows, macOS, Android, and iOS | **Trade-off to know:** Requires a thin JNI/C-FFI boundary + bundling SQLite inside the Rust native lib (~800 KB–1.2 MB per ABI). *Alternative:* SQLDelight in KMP `core/data` avoids FFI glue at the cost of per-platform encryption plumbing and slightly higher JVM memory. **Recommendation:** Rust `dex-store` wins if you want uniform speed + single encryption engine across 4 platforms. |
| **`native/dex-win-bridge`** *(Windows-only Rust crate using `windows-rs`, matching `DeXShareTarget/`)* | 1. Event-driven **Windows Clipboard listener**, PNG/DIB image read/write, foreground app process name (exclusions), and `ExcludeClipboardContentFromMonitorProcessing` password detection<br>2. **Windows SMTC** (`GlobalSystemMediaTransportControls`) for Two-Way Now Playing<br>3. **Windows BLE Advertiser** (`BluetoothLEAdvertisementPublisher`) for Walk-Away proximity beacon<br>4. **Windows Graphics Capture** (`Windows.Graphics.Capture`) for *Play on Phone*<br>5. **Connection Doctor** probes (Windows Firewall, network profile Public/Private, VPN/adapter routes)<br>6. **Windows Laptop Battery** telemetry (`GetSystemPowerStatus`) | Replaces fragile JNA polling with zero-overhead native WinRT/Win32 APIs; reuses the exact `windows-rs` toolchain already proven in `DeXShareTarget` | Windows-only native `.dll` (already part of your Windows MSIX packaging pipeline) |

### Where Forcing Rust Has a Real Trade-Off (Keep in Native Language)

| Layer | Recommended Language | Honest Trade-Off If Forced Into Rust |
| :--- | :--- | :--- |
| **macOS OS Bridge** (`native/dex-mac-bridge`: `NSPasteboard` images + concealed flag + frontmost app, `CoreBluetooth` BLE beacon, `ScreenCaptureKit` for Play on Phone, Media controls, macOS battery & firewall probes) | **Thin Swift `.dylib` with `@_cdecl` C ABI** (called by JVM or Rust) | **Real trade-off:** Modern Apple frameworks like `ScreenCaptureKit` and `CoreBluetooth` are Swift/Obj-C first. Writing raw `objc2` bindings in Rust takes 3× longer, has weaker compiler checks, and breaks more easily across macOS SDK updates. A tiny Swift C-ABI library runs at full native speed with zero GC and first-class Apple SDK safety. |
| **Android OS Services** (`NotificationListenerService`, `MediaStore`, `MediaSessionManager`, `MediaProjection`, `AudioPlaybackCapture`, `BluetoothLeScanner`, `ClipboardManager`, `WorkManager`) | **Kotlin** (`DeX/app`), streaming heavy payloads (bytes, video NALs, hashes) into Rust | **Real trade-off:** Android forces all system services through Kotlin/Java Binder APIs. Wrapping Binder calls in Rust adds JNI round-trip overhead and crash risk for zero speed benefit. |
| **Control Protocol, State Machines & Cloud Sync** (`core/protocol`, `core/domain`, `core/sync`) | **Kotlin Multiplatform (`commonMain`)** | **Real trade-off:** Control messages are tiny (~200-byte JSON envelopes) already shared cleanly across Desktop, Android, and planned iOS/Wear OS. Moving them to Rust adds FFI serialization overhead (actually slower than staying in Kotlin) and duplicates your existing KMP shared core. |

---

## 3. Shared Wire Protocol Additions (`core/protocol` + `docs/PROTOCOL.md`)

All new features follow DeX's single-source-of-truth contract in `core/protocol` (`MessageTypes`, `FieldNames`, `ProtocolEnvelope`) with golden-fixture tests and trusted-session enforcement on `/ws`:

1. **Capability Negotiation (`hello-caps`):**
   - Sent immediately after a session becomes trusted so peers never expose UI for features an older peer or different OS (e.g., iOS without Notification mirroring) doesn't support.
   - Capabilities: `photos.browse`, `photos.backup`, `clipboard.image`, `clipboard.history`, `queue.offline`, `handoff.open`, `notifications.mirror`, `notifications.reply`, `proximity.ble`, `mirror.view`, `mirror.audio`, `media.control`, `media.play_on_phone`, `battery.alerts`, `peer.pc_to_pc`.
2. **New Message Families (all trust-gated on `/ws`):**
   - `clipboard-push` (v2): `{ id, kind: "text"|"image", text?, mime?, imageTransferId?, sensitive: bool, sourceApp?, incognito: bool }`
   - `handoff-open`: `{ url, kind: "web"|"map"|"video", timestampSec?: long, title? }`
   - `notif-post` / `notif-update` / `notif-dismiss` / `notif-reply` / `notif-hold-state`
   - `proximity-state`: `{ state: "near"|"away"|"unknown", reason: "ble"|"lan"|"timeout" }`
   - `photos-list` / `photos-thumbs` / `photos-backup-manifest` (metadata over `/ws`; bulk thumbnails & full-res originals streamed over `native/dex-quic` HTTP/3)
   - `media-state` / `media-command` / `play-on-phone-offer` / `play-on-phone-start`
   - `telemetry` (extend existing): add `isCharging: bool`, `lowAlertThreshold?`, `unplugTargetPct?`, and send Desktop → Phone laptop battery updates as well.
   - `mirror-start` / `mirror-config` / `mirror-stop` (unpause `PausedFeatures.SCREEN_MIRROR`; route H.264/Opus binary frames over QUIC datagrams/streams instead of JSON WebSocket to prevent head-of-line blocking!).

---

## 4. Phased Implementation Plan

Each phase is independently testable and ships clean value without blocking later phases.

### Phase 0 — Play Store Hygiene & Shared Foundation
- [x] Remove `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` and `SYSTEM_ALERT_WINDOW` from `DeX/app/src/main/AndroidManifest.xml`, retire `ShareOverlayWindow.kt`, and standardize `ShareTargetActivity` on the translucent bottom sheet.
- [x] Add `hello-caps` capability negotiation to `core/protocol` + golden-fixture tests + `WebSocketRoutes` trust gate.
- [x] Add a clean `FeatureGate` / entitlement interface in `core/domain` (`Free` vs `Pro`) so every Pro feature checks one central policy rather than scattering paywall logic across UI files.
- [x] Set up a Cargo workspace under `native/` (`dex-quic`, `dex-media`, `dex-store`, `dex-win-bridge`) + `native/dex-mac-bridge` Swift package stub in CI.

### Phase 1 — Connection Doctor & True Multi-Device Parity (PC-to-PC + Phone-to-Phone)
- **Connection Doctor:**
  - Wire up the currently unused troubleshoot dialog (`advisor-plans/README.md` `BUG-UI-01`) into Settings and the disconnected-device state.
  - Windows (`dex-win-bridge`): check Windows Firewall inbound rules on TCP 48424 / UDP 48423, detect Public vs Private network profile, flag active VPN tunnel interfaces, and test UDP multicast loopback.
  - macOS (`dex-mac-bridge`): check macOS Local Network permission & Application Firewall status.
  - Android: check Nearby Wi-Fi permission, Wi-Fi connected state, and Battery Optimization status (with a direct link to standard Android Battery Settings — no banned manifest permission).
- **PC-to-PC & Phone-to-Phone Parity:**
  - Audit `DeviceListPanel`, `PairingEngine`, and `WebSocketEngine` so two desktops (Windows ↔ macOS ↔ Windows) and two mobile devices share the exact same trusted-session lifecycle, roster presence, and capability exchange.
  - Gate unlimited simultaneous multi-device pairings (>1 active pair or PC-to-PC) behind the `Pro` entitlement per `ROADMAP.md`.

### Phase 2 — Offline Send Queue
- **Storage (`native/dex-store`):** Persistent queue table (`queue_id`, `target_fingerprint`, `kind`, `payload_ref`, `mtime`, `byte_size`, `created_at`, `expires_at`, `state`).
  - Default expiry: 24 hours for clipboard/Handoff links; 7 days for files/images.
  - Integrity check before draining: verify file `mtime` & size before sending; surface a clear error instead of silently sending a modified/deleted file.
- **Drain Engine (`core/domain` + `core/network`):**
  - Dropping files or sending links to an offline paired device enqueues immediately (replacing the current "no device connected" dead-end toast).
  - Auto-drains FIFO when the target reconnects on LAN (Free) or immediately routes through the E2EE Cloud Relay (`server/rust`) when online over WAN (Pro).
  - Control items (clipboard/Handoff) drain in their own lane so a 2 GB queued video never blocks a copied link.
- **UI:** Compact "Waiting to send" bar in the desktop floating dock and Android device card with per-item Cancel / Cancel All.

### Phase 3 — Clipboard Hub & Unified Searchable Timeline
- **Storage (`native/dex-store`):** Encrypted SQLite + FTS5 database storing unified `timeline_entries` (files, clips, Handoff links) and `clipboard_items` (`pinned`, `pin_order`, `expires_at`, `source_device`, `source_app`, `blob_path`).
- **Desktop Native Clipboard (`dex-win-bridge` & `dex-mac-bridge`):**
  - Event-driven clipboard listener supporting UTF-8 text and PNG/DIB images (capped to a sane size limit, e.g., 15 MB).
  - Privacy guard: inspect `ExcludeClipboardContentFromMonitorProcessing` / `CanIncludeInClipboardHistory` (Windows) and `org.nspasteboard.ConcealedType` / `TransientType` (macOS) so password managers are never synced or logged; regex/heuristic filter keeps 6–8 digit OTP codes out of saved history.
  - App exclusion list: read foreground window process/bundle ID and skip history/sync for user-excluded apps.
- **Android Clipboard (`DeX/app`):**
  - Upgrade `ClipboardSyncManager` to check Android 13+ `ClipDescription.EXTRA_IS_SENSITIVE` (never sync passwords) and support `image/*` URIs.
  - Add `ACTION_PROCESS_TEXT` ("Send to DeX") activity alias + extend `ShareTargetActivity` to accept `text/plain` so users can send selected text/links/clips from any app without Quick Settings tile clutter.
- **Smart Context Chips (`core/domain`):** Pure KMP parser recognizing URLs, street addresses / `geo:` coordinates, email addresses, and major parcel tracking formats (UPS, FedEx, USPS, DHL) — renders one-click action pills on incoming clips.
- **UI:**
  - Upgrade the desktop dock with a **Clipboard Hub** tab (search bar, pinned items above recent, drag-to-reorder pins, Incognito toggle, Clear by time range, app exclusion settings).
  - Upgrade desktop & Android History into the **Unified Searchable Timeline** (grouped by Today / Yesterday / Date, filter chips for All / Files / Clips / Links, device filter, FTS5 instant search).
  - Pro gate: Free keeps recent local history (e.g., last 10 clips); Pro unlocks Unlimited Clipboard History & Pins.

### Phase 4 — Full Handoff & Two-Way Battery Alerts
- **Full Handoff (`core/domain` + platform launchers):**
  - Parse URLs, map links/addresses, and video links (YouTube, Vimeo, Twitch, etc.) preserving exact playback timestamp (`t=` / `#t=`).
  - Receiving device immediately opens the default browser / Maps / video app (with an explicit allowlist of safe schemes: `http`, `https`, `geo` — never local file paths or executable schemes!).
  - Exposed via right-click/share on Android, Share/dock action on Desktop, and Smart Context Chips.
- **Two-Way Battery Alerts:**
  - Desktop (`dex-win-bridge` / `dex-mac-bridge`): read laptop battery % + charging status and emit `telemetry` to connected phones (skipping desktop towers with no battery).
  - Android: include `isCharging` in `WebSocketClientService` telemetry.
  - Alert logic (`core/domain`): trigger once per threshold crossing (hysteresis so hovering at 79–80% doesn't spam), quiet-hours option, configurable low-battery threshold (default 20%) and unplug target (default 80%).

### Phase 5 — Phone Notifications on PC & Walk-Away Proximity Hide
- **Android Notification Listener (`DeX/app`):**
  - Add `DeXNotificationListenerService` with a **mandatory in-app prominent disclosure screen** explaining exactly what is read and that everything stays encrypted between the user's own devices.
  - Forward active notifications (app name, icon hash/cache so icons aren't re-sent every update, title, body, timestamp, conversation messages, `RemoteInput` reply capability, call-category flag).
  - Two-way dismissal + inline reply execution via `PendingIntent` + `RemoteInput` bundle.
  - Per-app hide/mute filter on Desktop; dismissed notification history stored locally in `dex-store` (configurable 1–30 day retention).
  - **Call-ring media pause:** When an incoming call notification arrives, automatically pause active PC media (via Phase 7 media bridge) and resume when the call clears.
- **Walk-Away Proximity Hide *(Pro)*:**
  - Desktop (`dex-win-bridge` / `dex-mac-bridge`): broadcast a rotating, privacy-preserving Bluetooth LE advertisement beacon (rotating UUID derived from paired session secret so third parties cannot track the PC).
  - Android: scan for paired PC's rotating BLE beacon (`BLUETOOTH_SCAN` with `neverForLocation` on Android 12+), with simple **On the same network (LAN)** fallback for older devices or PCs without Bluetooth.
  - While `away`: phone sends `proximity-state: away`, desktop clears visible pop-ups and shows a subtle "Notifications paused while away" status; on return (`near`), syncs current tray quietly without spamming pop-ups.

### Phase 6 — PC Camera Roll & Auto Photo Backup *(Play Store Photo Gate)*
- **Android Media Index (`DeX/app`):**
  - Paged `MediaStore` query for camera roll, screenshots, and albums (sorted newest-first, observing `ContentObserver` for live new-photo notifications).
  - Parallel thumbnail generation (EXIF orientation normalized, JPEG-compressed) streamed in batches over `native/dex-quic` HTTP/3.
- **Fast Dedup & Backup (`native/dex-media` + `native/dex-store`):**
  - Rust BLAKE3 streaming hashes + SQLite backup manifest tracking already-backed-up `(mediaStoreId, size, mtime, blake3)` so photos are never re-copied or duplicated, and deletions on either side never erase backups.
  - Saves into `<BackupRoot>/YYYY/MM/<filename>` (safe filename sanitization for Windows reserved names, non-destructive rename on collisions).
  - Wi-Fi-only toggle so mobile data isn't burned.
- **Desktop Camera Roll UI (`composeApp`):**
  - Virtualized photo grid with album filter (All / Camera / Screenshots / Albums), full-resolution viewer (converting HEIC → preview bitmap on Android when needed while keeping original on drag/save), and native OS drag-out (`FileListTransferable`) straight into Photoshop, Discord, Slack, or Explorer/Finder.
- **Play Store Compliance Checklist (MUST complete before Play submission):**
  - Update `onboarding_step_media_desc` in `strings.xml` to clearly explain **PC Camera Roll browsing & Auto Photo Backup** alongside `MediaPickerTray`.
  - Record a 30-second demo video showing PC Camera Roll browsing + Auto Photo Backup for the Google Play Console Photo & Video Permissions declaration form.

### Phase 7 — Two-Way Media Controls ("Now Playing") & "Play on Phone"
- **Two-Way Now Playing:**
  - Windows (`dex-win-bridge` via SMTC) + macOS (`dex-mac-bridge`): list active desktop media sessions, track metadata, album art (deduped by hash), playback position, play/pause/prev/next/seek, and volume.
  - Android (`DeX/app`): read phone media sessions via `MediaSessionManager` (reusing the Notification Access already granted in Phase 5 — zero new permissions!).
  - Compact Now Playing card inside the Desktop floating dock and Android Home screen.
- **"Play on Phone" *(Pro)*:**
  - Smart 3-path handoff when user clicks **Play on Phone** on Desktop:
    1. **DRM streaming sites** (Netflix, Disney+, Prime Video, etc.): detect protected origin → open link directly on phone via Handoff (`handoff-open`) and pause PC player.
    2. **Local video files** (VLC / desktop media player): serve the file directly over `native/dex-quic` with HTTP byte-range support → Android ExoPlayer/Media3 plays at full native quality starting at the exact timestamp.
    3. **General browser / app video** (e.g., YouTube with PC browser extensions): capture window video + loopback audio via `Windows.Graphics.Capture` (`dex-win-bridge`) or `ScreenCaptureKit` (`dex-mac-bridge`) → encode H.264/Opus → stream over `dex-quic` to phone viewer (read-only, auto-mutes PC speakers while phone watches).

### Phase 8 — Polished View-Only Screen Mirroring (Phone → PC)
- Unpause `PausedFeatures.SCREEN_MIRROR` and migrate video/audio transport off the JSON WebSocket onto dedicated `native/dex-quic` streams/datagrams.
- **Android Capture (`DeX/app`):** Standard Play-Store-safe `MediaProjection` + `MediaCodec` hardware H.264 encoder (adaptive bitrate on congested Wi-Fi) + Android 10+ `AudioPlaybackCapture` for app audio.
- **Desktop Receiver (`native/dex-media` + `composeApp/MirrorWindow.kt`):**
  - Rust depacketizer + frame pacing / jitter buffer feeding hardware decode on Windows (Media Foundation) and macOS (VideoToolbox), with clean software fallback.
  - **1-Click Screenshot:** Grab current decoded frame straight to PC clipboard + Downloads.
  - **MP4 Recording:** Zero-copy Rust MP4 muxer writes incoming H.264 + AAC/Opus packets directly to disk with negligible CPU overhead (no re-encoding!).
  - Keep rotation toggle, fullscreen mode, and clear "View-only (Play-Store-safe)" indicator so users never wonder why taps don't inject.

### Phase 9 — Pro Gating, Website Alignment & Store Pre-Flight
- Enforce Free vs Pro entitlements cleanly via `core/domain` `FeatureGate` (no degraded LAN speed or artificial nags in Free).
- Sync marketing & pricing tables in `website/src/data/site.ts` and landing components with the finalized `ROADMAP.md`.
- Run full Play Store pre-submission audit:
  - Verify `AndroidManifest.xml` has zero banned permissions (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, `SYSTEM_ALERT_WINDOW`, `MANAGE_EXTERNAL_STORAGE`, `BIND_ACCESSIBILITY_SERVICE`, `READ_SMS`, `READ_CALL_LOG`, `REQUEST_INSTALL_PACKAGES`).
  - Verify prominent disclosures exist for Photo/Video access (Camera Roll + Backup) and Notification Access.
  - Verify 16 KB page alignment on all Android Rust `.so` artifacts (`libdex_quic.so`, `libdex_media.so`, `libdex_store.so`).
