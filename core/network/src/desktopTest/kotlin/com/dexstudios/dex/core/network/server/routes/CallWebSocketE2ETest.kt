package com.dexstudios.dex.core.network.server.routes

import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.domain.call.CallAction
import com.dexstudios.dex.core.domain.call.CallAudioRoute
import com.dexstudios.dex.core.domain.call.CallLifecycleState
import com.dexstudios.dex.core.domain.call.CallNotificationEngine
import com.dexstudios.dex.core.domain.pairing.PairingEngine
import com.dexstudios.dex.core.network.CallSyncState
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.IMirrorEngine
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.server.application.install
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.mockk.every
import io.mockk.mockk
import io.mockk.unmockkAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.server.websocket.WebSockets as ServerWebSockets

/**
 * End-to-end WebSocket test suite verifying the full phone <-> desktop call notification
 * and remote control loop through the real `/ws` route, trust gate, [CallSyncState], and
 * [com.dexstudios.dex.core.network.server.DesktopCallActionSender].
 */
class CallWebSocketE2ETest {

    private lateinit var deviceConfig: DeviceConfig
    private lateinit var pairingEngine: PairingEngine
    private lateinit var mirrorEngine: IMirrorEngine

    @Before
    fun setUp() {
        CallSyncState.reset()
        CallSyncState.actionSender = null
        AuthState.updateTokens(emptyMap())

        deviceConfig = mockk(relaxed = true) {
            every { identityHash } returns "id-hash-secret"
            every { googleSub } returns "google-sub-secret"
            every { fingerprint } returns "pc-fp-1"
            every { alias } returns "DeX Desktop"
        }
        pairingEngine = mockk(relaxed = true)
        mirrorEngine = mockk(relaxed = true)
        startKoin { modules(module { single { deviceConfig } }) }
    }

    @After
    fun tearDown() {
        CallSyncState.reset()
        CallSyncState.actionSender = null
        AuthState.updateTokens(emptyMap())
        stopKoin()
        unmockkAll()
    }

