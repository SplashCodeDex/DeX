@file:Suppress("INVISIBLE_REFERENCE", "INVISIBLE_MEMBER")

package com.dexstudios.dex.core.designsystem.components.buttons

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.LocalSystemTheme
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skiko.SystemTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeXButtonStyleTest {

    private class UnitApplier : AbstractApplier<Unit>(Unit) {
        override fun onClear() {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun remove(index: Int, count: Int) {}
    }

    private fun captureGlassPresets(): Pair<DeXButtonStyle, DeXButtonStyle> {
        val recomposer = Recomposer(Dispatchers.Unconfined)
        val composition = Composition(UnitApplier(), recomposer)
        var glassIcon: DeXButtonStyle? = null
        var glassAction: DeXButtonStyle? = null
        composition.setContent {
            CompositionLocalProvider(LocalSystemTheme provides SystemTheme.LIGHT) {
                MaterialTheme {
                    glassIcon = DeXButtonDefaults.glassIcon
                    glassAction = DeXButtonDefaults.glassAction
                }
            }
        }
        composition.dispose()
        recomposer.close()
        return Pair(checkNotNull(glassIcon), checkNotNull(glassAction))
    }

    private fun captureWearPresets(): List<DeXButtonStyle> {
        val recomposer = Recomposer(Dispatchers.Unconfined)
        val composition = Composition(UnitApplier(), recomposer)
        var wearGlassIcon: DeXButtonStyle? = null
        composition.setContent {
            CompositionLocalProvider(LocalSystemTheme provides SystemTheme.LIGHT) {
                MaterialTheme {
                    wearGlassIcon = DeXButtonDefaults.wearGlassIcon
                }
            }
        }
        composition.dispose()
        recomposer.close()
        return listOf(
            DeXButtonDefaults.wearIcon,
            DeXButtonDefaults.wearAction,
            checkNotNull(wearGlassIcon),
        )
    }

    @Test
    fun testGlassPresetsInvariants() {
        val (glassIcon, glassAction) = captureGlassPresets()
        val glassPresets = listOf(glassIcon, glassAction)

        for (preset in glassPresets) {
            assertNotNull(preset.glass)
            assertFalse(preset.glareEnabled)
            assertEquals(DeXButtonShadow.None, preset.shadow)
        }

        assertEquals(56.dp, glassIcon.minWidth)
        assertEquals(56.dp, glassIcon.minHeight)
    }

    @Test
    fun testOpaquePresetsInvariants() {
        val opaquePresets = listOf(
            DeXButtonDefaults.icon,
            DeXButtonDefaults.pill,
            DeXButtonDefaults.action,
            DeXButtonDefaults.wide,
            DeXButtonDefaults.compact,
            DeXButtonDefaults.dense,
            DeXButtonDefaults.stadium,
            DeXButtonDefaults.floating,
            DeXButtonDefaults.text,
            DeXButtonDefaults.flatIcon,
            DeXButtonDefaults.chip,
            DeXButtonDefaults.listRow,
            DeXButtonDefaults.wearIcon,
            DeXButtonDefaults.wearAction,
        )

        for (preset in opaquePresets) {
            assertNull(preset.glass)
            assertFalse(preset.exactSize)
            assertFalse(preset.pressPhysicsWhenDisabled)
        }
    }

    @Test
    fun testWearPresetsInvariants() {
        val wearPresets = captureWearPresets()

        for (preset in wearPresets) {
            assertTrue(preset.minHeight >= 48.dp)
            assertTrue(preset.fillWidth || preset.minWidth >= 48.dp)
            assertEquals(1f, preset.hoverScale)
            assertEquals(DeXButtonShadow.None, preset.shadow)
        }
    }
}
