package com.dexstudios.dex.overlay

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.designsystem.components.overlay.BannerMorphState
import com.dexstudios.dex.core.designsystem.icons.DeXIcons
import com.dexstudios.dex.core.domain.call.ActiveCallInfo
import com.dexstudios.dex.core.domain.call.CallAction
import com.dexstudios.dex.core.domain.call.CallLifecycleState
import com.dexstudios.dex.core.domain.call.CallNotificationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import java.util.Base64

/**
 * Bridges [CallNotificationEngine] into the Desktop Unified Overlay System ([OverlayManager])
 * and [RingtoneController].
 *
 * Behavior by lifecycle state:
 * - [CallLifecycleState.RINGING]: shows a persistent AirDrop-style [AlertNotification] with
 *   Decline and Answer controls (honestly labeled "Answer on Phone" vs "Answer" based on active
 *   audio route), updates in-place as caller ID/photo resolves, and drives the desktop ringtone.
 *   Swiping/dismissing the card silences the ringtone on both PC and phone without declining.
 * - [CallLifecycleState.ACTIVE]: replaces the ringing card with a compact persistent
 *   [BannerNotification] exposing an End Call action, and immediately stops the ringtone.
 * - [CallLifecycleState.ENDED] / peer disconnect: dismisses any call overlay and stops ringtone.
 * - Do Not Disturb (plan 023): suppresses visual popups and ringtone while recording the call
 *   in notification history; never refuses or declines the call on the phone.
 */
