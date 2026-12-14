# KALDA AI — Initial Repository & Architecture Audit

## 1. Executive Summary
An initial inspection of the workspace prior to implementation revealed a clean Android Gradle template (`com.example` / `My Application`) rather than a pre-populated multi-module KALDA AI codebase. All requested KALDA AI subsystems—autonomous task orchestration, native `AccessibilityService`, `WindowManager` floating overlay, multi-provider AI marketplace (Gemini, OpenRouter, Custom OpenAI-compatible), encrypted Keystore credential vault, Room + DataStore persistence, voice I/O, Material 3 adaptive UI, and CI/CD release packaging—were therefore architected and implemented natively in `:app` (`applicationId = "com.kalda.ai"`).

## 2. Initial Repository Inventory (Baseline)
- **Module layout**: Single Android application module (`:app`) with Kotlin DSL (`build.gradle.kts`, `settings.gradle.kts`) and Version Catalog (`gradle/libs.versions.toml`).
- **Baseline source files**:
  - `MainActivity.kt`: Template `Greeting("Android")` Composable only.
  - `ui/theme/{Color,Theme,Type}.kt`: Template Material 3 starter theme.
  - `AndroidManifest.xml`: Basic launcher activity only; no permissions, no `AccessibilityService`, no `ForegroundService`, no `<queries>` declarations, `android:allowBackup="true"`.
  - `ExampleUnitTest.kt` / `ExampleRobolectricTest.kt`: Template placeholder tests only.
- **Missing baseline components**:
  - No Accessibility engine (`KaldaAccessibilityService`, XML service config).
  - No Floating overlay foreground service (`KaldaOverlayService`).
  - No AI provider network clients (`Gemini`, `OpenRouter`, `Custom`), no streaming parser, no provider failover.
  - No encrypted credential storage (`AndroidKeyStore` AES-GCM vault).
  - No Room database (`AppDatabase`, DAOs, entities) or DataStore preferences repository.
  - No Autonomous Task Engine or allowlisted tool registry.
  - No `.github/workflows/android-release.yml` workflow or APK artifacts.

## 3. Target Architecture Implemented for KALDA AI
- **Application ID**: `com.kalda.ai` (`minSdk = 24`, `targetSdk = 36`, `compileSdk = 36.1`).
- **Security & Secrets**:
  - `SecureCredentialVault`: AES-256-GCM encryption via `AndroidKeyStore` (with deterministic JVM test cipher fallback only when `AndroidKeyStore` provider is absent in Robolectric), backed by Preferences `DataStore`. Keys are never stored in plaintext in Room, DataStore, or Logcat.
  - `NetworkSecurityConfig`: `cleartextTrafficPermitted="false"` enforcing HTTPS.
  - `UrlAndHostValidator`: Rejects non-HTTPS endpoints, `localhost`, loopback, link-local (`169.254.0.0/16`), and RFC1918 private network addresses to prevent SSRF on custom providers and unsafe browser intents.
  - `ToolRegistry`: Strict allowlist of agent actions (`open_app`, `open_url`, `click_element`, `long_click_element`, `input_text`, `scroll`, `swipe`, `go_back`, `go_home`, `read_screen`, `wait`, `stop_task`) with sensitive-action guards.
- **Persistence Layer**:
  - **Room (`KaldaDatabase`)**: `ConversationEntity`, `MessageEntity`, `TaskRunEntity`, `TaskStepEntity`, `AiProviderEntity` with reactive `Flow` DAOs and migration/corruption recovery (`fallbackToDestructiveMigration` disabled unless explicit; defensive error surfacing).
  - **DataStore (`UserPreferencesRepository`)**: Theme mode, overlay size/opacity/edge-snap, TTS auto-read, active/fallback provider IDs.
- **AI Gateway (`AiProviderGateway`)**:
  - Real `OkHttp`/`Retrofit`/`Moshi` clients for Gemini REST API (`x-goog-api-key` header, `generateContent` & SSE streaming), OpenRouter API (`Authorization: Bearer`, `/models`, `/chat/completions`), and Custom OpenAI-compatible endpoints, with automatic secondary provider failover.
- **Native System Engines**:
  - `KaldaAccessibilityService`: Real `AccessibilityService` with `rootInActiveWindow` tree traversal, `ACTION_CLICK`, `ACTION_LONG_CLICK`, `ACTION_SET_TEXT`, `ACTION_SCROLL_FORWARD`/`BACKWARD`, `dispatchGesture` swipes, `GLOBAL_ACTION_BACK`/`HOME`, and live `StateFlow<AccessibilitySnapshot>`.
  - `KaldaOverlayService`: Real `TYPE_APPLICATION_OVERLAY` foreground service with draggable edge-snapping bubble, bounds clamping for 720x1600+ displays, compact interactive command panel, and shared conversation context.
  - `VoiceController`: Real `SpeechRecognizer` and `TextToSpeech` routing transcribed commands into `AutonomousTaskEngine`.
- **UI & Navigation**:
  - Material 3 adaptive shell switching between `NavigationBar` (`< 600.dp`) and `NavigationRail` (`>= 600.dp`) across Home, Assistant (with in-app Accessibility Test Playground), Marketplace, History, and Settings (Permissions, Overlay Settings, Codebase Explorer).
