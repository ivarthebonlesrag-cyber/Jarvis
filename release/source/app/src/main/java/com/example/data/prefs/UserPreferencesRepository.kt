package com.example.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by
    preferencesDataStore(name = "kalda_user_prefs")

data class UserPreferences(
    val darkTheme: Boolean = true,
    val overlayOpacity: Float = 0.92f,
    val overlayBubbleSizeDp: Int = 56,
    val overlaySnapToEdge: Boolean = false,
    val voiceTtsEnabled: Boolean = false,
    val autoFallbackEnabled: Boolean = true,
    val smartSpeedRouting: Boolean = true,
    val leaderProviderId: String = "gemini_official",
    val activeConversationId: String = "default_session",
    val customSystemPrompt: String = "",
)

class UserPreferencesRepository(private val context: Context) {

  private object Keys {
    val DARK_THEME = booleanPreferencesKey("dark_theme")
    val OVERLAY_OPACITY = floatPreferencesKey("overlay_opacity")
    val OVERLAY_BUBBLE_SIZE_DP = intPreferencesKey("overlay_bubble_size_dp")
    val OVERLAY_SNAP_TO_EDGE = booleanPreferencesKey("overlay_snap_to_edge")
    val VOICE_TTS_ENABLED = booleanPreferencesKey("voice_tts_enabled")
    val AUTO_FALLBACK_ENABLED = booleanPreferencesKey("auto_fallback_enabled")
    val SMART_SPEED_ROUTING = booleanPreferencesKey("smart_speed_routing")
    val LEADER_PROVIDER_ID = stringPreferencesKey("leader_provider_id")
    val ACTIVE_CONVERSATION_ID = stringPreferencesKey("active_conversation_id")
    val CUSTOM_SYSTEM_PROMPT = stringPreferencesKey("custom_system_prompt")
  }

  val preferences: Flow<UserPreferences> =
      context.settingsDataStore.data
          .catch { exception ->
            if (exception is IOException) {
              emit(emptyPreferences())
            } else {
              throw exception
            }
          }
          .map { prefs ->
            UserPreferences(
                darkTheme = prefs[Keys.DARK_THEME] ?: true,
                overlayOpacity = (prefs[Keys.OVERLAY_OPACITY] ?: 0.92f).coerceIn(0.4f, 1.0f),
                overlayBubbleSizeDp = (prefs[Keys.OVERLAY_BUBBLE_SIZE_DP] ?: 56).coerceIn(48, 72),
                overlaySnapToEdge = prefs[Keys.OVERLAY_SNAP_TO_EDGE] ?: false,
                voiceTtsEnabled = prefs[Keys.VOICE_TTS_ENABLED] ?: false,
                autoFallbackEnabled = prefs[Keys.AUTO_FALLBACK_ENABLED] ?: true,
                smartSpeedRouting = prefs[Keys.SMART_SPEED_ROUTING] ?: true,
                leaderProviderId = prefs[Keys.LEADER_PROVIDER_ID] ?: "gemini_official",
                activeConversationId = prefs[Keys.ACTIVE_CONVERSATION_ID] ?: "default_session",
                customSystemPrompt = prefs[Keys.CUSTOM_SYSTEM_PROMPT] ?: "",
            )
          }

  suspend fun setDarkTheme(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.DARK_THEME] = enabled }
  }

  suspend fun setOverlayOpacity(opacity: Float) {
    context.settingsDataStore.edit { it[Keys.OVERLAY_OPACITY] = opacity.coerceIn(0.4f, 1.0f) }
  }

  suspend fun setOverlayBubbleSizeDp(sizeDp: Int) {
    context.settingsDataStore.edit { it[Keys.OVERLAY_BUBBLE_SIZE_DP] = sizeDp.coerceIn(48, 72) }
  }

  suspend fun setOverlaySnapToEdge(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.OVERLAY_SNAP_TO_EDGE] = enabled }
  }

  suspend fun setVoiceTtsEnabled(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.VOICE_TTS_ENABLED] = enabled }
  }

  suspend fun setAutoFallbackEnabled(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.AUTO_FALLBACK_ENABLED] = enabled }
  }

  suspend fun setSmartSpeedRouting(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.SMART_SPEED_ROUTING] = enabled }
  }

  suspend fun setLeaderProviderId(providerId: String) {
    context.settingsDataStore.edit { it[Keys.LEADER_PROVIDER_ID] = providerId }
  }

  suspend fun setActiveConversationId(id: String) {
    context.settingsDataStore.edit { it[Keys.ACTIVE_CONVERSATION_ID] = id }
  }

  suspend fun setCustomSystemPrompt(prompt: String) {
    context.settingsDataStore.edit { it[Keys.CUSTOM_SYSTEM_PROMPT] = prompt.trim() }
  }
}
