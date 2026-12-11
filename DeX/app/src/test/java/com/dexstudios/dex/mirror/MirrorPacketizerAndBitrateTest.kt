package com.dexstudios.dex.mirror

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MirrorPacketizerAndBitrateTest {

    @Test
    fun `MirrorFramePacketizer writes canonical 24-byte DXMF big-endian header`() {
        val payload = byteArrayOf(0x00, 0x00, 0x00, 0x01, 0x67, 0x42)
        val packet = MirrorFramePacketizer.pack(
            kind = MirrorFramePacketizer.KIND_VIDEO_H264,
            isKeyframe = true,
            sequence = 42,
            ptsUs = 987_654_321L,
            payload = payload,
        )

        assertEquals(MirrorFramePacketizer.HEADER_BYTES + payload.size, packet.size)
        val buf = ByteBuffer.wrap(packet).order(ByteOrder.BIG_ENDIAN)
        assertEquals(0x44584D46, buf.int) // "DXMF"
        assertEquals(1.toByte(), buf.get())
        assertEquals(MirrorFramePacketizer.KIND_VIDEO_H264, buf.get())
        assertEquals(MirrorFramePacketizer.FLAG_KEYFRAME, buf.get())
        assertEquals(0.toByte(), buf.get())
        assertEquals(42, buf.int)
        assertEquals(987_654_321L, buf.long)
        assertEquals(payload.size, buf.int)

        val extracted = ByteArray(payload.size)
        buf.get(extracted)
        assertArrayEquals(payload, extracted)
    }

    @Test
    fun `MirrorBitrateController backs off on congestion and recovers bounded by limits`() {
        val controller = MirrorBitrateController(
            initialBitrateBps = 4_000_000,
            minBitrateBps = 1_000_000,
            maxBitrateBps = 6_000_000,
        )
        assertEquals(3_000_000, controller.onCongestion())
        assertEquals(2_250_000, controller.onCongestion())

        // Floor clamp at minBitrateBps
        repeat(10) { controller.onCongestion() }
        assertEquals(1_000_000, controller.currentBitrateBps)

        // Step up and ceiling clamp
        assertEquals(1_500_000, controller.onHealthyLink())
        repeat(20) { controller.onHealthyLink() }
        assertEquals(6_000_000, controller.currentBitrateBps)
    }

    @Test
    fun `computeScaledResolution bounds short edge and aligns dimensions to even H264 multiples`() {
        val (w, h) = ScreenMirrorCaptureService.computeScaledResolution(1081, 2401, maxShortEdge = 720)
        assertTrue(w <= 720)
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
        assertTrue(w >= 320 && h >= 320)

        // Small screen stays >= 320 and even
        val (sw, sh) = ScreenMirrorCaptureService.computeScaledResolution(240, 320, maxShortEdge = 720)
        assertEquals(320, sw)
        assertEquals(320, sh)
    }
}
