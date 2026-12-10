package com.dexstudios.dex.platform

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.data.NativeBridgeBindings
import com.dexstudios.dex.core.data.NativeClipboardSnapshotDto
import com.dexstudios.dex.core.domain.clipboard.ClipboardPolicyConfig
import com.dexstudios.dex.core.network.HashUtils
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.ClipboardProcessResult
import java.awt.Image
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO

/** Normalized clipboard capture read from either native Win/Mac bridge or JVM AWT fallback. */
data class DesktopClipboardCapture(
    val kind: CaptureKind,
    val text: String? = null,
    val pngBytes: ByteArray? = null,
    val mimeType: String = "text/plain",
    val sourceApp: String? = null,
    val isSensitive: Boolean = false,
    val sequenceNumber: Long = 0L,
) {
    enum class CaptureKind {
        TEXT,
        IMAGE,
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DesktopClipboardCapture) return false
        return kind == other.kind &&
            text == other.text &&
            mimeType == other.mimeType &&
            sourceApp == other.sourceApp &&
            isSensitive == other.isSensitive &&
            sequenceNumber == other.sequenceNumber &&
            (pngBytes == null && other.pngBytes == null || pngBytes != null && other.pngBytes != null && pngBytes.contentEquals(other.pngBytes))
    }

    override fun hashCode(): Int {
        var result = kind.hashCode()
        result = 31 * result + (text?.hashCode() ?: 0)
        result = 31 * result + (pngBytes?.contentHashCode() ?: 0)
        result = 31 * result + mimeType.hashCode()
        result = 31 * result + (sourceApp?.hashCode() ?: 0)
        result = 31 * result + isSensitive.hashCode()
        result = 31 * result + sequenceNumber.hashCode()
        return result
    }
}

/** AWT [Transferable] exposing an in-memory [Image] via [DataFlavor.imageFlavor]. */
class ImageTransferable(private val image: Image) : Transferable {
    override fun getTransferDataFlavors(): Array<DataFlavor> = arrayOf(DataFlavor.imageFlavor)

    override fun isDataFlavorSupported(flavor: DataFlavor?): Boolean = flavor == DataFlavor.imageFlavor

    override fun getTransferData(flavor: DataFlavor?): Any {
        if (flavor != DataFlavor.imageFlavor) throw UnsupportedFlavorException(flavor)
        return image
    }
}

/**
 * Desktop clipboard reader/writer uniting `NativeWinBridge` / `NativeMacBridge` (via
 * [NativeBridgeBindings]) with a JVM `Toolkit.getDefaultToolkit().systemClipboard` fallback
 * for both UTF-8 text and PNG screenshots (`DataFlavor.imageFlavor`).
 *
 * Preserves password-manager sensitive flags and foreground app process names from the
 * native bridges, persists image blobs safely into a bounded cache directory, and forwards
 * captures straight into [ClipboardHubService].
 */
