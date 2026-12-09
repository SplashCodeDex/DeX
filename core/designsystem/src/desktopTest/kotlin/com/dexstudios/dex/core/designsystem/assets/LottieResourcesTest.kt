package com.dexstudios.dex.core.designsystem.assets

import androidx.compose.ui.graphics.decodeToImageBitmap
import io.github.alexzhirkevich.compottie.InternalCompottieApi
import io.github.alexzhirkevich.compottie.LottieCompositionSpec
import io.github.alexzhirkevich.compottie.assets.ImageRepresentable
import io.github.alexzhirkevich.compottie.assets.LottieAssetsManager
import io.github.alexzhirkevich.compottie.assets.LottieImageSpec
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LottieResourcesTest {

    private fun composeResourcesDir(): File {
        var dir: File? = File(System.getProperty("user.dir")).canonicalFile
        while (dir != null) {
            val fromRoot = File(dir, "core/designsystem/src/commonMain/composeResources")
            if (fromRoot.isDirectory) return fromRoot
            val direct = File(dir, "src/commonMain/composeResources")
            if (direct.isDirectory && File(dir, "build.gradle.kts").isFile) return direct
            dir = dir.parentFile
        }
        error("Could not locate core/designsystem/src/commonMain/composeResources from ${System.getProperty("user.dir")}")
    }

    private fun readLottie(path: String): String {
        val file = File(composeResourcesDir(), path)
        assertTrue(file.isFile, "Missing Lottie resource: ${file.absolutePath}")
        return file.readText(Charsets.UTF_8)
    }

    @Test
    fun `all LottieResources parse cleanly via Compottie`() = runBlocking {
        val paths = listOf(
            LottiePaths.DEVICES_MORPH,
            LottiePaths.DEVICE_CONNECTED,
            LottiePaths.TABLET_CONNECTED,
            LottiePaths.LAPTOP_CONNECTED,
            LottiePaths.WATCH_CONNECTED,
            LottiePaths.BELL_DND_ON,
            LottiePaths.BELL_DND_OFF,
            LottiePaths.SEARCH_TO_X,
        )

        for (path in paths) {
            val composition = LottieCompositionSpec.JsonString(readLottie(path)).load()
            assertTrue(composition.width > 0f, "$path width must be > 0")
            assertTrue(composition.height > 0f, "$path height must be > 0")
            assertTrue(composition.durationFrames > 0f, "$path durationFrames must be > 0")
            assertTrue(composition.frameRate > 0f, "$path frameRate must be > 0")

            when (path) {
                LottiePaths.SEARCH_TO_X -> {
                    assertEquals(32f, composition.width, "$path width")
                    assertEquals(32f, composition.height, "$path height")
                    assertEquals(0f, composition.startFrame, "$path startFrame")
                    assertEquals(30f, composition.endFrame, "$path endFrame")
                    assertEquals(30f, composition.frameRate, "$path frameRate")
                }

                LottiePaths.DEVICES_MORPH -> {
                    assertEquals(256f, composition.width, "$path width")
                    assertEquals(256f, composition.height, "$path height")
                    assertEquals(456f, composition.endFrame, "$path endFrame")
                }
            }
        }
    }

    @OptIn(InternalCompottieApi::class)
    @Test
    fun `device connection Lottie WebP assets prepare and decode at full 360x360 resolution`() = runBlocking {
        val expected = listOf(
            LottiePaths.DEVICE_CONNECTED to 88,
            LottiePaths.LAPTOP_CONNECTED to 90,
            LottiePaths.TABLET_CONNECTED to 90,
            LottiePaths.WATCH_CONNECTED to 63,
        )
        val noOpAssetsManager = object : LottieAssetsManager {
            override suspend fun image(image: LottieImageSpec): ImageRepresentable? = null
        }
        val webpRegex = Regex("""data:image/webp;base64,([A-Za-z0-9+/=]+)""")

        for ((path, expectedFrames) in expected) {
            val json = readLottie(path)
            val composition = LottieCompositionSpec.JsonString(json).load()
            assertEquals(360f, composition.width, "$path width")
            assertEquals(360f, composition.height, "$path height")
            assertEquals(expectedFrames.toFloat(), composition.endFrame, "$path endFrame")
            assertEquals(24f, composition.frameRate, "$path frameRate")

            composition.prepareAssets(noOpAssetsManager)

            val matches = webpRegex.findAll(json).toList()
            assertTrue(matches.isNotEmpty(), "$path should contain embedded WebP frames")
            for ((index, match) in matches.withIndex()) {
                val bytes = Base64.getDecoder().decode(match.groupValues[1])
                val bitmap = bytes.decodeToImageBitmap()
                assertEquals(360, bitmap.width, "$path frame $index decoded width")
                assertEquals(360, bitmap.height, "$path frame $index decoded height")
            }
        }
    }
}
