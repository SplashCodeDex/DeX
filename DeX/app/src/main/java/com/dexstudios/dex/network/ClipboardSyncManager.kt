package com.dexstudios.dex.network

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.dexstudios.dex.core.domain.clipboard.ClipboardPolicyConfig
import com.dexstudios.dex.core.domain.clipboard.OtpDetector
import com.dexstudios.dex.core.network.services.ClipboardHubService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.UUID

/** Shared state for 2-way clipboard sync (loop prevention between phone and peer). */
object ClipboardSyncState {
    @Volatile var lastIncoming = ""

    @Volatile var lastPushed = ""
}

/** Parsed clipboard capture snapshot evaluated before syncing or persisting. */
sealed interface ClipboardCaptureOutcome {
    data object IgnoredSensitive : ClipboardCaptureOutcome

    data object IgnoredEmpty : ClipboardCaptureOutcome

    data object IgnoredOversizedImage : ClipboardCaptureOutcome

    data class Text(val text: String, val isOtp: Boolean) : ClipboardCaptureOutcome

    data class Image(val uriString: String, val mimeType: String, val byteSize: Long) : ClipboardCaptureOutcome
}

/**
 * Watches the Android clipboard and pushes changes via `clipboard-push` v2 (Phase 3):
 * - Checks Android 13+ [ClipDescription.EXTRA_IS_SENSITIVE] (NEVER syncs or stores passwords).
 * - Runs [OtpDetector] so 2FA verification codes still sync in real time but are NEVER saved to history.
 * - Supports `image` MIME URIs (enforcing the 15 MB privacy cap) alongside UTF-8 text.
 * - Uses [ClipboardHubService] echo guard + [ClipboardSyncState] loop prevention.
 */
class ClipboardSyncManager(
    private val context: Context,
    private val webSocketClientService: WebSocketClientService,
    private val clientEngine: ClientEngine,
    private val deviceConfig: DeviceConfig,
    private val clipboardHubService: ClipboardHubService? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val clipboard: ClipboardManager?
        get() = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    private val listener = ClipboardManager.OnPrimaryClipChangedListener {
        onClipboardChanged()
    }

    fun start() {
        clipboard?.addPrimaryClipChangedListener(listener)
    }

    fun stop() {
        clipboard?.removePrimaryClipChangedListener(listener)
    }

    private fun onClipboardChanged() {
        if (!deviceConfig.clipboardSyncEnabled) return
        try {
            val clip = clipboard?.primaryClip ?: return
            if (clip.itemCount == 0) return

            val isSensitive = clip.description?.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false) == true
            val item = clip.getItemAt(0)
            val uri = item.uri
            val mimeType = uri?.let { runCatching { context.contentResolver.getType(it) }.getOrNull() }
                ?: clip.description?.takeIf { it.mimeTypeCount > 0 }?.getMimeType(0)
            val byteSize = uri?.let(::resolveUriByteSize) ?: 0L
            val text = item.text?.toString()

            val outcome = evaluateClip(
                text = text,
                uriString = uri?.toString(),
                mimeType = mimeType,
                byteSize = byteSize,
                isSensitive = isSensitive,
            )

            when (outcome) {
                ClipboardCaptureOutcome.IgnoredSensitive -> {
                    Timber.d("ClipboardSyncManager: skipped sensitive clipboard content (EXTRA_IS_SENSITIVE)")
                }

                ClipboardCaptureOutcome.IgnoredEmpty,
                ClipboardCaptureOutcome.IgnoredOversizedImage,
                -> Unit

                is ClipboardCaptureOutcome.Text -> handleTextClip(outcome.text)

                is ClipboardCaptureOutcome.Image -> handleImageClip(outcome)
            }
        } catch (e: Exception) {
            Timber.e(e, "Clipboard auto-sync failed")
        }
    }

    private fun handleTextClip(text: String) {
        if (text == ClipboardSyncState.lastIncoming || text == ClipboardSyncState.lastPushed) return
        ClipboardSyncState.lastPushed = text

        val targetFp = webSocketClientService.connectedFingerprint
        val hub = clipboardHubService
        if (hub != null) {
            scope.launch {
                val res = hub.onLocalTextCopied(
                    text = text,
                    isSensitive = false,
                    targetFingerprint = targetFp,
                )
                if (!res.syncedToPeer) {
                    // Legacy HTTPS fallback for older peers not yet speaking clipboard-push v2
                    val ip = webSocketClientService.connectedIp ?: return@launch
                    clientEngine.sendClipboard(ip, webSocketClientService.connectedPort, text, targetFp, deviceConfig.identityHash)
                }
            }
        } else {
            val ip = webSocketClientService.connectedIp ?: return
            Timber.i("Clipboard changed, pushing to peer: %s", ip)
            scope.launch {
                clientEngine.sendClipboard(ip, webSocketClientService.connectedPort, text, targetFp, deviceConfig.identityHash)
            }
        }
    }

    private fun handleImageClip(image: ClipboardCaptureOutcome.Image) {
        val hub = clipboardHubService ?: return
        val targetFp = webSocketClientService.connectedFingerprint
        val transferId = "clipimg_${UUID.randomUUID()}"
        scope.launch {
            hub.onLocalImageCopied(
                mimeType = image.mimeType,
                byteSize = image.byteSize,
                imageTransferId = transferId,
                blobRef = image.uriString,
                isSensitive = false,
                targetFingerprint = targetFp,
            )
        }
    }

    private fun resolveUriByteSize(uri: Uri): Long = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) return@runCatching c.getLong(0)
        }
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length.coerceAtLeast(0L) } ?: 0L
    }.getOrDefault(0L)

    companion object {
        /**
         * Pure, unit-testable evaluator for Android clipboard captures:
         * - Blocks password-manager sensitive flags (`EXTRA_IS_SENSITIVE`).
         * - Flags OTP verification codes via [OtpDetector] so callers know they won't be stored.
         * - Validates image MIME types and enforces the 15 MB image cap.
         */
        fun evaluateClip(
            text: String?,
            uriString: String?,
            mimeType: String?,
            byteSize: Long,
            isSensitive: Boolean,
            maxImageBytes: Long = ClipboardPolicyConfig.DEFAULT_MAX_IMAGE_BYTES,
        ): ClipboardCaptureOutcome {
            if (isSensitive) return ClipboardCaptureOutcome.IgnoredSensitive

            if (!uriString.isNullOrBlank() && mimeType?.startsWith("image/", ignoreCase = true) == true) {
                if (byteSize > maxImageBytes) {
                    return ClipboardCaptureOutcome.IgnoredOversizedImage
                }
                return ClipboardCaptureOutcome.Image(
                    uriString = uriString,
                    mimeType = mimeType,
                    byteSize = byteSize.coerceAtLeast(0L),
                )
            }

            if (text.isNullOrBlank()) return ClipboardCaptureOutcome.IgnoredEmpty
            return ClipboardCaptureOutcome.Text(
                text = text,
                isOtp = OtpDetector.isLikelyOtp(text),
            )
        }

        /** Writes text from a remote peer to the local Android clipboard with echo suppression. */
        fun applyRemoteText(context: Context, text: String) {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            ClipboardSyncState.lastIncoming = text
            clipboard.setPrimaryClip(ClipData.newPlainText("DeX", text))
        }
    }
}
