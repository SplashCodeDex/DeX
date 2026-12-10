package com.dexstudios.dex.platform.windows

import co.touchlab.kermit.Logger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Windows-only JNI bridge matching `native/dex-win-bridge/src/jni_bridge.rs`.
 *
 * Only attempts to load on Windows hosts unless an explicit `dex.win.bridge.lib.path`
 * override is configured, preventing mock Linux test libraries from spoofing host probes.
 */
object NativeWinBridge {
    private const val TAG = "NativeWinBridge"

    @Volatile
    private var loadedSuccessfully: Boolean = false

    private val loaded: Boolean by lazy { loadNativeLibrary() }

    fun isAvailable(): Boolean = loaded

    private fun loadNativeLibrary(): Boolean {
        if (System.getProperty("dex.native.disabled") == "true") return false

        val explicitPath = System.getProperty("dex.win.bridge.lib.path")?.trim()?.takeIf { it.isNotEmpty() }
            ?: System.getenv("DEX_WIN_BRIDGE_LIB_PATH")?.trim()?.takeIf { it.isNotEmpty() }
        if (explicitPath != null) {
            val f = File(explicitPath)
            if (f.isFile && tryLoadFile(f)) return true
        }

        val os = System.getProperty("os.name", "").lowercase()
        if (!os.contains("win")) return false

        val arch = System.getProperty("os.arch", "").lowercase()
        val normArch = if (arch.contains("aarch64") || arch.contains("arm64")) "aarch64" else "x64"
        val libFileName = "dex_win_bridge.dll"

        try {
            System.loadLibrary("dex_win_bridge")
            if (nativePing()) {
                loadedSuccessfully = true
                return true
            }
        } catch (_: Throwable) {
            // Fall through to classpath and workspace search.
        }

        val resourcePath = "/native/windows-$normArch/$libFileName"
        NativeWinBridge::class.java.getResourceAsStream(resourcePath)?.use { input ->
            runCatching {
                val tempFile = Files.createTempFile("dex_win_bridge_", "_$libFileName").toFile()
                tempFile.deleteOnExit()
                Files.copy(input, tempFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                if (tryLoadFile(tempFile)) return true
            }.onFailure { Logger.w("[$TAG] Failed to extract $resourcePath: ${it.message}") }
        }

        val candidates = listOf(
            File("native/target/release/$libFileName"),
            File("../native/target/release/$libFileName"),
            File("../../native/target/release/$libFileName"),
            File("native/target/debug/$libFileName"),
            File("../native/target/debug/$libFileName"),
            File("../../native/target/debug/$libFileName"),
        )
        for (candidate in candidates) {
            if (candidate.isFile && tryLoadFile(candidate.canonicalFile)) return true
        }
        return false
    }

    private fun tryLoadFile(file: File): Boolean = try {
        System.load(file.absolutePath)
        val ok = nativePing()
        if (ok) loadedSuccessfully = true
        ok
    } catch (t: Throwable) {
        Logger.w("[$TAG] Failed to load ${file.absolutePath}: ${t.message}")
        false
    }

    @JvmStatic
    external fun nativePing(): Boolean

    @JvmStatic
    external fun nativeGetBatteryStatusJson(): String?

    @JvmStatic
    external fun nativeRunConnectionDoctorJson(): String?

    @JvmStatic
    external fun nativeBuildBleBeaconJson(secret: ByteArray, epochSecs: Long, windowSecs: Long): String?

    @JvmStatic
    external fun nativeStartBleBeacon(secret: ByteArray, epochSecs: Long, windowSecs: Long): String?

    @JvmStatic
    external fun nativeStopBleBeacon(): Boolean

    @JvmStatic
    external fun nativeReadClipboardJson(): String?

    @JvmStatic
    external fun nativeWriteClipboardText(text: String): Boolean

    @JvmStatic
    external fun nativeWriteClipboardPng(pngBytes: ByteArray): Boolean

    @JvmStatic
    external fun nativeGetSmtcStateJson(): String?

    @JvmStatic
    external fun nativeSendSmtcCommandJson(cmdJson: String): Boolean

    @JvmStatic
    external fun nativeListCaptureWindowsJson(): String?

    @JvmStatic
    external fun nativeStartCaptureJson(cfgJson: String): Boolean

    @JvmStatic
    external fun nativeStopCapture(): Boolean
}
