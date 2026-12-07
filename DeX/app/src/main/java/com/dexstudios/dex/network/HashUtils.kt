package com.dexstudios.dex.network
import android.content.Context
import android.net.Uri
import timber.log.Timber
import java.security.MessageDigest
import kotlin.math.min

object HashUtils {
    private const val PARTIAL_SIZE = 32768 // 32KB

    fun computePartialHash(context: Context, uri: Uri, fileSize: Long): String? {
        if (fileSize <= 0L) return null
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                computePartialHash(stream, fileSize)
            }
        } catch (e: Exception) {
            Timber.e(e, "Operation failed")
            null
        }
    }

    private fun readFully(stream: java.io.InputStream, buffer: ByteArray, offset: Int, length: Int): Int {
        var totalRead = 0
        while (totalRead < length) {
            val count = stream.read(buffer, offset + totalRead, length - totalRead)
            if (count == -1) break
            totalRead += count
        }
        return totalRead
    }

    fun computePartialHash(stream: java.io.InputStream, fileSize: Long): String? {
        if (fileSize <= 0L) return null
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(PARTIAL_SIZE)

            // Read head fully (up to 32KB)
            val headToRead = min(fileSize, PARTIAL_SIZE.toLong()).toInt()
            val bytesReadHead = readFully(stream, buffer, 0, headToRead)
            if (bytesReadHead > 0) {
                md.update(buffer, 0, bytesReadHead)
            }

            // If file is large enough, skip to the last 32KB and hash it
            if (fileSize > PARTIAL_SIZE * 2) {
                val bytesToSkip = fileSize - bytesReadHead - PARTIAL_SIZE
                if (runCatching { ClientEngine.skipFully(stream, bytesToSkip) }.isSuccess) {
                    val bytesReadTail = readFully(stream, buffer, 0, PARTIAL_SIZE)
                    if (bytesReadTail > 0) {
                        md.update(buffer, 0, bytesReadTail)
                    }
                }
            } else if (fileSize > bytesReadHead) {
                // File is between 32KB and 64KB, just read the rest
                var remaining = fileSize - bytesReadHead
                while (remaining > 0) {
                    val toRead = min(remaining, buffer.size.toLong()).toInt()
                    val read = readFully(stream, buffer, 0, toRead)
                    if (read <= 0) break
                    md.update(buffer, 0, read)
                    remaining -= read
                }
            }

            val digest = md.digest()
            val hex = charArrayOf('0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'A', 'B', 'C', 'D', 'E', 'F')
            val chars = CharArray(digest.size * 2)
            for (i in digest.indices) {
                val v = digest[i].toInt() and 0xFF
                chars[i * 2] = hex[v ushr 4]
                chars[i * 2 + 1] = hex[v and 0x0F]
            }
            String(chars)
        } catch (e: Exception) {
            Timber.e(e, "Operation failed")
            null
        }
    }
}
