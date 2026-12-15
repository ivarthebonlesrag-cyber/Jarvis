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
  fun `v2_3_0 redesign renders Home chat, Leader-Helper API Keys, History, Settings Lab, and Permissions checklist`() {
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
    composeRule.onNodeWithTag("assistant_model_selector").assertIsDisplayed()
    composeRule.onNodeWithTag("assistant_overlay_toggle").assertIsDisplayed()
    composeRule.onNodeWithTag("empty_mic_cta").assertIsDisplayed()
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

    // Re-open Quick Model Picker and apply a custom model ID directly
    composeRule.onNodeWithTag("assistant_model_selector").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("quick_model_search").performTextInput("gemini-exp-custom-123")
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("quick_model_use_custom").performClick()
    composeRule.waitUntil(timeoutMillis = 5_000) {
      composeRule.onAllNodesWithText("gemini-exp-custom-123").fetchSemanticsNodes().isNotEmpty()
    }
    composeRule.onNodeWithText("gemini-exp-custom-123").assertIsDisplayed()

    // Navigate to API Keys: verify Leader/Helper roles, Test Key button, Customise, and key order preservation
    composeRule.onNodeWithTag("nav_marketplace").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("leader_status_text").assertIsDisplayed()
    composeRule.onNodeWithTag("provider_chip_gemini_official").assertIsDisplayed()
    composeRule.onNodeWithTag("provider_chip_openrouter_official").performScrollTo().assertIsDisplayed()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("api_endpoint_info"))
    composeRule.onNodeWithTag("api_endpoint_info").assertIsDisplayed()
    composeRule.onNodeWithTag("customise_api_button").assertIsDisplayed()
    composeRule.onNodeWithTag("save_key_no_test_button").assertIsDisplayed()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("load_models_button"))
    composeRule.onNodeWithTag("load_models_button").assertIsDisplayed()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("test_model_button"))
    composeRule.onNodeWithTag("test_model_button").assertIsDisplayed()
    composeRule.onNodeWithText("  Test Key").assertIsDisplayed()

    // Open Customise panel and save custom instructions without running Test
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("customise_api_button"))
    composeRule.onNodeWithTag("customise_api_button").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("api_customise_panel"))
    composeRule.onNodeWithTag("api_customise_panel").assertIsDisplayed()
    composeRule.onNodeWithTag("custom_system_prompt_input").performScrollTo().performTextInput("Always use YouTube")
    composeRule.onNodeWithTag("save_customise_button").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("custom_save_status").performScrollTo().assertIsDisplayed()

    // Select OpenRouter (Helper) and save a key -> Gemini must stay Leader!
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("provider_chip_openrouter_official"))
    composeRule.onNodeWithTag("provider_chip_openrouter_official").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("provider_key_input").performTextInput("sk-or-secondary-test")
    composeRule.onNodeWithTag("save_key_no_test_button").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("leader_status_text"))
    composeRule.onNodeWithText("Leader: Google Gemini · Key entry order never overrides Leader").assertIsDisplayed()

    // Create custom provider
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

    // Navigate to History
    composeRule.onNodeWithTag("nav_history").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Task History").assertIsDisplayed()
    composeRule.onNodeWithTag("history_tab_chats").performClick()
    composeRule.waitForIdle()

    // Navigate to Settings -> verify v2.3.0, Smart Speed, Self-Test Lab, Permissions Checklist, Overlay, Runtime Info
    composeRule.onNodeWithTag("nav_settings").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("v2.3.0").assertIsDisplayed()
    composeRule.onNodeWithTag("settings_smart_speed_switch").assertIsDisplayed()

    composeRule.onNodeWithTag("settings_lab_toggle").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("test_playground_button").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Trigger Action (1)").assertIsDisplayed()
    composeRule.onNodeWithTag("test_playground_input").performScrollTo().performTextInput("Hello KALDA")
    composeRule.onNodeWithTag("playground_item_Item 2").performScrollTo().performClick()
    composeRule.onNodeWithTag("test_playground_nav_button").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Nav Event (1)").assertIsDisplayed()

    composeRule.onNodeWithTag("settings_permissions_btn").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Permissions Checklist").assertIsDisplayed()
    composeRule.onNodeWithTag("perm_accessibility_btn").assertIsDisplayed()
    composeRule.onNodeWithTag("permissions_back_btn").performClick()
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("settings_overlay_btn").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("overlay_toggle_service_btn").assertIsDisplayed()
    composeRule.onNodeWithTag("overlay_back_btn").performClick()
    composeRule.waitForIdle()

    composeRule.onNodeWithTag("settings_codebase_btn").performScrollTo().performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Build & Runtime Diagnostics").assertIsDisplayed()
    composeRule.onNodeWithTag("codebase_back_btn").performClick()
    composeRule.waitForIdle()
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-mdpi", fontScale = 1.4f)
  fun `small phone with 1_4x system font renders all tabs cleanly without overflow or missing targets`() {
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("assistant_model_selector").assertIsDisplayed()
    composeRule.onNodeWithTag("assistant_overlay_toggle").assertIsDisplayed()
    composeRule.onNodeWithTag("assistant_input").assertIsDisplayed()
    composeRule.onNodeWithTag("assistant_send_button").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_marketplace").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("marketplace_list").performScrollToNode(hasTestTag("test_model_button"))
    composeRule.onNodeWithTag("test_model_button").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_history").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("history_clear_all").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_settings").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("v2.3.0").assertIsDisplayed()
    composeRule.onNodeWithTag("settings_permissions_btn").performClick()
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Permissions Checklist").assertIsDisplayed()
  }

  @Test
  @Config(sdk = [36], qualifiers = "w900dp-h720dp-mdpi")
  fun `expanded desktop preview width switches to NavigationRail`() {
    composeRule.waitForIdle()
    composeRule.onNodeWithTag("desktop_nav_rail").assertIsDisplayed()
  }
}
