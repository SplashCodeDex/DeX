package com.dexstudios.dex.platform.macos

import co.touchlab.kermit.Logger
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * macOS-only optional bridge loader for `native/dex-mac-bridge` (`libdex_mac_bridge.dylib`).
 *
 * When the native Swift dylib is absent (non-macOS hosts, Linux CI, unit tests),
 * [isAvailable] returns `false` and all helpers degrade gracefully without throwing.
 */
object NativeMacBridge {
    private const val TAG = "NativeMacBridge"

    @Volatile
    private var loadedSuccessfully: Boolean = false

    private val loaded: Boolean by lazy { loadNativeLibrary() }

    fun isAvailable(): Boolean = loaded

    private fun loadNativeLibrary(): Boolean {
        if (System.getProperty("dex.native.disabled") == "true") return false

        val os = System.getProperty("os.name", "").lowercase()
        val explicitPath = System.getProperty("dex.mac.bridge.lib.path")?.trim()?.takeIf { it.isNotEmpty() }
            ?: System.getenv("DEX_MAC_BRIDGE_LIB_PATH")?.trim()?.takeIf { it.isNotEmpty() }
        if (explicitPath != null) {
            val f = File(explicitPath)
            if (f.isFile && tryLoadFile(f)) return true
        }

        if (!os.contains("mac") && !os.contains("darwin")) return false

        val arch = System.getProperty("os.arch", "").lowercase()
        val normArch = if (arch.contains("aarch64") || arch.contains("arm64")) "aarch64" else "x64"
        val libFileName = "libdex_mac_bridge.dylib"

        try {
            System.loadLibrary("dex_mac_bridge")
            if (runCatching { nativePing() }.getOrDefault(false)) {
                loadedSuccessfully = true
                return true
            }
        } catch (_: Throwable) {
            // Fall through to bundled classpath lookup.
        }

        val resourcePath = "/native/macos-$normArch/$libFileName"
        NativeMacBridge::class.java.getResourceAsStream(resourcePath)?.use { input ->
            runCatching {
                val tempFile = Files.createTempFile("dex_mac_bridge_", "_$libFileName").toFile()
                tempFile.deleteOnExit()
                Files.copy(input, tempFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                if (tryLoadFile(tempFile)) return true
            }.onFailure { Logger.w("[$TAG] Failed to extract $resourcePath: ${it.message}") }
        }
        return false
    }

    private fun tryLoadFile(file: File): Boolean = try {
        System.load(file.absolutePath)
        val ok = runCatching { nativePing() }.getOrDefault(false)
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
    external fun nativeReadClipboardJson(): String?

    @JvmStatic
    external fun nativeWriteClipboardText(text: String): Boolean

    @JvmStatic
    external fun nativeWriteClipboardPng(pngBytes: ByteArray): Boolean

    @JvmStatic
    external fun nativeGetMediaStateJson(): String?

    @JvmStatic
    external fun nativeSendMediaCommandJson(cmdJson: String): Boolean

    @JvmStatic
    external fun nativeStartBleBeacon(secret: ByteArray, epochSecs: Long, windowSecs: Long): String?

    @JvmStatic
    external fun nativeStopBleBeacon(): Boolean

    @JvmStatic
    external fun nativeListCaptureWindowsJson(): String?
}
