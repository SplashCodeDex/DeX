package com.dexstudios.dex.core.network.di

import com.dexstudios.dex.auth.AuthState
import com.dexstudios.dex.core.data.DataStorePhotoBackupIndexStorage
import com.dexstudios.dex.core.domain.queue.OfflineQueueItemKind
import com.dexstudios.dex.core.domain.queue.QueueDeliveryResult
import com.dexstudios.dex.core.domain.queue.QueueRouteDecision
import com.dexstudios.dex.core.network.ClientEngine
import com.dexstudios.dex.core.network.DesktopJmDnsService
import com.dexstudios.dex.core.network.DesktopUdpService
import com.dexstudios.dex.core.network.DeviceConfig
import com.dexstudios.dex.core.network.DiscoveryEngine
import com.dexstudios.dex.core.network.FileDto
import com.dexstudios.dex.core.network.HardwareTelemetry
import com.dexstudios.dex.core.network.IDiscoveryService
import com.dexstudios.dex.core.network.IMirrorEngine
import com.dexstudios.dex.core.network.IQuicClient
import com.dexstudios.dex.core.network.JvmHardwareTelemetry
import com.dexstudios.dex.core.network.JvmMirrorEngine
import com.dexstudios.dex.core.network.PrepareUploadRequestDto
import com.dexstudios.dex.core.network.WebSocketEngine
import com.dexstudios.dex.core.network.auth.GoogleOAuth
import com.dexstudios.dex.core.network.engine.DesktopPlatformEngine
import com.dexstudios.dex.core.network.engine.IPlatformEngine
import com.dexstudios.dex.core.network.quic.DesktopCertPinStore
import com.dexstudios.dex.core.network.quic.NativeQuicBridge
import com.dexstudios.dex.core.network.quic.RustQuicClient
import com.dexstudios.dex.core.network.server.MediaStreamRegistry
import com.dexstudios.dex.core.network.server.WebSocketConnectionManager
import com.dexstudios.dex.core.network.services.BatteryMonitorService
import com.dexstudios.dex.core.network.services.ClipboardHubService
import com.dexstudios.dex.core.network.services.DesktopPhotoBackupFileWriter
import com.dexstudios.dex.core.network.services.DesktopUpnpService
import com.dexstudios.dex.core.network.services.FileExplorerService
import com.dexstudios.dex.core.network.services.HandoffService
import com.dexstudios.dex.core.network.services.LocalMediaStreamRegistrar
import com.dexstudios.dex.core.network.services.MediaContinuityService
import com.dexstudios.dex.core.network.services.NotificationMirrorService
import com.dexstudios.dex.core.network.services.OfflineQueueCoordinator
import com.dexstudios.dex.core.network.services.PhotoBackupFileWriter
import com.dexstudios.dex.core.network.services.PhotoBackupService
import com.dexstudios.dex.core.network.services.PhotoGalleryService
import com.dexstudios.dex.core.network.services.PublicAddressService
import com.dexstudios.dex.core.network.sync.WanRelayClient
import com.dexstudios.dex.core.protocol.FieldNames
import com.dexstudios.dex.core.protocol.MessageTypes
import com.dexstudios.dex.core.protocol.ProtocolEnvelope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.put
import org.koin.core.Koin
import org.koin.dsl.bind
import org.koin.dsl.module
import java.io.ByteArrayOutputStream
import java.io.File

private const val MAX_QUIC_GALLERY_FETCH_BYTES = 32 * 1024 * 1024

