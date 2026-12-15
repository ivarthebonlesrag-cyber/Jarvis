package com.example

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.example.data.prefs.UserPreferencesRepository
import com.example.overlay.KaldaOverlayService
import com.example.overlay.OverlayRuntimeState
import com.example.voice.VoiceController
import com.example.voice.VoiceUiState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ServiceAndPrefsTest {

  @Test
  fun `user preferences persist across repository instances`() = runTest {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val repo1 = UserPreferencesRepository(context)
    repo1.setDarkTheme(false)
    repo1.setOverlayOpacity(0.75f)
    repo1.setOverlayBubbleSizeDp(64)
    repo1.setVoiceTtsEnabled(true)
    repo1.setSmartSpeedRouting(false)
    repo1.setLeaderProviderId("gemini_official")

    val repo2 = UserPreferencesRepository(context)
    val loaded = repo2.preferences.first()
    assertFalse(loaded.darkTheme)
    assertEquals(0.75f, loaded.overlayOpacity, 0.01f)
    assertEquals(64, loaded.overlayBubbleSizeDp)
    assertTrue(loaded.voiceTtsEnabled)
    assertFalse(loaded.smartSpeedRouting)
    assertEquals("gemini_official", loaded.leaderProviderId)
  }

  @Test
  fun `voice controller degrades gracefully when microphone permission is denied`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val voice = VoiceController(context)
    assertFalse(voice.hasMicrophonePermission())
    voice.startListening {}
    assertTrue(voice.state.value is VoiceUiState.Error)
    voice.destroy()
  }

  @Test
  fun `overlay service stops gracefully when overlay permission is denied`() {
    val controller =
        Robolectric.buildService(
            KaldaOverlayService::class.java,
            Intent(KaldaOverlayService.ACTION_START),
        )
    controller.create().startCommand(0, 1)
    assertFalse(OverlayRuntimeState.isRunning.value)
    controller.destroy()
  }

  @Test
  fun `overlay service defines start stop open_panel actions and version 2_3_0`() {
    assertEquals("com.kalda.ai.action.START_OVERLAY", KaldaOverlayService.ACTION_START)
    assertEquals("com.kalda.ai.action.STOP_OVERLAY", KaldaOverlayService.ACTION_STOP)
    assertEquals("com.kalda.ai.action.OPEN_PANEL", KaldaOverlayService.ACTION_OPEN_PANEL)
    assertEquals("2.3.0", BuildConfig.VERSION_NAME)
    assertEquals(6, BuildConfig.VERSION_CODE)
  }

  @Test
  fun `friendly text formatter maps rate limits stack traces and step labels cleanly`() {
    assertEquals(
        "Gemini is rate limited, using OpenRouter for now.",
        com.example.ui.FriendlyTextFormatter.formatError(
            "Gemini rate limit exceeded (HTTP 429)",
            usedOpenRouterFallback = true,
        ),
    )
    assertEquals(
        "Something went wrong while completing that step. Please try again.",
        com.example.ui.FriendlyTextFormatter.formatError(
            "java.lang.IllegalStateException: crash\n\tat com.example.Engine.run(Engine.kt:10)"
        ),
    )
    assertEquals(
        "Gemini is rate limited, using OpenRouter for now",
        com.example.ui.FriendlyTextFormatter.formatProviderLabel(
            providerUsed = "OpenRouter Fallback",
            fallbackActive = true,
        ),
    )
    assertEquals("420ms", com.example.ui.FriendlyTextFormatter.formatDuration(420L))
    assertEquals("1.5s", com.example.ui.FriendlyTextFormatter.formatDuration(1500L))
  }
}
