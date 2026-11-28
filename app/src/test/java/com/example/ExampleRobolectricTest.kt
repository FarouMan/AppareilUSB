package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `read app_name string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Android Bridge X", appName)
    }

    @Test
    fun `dashboard and primary navigation destinations render cleanly`() {
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tile_usb_host").assertIsDisplayed()
        composeRule.onNodeWithTag("tile_adb_status").assertIsDisplayed()
        composeRule.onNodeWithTag("tile_root_status").assertIsDisplayed()
        composeRule.onNodeWithTag("tile_binder_status").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_usb_host").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("usb_scan_btn").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_wireless").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("wireless_scan_btn").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_terminal").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("terminal_input").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_engines").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("hub_security_center").assertIsDisplayed()
    }
}