class DesktopClipboardBridge(
    private val blobDir: File = defaultBlobDir(),
    private val nativeReader: () -> NativeClipboardSnapshotDto? = { NativeBridgeBindings.readDesktopClipboard() },
    private val nativeTextWriter: (String) -> Boolean = { NativeBridgeBindings.writeDesktopClipboardText(it) },
    private val nativePngWriter: (ByteArray) -> Boolean = { NativeBridgeBindings.writeDesktopClipboardPng(it) },
    private val awtReader: () -> DesktopClipboardCapture? = ::readAwtClipboard,
    private val awtTextWriter: (String) -> Boolean = ::writeAwtText,
    private val awtPngWriter: (ByteArray) -> Boolean = ::writeAwtPng,
) {
    /** Reads the current OS clipboard, preferring native Win/Mac metadata over AWT fallback. */
    fun readCurrentClipboard(): DesktopClipboardCapture? {
        val nativeSnap = runCatching { nativeReader() }.getOrNull()
        if (nativeSnap != null && nativeSnap.kind != "empty") {
            val sensitive = nativeSnap.privacy.isSensitive
            val sourceApp = nativeSnap.sourceProcess?.trim()?.takeIf { it.isNotEmpty() }
            when (nativeSnap.kind.lowercase()) {
                "text" -> {
                    val text = nativeSnap.text
                    if (!text.isNullOrEmpty()) {
                        return DesktopClipboardCapture(
                            kind = DesktopClipboardCapture.CaptureKind.TEXT,
                            text = text,
                            mimeType = "text/plain",
                            sourceApp = sourceApp,
                            isSensitive = sensitive,
                            sequenceNumber = nativeSnap.sequenceNumber,
                        )
                    }
                }

                "image" -> {
                    val rawInts = nativeSnap.pngBytes
                    if (!rawInts.isNullOrEmpty()) {
                        val bytes = ByteArray(rawInts.size) { idx -> rawInts[idx].toByte() }
                        return DesktopClipboardCapture(
                            kind = DesktopClipboardCapture.CaptureKind.IMAGE,
                            pngBytes = bytes,
                            mimeType = "image/png",
                            sourceApp = sourceApp,
                            isSensitive = sensitive,
                            sequenceNumber = nativeSnap.sequenceNumber,
                        )
                    }
                }
            }
        }
        return runCatching { awtReader() }.getOrNull()
    }

    /** Writes UTF-8 [text] to the OS clipboard (native bridge first, AWT fallback). */
    fun writeText(text: String): Boolean {
        if (runCatching { nativeTextWriter(text) }.getOrDefault(false)) return true
        return runCatching { awtTextWriter(text) }.getOrDefault(false)
    }

    /** Writes [pngBytes] to the OS clipboard (native bridge first, AWT [DataFlavor.imageFlavor] fallback). */
    fun writePng(pngBytes: ByteArray): Boolean {
        if (pngBytes.isEmpty()) return false
        if (runCatching { nativePngWriter(pngBytes) }.getOrDefault(false)) return true
        return runCatching { awtPngWriter(pngBytes) }.getOrDefault(false)
    }

    /**
     * Captures the current OS clipboard and routes it through [hubService], persisting any
     * image PNG payload to [blobDir] (respecting [ClipboardPolicyConfig.DEFAULT_MAX_IMAGE_BYTES]).
     */
    suspend fun processLocalClipboardChange(hubService: ClipboardHubService, targetFingerprint: String? = null): ClipboardProcessResult? {
        val capture = readCurrentClipboard() ?: return null
        return when (capture.kind) {
            DesktopClipboardCapture.CaptureKind.TEXT -> {
                val text = capture.text?.takeIf { it.isNotBlank() } ?: return null
                hubService.onLocalTextCopied(
                    text = text,
                    sourceApp = capture.sourceApp,
                    isSensitive = capture.isSensitive,
                    targetFingerprint = targetFingerprint,
                )
            }

            DesktopClipboardCapture.CaptureKind.IMAGE -> {
                val bytes = capture.pngBytes ?: return null
                val byteSize = bytes.size.toLong()
                val transferId = "clip_${HashUtils.sha256(bytes.take(4096).toByteArray().decodeToString() + ":$byteSize").take(16)}"
                val blobFile = if (!capture.isSensitive && byteSize in 1L..ClipboardPolicyConfig.DEFAULT_MAX_IMAGE_BYTES) {
                    saveImageBlob(transferId, bytes)
                } else {
                    null
                }
                hubService.onLocalImageCopied(
                    mimeType = capture.mimeType,
                    byteSize = byteSize,
                    imageTransferId = transferId,
                    blobRef = blobFile?.absolutePath ?: transferId,
                    sourceApp = capture.sourceApp,
                    isSensitive = capture.isSensitive,
                    targetFingerprint = targetFingerprint,
                )
            }
        }
    }

    /** Saves a clipboard image PNG into [blobDir] and prunes old blobs beyond [MAX_CACHED_BLOBS]. */
    fun saveImageBlob(id: String, pngBytes: ByteArray): File? = runCatching {
        if (!blobDir.exists()) blobDir.mkdirs()
        val safeId = id.replace(Regex("""[^A-Za-z0-9._-]"""), "_").take(64).ifBlank { "clip" }
        val file = File(blobDir, "$safeId.png")
        file.writeBytes(pngBytes)
        pruneOldBlobs()
        file
    }.onFailure {
        Logger.w("[DesktopClipboardBridge] Failed saving image blob: ${it.message}")
    }.getOrNull()

    /** Resolves an image blob reference (absolute path or transfer ID in [blobDir]) to bytes. */
    fun loadImageBlobBytes(blobRef: String?): ByteArray? {
        if (blobRef.isNullOrBlank()) return null
        val direct = File(blobRef)
        if (direct.isFile && direct.canRead()) {
            return runCatching { direct.readBytes() }.getOrNull()
        }
        val safeId = blobRef.replace(Regex("""[^A-Za-z0-9._-]"""), "_").take(64)
        val cached = File(blobDir, if (safeId.endsWith(".png")) safeId else "$safeId.png")
        if (cached.isFile && cached.canRead()) {
            return runCatching { cached.readBytes() }.getOrNull()
        }
        return null
    }

    private fun pruneOldBlobs() {
        val files = blobDir.listFiles()?.filter { it.isFile } ?: return
        if (files.size <= MAX_CACHED_BLOBS) return
        files.sortedBy { it.lastModified() }
            .take(files.size - MAX_CACHED_BLOBS)
            .forEach { runCatching { it.delete() } }
    }

    companion object {
        private const val MAX_CACHED_BLOBS = 80

        fun defaultBlobDir(): File = File(File(System.getProperty("user.home"), ".dex"), "clipboard_blobs")

        /** Converts any AWT [Image] to a PNG byte array. */
        fun encodeImageToPng(image: Image): ByteArray? = runCatching {
            val buffered = if (image is BufferedImage) {
                image
            } else {
                val w = image.getWidth(null)
                val h = image.getHeight(null)
                if (w <= 0 || h <= 0) return@runCatching null
                BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB).also { bi ->
                    val g = bi.createGraphics()
                    g.drawImage(image, 0, 0, null)
                    g.dispose()
                }
            }
            val out = ByteArrayOutputStream()
            ImageIO.write(buffered, "png", out)
            out.toByteArray()
        }.getOrNull()

        private fun readAwtClipboard(): DesktopClipboardCapture? {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            val contents = clipboard.getContents(null) ?: return null
            if (contents.isDataFlavorSupported(DataFlavor.imageFlavor)) {
                val img = contents.getTransferData(DataFlavor.imageFlavor) as? Image
                val png = img?.let(::encodeImageToPng)
                if (png != null && png.isNotEmpty()) {
                    return DesktopClipboardCapture(
                        kind = DesktopClipboardCapture.CaptureKind.IMAGE,
                        pngBytes = png,
                        mimeType = "image/png",
                    )
                }
            }
            if (contents.isDataFlavorSupported(DataFlavor.stringFlavor)) {
                val text = contents.getTransferData(DataFlavor.stringFlavor) as? String
                if (!text.isNullOrEmpty()) {
                    return DesktopClipboardCapture(
                        kind = DesktopClipboardCapture.CaptureKind.TEXT,
                        text = text,
                        mimeType = "text/plain",
                    )
                }
            }
            return null
        }

        private fun writeAwtText(text: String): Boolean = runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
            true
        }.getOrDefault(false)

        private fun writeAwtPng(pngBytes: ByteArray): Boolean = runCatching {
            val image = ImageIO.read(ByteArrayInputStream(pngBytes)) ?: return@runCatching false
            Toolkit.getDefaultToolkit().systemClipboard.setContents(ImageTransferable(image), null)
            true
        }.getOrDefault(false)
    }
}
