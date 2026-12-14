package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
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
  fun `compact 720x1600 layout renders assistant-first flow, model picker, load-pick-test APIs, and settings`() {
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
    composeRule.onNodeWithTag("assistant_model_selector").assertIsDisplayed()
    composeRule.onNodeWithTag("assistant_overlay_toggle").assertIsDisplayed()
    composeRule.onNodeWithText("KALDA AI").assertIsDisplayed()

    // Open Quick Model Picker sheet, search & pick gemini-2.5-pro, verify pill updates
    composeRule.onNodeWithTag("assistant_model_selector").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("quick_model_picker_sheet").assertIsDisplayed()
    composeRule.onNodeWithTag("quick_model_search").performTextInput("2.5-pro")
    composeRule.waitForIdle()
    composeRule.onNodeWithText("gemini-2.5-pro").performClick()
    composeRule.waitUntil(timeoutMillis = 5_000) {
      composeRule.onAllNodesWithText("gemini-2.5-pro").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithText("gemini-2.5-pro").assertIsDisplayed()

    // Re-open Quick Model Picker and apply any arbitrary custom model ID directly
    composeRule.onNodeWithTag("assistant_model_selector").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("quick_model_search").performTextInput("gemini-exp-custom-123")
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("quick_model_use_custom").performClick()
    composeRule.waitUntil(timeoutMillis = 5_000) {
      composeRule.onAllNodesWithText("gemini-exp-custom-123").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithText("gemini-exp-custom-123").assertIsDisplayed()

    // Toggle Accessibility Test Lab and verify interactive accessibility controls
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

    // Navigate to API & Models screen: check endpoint location, Customise button (save without test), and Add Custom API
    composeRule.onNodeWithTag("nav_marketplace").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("api_endpoint_info"))
    composeRule.onNodeWithTag("api_endpoint_info").assertIsDisplayed()
    composeRule.onNodeWithTag("customise_api_button").assertIsDisplayed()
    composeRule.onNodeWithTag("save_key_no_test_button").assertIsDisplayed()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("load_models_button"))
    composeRule.onNodeWithTag("load_models_button").assertIsDisplayed()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("provider_model_input"))
    composeRule.onNodeWithTag("provider_model_input").assertIsDisplayed()
    composeRule.onNodeWithTag("save_provider_button").assertIsDisplayed()
    composeRule.onNodeWithTag("test_model_button").assertIsDisplayed()

    // Open Customise panel on active provider and save custom instructions without running Test
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("customise_api_button"))
    composeRule.onNodeWithTag("customise_api_button").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("api_customise_panel"))
    composeRule.onNodeWithTag("api_customise_panel").assertIsDisplayed()
    composeRule.onNodeWithTag("custom_system_prompt_input").performScrollTo().performTextInput("Always use YouTube")
    composeRule.onNodeWithTag("save_customise_button").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("custom_save_status").performScrollTo().assertIsDisplayed()

    // Create a custom unrestricted provider and enter a custom model ID
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("add_provider_button"))
    composeRule.onNodeWithTag("add_provider_button").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("dialog_provider_name"))
    composeRule.onNodeWithTag("dialog_provider_name").performTextInput("Custom Test LLM")
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("provider_model_input"))
    composeRule.onNodeWithTag("provider_model_input").performTextClearance()
    composeRule.onNodeWithTag("provider_model_input").performTextInput("my-unrestricted-model")
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("save_provider_button"))
    composeRule.onNodeWithTag("save_provider_button").performClick()
    composeRule.waitUntil(timeoutMillis = 5_000) {
      composeRule.onAllNodesWithText("Custom Test LLM").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("add_provider_button"))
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
