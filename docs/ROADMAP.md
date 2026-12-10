# DeX — Product Roadmap & Feature Blueprint

> Status: Active development (no rush to ship; Play Store & App Store quality first).
> Companions: [ARCHITECTURE.md](ARCHITECTURE.md), [PROTOCOL.md](PROTOCOL.md), [IMPLEMENTATION_PLAN.md](IMPLEMENTATION_PLAN.md), [FEATURES.md](../FEATURES.md).

## 1. Product Vision & Principles

DeX is a fast, local-first, cross-platform continuity app connecting **Windows, macOS, Android** (and planned **iOS / iPadOS / Wear OS**) with an Apple-grade floating glass UX and optional encrypted cross-network sync.

Design guardrails locked in for this roadmap:
- **Google Play Store & App Store safe by construction:** Zero ADB, zero Wireless Debugging, zero root, zero Shizuku, zero Android Accessibility Service hacks, zero All-Files Access (`MANAGE_EXTERNAL_STORAGE`), and zero restricted SMS/Call Log permissions.
- **No bloat:** Every feature must earn its place in daily life. Power-user gadgets and remote-control Swiss-Army-knife tools are intentionally out of scope.
- **Clean-room MIT codebase:** All features are designed and written natively for DeX's own Kotlin Multiplatform + Rust architecture (never copied from GPL-licensed third-party codebases).
- **Speed without artificial trade-offs:** CPU-heavy, latency-sensitive, and Windows OS-bridge paths belong in Rust; OS-mandatory Binder/Swift APIs and thin KMP control planes stay in their native languages where forcing Rust would hurt maintainability or speed.

---

## 2. Play Store Permissions Policy

Decisions applied to [`DeX/app/src/main/AndroidManifest.xml`](../DeX/app/src/main/AndroidManifest.xml):

| Permission | Decision | Rationale |
| :--- | :--- | :--- |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | **Removed** | Unused in code and frequently rejected by Google Play. Guide users to standard Android Battery Settings instead. |
| `SYSTEM_ALERT_WINDOW` | **Removed** | Triggers extra Play review scrutiny. `ShareTargetActivity` now always uses its clean, Play-Store-safe translucent bottom sheet. |
| `READ_MEDIA_IMAGES` / `READ_MEDIA_VIDEO` / `READ_MEDIA_AUDIO` | **Kept (submission-gated)** | Powers `MediaPickerTray` plus core **PC Camera Roll** and **Auto Photo Backup**. **Do not submit to Google Play until PC Camera Roll & Auto Photo Backup are complete**, and update onboarding text + submit the Play Console Photo/Video declaration form with a short demo video proving backup/gallery access is a core feature. |
| `NotificationListenerService` *(to be added in Phase 5)* | **Allowed with disclosure** | Powers Phone Notifications on PC (two-way dismiss, inline replies) and Phone Now Playing controls. Requires an explicit in-app prominent disclosure screen before opening Android Notification Access settings. |
| `READ_SMS`, `SEND_SMS`, `READ_CALL_LOG`, `BIND_ACCESSIBILITY_SERVICE`, `MANAGE_EXTERNAL_STORAGE`, `REQUEST_INSTALL_PACKAGES` | **Never request** | High Play Store rejection/suspension risk and unnecessary for DeX's product scope. |

---

## 3. Locked-In Feature Set

### Already Built (Baseline)
- Fast LAN transfers over HTTP/3 QUIC (`native/dex-quic`) + NAT punch + E2EE Cloud Relay + LocalSend v2 compatibility
- Floating glass dock on Windows & macOS, wiggle-to-open, global shortcut, native drag-and-drop in and out, Windows Share Target (`DeXShareTarget`)
- QR & 6-digit PIN pairing + Google account instant mutual trust
- Transfer history grid with multi-select, Remote File Explorer (phone browsing PC shared folders), basic text clipboard sync, basic phone battery telemetry, and paused view-only `MirrorWindow`

### Planned Feature Additions

1. **Photos on PC & Auto Photo Backup**
   - Live **PC Camera Roll** grid in the desktop app showing recent phone photos and screenshots, with native drag-and-drop straight into desktop apps or Explorer/Finder.
   - Optional **Auto Photo Backup** copying new phone photos/videos into `Year/Month` folders on the PC (non-destructive, Wi-Fi-only toggle, deduplicated).
   - Retains the custom glass `MediaPickerTray` on Android.

2. **Clipboard Hub**
   - Two-way **text + image/screenshot** clipboard sync.
   - **Searchable Clipboard History** inside the PC dock with pinned items (reorderable), **Incognito pause** (sync without saving to history/timeline), history size/expiry limits, and an **app exclusion list** (keep chosen PC apps out of history).
   - **Smart action chips** on incoming clips (one click to Open link, Open in Maps, Track package, or Email).
   - **Automatic privacy guard:** Respects password-manager sensitive flags (`EXTRA_IS_SENSITIVE` on Android 13+, Windows clipboard monitor-exclusion formats, macOS `org.nspasteboard.ConcealedType`) and never persists 2FA verification codes in history.
   - **Clean Android background sending:** Android Share menu + highlighted-text **"Send to DeX"** action (`PROCESS_TEXT`) — no Quick Settings tile clutter.

