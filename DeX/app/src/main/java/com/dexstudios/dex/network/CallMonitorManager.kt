package com.dexstudios.dex.network

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Base64
import androidx.core.content.ContextCompat
import com.dexstudios.dex.core.domain.call.CallAction
import com.dexstudios.dex.core.domain.call.CallAudioRoute
import com.dexstudios.dex.core.domain.call.CallLifecycleState
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.put
import timber.log.Timber
import java.io.ByteArrayOutputStream
import java.util.UUID

/** Contact metadata resolved asynchronously for an incoming caller number. */
data class CallerMetadata(val displayName: String? = null, val photoBase64: String? = null)

/** Port for looking up caller name and resized thumbnail off the main thread. */
fun interface CallerDirectoryLookup {
    suspend fun lookup(phoneNumber: String): CallerMetadata?
}

/** Port for executing PC-requested call actions on the device's Telecom stack. */
interface PhoneCallActionExecutor {
    fun answerRingingCall(): Boolean
    fun endCall(): Boolean
    fun silenceRinger(): Boolean
}

/** Port for reporting whether call audio routes to the phone or a Bluetooth hands-free PC. */
fun interface AudioRouteDetector {
    fun currentRoute(): CallAudioRoute
}

/**
 * Pure, framework-free phone call state tracker and remote action gate.
 *
 * Handles Android's real-world two-stage ringing delivery:
 * 1. `TelephonyCallback.CallStateListener` (API 31+) delivers `CALL_STATE_RINGING` immediately
 *    without a phone number -> we mint a stable `callId` and notify the PC right away.
 * 2. `ACTION_PHONE_STATE_CHANGED` (when `READ_CALL_LOG` is granted) arrives moments later with
 *    `EXTRA_INCOMING_NUMBER` -> we keep the SAME `callId`, look up contacts off-main-thread, and
 *    emit an enriched `call-state` frame so the PC updates its existing card in place.
 */