val desktopNetworkModule = module {
    single<IDiscoveryService> { DesktopJmDnsService() }
    single<IDiscoveryService> { DesktopUdpService() }
    single { DesktopCertPinStore() }
    single<IQuicClient> { RustQuicClient(pinStore = get()) }
    single<IPlatformEngine> { DesktopPlatformEngine(get()) }
    single<HardwareTelemetry> { JvmHardwareTelemetry() }
    single<IMirrorEngine> { JvmMirrorEngine() }
    single { FileExplorerService() }

    // Wave 2 desktop-specific infrastructure bindings (Play on Phone byte-range streaming,
    // non-destructive YYYY/MM Auto Photo Backup writer, and E2EE WAN relay client).
    single { MediaStreamRegistry() } bind LocalMediaStreamRegistrar::class
    single<PhotoBackupFileWriter> {
        DesktopPhotoBackupFileWriter(
            backupRootProvider = {
                val configured = runCatching { get<DataStorePhotoBackupIndexStorage>().prefs.value.backupRootDir }
                    .getOrNull()
                    ?.trim()
                    .orEmpty()
                if (configured.isNotEmpty()) File(configured) else DesktopPhotoBackupFileWriter.defaultBackupRoot()
            },
        )
    }
    single {
        WanRelayClient(
            client = get(HttpClientQualifiers.WAN),
            baseUrlProvider = { get<DeviceConfig>().syncHostUrl },
            tokenProvider = { GoogleOAuth.currentIdToken() ?: "" },
        )
    }

    // WAN reachability: UPnP port mapping + public-address discovery for same-account phones.
    // Always-on core behavior — no settings surface (plan 023).
    single { DesktopUpnpService(get(HttpClientQualifiers.WAN)) }
    single { PublicAddressService(get(HttpClientQualifiers.WAN), getOrNull()) }
    single { com.dexstudios.dex.core.network.services.DesktopWallpaperWatcherService() }

    // Clipboard sync (plan 029): the ONE domain use case instance — AWT clipboard access,
    // WS-broadcast sender, and enable policy read live from DeviceConfig. Wired into
    // ClipboardSyncState so BOTH the server receive path and the AWT change listener consult
    // the same echo guard.
    single {
        com.dexstudios.dex.core.domain.clipboard.ClipboardSyncUseCase(
            access = com.dexstudios.dex.core.network.sync.DesktopClipboardPorts.awtAccess(),
            sender = com.dexstudios.dex.core.network.sync.DesktopClipboardPorts.wsSender(),
            enabled = { get<DeviceConfig>().clipboardSyncEnabled },
            hash = com.dexstudios.dex.core.network.sync.DesktopClipboardPorts::sha256Base64,
        ).also { com.dexstudios.dex.core.network.ClipboardSyncState.useCase = it }
    }

    // Sync client loop (plan 031): transport against the user-configured sync host
    // (DeviceConfig.syncHostUrl; empty = disabled), live ID token from GoogleOAuth
    // (in-memory only), flushed periodically by the scheduler. Started/stopped with the
    // server lifecycle (DeXServer) — never a self-starting hidden network loop.
    single {
        com.dexstudios.dex.core.network.sync.HttpSyncTransport(
            client = get(HttpClientQualifiers.WAN),
            baseUrlProvider = { get<DeviceConfig>().syncHostUrl },
            tokenProvider = { GoogleOAuth.currentIdToken() ?: "" },
            deviceIdProvider = { get<DeviceConfig>().fingerprint },
        )
    }
    factory {
        com.dexstudios.dex.core.network.sync.DesktopSyncScheduler(
            engine = get(),
            transport = get(),
            syncHostUrlProvider = { get<DeviceConfig>().syncHostUrl },
            tokenProvider = { GoogleOAuth.currentIdToken() },
            scope = get(),
        )
    }
}

/**
 * Attaches desktop WebSocket server/client, HTTP/3 QUIC, WAN Relay, and filesystem transports
 * to all Wave 2 feature services. Invoked by [com.dexstudios.dex.core.network.server.DeXServer.start]
 * and safe to invoke in tests.
 */
