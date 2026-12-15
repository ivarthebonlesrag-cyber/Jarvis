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

    val repo2 = UserPreferencesRepository(context)
    val loaded = repo2.preferences.first()
    assertFalse(loaded.darkTheme)
    assertEquals(0.75f, loaded.overlayOpacity, 0.01f)
    assertEquals(64, loaded.overlayBubbleSizeDp)
    assertTrue(loaded.voiceTtsEnabled)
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
  fun `overlay service defines start stop open_panel actions and version 2_1_1`() {
    assertEquals("com.kalda.ai.action.START_OVERLAY", KaldaOverlayService.ACTION_START)
    assertEquals("com.kalda.ai.action.STOP_OVERLAY", KaldaOverlayService.ACTION_STOP)
    assertEquals("com.kalda.ai.action.OPEN_PANEL", KaldaOverlayService.ACTION_OPEN_PANEL)
    assertEquals("2.1.1", BuildConfig.VERSION_NAME)
    assertEquals(4, BuildConfig.VERSION_CODE)
  }
}
