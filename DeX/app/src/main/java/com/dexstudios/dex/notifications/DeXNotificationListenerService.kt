package com.dexstudios.dex.notifications

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.NotifDismissPayload
import com.dexstudios.dex.core.protocol.NotifPostPayload
import com.dexstudios.dex.core.protocol.NotifReplyPayload
import com.dexstudios.dex.core.protocol.NotificationMessageLinePayload
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import com.dexstudios.dex.network.WebSocketClientService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** Cached Android inline-reply handle (`RemoteInput` + `PendingIntent`) for an active notification. */
data class ReplyTarget(val pendingIntent: PendingIntent, val remoteInput: RemoteInput)

/**
 * Pure, unit-testable notification filtering, call detection, icon hash caching, and wire-payload
 * mapping logic for [DeXNotificationListenerService].
 */
object NotificationPayloadMapper {
    private const val MAX_SENT_ICON_HASHES = 128

    /** Tracks icon hashes already sent during the current WS session to avoid redundant icon uploads. */
    class SessionIconCache(private val maxEntries: Int = MAX_SENT_ICON_HASHES) {
        private val sent = LinkedHashSet<String>()

        @Synchronized
        fun shouldIncludeBase64(iconHash: String?): Boolean {
            val hash = iconHash?.trim().orEmpty()
            if (hash.isEmpty()) return false
            if (hash in sent) return false
            if (sent.size >= maxEntries) {
                sent.firstOrNull()?.let { sent.remove(it) }
            }
            sent.add(hash)
            return true
        }

        @Synchronized
        fun clear() {
            sent.clear()
        }
    }

    /** Returns true when a notification should be mirrored to paired desktop devices. */
    fun shouldMirror(
        packageName: String,
        selfPackageName: String,
        isGroupSummary: Boolean,
        isLowPrioritySystem: Boolean,
        mutedPackages: Set<String> = emptySet(),
    ): Boolean {
        val pkg = packageName.trim().lowercase()
        if (pkg.isEmpty()) return false
        if (pkg == selfPackageName.trim().lowercase()) return false
        if (isGroupSummary) return false
        if (isLowPrioritySystem) return false
        if (pkg in mutedPackages.map { it.trim().lowercase() }) return false
        return true
    }

    /** Detects incoming phone / VoIP call notifications so PC can auto-pause active media. */
    fun isIncomingCall(category: String?, hasFullScreenIntent: Boolean, isOngoing: Boolean, title: String?, body: String?): Boolean {
        if (category == Notification.CATEGORY_CALL) return true
        if (hasFullScreenIntent && isOngoing) {
            val combined = "${title.orEmpty()} ${body.orEmpty()}".lowercase()
            if (combined.contains("incoming call") || combined.contains("calling")) return true
        }
        return false
    }

    /** Computes a lowercase SHA-256 hex digest for icon deduplication across updates. */
    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(HEX[v ushr 4])
            sb.append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    fun buildPayload(
        key: String,
        packageName: String,
        appName: String,
        title: String?,
        body: String?,
        timestampMs: Long,
        category: String?,
        isOngoing: Boolean,
        isIncomingCall: Boolean,
        canReply: Boolean,
        messages: List<NotificationMessageLinePayload>,
        iconBytes: ByteArray?,
        iconCache: SessionIconCache,
        base64Encoder: (ByteArray) -> String = { java.util.Base64.getEncoder().encodeToString(it) },
    ): NotifPostPayload {
        val iconHash = iconBytes?.takeIf { it.isNotEmpty() }?.let(::sha256Hex)
        val iconBase64 = if (iconBytes != null && iconHash != null && iconCache.shouldIncludeBase64(iconHash)) {
            base64Encoder(iconBytes)
        } else {
            null
        }
        return NotifPostPayload(
            key = key,
            packageName = packageName,
            appName = appName.ifBlank { packageName },
            title = title?.takeIf { it.isNotBlank() },
            body = body?.takeIf { it.isNotBlank() },
            timestampMs = timestampMs,
            iconHash = iconHash,
            iconBase64 = iconBase64,
            canReply = canReply,
            isOngoing = isOngoing,
            isIncomingCall = isIncomingCall,
            category = category,
            messages = messages,
        )
    }

    private const val HEX = "0123456789abcdef"
}

/**
 * Play-Store-compliant Android [NotificationListenerService] (Phase 5):
 * - Forward active phone notifications (`notif-post` / `notif-update` / `notif-dismiss`) over
 *   a trusted DeX WebSocket session.
 * - Caches app icon hashes per session so icons are not re-sent on every update.
 * - Executes inline `RemoteInput` replies (`notif-reply`) for WhatsApp, Telegram, Signal, SMS,
 *   and other messaging apps with ZERO SMS/Call Log permissions.
 * - Coordinates two-way dismissals (`notif-dismiss`) without bounce loops.
 * - Flags incoming call notifications (`isIncomingCall = true`) so PC auto-pauses active media.
 *
 * Play Store policy: UI MUST display `NotificationAccessDisclosureDialog` before opening
 * `Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS`.
 */
