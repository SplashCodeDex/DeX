package com.dexstudios.dex.core.domain.clipboard

import com.dexstudios.dex.core.domain.entitlement.EntitlementSnapshot
import com.dexstudios.dex.core.domain.entitlement.EntitlementTier
import com.dexstudios.dex.core.domain.entitlement.FeatureAccessDecision
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.InMemoryEntitlementStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ClipboardDomainTest {

    @Test
    fun `otp detector catches 6 to 8 digit codes and rejects non-otp values`() {
        assertEquals("482910", OtpDetector.extractOtpCode("482910"))
        assertEquals("482910", OtpDetector.extractOtpCode("482 910"))
        assertEquals("482910", OtpDetector.extractOtpCode("482-910"))
        assertEquals("1234567", OtpDetector.extractOtpCode("1234567"))
        assertEquals("12345678", OtpDetector.extractOtpCode("1234 5678"))
        assertEquals("904218", OtpDetector.extractOtpCode("G-904218"))
        assertEquals("839201", OtpDetector.extractOtpCode("Your verification code is 839201. Do not share it."))
        assertEquals("774411", OtpDetector.extractOtpCode("OTP: 774-411"))

        // Non-OTPs must NOT trigger false positives.
        assertFalse(OtpDetector.isLikelyOtp("2026"))
        assertFalse(OtpDetector.isLikelyOtp("94043"))
        assertFalse(OtpDetector.isLikelyOtp("(555) 123-4567"))
        assertFalse(OtpDetector.isLikelyOtp("123456789012"))
        assertFalse(OtpDetector.isLikelyOtp("https://example.com/orders/123456"))
        assertFalse(OtpDetector.isLikelyOtp("1600 Amphitheatre Parkway, Mountain View, CA 94043"))
        assertNull(OtpDetector.extractOtpCode("Total due for order code is $123456"))
        assertNull(OtpDetector.extractOtpCode("Your verification code is 123456.78"))
    }

    @Test
    fun `smart context chip parser extracts url email map and parcel carriers`() {
        val urlChips = SmartContextChipParser.parse("Check https://kotlinlang.org/docs/home.html. Also www.example.com/test!")
        assertEquals(2, urlChips.size)
        assertEquals("https://kotlinlang.org/docs/home.html", urlChips[0].actionUri)
        assertEquals("https://www.example.com/test", urlChips[1].actionUri)

        val emailChips = SmartContextChipParser.parse("Reach me at support@dexstudios.dev anytime")
        assertEquals(1, emailChips.size)
        assertEquals(SmartChipKind.SEND_EMAIL, emailChips.single().kind)
        assertEquals("mailto:support@dexstudios.dev", emailChips.single().actionUri)

        val geoChips = SmartContextChipParser.parse("Meet at 37.7749, -122.4194")
        assertEquals(SmartChipKind.OPEN_MAP, geoChips.single().kind)
        assertEquals("geo:37.7749,-122.4194?q=37.7749,-122.4194", geoChips.single().actionUri)

        val addrChips = SmartContextChipParser.parse("1600 Amphitheatre Parkway, Mountain View, CA")
        assertEquals(SmartChipKind.OPEN_MAP, addrChips.single().kind)
        assertTrue(addrChips.single().actionUri.startsWith("geo:0,0?q=1600%20Amphitheatre%20Parkway"))

        val ups = SmartContextChipParser.parse("UPS package 1Z999AA10123456784")
        assertEquals(ParcelCarrier.UPS, ups.single().carrier)

        val usps = SmartContextChipParser.parse("USPS 9400111899223456789012")
        assertEquals(ParcelCarrier.USPS, usps.single().carrier)

        val fedex = SmartContextChipParser.parse("FedEx 748927489274")
        assertEquals(ParcelCarrier.FEDEX, fedex.single().carrier)

        val dhl = SmartContextChipParser.parse("DHL 1234567890")
        assertEquals(ParcelCarrier.DHL, dhl.single().carrier)

        // Plain phone number must not be flagged as DHL.
        assertTrue(SmartContextChipParser.parse("Call (555) 123-4567").isEmpty())
    }

    @Test
    fun `privacy policy guards sensitive clips excluded apps incognito mode otp and oversized images`() {
        val policy = ClipboardPrivacyPolicy(
            ClipboardPolicyConfig(
                excludedApps = setOf("keepassxc.exe", "com.1password.android"),
                maxImageBytes = 1024L,
            ),
        )

        val sensitive = policy.evaluate(ClipboardCaptureContext(text = "super-secret", isSensitive = true))
        assertFalse(sensitive.allowSync)
        assertFalse(sensitive.allowHistory)
        assertEquals(ClipboardPolicyReason.SENSITIVE_CONTENT, sensitive.reason)

        val excluded = policy.evaluate(ClipboardCaptureContext(text = "secret", sourceApp = "KeePassXC.exe"))
        assertFalse(excluded.allowSync)
        assertFalse(excluded.allowHistory)
        assertEquals(ClipboardPolicyReason.EXCLUDED_APP, excluded.reason)

        val incognito = policy.evaluate(ClipboardCaptureContext(text = "private note", isIncognito = true))
        assertTrue(incognito.allowSync)
        assertFalse(incognito.allowHistory)
        assertFalse(incognito.allowTimeline)
        assertEquals(ClipboardPolicyReason.INCOGNITO_MODE, incognito.reason)

        val otp = policy.evaluate(ClipboardCaptureContext(text = "482910"))
        assertTrue(otp.allowSync)
        assertFalse(otp.allowHistory)
        assertEquals(ClipboardPolicyReason.OTP_CODE_DETECTED, otp.reason)

        val hugeImg = policy.evaluate(ClipboardCaptureContext(mimeType = "image/png", byteSize = 2048L))
        assertFalse(hugeImg.allowSync)
        assertEquals(ClipboardPolicyReason.IMAGE_TOO_LARGE, hugeImg.reason)

        val normal = policy.evaluate(ClipboardCaptureContext(text = "hello world"))
        assertTrue(normal.allowSync)
        assertTrue(normal.allowHistory)
        assertTrue(normal.allowTimeline)
        assertEquals(ClipboardPolicyReason.ALLOWED, normal.reason)
    }

    @Test
    fun `history engine enforces free 10 item cap and pro unlimited pins with reorder and search`() = runTest {
        var now = 10_000L
        val entitlementStore = InMemoryEntitlementStore(EntitlementSnapshot(tier = EntitlementTier.FREE))
        val gate = FeatureGate(entitlementStore)
        val engine = ClipboardHistoryEngine(
            store = InMemoryClipboardHistoryStore(),
            featureGate = gate,
            nowMillis = { now },
        )

        // Sensitive, OTP, and incognito clips never enter history.
        assertFalse(engine.record(textItem("s1", "password123", now), isSensitive = true))
        assertFalse(engine.record(textItem("o1", "482910", now)))
        engine.setIncognito(true)
        assertFalse(engine.record(textItem("i1", "incognito text", now)))
        engine.setIncognito(false)
        assertTrue(engine.items.value.isEmpty())

        // Insert 15 clips on Free -> capped to 10 most recent.
        for (i in 1..15) {
            now += 1_000L
            assertTrue(engine.record(textItem("c-$i", "Clip number $i", now)))
        }
        assertEquals(10, engine.items.value.size)
        assertEquals("c-15", engine.items.value.first().id)
        assertEquals("c-6", engine.items.value.last().id)

        // Pinning on Free requires Pro upgrade.
        assertIs<FeatureAccessDecision.UpgradeRequired>(engine.pin("c-15"))

        // Upgrade to Pro -> unlimited history + pinning + reordering.
        entitlementStore.update(EntitlementSnapshot(tier = EntitlementTier.PRO))
        for (i in 16..20) {
            now += 1_000L
            assertTrue(engine.record(textItem("c-$i", "Clip number $i https://example.com/$i", now)))
        }
        assertEquals(15, engine.items.value.size)

        assertIs<FeatureAccessDecision.Allowed>(engine.pin("c-10"))
        assertIs<FeatureAccessDecision.Allowed>(engine.pin("c-12"))
        assertEquals(listOf("c-10", "c-12"), engine.items.value.take(2).map { it.id })

        assertTrue(engine.reorderPins(listOf("c-12", "c-10")))
        assertEquals(listOf("c-12", "c-10"), engine.items.value.take(2).map { it.id })

        // Search matches text and auto-parsed smart chips.
        val found = engine.search("example.com/18")
        assertEquals(listOf("c-18"), found.map { it.id })
        assertEquals(SmartChipKind.OPEN_URL, found.single().chips.single().kind)

        // Clear all preserves pinned clips by default.
        val removed = engine.clearAll(keepPinned = true)
        assertEquals(13, removed)
        assertEquals(listOf("c-12", "c-10"), engine.items.value.map { it.id })
    }

    private fun textItem(id: String, text: String, ts: Long) = ClipboardHistoryItem(
        id = id,
        kind = ClipboardItemKind.TEXT,
        text = text,
        sourceDeviceFingerprint = "fp-pc",
        sourceDeviceAlias = "Work PC",
        createdAtMillis = ts,
    )
}
