package com.dexstudios.dex

import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.WebSocketEngine
import com.dexstudios.dex.core.network.services.DesktopUpnpService
import com.dexstudios.dex.desktop.jna.ClipboardSyncService
import com.dexstudios.dex.desktop.jna.GlobalShortcutService
import com.dexstudios.dex.desktop.jna.WiggleToOpenService
import org.koin.core.context.GlobalContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Centralized desktop shutdown sequence.
 *
 * Gracefully stops every service that owns non-daemon threads in dependency order:
 *   1. JNA input services (wiggle poller, clipboard listener, global keyboard hook)
 *   2. UPnP port mappings (best-effort, parallel, bounded)
 *   3. Discovery services (JmDNS spawns non-daemon timer/socket threads; UDP blocks on receive)
 *   4. WebSocket engine (close frame is sent BEFORE its scope is cancelled)
 *   5. Ktor Netty HTTP servers (all listeners concurrently under one deadline)
 *   6. Pending DataStore writes — LAST, so settings persisted BY the teardown itself
 *      (e.g. a disconnect handler saving pairing state) are captured by the flush too.
 *
 * [stopAllServices] is idempotent: it runs from the JVM shutdown hook (synchronous, covering
 * crash paths / OS logoff / taskkill) and once per process from [quitDesktopApp] on a side
 * thread, so explicit Quit handlers can never double-tear-down.
 */
object DesktopShutdownCoordinator {

    private val stopped = AtomicBoolean(false)

    fun stopAllServices() {
        if (!stopped.compareAndSet(false, true)) return

        val koin = GlobalContext.getOrNull()

        // 1. JNA input services & desktop continuity/overlay bridges — cheap synchronous cancels/unhooks.
        runCatching { WiggleToOpenService.stop() }
        runCatching { ClipboardSyncService.stop() }
        runCatching { GlobalShortcutService.stop() }
        runCatching { koin?.getOrNull<com.dexstudios.dex.platform.DesktopContinuityCoordinator>()?.stop() }
        runCatching { koin?.getOrNull<com.dexstudios.dex.overlay.DesktopAlertOverlayBridge>()?.stop() }
        runCatching { koin?.getOrNull<com.dexstudios.dex.overlay.ClipboardOverlayBridge>()?.stop() }
        runCatching { koin?.getOrNull<com.dexstudios.dex.overlay.TransferOverlayBridge>()?.stop() }
        runCatching { koin?.getOrNull<com.dexstudios.dex.overlay.CallOverlayBridge>()?.stop() }
        runCatching { koin?.getOrNull<com.dexstudios.dex.overlay.OverlaySoundService>()?.stopRingtone() }
        runCatching { com.dexstudios.dex.core.data.NativeBridgeBindings.stopBleBeacon() }

        // 2. UPnP mapping release runs in parallel with the network teardown below;
        //    joined with a deadline so a slow router can never stall Quit.
        val upnpRelease = Thread({
            runCatching { koin?.getOrNull<DesktopUpnpService>()?.releaseMappedPorts() }
        }, "dex-upnp-release").apply { isDaemon = true }
        upnpRelease.start()

        // 3. Discovery services — JmDNS + UDP multicast sockets (non-daemon threads).
        runCatching { koin?.getOrNull<DiscoveryEngine>()?.stopDiscovery() }

        // 3a. Sync flush loop — cancel BEFORE the engine could be mid-exchange; queued
        //     deltas survive in DataStore for the next session (offline-first).
        runCatching { koin?.getOrNull<com.dexstudios.dex.core.network.sync.DesktopSyncScheduler>()?.stop() }

        // 3a-2. Sync bridge — cancels in-flight history/roster writes so a straggler
        //     engine.mutate cannot crash as an uncaught exception post-teardown.
        runCatching { com.dexstudios.dex.core.network.SyncBridge.stop() }

        // 4. WebSocket engine — sends the close frame before scope teardown.
        runCatching { koin?.getOrNull<WebSocketEngine>()?.stop() }

        // 5. Ktor Netty HTTP servers — all listeners concurrently under one deadline.
        runCatching { com.dexstudios.dex.core.network.server.DeXServer.stop() }

        runCatching { upnpRelease.join(2_000L) }

        // 6. Flush pending DataStore writes AFTER teardown so anything persisted during
        //    steps 1-5 lands too; bounded so a wedged disk cannot stall Quit forever.
        runCatching {
            koin?.getOrNull<DeviceConfig>()?.let { deviceConfig ->
                kotlinx.coroutines.runBlocking {
                    kotlinx.coroutines.withTimeoutOrNull(2_500L) { deviceConfig.flushPersistedWrites() }
                }
            }
        }
    }
}