3. **Offline Send Queue**
   - Drop files, images, or links onto an offline or sleeping device.
   - Queued items persist safely with type-appropriate expiry and deliver automatically in order the moment the target reconnects (locally on LAN or over the E2EE Cloud Relay for Pro users).

4. **Full Handoff**
   - One click/tap to immediately open webpages, street addresses / map links, and videos (**at the exact playback timestamp**) on the paired device.

5. **Phone Notifications on PC *(Android)***
   - Real-time notification mirroring into DeX's desktop overlay & notification panel.
   - Two-way dismissal (clear on one device, cleared on the other).
   - **Inline replies** for WhatsApp, Telegram, Signal, SMS, and other chat apps via Android's `RemoteInput` (no SMS permissions required).
   - Searchable **dismissed notification history** (configurable retention).
   - **Auto-pause PC media** when an incoming phone call notification rings.
   - **"Hold notifications when I walk away from my PC":** Phone monitors PC proximity (Bluetooth LE beacon with LAN fallback) and holds pop-ups while you're away from your desk, syncing quietly when you return.

6. **Polished View-Only Screen Mirroring (Phone → PC)**
   - Unpause and upgrade `MirrorWindow` using standard Play-Store-safe Android `MediaProjection`: smooth hardware-accelerated H.264 video, phone playback audio (`AudioPlaybackCapture` on Android 10+), 1-click screenshot straight to PC clipboard, and local MP4 screen recording.

7. **Media & Video Continuity**
   - **Two-Way Media Controls ("Now Playing"):** Play, pause, previous, next, seek bar, and volume for PC media from your phone, and for phone media from your PC dock.
   - **"Play on Phone":** Hand off what's playing on your PC to continue watching on your phone — opens protected streaming services (Netflix/Disney+) at the link, streams local video files directly from the current timestamp, or streams browser/window video + audio live.

8. **Two-Way Battery Alerts**
   - Builds on existing phone telemetry and adds laptop battery reporting from desktop to phone.
   - PC alerts when phone battery drops low or reaches a configurable unplug target (e.g., 80%); phone alerts when a connected laptop battery is low.

9. **Full Multi-Device Parity**
   - **First-class PC-to-PC pairing** (Windows ↔ macOS ↔ Windows) for file drops, offline queue, Clipboard Hub, Handoff, and battery alerts — no phone required.
   - **Phone-to-Phone & Phone-to-Tablet parity** for all of the same continuity features (not just file transfers).

10. **Connection Doctor & Unified Searchable Timeline**
    - **Connection Doctor:** 1-click self-diagnostic tool checking Windows Firewall rules, Public vs Private network profile, VPN routing, mDNS/UDP multicast reachability, and Android background battery restrictions (wires up the currently unused troubleshoot dialog).
    - **Unified Searchable Timeline:** Combines Transfer History, Clipboard History, and Handoff links into one searchable, day-grouped feed filterable by device and category.

---

## 4. Free (\$0) vs Pro (\$29 One-Time) Split

Aligned with [`website/src/data/site.ts`](../website/src/data/site.ts):

| Tier | Included Features |
| :--- | :--- |
| **Free (\$0 forever)** | Local Wi-Fi transfers & LocalSend v2 interop, QR/PIN pairing, basic two-way clipboard sync (with password/2FA privacy guard), Handoff, Phone Notifications + inline replies, Now Playing media controls, view-only Phone → PC mirroring, two-way battery alerts, Connection Doctor, local Timeline, and basic PC Camera Roll viewing. |
| **Pro (\$29 one-time)** | Everything in Free, PLUS: Cross-network / Internet Relay & NAT punch transfers, **Auto Photo Backup**, **Unlimited Clipboard History & Pinned Clips**, **Offline Queue across the internet (WAN)**, **Play on Phone**, **Walk-away notification hiding**, and **Unlimited Multi-Device** (PC-to-PC + all phones & tablets). |

---

## 5. Explicitly Excluded Features (Out of Scope)

Do **not** add these unless a future product decision explicitly revisits them:
- Any feature requiring Android `Elevated` / ADB / Wireless Debugging / Shizuku / Root or Android Accessibility Service (individual phone app windows, touch-controlled phone mirroring, silent background Android clipboard sniffing, remote app uninstall/force-stop, game key-mapping, pushing PC mouse onto phone).
- Dedicated SMS inbox and Call Logs / Dialer (Play Store restricted; blocked on iOS).
- Continuity Camera (Take Photo / Document Scan), Device Self-Chat, and Phone Voice Recorder.
- Automatic Folder Sync, browsing/mounting phone folders in Explorer/Finder, and Reverse Mirroring (PC screen on phone).
- Phone as Webcam, Wireless PC Speaker, standalone Phone Sound on PC, and Phone as PC Microphone.
- PC remote controls from phone (Touchpad, Air Mouse, Presentation Remote, Macro Deck, Lock/Sleep/Wake PC, Find My Device) and Phone Hardware Quick Controls (Flashlight, Brightness, DND, Ringer).
- Mouse-across-two-PCs, no-code Automations engine, Global Command Palette, Android Home-Screen Widgets, Dynamic-Island top pill, Desk Clock mode, and Discord status sync.
