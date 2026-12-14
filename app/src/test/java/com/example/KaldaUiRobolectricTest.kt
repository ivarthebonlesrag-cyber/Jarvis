package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h914dp-xxhdpi")
class KaldaUiRobolectricTest {

  @get:Rule val composeRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `compact 720x1600 layout renders bottom navigation and all primary tabs`() {
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
    composeRule.onNodeWithText("System Readiness").assertIsDisplayed()

    // Navigate to Assistant and verify Accessibility Test Lab controls
    composeRule.onNodeWithTag("nav_assistant").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("assistant_tab_lab").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("test_playground_button").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Trigger Action (1)").assertIsDisplayed()

    composeRule.onNodeWithTag("test_playground_input").performTextInput("Hello KALDA")
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("playground_item_Item 2").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("test_playground_nav_button").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Nav Event (1)").assertIsDisplayed()

    // Navigate to API Marketplace and open Add Custom Provider dialog
    composeRule.onNodeWithTag("nav_marketplace").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("add_provider_button").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("dialog_provider_name").performTextInput("Custom Test LLM")
    composeRule.onNodeWithTag("dialog_save_provider").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Custom Test LLM").assertIsDisplayed()

    // Navigate to History
    composeRule.onNodeWithTag("nav_history").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("history_tab_chats").performClick()
    composeRule.waitForIdle()

    // Navigate to Settings -> Permissions -> Back -> Overlay Settings -> Back -> Codebase Explorer
    composeRule.onNodeWithTag("nav_settings").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("settings_permissions_btn").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("perm_accessibility_btn").assertIsDisplayed()
    composeRule.onNodeWithTag("permissions_back_btn").performClick()
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("settings_overlay_btn").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("overlay_toggle_service_btn").assertIsDisplayed()
    composeRule.onNodeWithTag("overlay_back_btn").performClick()
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("settings_codebase_btn").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Build & Runtime Diagnostics").assertIsDisplayed()
    composeRule.onNodeWithTag("codebase_back_btn").performClick()
    composeRule.waitForIdle()
  }

  @Test
  @Config(sdk = [36], qualifiers = "w900dp-h720dp-mdpi")
  fun `expanded desktop preview width switches to NavigationRail`() {
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("desktop_nav_rail").assertIsDisplayed()
  }
}