fun attachDesktopServiceTransports(koin: Koin) {
    val wsEngine = koin.getOrNull<WebSocketEngine>()

    suspend fun sendToTrustedPeer(targetFingerprint: String, envelopeJson: String): Boolean {
        if (WebSocketConnectionManager.sendToTrusted(targetFingerprint, envelopeJson)) return true
        if (wsEngine != null && wsEngine.isSessionTrusted && wsEngine.connectedFingerprint == targetFingerprint) {
            wsEngine.sendMessage(envelopeJson)
            return true
        }
        return false
    }

    suspend fun sendToPeerOrBroadcast(targetFingerprint: String?, envelopeJson: String): Boolean {
        if (!targetFingerprint.isNullOrBlank()) {
            return sendToTrustedPeer(targetFingerprint, envelopeJson)
        }
        var sentAny = WebSocketConnectionManager.broadcastToPaired(envelopeJson)
        val clientPeer = wsEngine?.connectedFingerprint
        if (wsEngine != null && wsEngine.isSessionTrusted && !clientPeer.isNullOrBlank() && !WebSocketConnectionManager.isTrusted(clientPeer)) {
            wsEngine.sendMessage(envelopeJson)
            sentAny = true
        }
        return sentAny
    }

    koin.getOrNull<ClipboardHubService>()?.outboundSender = ::sendToPeerOrBroadcast
    koin.getOrNull<HandoffService>()?.outboundSender = ::sendToTrustedPeer
    koin.getOrNull<NotificationMirrorService>()?.outboundSender = ::sendToPeerOrBroadcast
    koin.getOrNull<MediaContinuityService>()?.outboundSender = ::sendToPeerOrBroadcast
    koin.getOrNull<BatteryMonitorService>()?.outboundSender = ::sendToPeerOrBroadcast

    koin.getOrNull<PhotoGalleryService>()?.apply {
        outboundSender = ::sendToTrustedPeer
        quicFetcher = { ip, quicPort, path, bearerToken ->
            fetchViaDesktopQuic(ip = ip, quicPort = quicPort, path = path, bearerToken = bearerToken)
        }
    }

    koin.getOrNull<PhotoBackupService>()?.apply {
        outboundSender = ::sendToTrustedPeer
        fileWriter = koin.getOrNull<PhotoBackupFileWriter>()
    }

    koin.getOrNull<OfflineQueueCoordinator>()?.deliveryDelegate = { item, route ->
        deliverDesktopQueuedItem(
            koin = koin,
            item = item,
            route = route,
            sendToTrustedPeer = ::sendToTrustedPeer,
        )
    }
}