class CallStateTracker(
    private val sendFrame: (String) -> Unit,
    private val callerLookup: CallerDirectoryLookup,
    private val actionExecutor: PhoneCallActionExecutor,
    private val audioRouteDetector: AudioRouteDetector,
    private val scopeProvider: () -> CoroutineScope,
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    constructor(
        sendFrame: (String) -> Unit,
        callerLookup: CallerDirectoryLookup,
        actionExecutor: PhoneCallActionExecutor,
        audioRouteDetector: AudioRouteDetector,
        scope: CoroutineScope,
        idGenerator: () -> String = { UUID.randomUUID().toString() },
        clockMs: () -> Long = { System.currentTimeMillis() },
    ) : this(sendFrame, callerLookup, actionExecutor, audioRouteDetector, { scope }, idGenerator, clockMs)

    private val lock = Any()
    private var activeCallId: String? = null
    private var currentState: CallLifecycleState? = null
    private var currentNumber: String? = null
    private var lookupJob: Job? = null

    fun onTelephonyStateChanged(telephonyState: Int, incomingNumber: String? = null) {
        val cleanNumber = incomingNumber?.trim()?.takeIf { it.isNotEmpty() }

        when (telephonyState) {
            TelephonyManager.CALL_STATE_RINGING -> {
                var callIdToEmit: String
                var shouldEmitImmediate = false
                var numberForLookup: String? = null

                synchronized(lock) {
                    if (currentState != CallLifecycleState.RINGING || activeCallId == null) {
                        activeCallId = idGenerator()
                        currentState = CallLifecycleState.RINGING
                        currentNumber = cleanNumber
                        shouldEmitImmediate = true
                        numberForLookup = cleanNumber
                    } else if (cleanNumber != null && cleanNumber != currentNumber) {
                        currentNumber = cleanNumber
                        shouldEmitImmediate = true
                        numberForLookup = cleanNumber
                    }
                    callIdToEmit = activeCallId!!
                }

                if (shouldEmitImmediate) {
                    emitCallState(
                        callId = callIdToEmit,
                        state = CallLifecycleState.RINGING,
                        callerName = null,
                        callerNumber = cleanNumber,
                        callerPhotoBase64 = null,
                    )
                }

                if (numberForLookup != null) {
                    startContactLookup(callIdToEmit, numberForLookup)
                }
            }

            TelephonyManager.CALL_STATE_OFFHOOK -> {
                val emitId: String? = synchronized(lock) {
                    if (currentState == CallLifecycleState.ACTIVE && activeCallId != null) {
                        null
                    } else {
                        val id = activeCallId ?: idGenerator().also { activeCallId = it }
                        currentState = CallLifecycleState.ACTIVE
                        lookupJob?.cancel()
                        lookupJob = null
                        id
                    }
                }
                if (emitId != null) {
                    emitCallState(
                        callId = emitId,
                        state = CallLifecycleState.ACTIVE,
                        callerName = null,
                        callerNumber = synchronized(lock) { currentNumber },
                        callerPhotoBase64 = null,
                    )
                }
            }

            TelephonyManager.CALL_STATE_IDLE -> {
                val endedId: String? = synchronized(lock) {
                    val existing = activeCallId
                    activeCallId = null
                    currentState = null
                    currentNumber = null
                    lookupJob?.cancel()
                    lookupJob = null
                    existing
                }
                if (endedId != null) {
                    emitCallState(
                        callId = endedId,
                        state = CallLifecycleState.ENDED,
                        callerName = null,
                        callerNumber = null,
                        callerPhotoBase64 = null,
                    )
                }
            }
        }
    }

    /**
     * Executes a remote desktop `call-action` ONLY if [callId] matches the live call so a
     * delayed click can never answer or hang up a subsequent call.
     */
    fun handleRemoteAction(callId: String, action: CallAction): Boolean {
        val stateSnapshot: CallLifecycleState? = synchronized(lock) {
            if (activeCallId == null || activeCallId != callId) null else currentState
        }
        if (stateSnapshot == null) {
            Timber.d("Ignoring stale call-action [$action] for callId=$callId")
            return false
        }

        return when (action) {
            CallAction.ANSWER ->
                stateSnapshot == CallLifecycleState.RINGING && actionExecutor.answerRingingCall()

            CallAction.DECLINE ->
                stateSnapshot == CallLifecycleState.RINGING && actionExecutor.endCall()

            CallAction.SILENCE ->
                stateSnapshot == CallLifecycleState.RINGING && actionExecutor.silenceRinger()

            CallAction.END ->
                (stateSnapshot == CallLifecycleState.RINGING || stateSnapshot == CallLifecycleState.ACTIVE) &&
                    actionExecutor.endCall()
        }
    }

    fun reset() {
        synchronized(lock) {
            activeCallId = null
            currentState = null
            currentNumber = null
            lookupJob?.cancel()
            lookupJob = null
        }
    }

    private fun startContactLookup(callId: String, phoneNumber: String) {
        synchronized(lock) {
            lookupJob?.cancel()
            lookupJob = scopeProvider().launch {
                val metadata = runCatching { callerLookup.lookup(phoneNumber) }.getOrNull() ?: return@launch
                if (metadata.displayName.isNullOrBlank() && metadata.photoBase64.isNullOrBlank()) {
                    return@launch
                }
                val stillActive = synchronized(lock) {
                    activeCallId == callId && currentState == CallLifecycleState.RINGING
                }
                if (stillActive) {
                    emitCallState(
                        callId = callId,
                        state = CallLifecycleState.RINGING,
                        callerName = metadata.displayName,
                        callerNumber = phoneNumber,
                        callerPhotoBase64 = metadata.photoBase64,
                    )
                }
            }
        }
    }

    private fun emitCallState(callId: String, state: CallLifecycleState, callerName: String?, callerNumber: String?, callerPhotoBase64: String?) {
        val route = audioRouteDetector.currentRoute()
        val now = clockMs()
        val frame = ProtocolEnvelope.envelopeOf(MessageTypes.CALL_STATE) {
            put(FieldNames.CALL_ID, callId)
            put(FieldNames.CALL_STATE, state.wireValue)
            if (!callerName.isNullOrBlank()) put(FieldNames.CALLER_NAME, callerName)
            if (!callerNumber.isNullOrBlank()) put(FieldNames.CALLER_NUMBER, callerNumber)
            if (!callerPhotoBase64.isNullOrBlank()) put(FieldNames.CALLER_PHOTO_BASE64, callerPhotoBase64)
            if (state != CallLifecycleState.ENDED) put(FieldNames.AUDIO_ROUTE, route.wireValue)
            put(FieldNames.TIMESTAMP_MS, now)
        }
        sendFrame(frame)
    }
}

