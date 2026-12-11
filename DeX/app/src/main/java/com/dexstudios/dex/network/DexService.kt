package com.dexstudios.dex.network

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.IBinder
import androidx.core.app.ServiceCompat
import com.dexstudios.dex.core.domain.entitlement.FeatureGate
import com.dexstudios.dex.core.domain.entitlement.GatedFeature
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.media.PhoneMediaSessionController
import com.dexstudios.dex.media.PlayOnPhoneReceiver
import com.dexstudios.dex.mirror.ScreenMirrorCaptureService
import com.dexstudios.dex.notifications.DeXNotificationListenerService
import com.dexstudios.dex.photos.PhonePhotoProvider
import com.dexstudios.dex.photos.PhotoBackupWorker
import com.dexstudios.dex.proximity.BleProximityMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import timber.log.Timber

class DexService : Service() {
    private val webSocketClientService: WebSocketClientService by inject()
    private val messageHandler: MessageHandler by inject()
    private val discoveryEngine: DiscoveryEngine by inject()
    private val notificationHelper: NotificationHelper by inject()
    private val punchSession: PunchSession by inject()
    private val clipboardSyncManager: ClipboardSyncManager by inject()
    private val callMonitorManager: CallMonitorManager by inject()
    private val offlineQueueBridge: OfflineQueueBridge by inject()
    private val bleProximityMonitor: BleProximityMonitor by inject()
    private val phonePhotoProvider: PhonePhotoProvider by inject()
    private val phoneMediaSessionController: PhoneMediaSessionController by inject()
    private val playOnPhoneReceiver: PlayOnPhoneReceiver by inject()
    private val batteryMonitorService: BatteryMonitorService by inject()
    private val photoBackupService: PhotoBackupService by inject()
    private val featureGate: FeatureGate by inject()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var multicastLock: WifiManager.MulticastLock? = null

    override fun onCreate() {
        super.onCreate()
        instance = this

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                1,
                notificationHelper.getForegroundServiceNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(
                1,
                notificationHelper.getForegroundServiceNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        }

        // Acquire Multicast lock to ensure UDP broadcasts are received
        val wifiManager = applicationContext.getSystemService(WIFI_SERVICE) as? WifiManager
        multicastLock = wifiManager?.createMulticastLock("DexMulticastLock")
        multicastLock?.setReferenceCounted(true)
        multicastLock?.acquire()

        // Wire live inbound continuity hooks onto MessageHandler & WebSocketClientService
        messageHandler.onPhotosListRequest = { senderFp, req ->
            serviceScope.launch {
                runCatching { phonePhotoProvider.handlePhotosListRequest(senderFp, req) }
                    .onFailure { Timber.w(it, "DexService: photos-list handler failed") }
            }
        }
        messageHandler.onPhotosThumbsRequest = { senderFp, req ->
            serviceScope.launch {
                runCatching { phonePhotoProvider.handleThumbsRequest(senderFp, req) }
                    .onFailure { Timber.w(it, "DexService: photos-thumbs handler failed") }
            }
        }
        messageHandler.onMirrorControl = { type, _ ->
            if (type == MessageTypes.MIRROR_STOP) {
                ScreenMirrorCaptureService.stopCapture(applicationContext)
            }
        }
        webSocketClientService.onTrustedSessionEstablished = { _, _ ->
            DeXNotificationListenerService.notifyTrustedConnected()
            phoneMediaSessionController.refreshAfterPermissionGrant()
        }

        webSocketClientService.start()
        discoveryEngine.startDiscovery()
        punchSession.start()
        clipboardSyncManager.start()
        callMonitorManager.start()
        offlineQueueBridge.attach()
        bleProximityMonitor.start()
        phonePhotoProvider.startObserving()
        phoneMediaSessionController.start()
        playOnPhoneReceiver.start()

        // Surface two-way battery alerts (e.g. connected laptop battery low or unplug target reached)
        serviceScope.launch {
            batteryMonitorService.alerts.collect { alert ->
                notificationHelper.showBatteryAlertNotification(alert)
            }
        }

        // Trigger incremental Pro Auto Photo Backup when new photos arrive in MediaStore
        serviceScope.launch {
            phonePhotoProvider.mediaChangedEvents.collect {
                val prefs = photoBackupService.prefs.value
                if (prefs.enabled && featureGate.isAllowed(GatedFeature.AUTO_PHOTO_BACKUP)) {
                    PhotoBackupWorker.enqueueImmediate(applicationContext, wifiOnly = prefs.wifiOnly)
                }
            }
        }

        _isRunning.value = true
        notifyTileUpdate(applicationContext)
    }

    override fun onDestroy() {
        super.onDestroy()
        _isRunning.value = false
        notifyTileUpdate(applicationContext)

        serviceScope.cancel()
        playOnPhoneReceiver.stop()
        phoneMediaSessionController.stop()
        phonePhotoProvider.stopObserving()
        bleProximityMonitor.stop()
        offlineQueueBridge.detach()
        callMonitorManager.stop()
        clipboardSyncManager.stop()
        webSocketClientService.stop()
        discoveryEngine.stopDiscovery()
        punchSession.stop()

        multicastLock?.let {
            if (it.isHeld) {
                it.release()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15+ dataSync FGS 6-hour limit: stop gracefully to avoid ForegroundServiceDidNotStopInTimeException
        if (fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC != 0) {
            stopSelf(startId)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        @Volatile
        private var instance: DexService? = null

        fun notifyTileUpdate(context: Context) {
            try {
                android.service.quicksettings.TileService.requestListeningState(
                    context,
                    android.content.ComponentName(context, DexTileService::class.java),
                )
            } catch (_: Exception) {}
        }
    }
}