class CallOverlayBridge(
    private val overlayManager: OverlayManager,
    private val callEngine: CallNotificationEngine,
    private val ringtoneController: RingtoneController?,
    private val scope: CoroutineScope,
) {
    private var observeJob: Job? = null

    private val ringingAlertIds = mutableMapOf<String, NotificationId>()
    private val activeBannerIds = mutableMapOf<String, NotificationId>()
    private val photoHashes = mutableMapOf<String, Int>()
    private val dndLoggedKeys = mutableSetOf<String>()
    private val userActedRingingKeys = mutableSetOf<String>()
    private var isRingtoneActive = false

    fun start() {
        if (observeJob?.isActive == true) return
        Logger.i("CallOverlayBridge: Starting live call overlay collector")
        observeJob = scope.launch {
            combine(callEngine.activeCalls, overlayManager.isDoNotDisturb) { calls, dnd ->
                calls to dnd
            }.collect { (calls, isDnd) ->
                reconcile(calls, isDnd)
            }
        }
    }

    fun stop() {
        observeJob?.cancel()
        observeJob = null
        ringingAlertIds.values.forEach { overlayManager.dismiss(it, wasUserAction = false) }
        activeBannerIds.values.forEach { overlayManager.dismiss(it, wasUserAction = false) }
        ringingAlertIds.clear()
        activeBannerIds.clear()
        photoHashes.clear()
        dndLoggedKeys.clear()
        userActedRingingKeys.clear()
        setRingtonePlaying(false)
    }

    private fun reconcile(calls: Map<String, ActiveCallInfo>, isDnd: Boolean) {
        val currentKeys = calls.keys

        // 1. Clean up overlays for calls that ended or whose device disconnected
        val staleRinging = ringingAlertIds.keys.filterNot { it in currentKeys }
        for (key in staleRinging) {
            ringingAlertIds.remove(key)?.let { overlayManager.dismiss(it, wasUserAction = false) }
            photoHashes.remove(key)
        }
        val staleActive = activeBannerIds.keys.filterNot { it in currentKeys }
        for (key in staleActive) {
            activeBannerIds.remove(key)?.let { overlayManager.dismiss(it, wasUserAction = false) }
        }
        dndLoggedKeys.retainAll(currentKeys)
        userActedRingingKeys.retainAll(currentKeys)

        // 2. Render each live call according to its current phase
        for ((key, call) in calls) {
            when (call.state) {
                CallLifecycleState.RINGING -> handleRinging(key, call, isDnd)
                CallLifecycleState.ACTIVE -> handleActive(key, call, isDnd)
                CallLifecycleState.ENDED -> Unit
            }
        }

        // 3. Synchronize desktop ringtone state
        val shouldRing = !isDnd && calls.values.any { call ->
            call.state == CallLifecycleState.RINGING &&
                !call.isSilenced &&
                call.callKey !in userActedRingingKeys
        }
        setRingtonePlaying(shouldRing)
    }

    private fun handleRinging(key: String, call: ActiveCallInfo, isDnd: Boolean) {
        // Ensure no stale active banner exists for this key
        activeBannerIds.remove(key)?.let { overlayManager.dismiss(it, wasUserAction = false) }

        if (isDnd) {
            // Plan 023: DND mutes alerts silently without refusing the call on the phone
            ringingAlertIds.remove(key)?.let { overlayManager.dismiss(it, wasUserAction = false) }
            if (dndLoggedKeys.add(key)) {
                overlayManager.recordSilentHistory(
                    type = "Call",
                    title = call.displayTitle,
                    message = call.displaySubtitle,
                )
            }
            return
        }

        if (key in userActedRingingKeys) return

        val existingAlertId = ringingAlertIds[key]
        val nextPhotoHash = call.callerPhotoBase64?.hashCode()
        if (existingAlertId == null) {
            val preview = call.callerPhotoBase64?.let { b64 -> callerAvatarPreview(b64) }
            val alertId = overlayManager.showAlert(
                title = call.displayTitle,
                message = call.displaySubtitle,
                iconResource = DeXIcons.Smartphone,
                previewContent = preview,
                negativeButtonText = "Decline",
                positiveButtonText = call.answerActionLabel,
                onNegativeAction = {
                    userActedRingingKeys.add(key)
                    ringingAlertIds.remove(key)
                    setRingtonePlaying(false)
                    scope.launch {
                        callEngine.sendAction(call.deviceFingerprint, call.callId, CallAction.DECLINE)
                    }
                },
                onPositiveAction = {
                    userActedRingingKeys.add(key)
                    ringingAlertIds.remove(key)
                    setRingtonePlaying(false)
                    scope.launch {
                        callEngine.sendAction(call.deviceFingerprint, call.callId, CallAction.ANSWER)
                    }
                },
                onUserDismiss = {
                    userActedRingingKeys.add(key)
                    ringingAlertIds.remove(key)
                    setRingtonePlaying(false)
                    scope.launch {
                        callEngine.sendAction(call.deviceFingerprint, call.callId, CallAction.SILENCE)
                    }
                },
                playSound = false,
            )
            ringingAlertIds[key] = alertId
            if (nextPhotoHash != null) {
                photoHashes[key] = nextPhotoHash
            }
        } else {
            val photoChanged = nextPhotoHash != null && photoHashes[key] != nextPhotoHash
            if (photoChanged) {
                photoHashes[key] = nextPhotoHash
            }
            overlayManager.updateAlert(
                id = existingAlertId,
                title = call.displayTitle,
                message = call.displaySubtitle,
                positiveButtonText = call.answerActionLabel,
                previewContent = if (photoChanged) call.callerPhotoBase64?.let { callerAvatarPreview(it) } else null,
                replacePreview = photoChanged,
            )
        }
    }

    private fun handleActive(key: String, call: ActiveCallInfo, isDnd: Boolean) {
        // Call was answered: dismiss the ringing card right away
        ringingAlertIds.remove(key)?.let { overlayManager.dismiss(it, wasUserAction = false) }
        photoHashes.remove(key)

        if (isDnd) {
            activeBannerIds.remove(key)?.let { overlayManager.dismiss(it, wasUserAction = false) }
            return
        }

        val existingBannerId = activeBannerIds[key]
        if (existingBannerId == null) {
            val bannerId = overlayManager.showBanner(
                title = call.displayTitle,
                subtitle = call.displaySubtitle,
                badgeText = "Active Call",
                iconResource = DeXIcons.Smartphone,
                initialMorphState = BannerMorphState.Compact,
                autoDismissTimeoutMs = null,
                playSound = false,
                onActionClick = {
                    scope.launch {
                        callEngine.sendAction(call.deviceFingerprint, call.callId, CallAction.END)
                    }
                },
            )
            if (bannerId != "deduped") {
                activeBannerIds[key] = bannerId
            }
        } else {
            overlayManager.updateBanner(
                id = existingBannerId,
                title = call.displayTitle,
                subtitle = call.displaySubtitle,
                badgeText = "Active Call",
            )
        }
    }

    private fun setRingtonePlaying(play: Boolean) {
        if (isRingtoneActive == play) return
        isRingtoneActive = play
        if (play) {
            ringtoneController?.startRingtone()
        } else {
            ringtoneController?.stopRingtone()
        }
    }

    private fun callerAvatarPreview(photoBase64: String): @Composable () -> Unit = {
        var bitmap by remember(photoBase64) { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(photoBase64) {
            withContext(Dispatchers.IO) {
                bitmap = runCatching {
                    Base64.getDecoder().decode(photoBase64).decodeToImageBitmap()
                }.getOrNull()
            }
        }
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val decoded = bitmap
            if (decoded != null) {
                Image(
                    bitmap = decoded,
                    contentDescription = "Caller avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(64.dp).clip(CircleShape),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            }
        }
    }
}
