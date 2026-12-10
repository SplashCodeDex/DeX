package com.dexstudios.dex.desktop.jna

import co.touchlab.kermit.Logger
import com.dexstudios.dex.core.data.NativeBridgeBindings
import com.dexstudios.dex.core.network.ClipboardSyncState
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.platform.DesktopClipboardBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.Toolkit
import java.awt.datatransfer.FlavorListener

object ClipboardSyncService {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var processJob: Job? = null
    private var nativePollJob: Job? = null
    private var observeJob: Job? = null

    @Volatile
    private var started = false

    @Volatile
    private var lastNativeSequence: Long = -1L

    private var useCase: com.dexstudios.dex.core.domain.clipboard.ClipboardSyncUseCase? = null
    private var deviceConfig: DeviceConfig? = null
    private var hubService: ClipboardHubService? = null
    private var clipboardBridge: DesktopClipboardBridge = DesktopClipboardBridge()

    private val flavorListener = FlavorListener {
        // Debounce rapid bursts (e.g. Excel copying 15 formats at once)
        processJob?.cancel()
        processJob = serviceScope.launch {
            delay(300)
            processClipboard()
        }
    }

    fun start(
        config: DeviceConfig,
        clipboardHubService: ClipboardHubService? = null,
        bridge: DesktopClipboardBridge = DesktopClipboardBridge(),
    ) {
        if (started) return // Already listening — never stack a second FlavorListener
        started = true
        this.deviceConfig = config
        this.hubService = clipboardHubService
        this.clipboardBridge = bridge
        this.useCase = ClipboardSyncState.useCase

        // Wire inbound OS clipboard appliers on ClipboardHubService so received text & images
        // write through NativeWinBridge / NativeMacBridge (with AWT StringSelection/ImageTransferable fallback).
        clipboardHubService?.apply {
            localTextApplier = { text ->
                bridge.writeText(text)
            }
            localImageApplier = { _, imageTransferId, _ ->
                val bytes = bridge.loadImageBlobBytes(imageTransferId)
                if (bytes != null) {
                    bridge.writePng(bytes)
                }
            }
        }

        // Keep legacy event stream alive for UI listeners.
        observeJob?.cancel()
        observeJob = serviceScope.launch {
            ClipboardSyncState.events.collect { }
        }

        try {
            Toolkit.getDefaultToolkit().systemClipboard.addFlavorListener(flavorListener)
        } catch (e: Exception) {
            Logger.w("ClipboardSyncService: AWT FlavorListener unavailable (${e.message})")
        }

        // When NativeWinBridge or NativeMacBridge is available, track native sequence numbers
        // so sensitive flags, foreground process names, and image copies are always captured.
        if (NativeBridgeBindings.isWinBridgeAvailable || NativeBridgeBindings.isMacBridgeAvailable) {
            nativePollJob?.cancel()
            nativePollJob = serviceScope.launch {
                while (isActive) {
                    runCatching {
                        val snap = NativeBridgeBindings.readDesktopClipboard()
                        if (snap != null && snap.sequenceNumber > 0L && snap.sequenceNumber != lastNativeSequence) {
                            val hadPrior = lastNativeSequence >= 0L
                            lastNativeSequence = snap.sequenceNumber
                            if (hadPrior) {
                                processClipboard()
                            }
                        }
                    }
                    delay(NATIVE_POLL_INTERVAL_MS)
                }
            }
        }
    }

    fun stop() {
        started = false
        lastNativeSequence = -1L
        processJob?.cancel()
        processJob = null
        nativePollJob?.cancel()
        nativePollJob = null
        observeJob?.cancel()
        observeJob = null
        try {
            Toolkit.getDefaultToolkit().systemClipboard.removeFlavorListener(flavorListener)
        } catch (_: Exception) {
        }
    }

    private fun processClipboard() {
        val cfg = deviceConfig
        if (cfg != null && !cfg.clipboardSyncEnabled) return

        val hub = hubService
        serviceScope.launch {
            runCatching {
                if (hub != null) {
                    val result = clipboardBridge.processLocalClipboardChange(hub)
                    if (result != null && (result.syncedToPeer || result.savedToHistory)) {
                        Logger.i("ClipboardSyncService: processed clipboard change (synced=${result.syncedToPeer}, saved=${result.savedToHistory})")
                    }
                } else {
                    val sync = useCase ?: return@launch
                    val sent = sync.onLocalClipboardChanged()
                    if (sent) {
                        Logger.i("ClipboardSyncService: pushed clipboard change to peer")
                    }
                }
            }.onFailure { e ->
                if (e is IllegalStateException) {
                    Logger.i("ClipboardSyncService: Clipboard locked (${e.message})")
                } else {
                    Logger.w("ClipboardSyncService: failed to process clipboard (${e.message})")
                }
            }
        }
    }

    private const val NATIVE_POLL_INTERVAL_MS = 750L
}
