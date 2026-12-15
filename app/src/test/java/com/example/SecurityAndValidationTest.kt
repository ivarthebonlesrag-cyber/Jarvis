package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.overlay.OverlayBoundsCalculator
import com.example.permissions.PermissionInspector
import com.example.security.ActionValidationResult
import com.example.security.SecureCredentialVault
import com.example.security.ToolName
import com.example.security.ToolRegistry
import com.example.security.UrlAndHostValidator
import com.example.security.UrlValidationResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityAndValidationTest {

  @Test
  fun `url validator rejects insecure, SSRF, and dangerous schemes`() {
    assertTrue(UrlAndHostValidator.validateHttpsEndpoint("http://openrouter.ai") is UrlValidationResult.Invalid)
    assertTrue(UrlAndHostValidator.validateHttpsEndpoint("https://127.0.0.1/v1") is UrlValidationResult.Invalid)
    assertTrue(UrlAndHostValidator.validateHttpsEndpoint("https://localhost:8080/v1") is UrlValidationResult.Invalid)
    assertTrue(UrlAndHostValidator.validateHttpsEndpoint("https://169.254.169.254/latest") is UrlValidationResult.Invalid)
    assertTrue(UrlAndHostValidator.validateHttpsEndpoint("https://192.168.1.50/v1") is UrlValidationResult.Invalid)
    assertTrue(UrlAndHostValidator.validateNavigationUrl("javascript:alert(1)") is UrlValidationResult.Invalid)
    assertTrue(UrlAndHostValidator.validateNavigationUrl("file:///etc/passwd") is UrlValidationResult.Invalid)
    assertTrue(UrlAndHostValidator.validateHttpsEndpoint("https://openrouter.ai/api/v1") is UrlValidationResult.Valid)
  }

  @Test
  fun `tool registry allows allowlisted actions and blocks unsafe or unconfirmed sensitive ones`() {
    val allowed = ToolRegistry.validateRawToolCall("open_url", target = "https://openrouter.ai")
    assertTrue(allowed is ActionValidationResult.Allowed)

    val unknown = ToolRegistry.validateRawToolCall("run_shell", target = "ls -la")
    assertTrue(unknown is ActionValidationResult.Rejected)

    val injection = ToolRegistry.validateRawToolCall("click_element", target = "Submit && rm -rf /")
    assertTrue(injection is ActionValidationResult.Rejected)

    val sensitive = ToolRegistry.validateRawToolCall("input_text", target = "Password field", text = "my password 123")
    assertTrue(sensitive is ActionValidationResult.NeedsConfirmation)

    val confirmed =
        ToolRegistry.validateRawToolCall(
            "input_text",
            target = "Password field",
            text = "my password 123",
            userConfirmed = true,
        )
    assertTrue(confirmed is ActionValidationResult.Allowed)
    assertEquals(ToolName.INPUT_TEXT, (confirmed as ActionValidationResult.Allowed).action.tool)

    assertTrue(ToolRegistry.validateRawToolCall("double_tap", target = "#3") is ActionValidationResult.Allowed)
    assertTrue(ToolRegistry.validateRawToolCall("drag", target = "#1", text = "#4") is ActionValidationResult.Allowed)
    assertTrue(ToolRegistry.validateRawToolCall("drag", target = "#1", text = "") is ActionValidationResult.Rejected)
    assertTrue(ToolRegistry.validateRawToolCall("clear_text", target = "Search") is ActionValidationResult.Allowed)
    assertTrue(ToolRegistry.validateRawToolCall("press_enter") is ActionValidationResult.Allowed)
    assertTrue(ToolRegistry.validateRawToolCall("open_recents") is ActionValidationResult.Allowed)
    assertTrue(ToolRegistry.validateRawToolCall("open_notifications") is ActionValidationResult.Allowed)
  }

  @Test
  fun `overlay bounds calculator clamps and snaps within 720x1600 screen`() {
    val clamped =
        OverlayBoundsCalculator.clampPosition(
            x = -200,
            y = 1800,
            screenWidthPx = 720,
            screenHeightPx = 1600,
            bubbleWidthPx = 112,
            bubbleHeightPx = 112,
        )
    assertTrue(clamped.x >= 12)
    assertTrue(clamped.y <= 1600 - 112 - 112)

    val snappedRight =
        OverlayBoundsCalculator.snapToEdge(
            currentX = 500,
            currentY = 400,
            screenWidthPx = 720,
            screenHeightPx = 1600,
            bubbleWidthPx = 112,
            bubbleHeightPx = 112,
        )
    assertEquals(720 - 112 - 12, snappedRight.x)

    val snappedLeft =
        OverlayBoundsCalculator.snapToEdge(
            currentX = 120,
            currentY = 400,
            screenWidthPx = 720,
            screenHeightPx = 1600,
            bubbleWidthPx = 112,
            bubbleHeightPx = 112,
        )
    assertEquals(12, snappedLeft.x)
  }

  @Test
  fun `credential vault encrypts, retrieves, masks, and deletes api keys`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val vault = SecureCredentialVault(context)
    val sampleSecret = "sk-or-v1-test-9876543210abcdef"
    vault.saveApiKey("test_provider", sampleSecret)
    assertTrue(vault.hasApiKey("test_provider"))
    assertEquals(sampleSecret, vault.getApiKey("test_provider"))
    val masked = vault.getMaskedApiKey("test_provider")
    assertFalse(masked.contains("9876543210"))
    assertTrue(masked.contains("••••"))

    vault.deleteApiKey("test_provider")
    assertFalse(vault.hasApiKey("test_provider"))
    assertNull(vault.getApiKey("test_provider"))
  }

  @Test
  fun `permission inspector handles denied state safely`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val snap = PermissionInspector.inspect(context)
    assertFalse(snap.overlayGranted)
    assertFalse(snap.accessibilityReady)
  }
}