/**
 * Android lifecycle owner for call monitoring and desktop-triggered call actions.
 *
 * Uses modern API 31+ [TelephonyCallback.CallStateListener] (never deprecated `PhoneStateListener`)
 * paired with a dynamic `ACTION_PHONE_STATE_CHANGED` receiver strictly to pick up
 * `EXTRA_INCOMING_NUMBER` when `READ_CALL_LOG` has been granted. All permissions degrade
 * gracefully if denied.
 */
class CallMonitorManager(private val context: Context, private val webSocketClientService: WebSocketClientService, private val messageHandler: MessageHandler) {
    private var scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var isStarted = false
    private var telephonyRegistered = false
    private var receiverRegistered = false

    private val telephonyManager: TelephonyManager?
        get() = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    private val telecomManager: TelecomManager?
        get() = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager

    private val audioManager: AudioManager?
        get() = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val tracker = CallStateTracker(
        sendFrame = { frame -> webSocketClientService.sendMessage(frame) },
        callerLookup = CallerDirectoryLookup { number -> lookupContact(number) },
        actionExecutor = object : PhoneCallActionExecutor {
            override fun answerRingingCall(): Boolean = executeAnswerRingingCall()
            override fun endCall(): Boolean = executeEndCall()
            override fun silenceRinger(): Boolean = executeSilenceRinger()
        },
        audioRouteDetector = AudioRouteDetector { detectAudioRoute() },
        scopeProvider = { scope },
    )

