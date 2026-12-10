package com.dexstudios.dex.core.domain.entitlement

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeatureGateTest {

    @Test
    fun `free tier allows every free feature and blocks every pro feature`() {
        val gate = FeatureGate(InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE)))

        assertEquals(EntitlementTier.FREE, gate.tier)
        assertFalse(gate.isPro)

        for (feature in GatedFeature.entries) {
            if (feature.requiredTier == EntitlementTier.FREE) {
                assertTrue(gate.isAllowed(feature), "Free tier must allow $feature")
                assertIs<FeatureAccessDecision.Allowed>(gate.evaluate(feature))
            } else {
                assertFalse(gate.isAllowed(feature), "Free tier must block Pro feature $feature")
                val decision = assertIs<FeatureAccessDecision.UpgradeRequired>(gate.evaluate(feature))
                assertEquals(feature, decision.feature)
                assertEquals(EntitlementTier.FREE, decision.currentTier)
                assertEquals(EntitlementTier.PRO, decision.requiredTier)
            }
        }

        assertEquals(FeatureGate.FREE_CLIPBOARD_HISTORY_LIMIT, gate.clipboardHistoryLimit())
        assertFalse(gate.canPinClipboardItems())
        assertEquals(FeatureGate.FREE_MAX_ACTIVE_PAIRS, gate.maxSimultaneousPairedDevices())
        assertFalse(gate.canPairPcToPc())
        assertFalse(gate.canUseWanRelay())
    }

    @Test
    fun `pro tier unlocks all features and removes free caps`() = runTest {
        val store = InMemoryEntitlementStore()
        val gate = FeatureGate(store)

        assertFalse(gate.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP))

        store.update(
            EntitlementSnapshot(
                tier = EntitlementTier.PRO,
                licenseId = "lic-pro-29",
                verifiedAtMillis = 1_700_000_000_000L,
            ),
        )

        assertTrue(gate.isPro)
        for (feature in GatedFeature.entries) {
            assertTrue(gate.isAllowed(feature), "Pro tier must allow $feature")
            assertIs<FeatureAccessDecision.Allowed>(gate.evaluate(feature))
        }

        assertNull(gate.clipboardHistoryLimit())
        assertTrue(gate.canPinClipboardItems())
        assertNull(gate.maxSimultaneousPairedDevices())
        assertTrue(gate.canPairPcToPc())
        assertTrue(gate.canUseWanRelay())
    }
}
