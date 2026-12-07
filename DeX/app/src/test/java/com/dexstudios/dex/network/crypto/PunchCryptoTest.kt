package com.dexstudios.dex.network.crypto

import com.dexstudios.dex.core.network.PunchCrypto
import com.dexstudios.dex.network.PunchCryptoChannel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Android test suite verifying [PunchCryptoChannel] framing against the multiplatform
 * [PunchCrypto] primitives (whose unit tests live in `:core:data`).
 */
class PunchCryptoTest {

    @Test
    fun punchCryptoChannelFramedStreamRoundTrip() = runBlocking {
        val key = ByteArray(PunchCrypto.KEY_LENGTH_BYTES) { 7.toByte() }
        val wirePipe = ByteArrayOutputStream()

        val writerChannel = PunchCryptoChannel(
            input = ByteArrayInputStream(ByteArray(0)),
            output = wirePipe,
            sessionKey = key,
        )

        val frame1 = "manifest-json-data".toByteArray(Charsets.UTF_8)
        val frame2 = ByteArray(64 * 1024) { (it % 127).toByte() }
        val frame3 = "done-marker".toByteArray(Charsets.UTF_8)

        writerChannel.writeFrame(frame1)
        writerChannel.writeFrame(frame2)
        writerChannel.writeFrame(frame3)

        val readerChannel = PunchCryptoChannel(
            input = ByteArrayInputStream(wirePipe.toByteArray()),
            output = ByteArrayOutputStream(),
            sessionKey = key,
        )

        val read1 = readerChannel.readFrame()
        val read2 = readerChannel.readFrame()
        val read3 = readerChannel.readFrame()

        assertArrayEquals(frame1, read1)
        assertArrayEquals(frame2, read2)
        assertArrayEquals(frame3, read3)
    }

    @Test
    fun streamFileBuffersFragmentedStreamAndToleratesZeroReads() = runBlocking {
        val key = ByteArray(PunchCrypto.KEY_LENGTH_BYTES) { 9.toByte() }
        val wirePipe = ByteArrayOutputStream()

        val writerChannel = PunchCryptoChannel(
            input = ByteArrayInputStream(ByteArray(0)),
            output = wirePipe,
            sessionKey = key,
        )

        val totalSize = 300 * 1024
        val data = ByteArray(totalSize) { (it % 251).toByte() }
        val fragmented = object : java.io.InputStream() {
            private var pos = 0
            private var zeroYielded = false
            override fun read(): Int = if (pos < data.size) (data[pos++].toInt() and 0xFF) else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (pos >= data.size) return -1
                if (!zeroYielded) {
                    zeroYielded = true
                    return 0
                }
                val count = minOf(len, 1024, data.size - pos)
                System.arraycopy(data, pos, b, off, count)
                pos += count
                return count
            }
        }

        var frameCount = 0
        val ok = writerChannel.streamFile(fragmented, totalSize.toLong()) {
            frameCount++
        }
        assertTrue(ok)

        val readerChannel = PunchCryptoChannel(
            input = ByteArrayInputStream(wirePipe.toByteArray()),
            output = ByteArrayOutputStream(),
            sessionKey = key,
        )

        val received = ByteArrayOutputStream()
        val receivedBytes = readerChannel.receiveFile(received, totalSize.toLong())
        assertEquals(totalSize.toLong(), receivedBytes)
        assertArrayEquals(data, received.toByteArray())
        assertEquals(5, frameCount)
    }
}
