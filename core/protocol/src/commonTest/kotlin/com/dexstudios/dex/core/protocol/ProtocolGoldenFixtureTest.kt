package com.dexstudios.dex.core.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Golden fixtures for the wire contract. These exact JSON frames are protocol law:
 * desktop, phone, watch, tablet and the relay server must all keep producing and
 * accepting them byte-identically. When a fixture must legitimately change, the
 * change lands here first, in the same commit that updates every peer and
 * docs/PROTOCOL.md — never by relaxing an assertion.
 */
class ProtocolGoldenFixtureTest {

    @Test
    fun pair_prompt_envelope_is_canonical() {
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.PAIR_PROMPT) {
            put(FieldNames.PIN, "482910")
            put(FieldNames.FINGERPRINT, "fp-desktop-1")
        }
        assertEquals("""{"type":"pair-prompt","data":{"pin":"482910","fingerprint":"fp-desktop-1"}}""", frame)
    }

    @Test
    fun pair_response_echoes_pin_only_when_present() {
        val withPin = ProtocolEnvelope.envelopeOf(MessageTypes.PAIR_RESPONSE) {
            put(FieldNames.ACCEPTED, true)
            put(FieldNames.PIN, "482910")
        }
        assertEquals(
            """{"type":"pair-response","data":{"accepted":true,"pin":"482910"}}""",
            withPin,
        )

        val withoutPin = ProtocolEnvelope.envelopeOf(MessageTypes.PAIR_RESPONSE) {
            put(FieldNames.ACCEPTED, false)
        }
        assertEquals("""{"type":"pair-response","data":{"accepted":false}}""", withoutPin)
    }

    @Test
    fun pin_digit_telemetry_uses_digit_count_not_count() {
        // The original `count` vs `digitCount` mismatch bug happened because this
        // field was restated per call site. It is pinned here forever.
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.PIN_DIGIT_ENTERED) {
            put(FieldNames.DIGIT_COUNT, 3)
        }
        assertEquals("""{"type":"pin-digit-entered","data":{"digitCount":3}}""", frame)
    }

    @Test
    fun identity_proof_carries_only_mac() {
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.IDENTITY_PROOF) {
            put(FieldNames.MAC, "c2VjcmV0LW1hYw==")
        }
        assertEquals("""{"type":"identity-proof","data":{"mac":"c2VjcmV0LW1hYw=="}}""", frame)
    }

    @Test
    fun device_roster_request_has_empty_data() {
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.DEVICE_ROSTER)
        assertEquals("""{"type":"device-roster","data":{}}""", frame)
    }

    @Test
    fun relay_reply_types_are_distinct() {
        val started = ProtocolEnvelope.envelopeOf(MessageTypes.RELAY_STARTED) {
            put(FieldNames.SESSION_ID, "s-1")
            put(FieldNames.TARGET_FINGERPRINT, "fp-b")
        }
        val errored = ProtocolEnvelope.envelopeOf(MessageTypes.RELAY_ERROR) {
            put(FieldNames.SESSION_ID, "s-1")
            put(FieldNames.TARGET_FINGERPRINT, "fp-b")
        }
        assertEquals("""{"type":"relay-started","data":{"sessionId":"s-1","targetFingerprint":"fp-b"}}""", started)
        assertEquals("""{"type":"relay-error","data":{"sessionId":"s-1","targetFingerprint":"fp-b"}}""", errored)
    }

    @Test
    fun relay_offer_envelope_is_canonical() {
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.RELAY_OFFER) {
            put(FieldNames.SESSION_ID, "sess-123")
            put(FieldNames.STREAM_TOKEN, "tok-stream-456")
            put(FieldNames.RELAY_URL, "https://relay.example.com")
            put(FieldNames.FILE_NAME, "test.pdf")
            put(FieldNames.SIZE, 1048576L)
            put(FieldNames.FINGERPRINT, "fp-desktop-1")
            put(FieldNames.ALIAS, "Desktop PC")
        }
        assertEquals(
            """{"type":"relay-offer","data":{"sessionId":"sess-123","streamToken":"tok-stream-456","relayUrl":"https://relay.example.com","fileName":"test.pdf","size":1048576,"fingerprint":"fp-desktop-1","alias":"Desktop PC"}}""",
            frame,
        )
    }

    @Test
    fun pull_progress_uses_canonical_field_names() {
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.PULL_PROGRESS) {
            put(FieldNames.REQUEST_ID, "req-9")
            put(FieldNames.STATE, FieldNames.STATE_DONE)
            put(FieldNames.DONE_FILES, 2)
            put(FieldNames.TOTAL_FILES, 2)
            put(FieldNames.SENT_BYTES, 2048L)
            put(FieldNames.TOTAL_BYTES, 2048L)
        }
        assertEquals(
            """{"type":"pull-progress","data":{"requestId":"req-9","state":"done","doneFiles":2,"totalFiles":2,"sentBytes":2048,"totalBytes":2048}}""",
            frame,
        )
    }

    @Test
    fun decode_type_and_data_round_trip() {
        val original = """{"type":"unpair","data":{"fingerprint":"fp-x"}}"""
        assertEquals(MessageTypes.UNPAIR, ProtocolEnvelope.decodeType(original))
        val data = assertIs<JsonObject>(ProtocolEnvelope.decodeData(original))
        assertEquals("fp-x", data[FieldNames.FINGERPRINT]?.jsonPrimitive?.contentOrNull)
    }

    @Test
    fun decode_tolerates_malformed_frames() {
        assertNull(ProtocolEnvelope.decodeType("not json"))
        assertNull(ProtocolEnvelope.decodeType("""{"data":{}}"""))
        assertNull(ProtocolEnvelope.decodeData("""{"type":"x"}"""))
    }

    @Test
    fun message_type_constants_are_stable() {
        // Wire values are frozen protocol law; these assertions make accidental
        // constant edits fail CI before they reach any peer.
        assertEquals("pair-request", MessageTypes.PAIR_REQUEST)
        assertEquals("pair-prompt", MessageTypes.PAIR_PROMPT)
        assertEquals("pair-response", MessageTypes.PAIR_RESPONSE)
        assertEquals("pair-accepted", MessageTypes.PAIR_ACCEPTED)
        assertEquals("pair-cancelled", MessageTypes.PAIR_CANCELLED)
        assertEquals("pin-digit-entered", MessageTypes.PIN_DIGIT_ENTERED)
        assertEquals("identity-challenge", MessageTypes.IDENTITY_CHALLENGE)
        assertEquals("identity-proof", MessageTypes.IDENTITY_PROOF)
        assertEquals("trust-check", MessageTypes.TRUST_CHECK)
        assertEquals("unpair", MessageTypes.UNPAIR)
        assertEquals("prepare-upload", MessageTypes.PREPARE_UPLOAD)
        assertEquals("relay-transfer", MessageTypes.RELAY_TRANSFER)
        assertEquals("relay-started", MessageTypes.RELAY_STARTED)
        assertEquals("relay-error", MessageTypes.RELAY_ERROR)
        assertEquals("relay-offer", MessageTypes.RELAY_OFFER)
        assertEquals("resolve-endpoint", MessageTypes.RESOLVE_ENDPOINT)
        assertEquals("endpoint-info", MessageTypes.ENDPOINT_INFO)
        assertEquals("peer-endpoint", MessageTypes.PEER_ENDPOINT)
        assertEquals("device-roster", MessageTypes.DEVICE_ROSTER)
        assertEquals("public-address", MessageTypes.PUBLIC_ADDRESS)
        assertEquals("telemetry", MessageTypes.TELEMETRY)
        assertEquals("set-clipboard", MessageTypes.SET_CLIPBOARD)
        assertEquals("wallpaper-updated", MessageTypes.WALLPAPER_UPDATED)
        assertEquals("mirror-start", MessageTypes.MIRROR_START)
        assertEquals("mirror-stop", MessageTypes.MIRROR_STOP)
        assertEquals("mirror-config", MessageTypes.MIRROR_CONFIG)
        assertEquals("list-shared-folders", MessageTypes.LIST_SHARED_FOLDERS)
        assertEquals("list-shared-folders-reply", MessageTypes.LIST_SHARED_FOLDERS_REPLY)
        assertEquals("browse-folder", MessageTypes.BROWSE_FOLDER)
        assertEquals("browse-reply", MessageTypes.BROWSE_REPLY)
        assertEquals("pull-files", MessageTypes.PULL_FILES)
        assertEquals("pull-cancel", MessageTypes.PULL_CANCEL)
        assertEquals("pull-progress", MessageTypes.PULL_PROGRESS)
        assertEquals("pull-reply", MessageTypes.PULL_REPLY)
        assertEquals("grant-shared-folder", MessageTypes.GRANT_SHARED_FOLDER)
        assertEquals("grant-shared-folder-reply", MessageTypes.GRANT_SHARED_FOLDER_REPLY)
        assertEquals("grant-reply", MessageTypes.GRANT_REPLY)
        assertEquals("reply", MessageTypes.REPLY)
        assertEquals("call-state", MessageTypes.CALL_STATE)
        assertEquals("call-action", MessageTypes.CALL_ACTION)
    }

    @Test
    fun call_state_envelope_is_canonical() {
        val ringing = ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
            put(FieldNames.CALL_ID, "call-42")
            put(FieldNames.CALL_STATE, FieldNames.CALL_STATE_RINGING)
            put(FieldNames.CALLER_NAME, "Ada Lovelace")
            put(FieldNames.CALLER_NUMBER, "+15550199")
            put(FieldNames.AUDIO_ROUTE, FieldNames.AUDIO_ROUTE_PHONE)
            put(FieldNames.TIMESTAMP_MS, 1733770000000L)
        }
        assertEquals(
            """{"type":"call-state","data":{"callId":"call-42","callState":"ringing","callerName":"Ada Lovelace","callerNumber":"+15550199","audioRoute":"phone","timestampMs":1733770000000}}""",
            ringing,
        )

        val ended = ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
            put(FieldNames.CALL_ID, "call-42")
            put(FieldNames.CALL_STATE, FieldNames.CALL_STATE_ENDED)
        }
        assertEquals(
            """{"type":"call-state","data":{"callId":"call-42","callState":"ended"}}""",
            ended,
        )
    }

    @Test
    fun call_action_envelope_is_canonical() {
        val answer = ProtocolEnvelope.envelopeOf(MessageTypes.CALL_ACTION) {
            put(FieldNames.CALL_ID, "call-42")
            put(FieldNames.CALL_ACTION, FieldNames.CALL_ACTION_ANSWER)
        }
        assertEquals(
            """{"type":"call-action","data":{"callId":"call-42","action":"answer"}}""",
            answer,
        )

        val decline = ProtocolEnvelope.envelopeOf(MessageTypes.CALL_ACTION) {
            put(FieldNames.CALL_ID, "call-42")
            put(FieldNames.CALL_ACTION, FieldNames.CALL_ACTION_DECLINE)
        }
        assertEquals(
            """{"type":"call-action","data":{"callId":"call-42","action":"decline"}}""",
            decline,
        )

        val silence = ProtocolEnvelope.envelopeOf(MessageTypes.CALL_ACTION) {
            put(FieldNames.CALL_ID, "call-42")
            put(FieldNames.CALL_ACTION, FieldNames.CALL_ACTION_SILENCE)
        }
        assertEquals(
            """{"type":"call-action","data":{"callId":"call-42","action":"silence"}}""",
            silence,
        )

        val end = ProtocolEnvelope.envelopeOf(MessageTypes.CALL_ACTION) {
            put(FieldNames.CALL_ID, "call-42")
            put(FieldNames.CALL_ACTION, FieldNames.CALL_ACTION_END)
        }
        assertEquals(
            """{"type":"call-action","data":{"callId":"call-42","action":"end"}}""",
            end,
        )
    }

    @Test
    fun decode_parses_type_and_data_single_pass_and_tolerates_malformed() {
        val original = """{"type":"unpair","data":{"fingerprint":"fp-x"}}"""
        val decoded = ProtocolEnvelope.decode(original)
        assertEquals(MessageTypes.UNPAIR, decoded?.type)
        val data = assertIs<JsonObject>(decoded?.data)
        assertEquals("fp-x", data[FieldNames.FINGERPRINT]?.jsonPrimitive?.contentOrNull)

        assertNull(ProtocolEnvelope.decode("not json"))
        assertNull(ProtocolEnvelope.decode("[]"))

        val missingType = ProtocolEnvelope.decode("""{"data":{}}""")
        assertNull(missingType?.type)
        assertIs<JsonObject>(missingType?.data)

        val missingData = ProtocolEnvelope.decode("""{"type":"x"}""")
        assertEquals("x", missingData?.type)
        assertNull(missingData?.data)
    }

    @Test
    fun roadmap_message_type_constants_are_stable() {
        assertEquals("hello-caps", MessageTypes.HELLO_CAPS)
        assertEquals("clipboard-push", MessageTypes.CLIPBOARD_PUSH)
        assertEquals("handoff-open", MessageTypes.HANDOFF_OPEN)
        assertEquals("notif-post", MessageTypes.NOTIF_POST)
        assertEquals("notif-update", MessageTypes.NOTIF_UPDATE)
        assertEquals("notif-dismiss", MessageTypes.NOTIF_DISMISS)
        assertEquals("notif-reply", MessageTypes.NOTIF_REPLY)
        assertEquals("notif-hold-state", MessageTypes.NOTIF_HOLD_STATE)
        assertEquals("proximity-state", MessageTypes.PROXIMITY_STATE)
        assertEquals("photos-list", MessageTypes.PHOTOS_LIST)
        assertEquals("photos-list-reply", MessageTypes.PHOTOS_LIST_REPLY)
        assertEquals("photos-thumbs", MessageTypes.PHOTOS_THUMBS)
        assertEquals("photos-backup-manifest", MessageTypes.PHOTOS_BACKUP_MANIFEST)
        assertEquals("photos-backup-ack", MessageTypes.PHOTOS_BACKUP_ACK)
        assertEquals("media-state", MessageTypes.MEDIA_STATE)
        assertEquals("media-command", MessageTypes.MEDIA_COMMAND)
        assertEquals("play-on-phone-offer", MessageTypes.PLAY_ON_PHONE_OFFER)
        assertEquals("play-on-phone-start", MessageTypes.PLAY_ON_PHONE_START)
    }

    @Test
    fun capability_constants_are_stable_and_complete() {
        val expected = setOf(
            "photos.browse",
            "photos.backup",
            "clipboard.image",
            "clipboard.history",
            "queue.offline",
            "handoff.open",
            "notifications.mirror",
            "notifications.reply",
            "proximity.ble",
            "mirror.view",
            "mirror.audio",
            "media.control",
            "media.play_on_phone",
            "battery.alerts",
            "peer.pc_to_pc",
        )
        assertEquals("photos.browse", Capabilities.PHOTOS_BROWSE)
        assertEquals("photos.backup", Capabilities.PHOTOS_BACKUP)
        assertEquals("clipboard.image", Capabilities.CLIPBOARD_IMAGE)
        assertEquals("clipboard.history", Capabilities.CLIPBOARD_HISTORY)
        assertEquals("queue.offline", Capabilities.QUEUE_OFFLINE)
        assertEquals("handoff.open", Capabilities.HANDOFF_OPEN)
        assertEquals("notifications.mirror", Capabilities.NOTIFICATIONS_MIRROR)
        assertEquals("notifications.reply", Capabilities.NOTIFICATIONS_REPLY)
        assertEquals("proximity.ble", Capabilities.PROXIMITY_BLE)
        assertEquals("mirror.view", Capabilities.MIRROR_VIEW)
        assertEquals("mirror.audio", Capabilities.MIRROR_AUDIO)
        assertEquals("media.control", Capabilities.MEDIA_CONTROL)
        assertEquals("media.play_on_phone", Capabilities.MEDIA_PLAY_ON_PHONE)
        assertEquals("battery.alerts", Capabilities.BATTERY_ALERTS)
        assertEquals("peer.pc_to_pc", Capabilities.PEER_PC_TO_PC)
        assertEquals(expected, Capabilities.ALL)
    }

    @Test
    fun hello_caps_envelope_and_dto_round_trip() {
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.HELLO_CAPS) {
            putJsonArray(FieldNames.CAPABILITIES) {
                add(Capabilities.PHOTOS_BROWSE)
                add(Capabilities.CLIPBOARD_IMAGE)
                add(Capabilities.HANDOFF_OPEN)
                add(Capabilities.PEER_PC_TO_PC)
            }
            put(FieldNames.PROTOCOL_VERSION, Capabilities.CURRENT_PROTOCOL_VERSION)
            put(FieldNames.DEVICE_ROLE, FieldNames.ROLE_LAPTOP)
            put(FieldNames.PLATFORM, "windows")
        }
        assertEquals(
            """{"type":"hello-caps","data":{"capabilities":["photos.browse","clipboard.image","handoff.open","peer.pc_to_pc"],"protocolVersion":2,"deviceRole":"laptop","platform":"windows"}}""",
            frame,
        )

        val decoded = ProtocolEnvelope.decodeEnvelopePayload<HelloCapsPayload>(frame, MessageTypes.HELLO_CAPS)
        assertEquals(
            HelloCapsPayload(
                capabilities = listOf(
                    Capabilities.PHOTOS_BROWSE,
                    Capabilities.CLIPBOARD_IMAGE,
                    Capabilities.HANDOFF_OPEN,
                    Capabilities.PEER_PC_TO_PC,
                ),
                protocolVersion = 2,
                deviceRole = "laptop",
                platform = "windows",
            ),
            decoded,
        )
        assertNull(ProtocolEnvelope.decodeEnvelopePayload<HelloCapsPayload>(frame, MessageTypes.TELEMETRY))
    }

    @Test
    fun clipboard_push_text_and_image_envelopes_are_canonical() {
        val textFrame = ProtocolEnvelope.envelopeOf(MessageTypes.CLIPBOARD_PUSH) {
            put(FieldNames.ID, "clip-1")
            put(FieldNames.KIND, FieldNames.KIND_TEXT)
            put(FieldNames.TEXT, "https://dex.example/docs")
            put(FieldNames.SENSITIVE, false)
            put(FieldNames.SOURCE_APP, "chrome.exe")
            put(FieldNames.INCOGNITO, false)
        }
        assertEquals(
            """{"type":"clipboard-push","data":{"id":"clip-1","kind":"text","text":"https://dex.example/docs","sensitive":false,"sourceApp":"chrome.exe","incognito":false}}""",
            textFrame,
        )
        val decodedText = ProtocolEnvelope.decodeEnvelopePayload<ClipboardPushPayload>(textFrame, MessageTypes.CLIPBOARD_PUSH)
        assertEquals("clip-1", decodedText?.id)
        assertEquals(FieldNames.KIND_TEXT, decodedText?.kind)
        assertEquals("https://dex.example/docs", decodedText?.text)
        assertEquals(false, decodedText?.sensitive)
        assertEquals("chrome.exe", decodedText?.sourceApp)
        assertEquals(false, decodedText?.incognito)

        val imageFrame = ProtocolEnvelope.envelopeOf(MessageTypes.CLIPBOARD_PUSH) {
            put(FieldNames.ID, "clip-2")
            put(FieldNames.KIND, FieldNames.KIND_IMAGE)
            put(FieldNames.MIME, "image/png")
            put(FieldNames.IMAGE_TRANSFER_ID, "xfer-img-42")
            put(FieldNames.SENSITIVE, false)
            put(FieldNames.INCOGNITO, true)
        }
        assertEquals(
            """{"type":"clipboard-push","data":{"id":"clip-2","kind":"image","mime":"image/png","imageTransferId":"xfer-img-42","sensitive":false,"incognito":true}}""",
            imageFrame,
        )
        val decodedImage = ProtocolEnvelope.decodeEnvelopePayload<ClipboardPushPayload>(imageFrame, MessageTypes.CLIPBOARD_PUSH)
        assertEquals("image/png", decodedImage?.mime)
        assertEquals("xfer-img-42", decodedImage?.imageTransferId)
        assertTrue(decodedImage?.incognito == true)
    }

    @Test
    fun handoff_open_envelope_is_canonical() {
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.HANDOFF_OPEN) {
            put(FieldNames.URL, "https://youtu.be/dQw4w9WgXcQ?t=42")
            put(FieldNames.KIND, FieldNames.KIND_VIDEO)
            put(FieldNames.TIMESTAMP_SEC, 42L)
            put(FieldNames.TITLE, "Demo Video")
        }
        assertEquals(
            """{"type":"handoff-open","data":{"url":"https://youtu.be/dQw4w9WgXcQ?t=42","kind":"video","timestampSec":42,"title":"Demo Video"}}""",
            frame,
        )
        val decoded = ProtocolEnvelope.decodeEnvelopePayload<HandoffOpenPayload>(frame, MessageTypes.HANDOFF_OPEN)
        assertEquals(
            HandoffOpenPayload(
                url = "https://youtu.be/dQw4w9WgXcQ?t=42",
                kind = FieldNames.KIND_VIDEO,
                timestampSec = 42L,
                title = "Demo Video",
            ),
            decoded,
        )
    }

    @Test
    fun notifications_and_proximity_envelopes_are_canonical() {
        val postFrame = ProtocolEnvelope.envelopeOf(MessageTypes.NOTIF_POST) {
            put(FieldNames.NOTIF_KEY, "0|com.whatsapp|100|null|10234")
            put(FieldNames.PACKAGE_NAME, "com.whatsapp")
            put(FieldNames.APP_NAME, "WhatsApp")
            put(FieldNames.TITLE, "Alex")
            put(FieldNames.BODY, "On my way!")
            put(FieldNames.TIMESTAMP_MS, 1700000000000L)
            put(FieldNames.ICON_HASH, "sha256:abc")
            put(FieldNames.CAN_REPLY, true)
            put(FieldNames.IS_INCOMING_CALL, false)
        }
        assertEquals(
            """{"type":"notif-post","data":{"key":"0|com.whatsapp|100|null|10234","packageName":"com.whatsapp","appName":"WhatsApp","title":"Alex","body":"On my way!","timestampMs":1700000000000,"iconHash":"sha256:abc","canReply":true,"isIncomingCall":false}}""",
            postFrame,
        )
        val decodedPost = ProtocolEnvelope.decodeEnvelopePayload<NotifPostPayload>(postFrame, MessageTypes.NOTIF_POST)
        assertEquals("WhatsApp", decodedPost?.appName)
        assertTrue(decodedPost?.canReply == true)

        val updateFrame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_UPDATE, decodedPost)
        assertEquals(MessageTypes.NOTIF_UPDATE, ProtocolEnvelope.decodeType(updateFrame))

        val dismissFrame = ProtocolEnvelope.envelopeOf(MessageTypes.NOTIF_DISMISS) {
            put(FieldNames.NOTIF_KEY, "0|com.whatsapp|100|null|10234")
            put(FieldNames.PACKAGE_NAME, "com.whatsapp")
        }
        assertEquals(
            """{"type":"notif-dismiss","data":{"key":"0|com.whatsapp|100|null|10234","packageName":"com.whatsapp"}}""",
            dismissFrame,
        )

        val replyFrame = ProtocolEnvelope.envelopeOf(MessageTypes.NOTIF_REPLY) {
            put(FieldNames.NOTIF_KEY, "0|com.whatsapp|100|null|10234")
            put(FieldNames.REPLY_TEXT, "See you soon")
            put(FieldNames.REQUEST_ID, "req-reply-1")
        }
        assertEquals(
            """{"type":"notif-reply","data":{"key":"0|com.whatsapp|100|null|10234","replyText":"See you soon","requestId":"req-reply-1"}}""",
            replyFrame,
        )

        val holdFrame = ProtocolEnvelope.envelopeOf(MessageTypes.NOTIF_HOLD_STATE) {
            put(FieldNames.HELD, true)
            put(FieldNames.REASON, FieldNames.REASON_BLE)
            put(FieldNames.HELD_COUNT, 3)
        }
        assertEquals(
            """{"type":"notif-hold-state","data":{"held":true,"reason":"ble","heldCount":3}}""",
            holdFrame,
        )

        val proximityFrame = ProtocolEnvelope.envelopeOf(MessageTypes.PROXIMITY_STATE) {
            put(FieldNames.STATE, FieldNames.PROXIMITY_AWAY)
            put(FieldNames.REASON, FieldNames.REASON_BLE)
        }
        assertEquals(
            """{"type":"proximity-state","data":{"state":"away","reason":"ble"}}""",
            proximityFrame,
        )
        val decodedProx = ProtocolEnvelope.decodeEnvelopePayload<ProximityStatePayload>(proximityFrame, MessageTypes.PROXIMITY_STATE)
        assertEquals(FieldNames.PROXIMITY_AWAY, decodedProx?.state)
        assertEquals(FieldNames.REASON_BLE, decodedProx?.reason)
    }

    @Test
    fun photos_and_backup_envelopes_are_canonical() {
        val listFrame = ProtocolEnvelope.envelopeOf(MessageTypes.PHOTOS_LIST) {
            put(FieldNames.REQUEST_ID, "req-p1")
            put(FieldNames.ALBUM, "Camera")
            put(FieldNames.CURSOR, "c-0")
            put(FieldNames.LIMIT, 50)
        }
        assertEquals(
            """{"type":"photos-list","data":{"requestId":"req-p1","album":"Camera","cursor":"c-0","limit":50}}""",
            listFrame,
        )

        val listReplyFrame = ProtocolEnvelope.envelopeOf(MessageTypes.PHOTOS_LIST_REPLY) {
            put(FieldNames.REQUEST_ID, "req-p1")
            putJsonArray(FieldNames.ITEMS) {
                addJsonObject {
                    put(FieldNames.MEDIA_ID, "m-101")
                    put(FieldNames.FILE_NAME, "IMG_2026.jpg")
                    put(FieldNames.MIME_TYPE, "image/jpeg")
                    put(FieldNames.SIZE, 2048000L)
                    put(FieldNames.WIDTH, 4032)
                    put(FieldNames.HEIGHT, 3024)
                    put(FieldNames.TAKEN_AT_MS, 1700000000000L)
                    put(FieldNames.MODIFIED_AT_MS, 1700000005000L)
                }
            }
            put(FieldNames.NEXT_CURSOR, "c-50")
        }
        val decodedReply = ProtocolEnvelope.decodeEnvelopePayload<PhotosListReplyPayload>(listReplyFrame, MessageTypes.PHOTOS_LIST_REPLY)
        assertEquals("req-p1", decodedReply?.requestId)
        assertEquals(1, decodedReply?.items?.size)
        assertEquals("IMG_2026.jpg", decodedReply?.items?.single()?.fileName)
        assertEquals("c-50", decodedReply?.nextCursor)

        val thumbsFrame = ProtocolEnvelope.envelopeOf(MessageTypes.PHOTOS_THUMBS) {
            put(FieldNames.REQUEST_ID, "req-t1")
            putJsonArray(FieldNames.MEDIA_IDS) {
                add("m-101")
                add("m-102")
            }
            put(FieldNames.THUMB_SIZE_PX, 256)
            put(FieldNames.QUIC_STREAM_PORT, 48423)
            put(FieldNames.QUIC_STREAM_PATH, "/photos/thumbs/req-t1")
        }
        assertEquals(
            """{"type":"photos-thumbs","data":{"requestId":"req-t1","mediaIds":["m-101","m-102"],"thumbSizePx":256,"quicStreamPort":48423,"quicStreamPath":"/photos/thumbs/req-t1"}}""",
            thumbsFrame,
        )

        val manifestFrame = ProtocolEnvelope.envelopeOf(MessageTypes.PHOTOS_BACKUP_MANIFEST) {
            put(FieldNames.REQUEST_ID, "req-b1")
            putJsonArray(FieldNames.ENTRIES) {
                addJsonObject {
                    put(FieldNames.MEDIA_ID, "m-101")
                    put(FieldNames.FILE_NAME, "IMG_2026.jpg")
                    put(FieldNames.MIME_TYPE, "image/jpeg")
                    put(FieldNames.SIZE, 2048000L)
                    put(FieldNames.TAKEN_AT_MS, 1700000000000L)
                    put(FieldNames.MODIFIED_AT_MS, 1700000005000L)
                    put(FieldNames.BLAKE3, "af1349b9f5f9a1a6a0404dea36dcc949")
                }
            }
        }
        val decodedManifest = ProtocolEnvelope.decodeEnvelopePayload<PhotosBackupManifestPayload>(manifestFrame, MessageTypes.PHOTOS_BACKUP_MANIFEST)
        assertEquals("af1349b9f5f9a1a6a0404dea36dcc949", decodedManifest?.entries?.single()?.blake3)

        val ackFrame = ProtocolEnvelope.envelopeOf(MessageTypes.PHOTOS_BACKUP_ACK) {
            put(FieldNames.REQUEST_ID, "req-b1")
            putJsonArray(FieldNames.ACCEPTED_IDS) { add("m-101") }
            putJsonArray(FieldNames.SKIPPED_IDS) { add("m-100") }
            putJsonArray(FieldNames.FAILED_IDS) {}
        }
        assertEquals(
            """{"type":"photos-backup-ack","data":{"requestId":"req-b1","acceptedIds":["m-101"],"skippedIds":["m-100"],"failedIds":[]}}""",
            ackFrame,
        )
    }

    @Test
    fun media_and_play_on_phone_envelopes_are_canonical() {
        val stateFrame = ProtocolEnvelope.envelopeOf(MessageTypes.MEDIA_STATE) {
            put(FieldNames.SESSION_ID, "ms-1")
            put(FieldNames.APP_NAME, "Spotify")
            put(FieldNames.TITLE, "Midnight City")
            put(FieldNames.ARTIST, "M83")
            put(FieldNames.PLAYBACK_STATE, FieldNames.PLAYBACK_PLAYING)
            put(FieldNames.POSITION_MS, 45000L)
            put(FieldNames.DURATION_MS, 243000L)
            put(FieldNames.CAN_SEEK, true)
        }
        assertEquals(
            """{"type":"media-state","data":{"sessionId":"ms-1","appName":"Spotify","title":"Midnight City","artist":"M83","playbackState":"playing","positionMs":45000,"durationMs":243000,"canSeek":true}}""",
            stateFrame,
        )

        val cmdFrame = ProtocolEnvelope.envelopeOf(MessageTypes.MEDIA_COMMAND) {
            put(FieldNames.COMMAND, FieldNames.CMD_SEEK)
            put(FieldNames.SESSION_ID, "ms-1")
            put(FieldNames.POSITION_MS, 90000L)
        }
        assertEquals(
            """{"type":"media-command","data":{"command":"seek","sessionId":"ms-1","positionMs":90000}}""",
            cmdFrame,
        )

        val offerFrame = ProtocolEnvelope.envelopeOf(MessageTypes.PLAY_ON_PHONE_OFFER) {
            put(FieldNames.SESSION_ID, "pop-1")
            put(FieldNames.MODE, FieldNames.MODE_LOCAL_STREAM)
            put(FieldNames.TITLE, "Movie.mp4")
            put(FieldNames.STREAM_URL, "/media/stream/pop-1")
            put(FieldNames.QUIC_STREAM_PORT, 48423)
            put(FieldNames.TIMESTAMP_SEC, 120L)
            put(FieldNames.AUDIO_ENABLED, true)
            put(FieldNames.MUTE_SOURCE, true)
        }
        assertEquals(
            """{"type":"play-on-phone-offer","data":{"sessionId":"pop-1","mode":"local-stream","title":"Movie.mp4","streamUrl":"/media/stream/pop-1","quicStreamPort":48423,"timestampSec":120,"audioEnabled":true,"muteSource":true}}""",
            offerFrame,
        )

        val startFrame = ProtocolEnvelope.envelopeOf(MessageTypes.PLAY_ON_PHONE_START) {
            put(FieldNames.SESSION_ID, "pop-1")
            put(FieldNames.ACCEPTED, true)
            put(FieldNames.MODE, FieldNames.MODE_LOCAL_STREAM)
        }
        assertEquals(
            """{"type":"play-on-phone-start","data":{"sessionId":"pop-1","accepted":true,"mode":"local-stream"}}""",
            startFrame,
        )
    }

    @Test
    fun telemetry_and_mirror_quic_extensions_are_canonical() {
        val telemetryFrame = ProtocolEnvelope.envelopeOf(MessageTypes.TELEMETRY) {
            put(FieldNames.BATTERY, 82)
            put(FieldNames.IS_CHARGING, true)
            put(FieldNames.HAS_BATTERY, true)
            put(FieldNames.DEVICE_ROLE, FieldNames.ROLE_LAPTOP)
            put(FieldNames.LOW_ALERT_THRESHOLD, 20)
            put(FieldNames.UNPLUG_TARGET_PCT, 80)
            put(FieldNames.WIFI_SSID, "HomeWiFi")
        }
        assertEquals(
            """{"type":"telemetry","data":{"battery":82,"isCharging":true,"hasBattery":true,"deviceRole":"laptop","lowAlertThreshold":20,"unplugTargetPct":80,"wifiSsid":"HomeWiFi"}}""",
            telemetryFrame,
        )
        val decodedTelemetry = ProtocolEnvelope.decodeEnvelopePayload<TelemetryPayload>(telemetryFrame, MessageTypes.TELEMETRY)
        assertEquals(82, decodedTelemetry?.battery)
        assertEquals(true, decodedTelemetry?.isCharging)
        assertEquals("laptop", decodedTelemetry?.deviceRole)
        assertEquals(20, decodedTelemetry?.lowAlertThreshold)
        assertEquals(80, decodedTelemetry?.unplugTargetPct)

        val mirrorConfigFrame = ProtocolEnvelope.envelopeOf(MessageTypes.MIRROR_CONFIG) {
            put(FieldNames.WIDTH, 1080)
            put(FieldNames.HEIGHT, 2400)
            put(FieldNames.FPS, 60)
            put(FieldNames.QUIC_STREAM_PORT, 48423)
            put(FieldNames.CODEC, FieldNames.CODEC_H264)
            put(FieldNames.AUDIO_ENABLED, true)
            put(FieldNames.AUDIO_CODEC, FieldNames.AUDIO_CODEC_OPUS)
            put(FieldNames.BITRATE_BPS, 8_000_000)
        }
        assertEquals(
            """{"type":"mirror-config","data":{"width":1080,"height":2400,"fps":60,"quicStreamPort":48423,"codec":"h264","audioEnabled":true,"audioCodec":"opus","bitrateBps":8000000}}""",
            mirrorConfigFrame,
        )
        val decodedMirror = ProtocolEnvelope.decodeEnvelopePayload<MirrorConfigPayload>(mirrorConfigFrame, MessageTypes.MIRROR_CONFIG)
        assertEquals(48423, decodedMirror?.quicStreamPort)
        assertEquals(FieldNames.CODEC_H264, decodedMirror?.codec)
        assertEquals(true, decodedMirror?.audioEnabled)
    }

    @Test
    fun envelopeOfPayload_emits_canonical_defaults_and_omits_nulls() {
        val hello = ProtocolEnvelope.envelopeOfPayload(
            MessageTypes.HELLO_CAPS,
            HelloCapsPayload(capabilities = listOf(Capabilities.HANDOFF_OPEN)),
        )
        assertEquals(
            """{"type":"hello-caps","data":{"capabilities":["handoff.open"],"protocolVersion":2}}""",
            hello,
        )

        val clip = ProtocolEnvelope.envelopeOfPayload(
            MessageTypes.CLIPBOARD_PUSH,
            ClipboardPushPayload(id = "c-def", kind = FieldNames.KIND_TEXT, text = "hi"),
        )
        assertEquals(
            """{"type":"clipboard-push","data":{"id":"c-def","kind":"text","text":"hi","sensitive":false,"incognito":false}}""",
            clip,
        )

        val hold = ProtocolEnvelope.envelopeOfPayload(
            MessageTypes.NOTIF_HOLD_STATE,
            NotifHoldStatePayload(held = true, reason = FieldNames.REASON_BLE),
        )
        assertEquals(
            """{"type":"notif-hold-state","data":{"held":true,"reason":"ble","heldCount":0}}""",
            hold,
        )

        val media = ProtocolEnvelope.envelopeOfPayload(
            MessageTypes.MEDIA_STATE,
            MediaStatePayload(title = "Track"),
        )
        assertEquals(
            """{"type":"media-state","data":{"title":"Track","playbackState":"stopped","positionMs":0,"durationMs":0,"canSeek":false}}""",
            media,
        )

        val offer = ProtocolEnvelope.envelopeOfPayload(
            MessageTypes.PLAY_ON_PHONE_OFFER,
            PlayOnPhoneOfferPayload(sessionId = "s-1", mode = FieldNames.MODE_LIVE_CAPTURE),
        )
        assertEquals(
            """{"type":"play-on-phone-offer","data":{"sessionId":"s-1","mode":"live-capture","audioEnabled":true,"muteSource":true}}""",
            offer,
        )

        val mirror = ProtocolEnvelope.envelopeOfPayload(
            MessageTypes.MIRROR_CONFIG,
            MirrorConfigPayload(width = 1080, height = 2400, fps = 60),
        )
        assertEquals(
            """{"type":"mirror-config","data":{"width":1080,"height":2400,"fps":60,"codec":"h264","audioEnabled":false}}""",
            mirror,
        )
    }
}
