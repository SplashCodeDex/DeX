package com.dexstudios.dex.ui.main

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

/** UI tests for [com.dexstudios.dex.ui.main.MainScreen]. */
class MainScreenTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun mainScreen_rendersWithoutError() {
        composeTestRule.setContent {
            MainScreen()
        }
        composeTestRule.waitForIdle()
    }
}