private suspend fun fetchViaDesktopQuic(ip: String, quicPort: Int, path: String, bearerToken: String?): ByteArray? = withContext(Dispatchers.IO) {
    if (!NativeQuicBridge.isAvailable()) return@withContext null
    val meta = NativeQuicBridge.openDownloadRangeIfLoaded(
        ip = ip,
        port = quicPort,
        pathAndQuery = path,
        rangeStart = -1L,
        rangeEnd = -1L,
        bearerToken = bearerToken,
    ) ?: return@withContext null
    if (meta.size < 2) return@withContext null
    val handle = meta[0]
    val status = meta[1].toInt()
    if (handle <= 0L || status !in 200..299) return@withContext null

    try {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (true) {
            val n = NativeQuicBridge.nativeReadDownloadChunk(handle, buf)
            if (n < 0) return@withContext null
            if (n == 0) break
            total += n
            if (total > MAX_QUIC_GALLERY_FETCH_BYTES) return@withContext null
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } finally {
        runCatching { NativeQuicBridge.nativeCloseDownload(handle) }
    }
}

private suspend fun deliverDesktopQueuedItem(
    koin: Koin,
    item: com.dexstudios.dex.core.domain.queue.OfflineQueueItem,
    route: QueueRouteDecision,
    sendToTrustedPeer: suspend (String, String) -> Boolean,
): QueueDeliveryResult {
    return when (item.kind) {
        OfflineQueueItemKind.CLIPBOARD, OfflineQueueItemKind.HANDOFF -> {
            if (sendToTrustedPeer(item.targetFingerprint, item.payloadRef)) {
                return QueueDeliveryResult.Delivered
            }
            if (route == QueueRouteDecision.DELIVER_WAN_RELAY) {
                val wanClient = koin.getOrNull<WanRelayClient>()
                val deviceConfig = koin.getOrNull<DeviceConfig>()
                val pairedToken = AuthState.pairedTokens.value[item.targetFingerprint]
                    ?: deviceConfig?.googleSub?.takeIf { it.isNotBlank() }
                if (wanClient != null && deviceConfig != null && !pairedToken.isNullOrBlank()) {
                    val ttlMs = (item.expiresAtMillis - System.currentTimeMillis())
                        .coerceIn(60_000L, com.dexstudios.dex.core.domain.queue.OfflineQueueEngine.CONTROL_TTL_MS)
                    val enqueued = wanClient.enqueueControlMailbox(
                        itemId = item.queueId,
                        senderFingerprint = deviceConfig.fingerprint,
                        recipientFingerprint = item.targetFingerprint,
                        kind = item.kind.name.lowercase(),
                        plaintextEnvelopeJson = item.payloadRef,
                        pairedToken = pairedToken,
                        ttlMs = ttlMs,
                    )
                    if (enqueued) return QueueDeliveryResult.Delivered
                }
            }
            QueueDeliveryResult.RetryLater("Peer ${item.targetFingerprint} is not currently reachable")
        }

        OfflineQueueItemKind.FILE, OfflineQueueItemKind.IMAGE -> {
            val file = File(item.payloadRef)
            if (!file.isFile || !file.canRead()) {
                return QueueDeliveryResult.PermanentFailure("Queued file is no longer readable: ${item.displayName}")
            }
            if (route == QueueRouteDecision.DELIVER_LAN) {
                val discovery = koin.getOrNull<DiscoveryEngine>()
                val clientEngine = koin.getOrNull<ClientEngine>()
                val peer = discovery?.devices?.value?.get(item.targetFingerprint)
                if (discovery == null || clientEngine == null || peer == null || peer.ip.isBlank()) {
                    return QueueDeliveryResult.RetryLater("Target peer ${item.targetFingerprint} not discovered on LAN")
                }
                val fileId = item.queueId
                val prepReq = PrepareUploadRequestDto(
                    info = discovery.localInfo,
                    files = mapOf(
                        fileId to FileDto(
                            id = fileId,
                            fileName = file.name,
                            size = file.length(),
                            fileType = if (item.kind == OfflineQueueItemKind.IMAGE) "image/png" else "application/octet-stream",
                        ),
                    ),
                )
                val auth = clientEngine.authToken(peer.info.fingerprint, peer.info.identityHash, peer.info.googleSub)
                val prep = clientEngine.prepareUpload(peer.ip, peer.info.port, prepReq, auth)
                val response = prep.response ?: return QueueDeliveryResult.RetryLater("prepare-upload failed (HTTP ${prep.httpStatus})")
                val fileToken = response.files[fileId] ?: return QueueDeliveryResult.RetryLater("Peer did not issue file upload token")

                val uploaded = withContext(Dispatchers.IO) {
                    if (clientEngine.quicAvailable() && peer.info.quicPort > 0) {
                        val quicOk = file.inputStream().buffered().use { input ->
                            clientEngine.uploadFileQuic(
                                ip = peer.ip,
                                port = peer.info.quicPort,
                                sessionId = response.sessionId,
                                fileId = fileId,
                                fileName = file.name,
                                token = fileToken,
                                stream = input,
                                fileSize = file.length(),
                            ).ok
                        }
                        if (quicOk) return@withContext true
                    }
                    file.inputStream().buffered().use { input ->
                        clientEngine.uploadFile(
                            ip = peer.ip,
                            port = peer.info.port,
                            sessionId = response.sessionId,
                            fileId = fileId,
                            fileName = file.name,
                            token = fileToken,
                            stream = input,
                            fileSize = file.length(),
                        ).ok
                    }
                }
                if (uploaded) QueueDeliveryResult.Delivered else QueueDeliveryResult.RetryLater("LAN file upload failed")
            } else {
                // Pro WAN E2EE streaming relay
                val wanClient = koin.getOrNull<WanRelayClient>()
                val deviceConfig = koin.getOrNull<DeviceConfig>()
                val pairedToken = AuthState.pairedTokens.value[item.targetFingerprint]
                    ?: deviceConfig?.googleSub?.takeIf { it.isNotBlank() }
                val relayBase = deviceConfig?.syncHostUrl?.trim().orEmpty()
                if (wanClient == null || deviceConfig == null || pairedToken.isNullOrBlank() || relayBase.isBlank()) {
                    return QueueDeliveryResult.RetryLater("WAN relay not configured")
                }
                val ok = runCatching {
                    val session = wanClient.openSession(item.targetFingerprint)
                    val offer = ProtocolEnvelope.envelopeOf(MessageTypes.RELAY_OFFER) {
                        put(FieldNames.SESSION_ID, session.sessionId)
                        put(FieldNames.STREAM_TOKEN, session.streamToken)
                        put(FieldNames.RELAY_URL, relayBase)
                        put(FieldNames.FILE_NAME, file.name)
                        put(FieldNames.SIZE, file.length())
                        put(FieldNames.FINGERPRINT, deviceConfig.fingerprint)
                        put(FieldNames.ALIAS, deviceConfig.alias)
                    }
                    sendToTrustedPeer(item.targetFingerprint, offer)
                    withContext(Dispatchers.IO) {
                        file.inputStream().buffered().use { input ->
                            wanClient.upload(session, pairedToken, input)
                        }
                    }
                    true
                }.getOrDefault(false)
                if (ok) QueueDeliveryResult.Delivered else QueueDeliveryResult.RetryLater("WAN relay upload failed")
            }
        }
    }
}