    private val telephonyCallback = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
        override fun onCallStateChanged(state: Int) {
            tracker.onTelephonyStateChanged(state, incomingNumber = null)
        }
    }

    private val phoneStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
            val stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return

            @Suppress("DEPRECATION")
            val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            val mapped = when (stateStr) {
                TelephonyManager.EXTRA_STATE_RINGING -> TelephonyManager.CALL_STATE_RINGING
                TelephonyManager.EXTRA_STATE_OFFHOOK -> TelephonyManager.CALL_STATE_OFFHOOK
                TelephonyManager.EXTRA_STATE_IDLE -> TelephonyManager.CALL_STATE_IDLE
                else -> return
            }
            tracker.onTelephonyStateChanged(mapped, incomingNumber = number)
        }
    }

    fun start() {
        if (isStarted) return
        isStarted = true
        messageHandler.onCallAction = { callId, action ->
            tracker.handleRemoteAction(callId, action)
        }
        registerListenersIfPermitted()
    }

    /** Call after runtime permission grant to activate telephony callbacks without restarting DexService. */
    fun refreshPermissions() {
        if (isStarted && !telephonyRegistered) {
            registerListenersIfPermitted()
        }
    }

    fun stop() {
        if (!isStarted) return
        isStarted = false
        messageHandler.onCallAction = null
        unregisterListeners()
        tracker.reset()
        scope.cancel()
        scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    }

    private fun registerListenersIfPermitted() {
        if (!hasPermission(Manifest.permission.READ_PHONE_STATE)) {
            Timber.i("CallMonitorManager: READ_PHONE_STATE not granted; call notifications inactive")
            return
        }
        try {
            if (!telephonyRegistered) {
                telephonyManager?.registerTelephonyCallback(context.mainExecutor, telephonyCallback)
                telephonyRegistered = true
            }
            if (!receiverRegistered) {
                ContextCompat.registerReceiver(
                    context,
                    phoneStateReceiver,
                    IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED,
                )
                receiverRegistered = true
            }
            Timber.i("CallMonitorManager: TelephonyCallback + call-state listener registered")
        } catch (se: SecurityException) {
            Timber.w(se, "CallMonitorManager: SecurityException registering telephony callback")
        } catch (e: Exception) {
            Timber.e(e, "CallMonitorManager: Failed to register call listeners")
        }
    }

    private fun unregisterListeners() {
        if (telephonyRegistered) {
            runCatching { telephonyManager?.unregisterTelephonyCallback(telephonyCallback) }
            telephonyRegistered = false
        }
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(phoneStateReceiver) }
            receiverRegistered = false
        }
    }

    private fun hasPermission(permission: String): Boolean = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun detectAudioRoute(): CallAudioRoute {
        val outputs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS) ?: return CallAudioRoute.PHONE
        val hasBluetoothVoice = outputs.any { dev ->
            dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        return if (hasBluetoothVoice) CallAudioRoute.BLUETOOTH_PC else CallAudioRoute.PHONE
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun executeAnswerRingingCall(): Boolean {
        if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
            Timber.w("CallMonitorManager: Cannot answer call — ANSWER_PHONE_CALLS not granted")
            return false
        }
        return try {
            telecomManager?.acceptRingingCall()
            Timber.i("CallMonitorManager: Accepted ringing call via TelecomManager")
            true
        } catch (se: SecurityException) {
            Timber.w(se, "CallMonitorManager: SecurityException answering call")
            false
        } catch (e: Exception) {
            Timber.e(e, "CallMonitorManager: Failed to answer call")
            false
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun executeEndCall(): Boolean {
        if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
            Timber.w("CallMonitorManager: Cannot end/decline call — ANSWER_PHONE_CALLS not granted")
            return false
        }
        return try {
            val ended = telecomManager?.endCall() == true
            Timber.i("CallMonitorManager: endCall() -> $ended")
            ended
        } catch (se: SecurityException) {
            Timber.w(se, "CallMonitorManager: SecurityException ending call")
            false
        } catch (e: Exception) {
            Timber.e(e, "CallMonitorManager: Failed to end call")
            false
        }
    }

    @SuppressLint("MissingPermission")
    private fun executeSilenceRinger(): Boolean = try {
            telecomManager?.silenceRinger()
            Timber.i("CallMonitorManager: Silenced ringer via TelecomManager")
            true
        } catch (se: SecurityException) {
            Timber.w(se, "CallMonitorManager: SecurityException silencing ringer")
            false
        } catch (e: Exception) {
            Timber.e(e, "CallMonitorManager: Failed to silence ringer")
            false
        }

    private suspend fun lookupContact(phoneNumber: String): CallerMetadata? = withContext(Dispatchers.IO) {
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) return@withContext null
        val lookupUri = Uri.withAppendedPath(
            ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
            Uri.encode(phoneNumber),
        )
        val projection = arrayOf(
            ContactsContract.PhoneLookup._ID,
            ContactsContract.PhoneLookup.DISPLAY_NAME,
            ContactsContract.PhoneLookup.LOOKUP_KEY,
        )
        try {
            context.contentResolver.query(lookupUri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@withContext null
                val contactId = cursor.getLong(0)
                val displayName = cursor.getString(1)
                val lookupKey = cursor.getString(2)
                val photoB64 = loadScaledContactPhotoBase64(contactId, lookupKey)
                CallerMetadata(displayName = displayName, photoBase64 = photoB64)
            }
        } catch (e: Exception) {
            Timber.w(e, "CallMonitorManager: Contact lookup failed")
            null
        }
    }

    private fun loadScaledContactPhotoBase64(contactId: Long, lookupKey: String?): String? {
        if (lookupKey.isNullOrBlank()) return null
        val contactUri = ContactsContract.Contacts.getLookupUri(contactId, lookupKey) ?: return null
        return runCatching {
            ContactsContract.Contacts.openContactPhotoInputStream(context.contentResolver, contactUri, false)?.use { stream ->
                val raw = BitmapFactory.decodeStream(stream) ?: return@use null
                val scaled = Bitmap.createScaledBitmap(raw, AVATAR_SIZE_PX, AVATAR_SIZE_PX, true)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, AVATAR_JPEG_QUALITY, out)
                if (scaled !== raw) scaled.recycle()
                raw.recycle()
                val bytes = out.toByteArray()
                if (bytes.size <= MAX_AVATAR_BYTES) {
                    Base64.encodeToString(bytes, Base64.NO_WRAP)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    companion object {
        private const val AVATAR_SIZE_PX = 96
        private const val AVATAR_JPEG_QUALITY = 75
        private const val MAX_AVATAR_BYTES = 32 * 1024
    }
}