class DeXNotificationListenerService :
    NotificationListenerService(),
    KoinComponent {

    private val webSocketClientService: WebSocketClientService by inject()
    private val notificationMirrorService: NotificationMirrorService by inject()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val replyTargets = ConcurrentHashMap<String, ReplyTarget>()
    private val postedKeys = ConcurrentHashMap.newKeySet<String>()
    private val remotelyDismissedKeys = ConcurrentHashMap.newKeySet<String>()
    private val iconCache = NotificationPayloadMapper.SessionIconCache()

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance = this
        Timber.i("DeXNotificationListenerService connected")
        syncActiveNotifications()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        if (activeInstance === this) {
            activeInstance = null
        }
        replyTargets.clear()
        postedKeys.clear()
        remotelyDismissedKeys.clear()
        iconCache.clear()
        Timber.i("DeXNotificationListenerService disconnected")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (activeInstance === this) {
            activeInstance = null
        }
        scope.cancel()
    }

    /** Clears per-session icon cache and re-syncs all active notifications after a trusted WS connect. */
    fun onTrustedSessionEstablished() {
        iconCache.clear()
        postedKeys.clear()
        syncActiveNotifications()
    }

    fun syncActiveNotifications() {
        if (!webSocketClientService.isSessionTrusted) return
        scope.launch {
            val active = runCatching { activeNotifications?.toList().orEmpty() }.getOrDefault(emptyList())
            for (sbn in active) {
                forwardNotification(sbn, isInitialSync = true)
            }
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val statusBar = sbn ?: return
        scope.launch {
            forwardNotification(statusBar, isInitialSync = false)
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val statusBar = sbn ?: return
        val key = statusBar.key ?: return
        replyTargets.remove(key)
        val wasPosted = postedKeys.remove(key)

        // Suppress echo when this removal was triggered by a PC-initiated dismiss.
        if (remotelyDismissedKeys.remove(key)) {
            return
        }
        if (!wasPosted || !webSocketClientService.isSessionTrusted) return

        val payload = NotifDismissPayload(key = key, packageName = statusBar.packageName)
        val frame = ProtocolEnvelope.envelopeOfPayload(MessageTypes.NOTIF_DISMISS, payload)
        webSocketClientService.sendTrustedMessage(frame)
    }

    /** Handles an inbound `notif-dismiss` from a trusted PC by clearing the notification on Android. */
    fun dismissFromRemote(key: String): Boolean {
        if (key.isBlank()) return false
        remotelyDismissedKeys.add(key)
        replyTargets.remove(key)
        postedKeys.remove(key)
        return runCatching {
            cancelNotification(key)
            true
        }.onFailure {
            remotelyDismissedKeys.remove(key)
            Timber.w(it, "Failed to cancel notification %s", key)
        }.getOrDefault(false)
    }

    /** Executes an inbound `notif-reply` from a trusted PC via Android `RemoteInput`. */
    fun executeInlineReply(payload: NotifReplyPayload): Boolean {
        val replyText = payload.replyText.trim()
        if (payload.key.isBlank() || replyText.isEmpty()) return false
        val target = replyTargets[payload.key] ?: run {
            Timber.w("No RemoteInput reply action cached for notification key=%s", payload.key)
            return false
        }
        return runCatching {
            val fillInIntent = Intent()
            val results = Bundle().apply {
                putCharSequence(target.remoteInput.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(arrayOf(target.remoteInput), fillInIntent, results)
            target.pendingIntent.send(this, 0, fillInIntent)
            Timber.i("Executed inline notification reply for key=%s", payload.key)
            true
        }.onFailure {
            Timber.e(it, "Failed to send RemoteInput reply for key=%s", payload.key)
        }.getOrDefault(false)
    }

    private fun forwardNotification(sbn: StatusBarNotification, isInitialSync: Boolean) {
        if (!webSocketClientService.isSessionTrusted) return
        val notification = sbn.notification ?: return
        val pkg = sbn.packageName ?: return
        val key = sbn.key ?: return

        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isForegroundService = (notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0
        val isCall = NotificationPayloadMapper.isIncomingCall(
            category = notification.category,
            hasFullScreenIntent = notification.fullScreenIntent != null,
            isOngoing = sbn.isOngoing,
            title = notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            body = notification.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        val isLowPrioritySystem = isForegroundService && !isCall && notification.category == Notification.CATEGORY_SERVICE

        val muted = notificationMirrorService.mutedPackages.value
        if (!NotificationPayloadMapper.shouldMirror(pkg, packageName, isGroupSummary, isLowPrioritySystem, muted)) {
            return
        }

        val extras = notification.extras
        val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val bigText = extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()
        val plainText = extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        val body = bigText?.takeIf { it.isNotBlank() } ?: plainText

        val messagingLines = extractMessagingLines(notification)
        val replyTarget = findReplyTarget(notification)
        if (replyTarget != null) {
            replyTargets[key] = replyTarget
        } else {
            replyTargets.remove(key)
        }

        val appName = resolveAppName(pkg)
        val iconBytes = loadAppIconPng(pkg)
        val payload = NotificationPayloadMapper.buildPayload(
            key = key,
            packageName = pkg,
            appName = appName,
            title = title,
            body = body,
            timestampMs = sbn.postTime,
            category = notification.category,
            isOngoing = sbn.isOngoing,
            isIncomingCall = isCall,
            canReply = replyTarget != null,
            messages = messagingLines,
            iconBytes = iconBytes,
            iconCache = iconCache,
            base64Encoder = { Base64.encodeToString(it, Base64.NO_WRAP) },
        )

        val alreadyPosted = !postedKeys.add(key)
        val msgType = if (alreadyPosted && !isInitialSync) MessageTypes.NOTIF_UPDATE else MessageTypes.NOTIF_POST
        val frame = ProtocolEnvelope.envelopeOfPayload(msgType, payload)
        webSocketClientService.sendTrustedMessage(frame)

        if (isCall) {
            val callPerson = extras?.getParcelable(Notification.EXTRA_CALL_PERSON, android.app.Person::class.java)
            val callerName = callPerson?.name?.toString()?.takeIf { it.isNotBlank() }
                ?: title?.takeIf { it.isNotBlank() }
            val callerPhoto = loadCallAvatarBase64(notification, callPerson)
            runCatching {
                org.koin.core.context.GlobalContext.getOrNull()
                    ?.getOrNull<com.dexstudios.dex.network.CallMonitorManager>()
                    ?.onIncomingCallNotification(
                        callerName = callerName,
                        callerNumber = null,
                        callerPhotoBase64 = callerPhoto,
                    )
            }
        }
    }

    private fun loadCallAvatarBase64(notification: Notification, callPerson: android.app.Person?): String? = runCatching {
        val icon = callPerson?.icon ?: notification.getLargeIcon() ?: return@runCatching null
        val drawable = icon.loadDrawable(this) ?: return@runCatching null
        val size = 96
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 75, out)
        bmp.recycle()
        val bytes = out.toByteArray()
        if (bytes.size <= 32 * 1024) Base64.encodeToString(bytes, Base64.NO_WRAP) else null
    }.getOrNull()

    private fun extractMessagingLines(notification: Notification): List<NotificationMessageLinePayload> = runCatching {
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
            ?: return emptyList()
        style.messages.takeLast(8).map { msg ->
            NotificationMessageLinePayload(
                sender = msg.person?.name?.toString()?.takeIf { it.isNotBlank() } ?: "Sender",
                text = msg.text?.toString().orEmpty(),
                timestampMs = msg.timestamp,
            )
        }.filter { it.text.isNotBlank() }
    }.getOrDefault(emptyList())

    private fun findReplyTarget(notification: Notification): ReplyTarget? {
        val actions = notification.actions ?: return null
        for (action in actions) {
            val pi = action.actionIntent ?: continue
            val remoteInputs = action.remoteInputs ?: continue
            val textInput = remoteInputs.firstOrNull { it.allowFreeFormInput } ?: remoteInputs.firstOrNull()
            if (textInput != null) {
                return ReplyTarget(pendingIntent = pi, remoteInput = textInput)
            }
        }
        return null
    }

    private fun resolveAppName(pkg: String): String = runCatching {
        val appInfo = packageManager.getApplicationInfo(pkg, 0)
        packageManager.getApplicationLabel(appInfo).toString()
    }.getOrDefault(pkg)

    private fun loadAppIconPng(pkg: String): ByteArray? = runCatching {
        val drawable: Drawable = packageManager.getApplicationIcon(pkg)
        val size = 64
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        drawable.setBounds(0, 0, size, size)
        drawable.draw(canvas)
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 90, out)
        bmp.recycle()
        out.toByteArray()
    }.getOrNull()

    companion object {
        @Volatile
        var activeInstance: DeXNotificationListenerService? = null
            private set

        /** Checks whether Android Notification Access is granted for DeX. */
        fun isNotificationAccessEnabled(context: Context): Boolean = runCatching {
            val enabledPackages = NotificationManagerCompat.getEnabledListenerPackages(context)
            if (context.packageName in enabledPackages) return true
            val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
            val expected = ComponentName(context, DeXNotificationListenerService::class.java).flattenToString()
            flat.split(':').any { it.equals(expected, ignoreCase = true) || it.startsWith("${context.packageName}/") }
        }.getOrDefault(false)

        /**
         * Standard Android Notification Access settings intent.
         * Callers MUST present `NotificationAccessDisclosureDialog` first!
         */
        fun buildNotificationSettingsIntent(): Intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun dismissRemote(key: String): Boolean = activeInstance?.dismissFromRemote(key) == true

        fun replyRemote(payload: NotifReplyPayload): Boolean = activeInstance?.executeInlineReply(payload) == true

        fun notifyTrustedConnected() {
            activeInstance?.onTrustedSessionEstablished()
        }
    }
}
