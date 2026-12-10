package com.dexstudios.dex.core.network

import com.dexstudios.dex.core.domain.diagnostics.EnvironmentProbePort
import com.dexstudios.dex.core.domain.queue.FileIntegrityChecker

expect fun getPlatformDeviceName(): String
expect fun getPlatformDeviceModel(): String
expect fun getPlatformDeviceType(): String
expect fun localAdvertisedCapabilities(): Set<String>
expect fun localDeviceRole(): String
expect fun localPlatformName(): String
expect fun createPlatformFileIntegrityChecker(): FileIntegrityChecker
expect fun createPlatformEnvironmentProbe(): EnvironmentProbePort
