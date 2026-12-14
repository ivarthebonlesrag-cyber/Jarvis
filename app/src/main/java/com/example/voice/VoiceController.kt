package com.example.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface VoiceUiState {
  data object Idle : VoiceUiState

  data object Listening : VoiceUiState

  data class Transcribed(val text: String) : VoiceUiState

  data class Error(val message: String) : VoiceUiState
}

class VoiceController(private val context: Context) {

  private val _state = MutableStateFlow<VoiceUiState>(VoiceUiState.Idle)
  val state: StateFlow<VoiceUiState> = _state.asStateFlow()

  private var recognizer: SpeechRecognizer? = null
  private var tts: TextToSpeech? = null
  private var ttsReady = false
  private var onTranscriptCallback: ((String) -> Unit)? = null

  fun initTts() {
    if (tts != null) return
    tts =
        TextToSpeech(context.applicationContext) { status ->
          if (status == TextToSpeech.SUCCESS) {
            val langRes = tts?.setLanguage(Locale.getDefault()) ?: TextToSpeech.LANG_MISSING_DATA
            ttsReady =
                langRes != TextToSpeech.LANG_MISSING_DATA &&
                    langRes != TextToSpeech.LANG_NOT_SUPPORTED
          } else {
            ttsReady = false
          }
        }
  }

  fun speakIfReady(text: String) {
    if (!ttsReady || text.isBlank()) return
    tts?.speak(text.take(450), TextToSpeech.QUEUE_FLUSH, null, "kalda_tts_utterance")
  }

  fun stopSpeaking() {
    tts?.stop()
  }

  fun hasMicrophonePermission(): Boolean =
      ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
          PackageManager.PERMISSION_GRANTED

  fun isSpeechRecognitionAvailable(): Boolean =
      SpeechRecognizer.isRecognitionAvailable(context)

  fun startListening(onTranscript: (String) -> Unit) {
    if (!hasMicrophonePermission()) {
      _state.value = VoiceUiState.Error("Microphone permission denied. Grant audio permission first.")
      return
    }
    if (!isSpeechRecognitionAvailable()) {
      _state.value =
          VoiceUiState.Error("Speech recognition service is unavailable on this device.")
      return
    }

    onTranscriptCallback = onTranscript
    try {
      if (recognizer == null) {
        recognizer =
            SpeechRecognizer.createSpeechRecognizer(context).apply {
              setRecognitionListener(
                  object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                      _state.value = VoiceUiState.Listening
                    }

                    override fun onBeginningOfSpeech() = Unit

                    override fun onRmsChanged(rmsdB: Float) = Unit

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() = Unit

                    override fun onError(error: Int) {
                      _state.value = VoiceUiState.Error(mapSpeechError(error))
                    }

                    override fun onResults(results: Bundle?) {
                      val matches =
                          results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                      val text = matches?.firstOrNull()?.trim().orEmpty()
                      if (text.isNotEmpty()) {
                        _state.value = VoiceUiState.Transcribed(text)
                        onTranscriptCallback?.invoke(text)
                      } else {
                        _state.value = VoiceUiState.Error("No speech detected.")
                      }
                    }

                    override fun onPartialResults(partialResults: Bundle?) = Unit

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                  }
              )
            }
      }

      val intent =
          Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
          }
      _state.value = VoiceUiState.Listening
      recognizer?.startListening(intent)
    } catch (e: Exception) {
      _state.value = VoiceUiState.Error("Speech recognizer error: ${e.localizedMessage ?: "failed"}")
    }
  }

  fun stopListening() {
    runCatching { recognizer?.stopListening() }
    _state.value = VoiceUiState.Idle
  }

  fun cancelListening() {
    runCatching { recognizer?.cancel() }
    _state.value = VoiceUiState.Idle
  }

  fun destroy() {
    runCatching { recognizer?.destroy() }
    recognizer = null
    runCatching { tts?.stop() }
    runCatching { tts?.shutdown() }
    tts = null
    ttsReady = false
  }

  private fun mapSpeechError(code: Int): String =
      when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio recording error."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission required."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Speech service network unavailable."
        SpeechRecognizer.ERROR_NO_MATCH -> "Couldn't recognize speech. Try again."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy."
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Selected speech language is unsupported."
        else -> "Speech recognition error (code $code)."
      }
}
