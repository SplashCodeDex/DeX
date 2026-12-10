package com.dexstudios.dex.core.domain.capability

import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import com.dexstudios.dex.core.protocol.Capabilities
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.HelloCapsPayload
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CapabilityRegistryTest {

    @Test
    fun `matrix intersects local remote and entitlement tier`() = runTest {
        val store = InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE))
        val gate = FeatureGate(store)
        val localCaps = setOf(
            Capabilities.PHOTOS_BROWSE,
            Capabilities.PHOTOS_BACKUP,
            Capabilities.HANDOFF_OPEN,
            Capabilities.NOTIFICATIONS_MIRROR,
            Capabilities.MEDIA_PLAY_ON_PHONE,
            Capabilities.PEER_PC_TO_PC,
        )
        val registry = CapabilityRegistry(
            localCapabilities = localCaps,
            featureGate = gate,
            nowMillis = { 5_000L },
        )

        // iOS peer supports photos & handoff & play_on_phone, NOT Android notification mirror.
        registry.recordRemoteHello(
            fingerprint = "fp-ios",
            payload = HelloCapsPayload(
                capabilities = listOf(
                    Capabilities.PHOTOS_BROWSE,
                    Capabilities.PHOTOS_BACKUP,
                    Capabilities.HANDOFF_OPEN,
                    Capabilities.MEDIA_PLAY_ON_PHONE,
                    Capabilities.MIRROR_VIEW, // remote has it, local doesn't
                ),
                deviceRole = FieldNames.ROLE_PHONE,
                platform = "ios",
            ),
        )

        val freeMatrix = registry.matrixFor("fp-ios")
        assertTrue(freeMatrix.isEnabled(Capabilities.PHOTOS_BROWSE))
        assertTrue(freeMatrix.isEnabled(Capabilities.HANDOFF_OPEN))
        assertEquals(PeerCapabilityStatus.UNSUPPORTED_REMOTE, freeMatrix.statusOf(Capabilities.NOTIFICATIONS_MIRROR))
        assertEquals(PeerCapabilityStatus.UNSUPPORTED_LOCAL, freeMatrix.statusOf(Capabilities.MIRROR_VIEW))
        assertEquals(PeerCapabilityStatus.REQUIRES_PRO, freeMatrix.statusOf(Capabilities.PHOTOS_BACKUP))
        assertEquals(PeerCapabilityStatus.REQUIRES_PRO, freeMatrix.statusOf(Capabilities.MEDIA_PLAY_ON_PHONE))
        assertEquals(
            setOf(Capabilities.PHOTOS_BACKUP, Capabilities.MEDIA_PLAY_ON_PHONE),
            freeMatrix.proLockedCapabilities,
        )

        // Upgrading entitlement to Pro immediately unlocks negotiated Pro capabilities.
        store.update(EntitlementSnapshot(tier = EntitlementTier.PRO))
        val proMatrix = registry.matrixFor("fp-ios")
        assertTrue(proMatrix.isEnabled(Capabilities.PHOTOS_BACKUP))
        assertTrue(proMatrix.isEnabled(Capabilities.MEDIA_PLAY_ON_PHONE))
        assertTrue(proMatrix.proLockedCapabilities.isEmpty())
    }

    @Test
    fun `unknown peer has no enabled capabilities and removing peer clears state`() {
        val gate = FeatureGate(InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.PRO)))
        val registry = CapabilityRegistry(
            localCapabilities = Capabilities.ALL,
            featureGate = gate,
            nowMillis = { 1_000L },
        )

        assertFalse(registry.isFeatureNegotiated("fp-unknown", Capabilities.HANDOFF_OPEN))

        registry.recordRemoteCapabilities("fp-1", listOf(Capabilities.HANDOFF_OPEN))
        assertTrue(registry.isFeatureNegotiated("fp-1", Capabilities.HANDOFF_OPEN))

        registry.removePeer("fp-1")
        assertFalse(registry.isFeatureNegotiated("fp-1", Capabilities.HANDOFF_OPEN))
    }

    @Test
    fun `buildLocalHelloPayload emits sorted capabilities and current version`() {
        val gate = FeatureGate(InMemoryEntitlementStore())
        val registry = CapabilityRegistry(
            localCapabilities = setOf(Capabilities.HANDOFF_OPEN, Capabilities.BATTERY_ALERTS),
            featureGate = gate,
            nowMillis = { 0L },
        )

        val hello = registry.buildLocalHelloPayload(deviceRole = FieldNames.ROLE_LAPTOP, platform = "windows")
        assertEquals(listOf(Capabilities.BATTERY_ALERTS, Capabilities.HANDOFF_OPEN), hello.capabilities)
        assertEquals(Capabilities.CURRENT_PROTOCOL_VERSION, hello.protocolVersion)
        assertEquals("laptop", hello.deviceRole)
        assertEquals("windows", hello.platform)
    }
}