    @Test
    fun `untrusted phone cannot spoof incoming call alerts`() = testApplication {
        application {
            install(ServerWebSockets)
            routing { webSocketRoutes(pairingEngine, mirrorEngine) }
        }
        val wsClient = createClient { install(ClientWebSockets) }

        wsClient.webSocket("/ws?fingerprint=rogue-phone&alias=Spoofer") {
            // Drain identity-challenge sent to untrusted connections when signed in
            val challenge = (incoming.receive() as Frame.Text).readText()
            assertEquals(MessageTypes.IDENTITY_CHALLENGE, ProtocolEnvelope.decodeType(challenge))

            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
                        put(FieldNames.CALL_ID, "spoof-1")
                        put(FieldNames.CALL_STATE, FieldNames.CALL_STATE_RINGING)
                        put(FieldNames.CALLER_NAME, "Bank Fraud")
                    },
                ),
            )
            // Send a trust-check round-trip as a synchronization barrier so the server has
            // definitely processed the preceding call-state frame before we assert.
            send(Frame.Text(ProtocolEnvelope.envelopeOf(MessageTypes.TRUST_CHECK)))
            val trustReply = (incoming.receive() as Frame.Text).readText()
            assertEquals(MessageTypes.TRUST_CHECK, ProtocolEnvelope.decodeType(trustReply))

            assertTrue(
                CallSyncState.activeCalls.value.isEmpty(),
                "Untrusted session must never populate desktop activeCalls",
            )
        }
    }

    @Test
    fun `trusted phone rings, enriches caller, receives desktop actions, and ends cleanly`() = testApplication {
        AuthState.updateTokens(mapOf("phone-fp-1" to "paired-token-xyz"))
        application {
            install(ServerWebSockets)
            routing { webSocketRoutes(pairingEngine, mirrorEngine) }
        }
        val wsClient = createClient { install(ClientWebSockets) }
        val key = CallNotificationEngine.callKeyOf("phone-fp-1", "call-100")

        wsClient.webSocket("/ws?fingerprint=phone-fp-1&alias=Pixel%209&token=paired-token-xyz") {
            // Drain initial capability negotiation frame emitted immediately on trusted connect
            val helloCaps = (incoming.receive() as Frame.Text).readText()
            assertEquals(MessageTypes.HELLO_CAPS, ProtocolEnvelope.decodeType(helloCaps))

            // 1. Initial RINGING frame (before Android delivers caller number)
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
                        put(FieldNames.CALL_ID, "call-100")
                        put(FieldNames.CALL_STATE, FieldNames.CALL_STATE_RINGING)
                        put(FieldNames.AUDIO_ROUTE, FieldNames.AUDIO_ROUTE_PHONE)
                    },
                ),
            )
            val initial = withTimeout(3_000) {
                CallSyncState.activeCalls.first { it.containsKey(key) }[key]
            }
            assertNotNull(initial)
            assertEquals("Unknown Caller", initial.displayTitle)
            assertEquals("Pixel 9", initial.deviceAlias)
            assertEquals(CallAudioRoute.PHONE, initial.audioRoute)

            // 2. Enriched RINGING frame with contact name & number
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
                        put(FieldNames.CALL_ID, "call-100")
                        put(FieldNames.CALL_STATE, FieldNames.CALL_STATE_RINGING)
                        put(FieldNames.CALLER_NAME, "Ada Lovelace")
                        put(FieldNames.CALLER_NUMBER, "+15550199")
                        put(FieldNames.AUDIO_ROUTE, FieldNames.AUDIO_ROUTE_BLUETOOTH_PC)
                    },
                ),
            )
            val enriched = withTimeout(3_000) {
                CallSyncState.activeCalls.first { it[key]?.callerName == "Ada Lovelace" }[key]
            }
            assertNotNull(enriched)
            assertEquals("+15550199", enriched.callerNumber)
            assertEquals(CallAudioRoute.BLUETOOTH_PC, enriched.audioRoute)

            // 3. Desktop sends SILENCE, ANSWER, and END actions back to phone
            assertTrue(CallSyncState.sendAction("phone-fp-1", "call-100", CallAction.SILENCE))
            val silenceFrame = ProtocolEnvelope.decode((incoming.receive() as Frame.Text).readText())
            assertEquals(MessageTypes.CALL_ACTION, silenceFrame?.type)
            assertEquals("call-100", silenceFrame?.data?.get(FieldNames.CALL_ID)?.jsonPrimitive?.content)
            assertEquals(FieldNames.CALL_ACTION_SILENCE, silenceFrame?.data?.get(FieldNames.CALL_ACTION)?.jsonPrimitive?.content)

            assertTrue(CallSyncState.sendAction("phone-fp-1", "call-100", CallAction.ANSWER))
            val answerFrame = ProtocolEnvelope.decode((incoming.receive() as Frame.Text).readText())
            assertEquals(FieldNames.CALL_ACTION_ANSWER, answerFrame?.data?.get(FieldNames.CALL_ACTION)?.jsonPrimitive?.content)

            // 4. Phone transitions to ACTIVE, then ENDED
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
                        put(FieldNames.CALL_ID, "call-100")
                        put(FieldNames.CALL_STATE, FieldNames.CALL_STATE_ACTIVE)
                    },
                ),
            )
            withTimeout(3_000) {
                CallSyncState.activeCalls.first { it[key]?.state == CallLifecycleState.ACTIVE }
            }

            assertTrue(CallSyncState.sendAction("phone-fp-1", "call-100", CallAction.END))
            val endFrame = ProtocolEnvelope.decode((incoming.receive() as Frame.Text).readText())
            assertEquals(FieldNames.CALL_ACTION_END, endFrame?.data?.get(FieldNames.CALL_ACTION)?.jsonPrimitive?.content)

            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
                        put(FieldNames.CALL_ID, "call-100")
                        put(FieldNames.CALL_STATE, FieldNames.CALL_STATE_ENDED)
                    },
                ),
            )
            withTimeout(3_000) {
                CallSyncState.activeCalls.first { it.isEmpty() }
            }
        }
    }

    @Test
    fun `disconnecting mid-ring automatically clears ghost call on desktop`() = testApplication {
        AuthState.updateTokens(mapOf("phone-fp-2" to "tok-2"))
        application {
            install(ServerWebSockets)
            routing { webSocketRoutes(pairingEngine, mirrorEngine) }
        }
        val wsClient = createClient { install(ClientWebSockets) }
        val key = CallNotificationEngine.callKeyOf("phone-fp-2", "call-ghost")

        wsClient.webSocket("/ws?fingerprint=phone-fp-2&alias=Galaxy&token=tok-2") {
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
                        put(FieldNames.CALL_ID, "call-ghost")
                        put(FieldNames.CALL_STATE, FieldNames.CALL_STATE_RINGING)
                        put(FieldNames.CALLER_NAME, "Bob")
                    },
                ),
            )
            withTimeout(3_000) {
                CallSyncState.activeCalls.first { it.containsKey(key) }
            }
            // Socket closes right here without ever sending `ended`
        }

        withTimeout(3_000) {
            CallSyncState.activeCalls.first { it.isEmpty() }
        }
    }

    @Test
    fun `same-account identity-proof upgrades session and allows call-state`() = testApplication {
        application {
            install(ServerWebSockets)
            routing { webSocketRoutes(pairingEngine, mirrorEngine) }
        }
        val wsClient = createClient { install(ClientWebSockets) }
        val key = CallNotificationEngine.callKeyOf("same-acct-phone", "call-77")

        wsClient.webSocket("/ws?fingerprint=same-acct-phone&alias=Pixel%20Pro") {
            val challenge = ProtocolEnvelope.decode((incoming.receive() as Frame.Text).readText())
            assertEquals(MessageTypes.IDENTITY_CHALLENGE, challenge?.type)
            val nonceB64 = challenge?.data?.get(FieldNames.NONCE)?.jsonPrimitive?.content!!
            val nonce = Base64.getDecoder().decode(nonceB64)

            val mac = Mac.getInstance("HmacSHA256").apply {
                init(SecretKeySpec("google-sub-secret".toByteArray(), "HmacSHA256"))
            }.doFinal(nonce)

            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOf(MessageTypes.IDENTITY_PROOF) {
                        put(FieldNames.MAC, Base64.getEncoder().encodeToString(mac))
                    },
                ),
            )
            send(
                Frame.Text(
                    ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
                        put(FieldNames.CALL_ID, "call-77")
                        put(FieldNames.CALL_STATE, FieldNames.CALL_STATE_RINGING)
                        put(FieldNames.CALLER_NAME, "Verified Account")
                    },
                ),
            )
            val call = withTimeout(3_000) {
                CallSyncState.activeCalls.first { it.containsKey(key) }[key]
            }
            assertNotNull(call)
            assertEquals("Verified Account", call.callerName)
        }
    }
}
