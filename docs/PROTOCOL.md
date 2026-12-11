# DeX Desktop — WebSocket Protocol Contract

> Exact wire contract for the control channel. Field names here are canonical; the `count`
> vs `digitCount` mismatch bug happened because this file did not exist. Do not invent
> message types or rename fields without updating both peers and this document.
>
> **Single source of truth (plan 025):** the constants live in `core/protocol`
> (`MessageTypes`, `FieldNames`, `ProtocolEnvelope`) with golden-fixture tests. Desktop
> call sites reference the constants; the Android app keeps a lockstep `ProtocolKeys`
> registry (`DeX/app`) until the shared-core integration phase. A wire-value change must
> land in `core/protocol`, this document, and every peer in the same release.

## Transport

`wss://<host>:48424/ws?fingerprint=<fp>&alias=<urlencoded>[&token=<bearer>]`

- Connections are keyed by the `fingerprint` query parameter (`WebSocketConnectionManager`).
- Unverified sockets are allowed to connect so they can pair; verified sockets present a token.
- Frames: JSON text (`{"type": "...", "data": {...}}`) for control; high-throughput binary media
  streams (screen mirroring H.264/HEVC + Opus audio, batch photo thumbnails, and Play on Phone
  video streams) travel over dedicated HTTP/3 QUIC streams (`DeXPorts.QUIC = 48423`) to avoid
  WebSocket head-of-line blocking.
- INBOUND trust gate: `hello-caps`, `set-clipboard`, `clipboard-push`, `handoff-open`,
  `notif-*`, `proximity-state`, `photos-*`, `media-*`, `play-on-phone-*`, `call-state`,
  `pull-progress`, `telemetry`, `mirror-*`, the `*-reply` family, `device-roster`,
  `peer-endpoint`, and `relay-transfer` are accepted ONLY from a session that PROVED trust (paired token,
  same-account `identity-proof`, or PIN pairing). An untrusted socket may run the
  pairing/identity handshake and nothing else; anything else is dropped and logged
  (`WebSocketRoutes` carries the classification table). `pair-response` and `pin-digit-entered`
  are additionally bound to the fingerprint that owns the pending offer, so a stale or foreign
  peer can never resolve or drive the pairing in progress.
- Capability negotiation: immediately after a session proves trust, both peers exchange
  `hello-caps` listing their supported capability identifiers (`Capabilities` in `core/protocol`).
  Effective peer features are the intersection of local capabilities, remote capabilities, and
  entitlement (`FeatureGate`).

## Message catalogue

Direction is from the **desktop server** perspective. `→` = received by desktop,
`←` = sent by desktop, `↔` = bidirectional (including PC-to-PC and Phone-to-Phone parity).

| Type | Dir | `data` fields | Purpose |
|------|-----|---------------|---------|
| `hello-caps` | ↔ | `capabilities: string[]`, `protocolVersion: int`, `deviceRole?`, `platform?` | Capability negotiation exchanged immediately once a session becomes trusted |
| `pair-request` | → | — | Peer asks to start PIN pairing |
| `pair-prompt` | ← | `pin`, `alias`, `fingerprint` | Server offers its generated PIN (TTL 60 s) |
| `pair-response` | → | `accepted: bool`, `pin?: string` | Peer's answer. Persisted ONLY if `pin` proves knowledge of the offered PIN; bare assertions are rejected (manual Accept still possible) |
| `pair-accepted` | ← | `token`, `fingerprint` | Grant confirmation carrying the freshly minted per-device pairing token and the server's own fingerprint; receiver persists both so reconnects authenticate without re-pairing |
| `identity-challenge` | ← | `nonce: base64` | Sent to untrusted sessions when we are signed in; proof-of-possession of the shared account ID |
| `identity-proof` | → | `mac: base64(HMAC-SHA256(nonce, googleSub))` | Same-account proof. The sub itself never crosses the wire; success upgrades ONLY the live session (no persistence) |
| `pin-digit-entered` | → | `digitCount: int` | Live keystroke telemetry while the peer types (note: field is `digitCount`, inside `data`); applied only from the peer that owns the pending offer |
| `trust-check` | ↔ | `isTrusted: bool`, `fingerprint?: string` | Trust reconciliation; receiver downgrades local trust when peer reports distrust |
| `unpair` | → | `fingerprint` (sender's OWN) | Peer-initiated revocation: server removes that pairing, downgrades the session, and never accepts a third-party fingerprint here |
| `prepare-upload` | ↔ | `PrepareUploadRequestDto { info: RegisterDto, files: Map<id, FileDto> }` | LocalSend v2 transfer offer |
| `pull-progress` | → | `doneFiles`, `totalFiles`, `sentBytes`, `totalBytes`, `currentFile`, `state` (`done`/`cancelled`/`failed` terminal) | Phone reports pull progress; folded into `FileExplorerService.updatePullProgress` |
| `device-roster` | ↔ | `{}` request / `{devices: [{fingerprint, alias, deviceType}]}` | Same-account roster refresh (also periodic 60 s keepalive); membership derived only from PROVEN session identity |
| `public-address` | ← | `address` | PC advertises WAN address; phone auto-fills only if blank |
| `endpoint-info` | ← | `{targetFingerprint, ip, port}` | Resolved punch endpoint for a pending NAT punch (trusted callers only) |
| `peer-endpoint` | → | `{peerFingerprint, ip, port}` | Punch peer announces where to hit it |
| `relay-started` / `relay-error` | ← | — | Relay-transfer fallback ack |
| `relay-offer` | ↔ | `sessionId`, `streamToken`, `relayUrl`, `fileName`, `size`, `fingerprint`, `alias?` | Cloud relay E2EE streaming transfer offer (Plan 032) |
| `set-clipboard` | ↔ | `text`, `imageBase64?` | Legacy clipboard sync push (retained for backward compatibility; echo-guarded) |
| `clipboard-push` | ↔ | `id`, `kind` (`text`\|`image`), `text?`, `mime?`, `imageTransferId?`, `sensitive: bool`, `sourceApp?`, `incognito: bool`, `timestampMs?`, `byteSize?` | Clipboard Hub v2 push with privacy metadata, image transfer ref, and incognito flag |
| `handoff-open` | ↔ | `url`, `kind` (`web`\|`map`\|`video`), `timestampSec?`, `title?` | Full Handoff open command (receivers MUST enforce strict `http`/`https`/`geo` scheme allowlist) |
| `notif-post` / `notif-update` | → | `key`, `packageName`, `appName`, `title?`, `body?`, `timestampMs`, `iconHash?`, `iconBase64?`, `canReply`, `isOngoing`, `isIncomingCall`, `category?`, `messages?` | Real-time Android phone notification mirror push / in-place update |
| `notif-dismiss` | ↔ | `key`, `packageName?` | Two-way notification dismissal |
| `notif-reply` | ← | `key`, `replyText`, `requestId?` | Inline reply executed via Android `RemoteInput` (no SMS permissions) |
| `notif-hold-state` | ↔ | `held: bool`, `reason` (`ble`\|`lan`\|`timeout`), `heldCount: int` | Walk-away notification hold status indicator |
| `proximity-state` | → | `state` (`near`\|`away`\|`unknown`), `reason` (`ble`\|`lan`\|`timeout`), `timestampMs?` | Phone-reported proximity to paired PC (rotating BLE beacon or LAN fallback) |
| `photos-list` | ← | `requestId`, `album?`, `cursor?`, `limit` | Request a page of phone Camera Roll / Screenshots / Album metadata |
| `photos-list-reply` | → | `requestId`, `items: PhotoItemPayload[]`, `nextCursor?` | Paginated Camera Roll metadata response |
| `photos-thumbs` | ← | `requestId`, `mediaIds: string[]`, `thumbSizePx`, `quicStreamPort?`, `quicStreamPath?` | Request batch thumbnail streaming over HTTP/3 QUIC |
| `photos-backup-manifest` | → | `requestId`, `entries: [{mediaId, fileName, mimeType, size, takenAtMs, modifiedAtMs, blake3}]` | Auto Photo Backup candidate manifest for deduplication against PC backup index |
| `photos-backup-ack` | ← | `requestId`, `acceptedIds`, `skippedIds`, `failedIds` | Deduplication & persistence acknowledgement for backup manifest entries |
| `media-state` | ↔ | `sessionId?`, `appName?`, `title?`, `artist?`, `albumName?`, `albumArtHash?`, `playbackState` (`playing`\|`paused`\|`stopped`), `positionMs`, `durationMs`, `volume?`, `canSeek` | Two-way Now Playing media session state |
| `media-command` | ↔ | `command` (`play`\|`pause`\|`toggle`\|`next`\|`previous`\|`seek`\|`set-volume`), `sessionId?`, `positionMs?`, `volume?` | Two-way Now Playing transport control command |
| `play-on-phone-offer` | ← | `sessionId`, `mode` (`handoff`\|`local-stream`\|`live-capture`), `title?`, `url?`, `streamUrl?`, `quicStreamPort?`, `mimeType?`, `timestampSec?`, `codec?`, `audioEnabled`, `muteSource` | Desktop offers to hand off or stream current media to phone |
| `play-on-phone-start` | → | `sessionId`, `accepted: bool`, `mode`, `reason?` | Phone accepts or declines Play on Phone session |
| `wallpaper-updated` | ← | — | Invalidate wallpaper cache |
| `mirror-start` / `mirror-stop` | ↔ | optional `quicStreamPort`, `codec`, `audioEnabled` | Play-Store-safe view-only screen mirroring lifecycle (`MediaProjection` + `AudioPlaybackCapture`); trust-gated |
| `mirror-config` | ↔ | `width`, `height`, `fps`, `quicStreamPort?`, `codec` (`h264`\|`hevc`), `audioEnabled`, `audioCodec?` (`opus`), `bitrateBps?` | Screen mirroring video/audio stream parameters and QUIC media port metadata |
| `list-shared-folders` / `browse-folder` / `pull-files` / `grant-shared-folder` | ← | request-scoped; replies carry `requestId` and resolve via `DexRequestStore` | File explorer over WS |
| `telemetry` | ↔ | optional `battery`, `isCharging`, `hasBattery`, `deviceRole` (`phone`\|`tablet`\|`laptop`\|`desktop`\|`watch`), `lowAlertThreshold`, `unplugTargetPct`, `wifiSsid`, `wifiRssi` | Periodic two-way device telemetry (phone → PC and laptop → phone) |
| `call-state` | → | `callId`, `callState` (`ringing`/`active`/`ended`), optional `callerName`, `callerNumber`, `callerPhotoBase64`, `audioRoute` (`phone`/`bluetooth_pc`), `timestampMs` | Trusted phone reports live call lifecycle transitions to the PC overlay |
| `call-action` | ← | `callId`, `action` (`answer`/`decline`/`silence`/`end`) | Desktop instructs the trusted phone to answer, decline, silence, or end the specified call |

## Canonical capability identifiers (`hello-caps`)

Defined in `core/protocol/.../Capabilities.kt`:

- `photos.browse`, `photos.backup`
- `clipboard.image`, `clipboard.history`
- `queue.offline`
- `handoff.open`
- `notifications.mirror`, `notifications.reply`
- `proximity.ble`
- `mirror.view`, `mirror.audio`
- `media.control`, `media.play_on_phone`
- `battery.alerts`
- `peer.pc_to_pc`

## Pairing sequences

**Phone-initiated (primary):**
```
phone                          desktop server
  │ ── pair-request ────────────▶│  PinPhase(pin, TTL 60s); panel shows PIN
  │ ◀────── pair-prompt ─────────│
  │ ── pin-digit-entered × n ───▶│  live digit highlight on panel
  │ ── pair-response{accepted,   │
  │      pin="482910"} ─────────▶│  verifyInboundPin(fp, pin)?
  │                              │    ├─ match   → mint token, persist BOTH sides,
  │                              │    │            ◀── pair-accepted{token, fingerprint}
  │                              │    └─ no/miss → rejected (manual Accept still possible)
```

**Same-account auto-trust (replaces advertisement-based matching):**
```
phone                          desktop server
  │ ── wss connect (no token) ──▶│
  │ ◀─ identity-challenge{nonce}─│  only when untrusted AND signed in
  │ ── identity-proof{mac} ─────▶│  HMAC(nonce, googleSub), constant-time compare
  │                              │    ├─ match   → session upgraded to trusted (roster,
  │                              │    │            prompts, WAN address flow)
  │                              │    └─ miss    → stays untrusted; pairing still available
```

**Desktop-initiated (client role):** desktop sends `pair-request` over ITS socket to another
PC's `/ws`; inbound `pair-prompt` surfaces `InboundPairingDialogOverlay`; auto-accept only if
already paired locally; simultaneous prompts resolved by lexicographic fingerprint tie-break.

## Identity material handling

`identityHash` and `googleSub` are BEARER credentials. They are **never advertised**: not in
discovery beacons, not in `GET /api/localsend/v2/info`. Discovery payloads carry
`identityHash=null, googleSub=null`. Legacy peers may still present them as bearer tokens
(server-side acceptance retained for compatibility), but no disclosure channel exists anymore.

## RegisterDto (discovery + transfer identity payload)

`alias, version, deviceModel, deviceType ("desktop"/"phone"/...), fingerprint, port,
quicPort=48423, tcpFallbackPort=48426, protocol, download, identityHash?*, googleSub?*,
battery?, isCharging?, wifiBand?, wifiSsid?`

`*` fields exist on the DTO for peer ingestion but OUR advertisements always send null.

Canonical definition: `core/data/src/commonMain/.../protocol/ProtocolDto.kt`. HTTP routes under
`/api/localsend/v2` require a Bearer token resolved by trust priority:
googleSub → identityHash → paired token (constant-time comparisons throughout).

The same Bearer rule applies to `POST /api/dex/clipboard` (401 otherwise; token resolution
lives in `server/BearerTrust`). All `/local/` routes (share-target, the `/local/dex` file
explorer proxy, `/local/settings`) are LOOPBACK-ONLY by contract: `guardLoopback()` answers
403 unless the request arrived on a loopback-bound listener.
