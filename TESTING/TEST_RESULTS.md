# KALDA AI — Test Execution Results

**Execution Date**: 2026-12-14  
**Build & Test Command**: `./gradlew assembleDebug testDebugUnitTest lintDebug --no-daemon`  
**Automated JVM / Robolectric Tests Executed**: 15  
**Passed**: 15  
**Failed**: 0  
**Blocked (Physical Android Device / ADB Unavailable in Container)**: 2 device-specific end-to-end suites (`TC-DEV-01`, `TC-DEV-02`)  
**Not Tested (Requires Live User API Key)**: 1 live external API suite (`TC-DEV-03`, replaced in automated suite by HTTP client, live `/models` discovery & header/error contract tests via OkHttp Interceptor)

| Test ID | Feature | Environment | Status | Evidence |
| :--- | :--- | :--- | :--- | :--- |
| TC-BUILD-01 | Clean Gradle & APK Build | Linux Container / Gradle 9.3.1 | PASS | `BUILD SUCCESSFUL`; `app/build/outputs/apk/debug/app-debug.apk` (20,675,210 bytes) |
| TC-BUILD-02 | Unit & Robolectric Suite | JVM + Robolectric 4.16.1 (SDK 36) | PASS | 15/15 tests passed across 6 test classes (`TEST-*.xml`) |
| TC-BUILD-03 | Android Lint | `lintDebug` | PASS | `lintDebug` exited 0 (`app/build/reports/lint-results-debug.html`) |
| TC-BUILD-04 | APK Integrity & Badging | `aapt2` & `apksigner` 36.0.0 | PASS | `package='com.kalda.ai'`, `minSdk=24`, `targetSdk=36`, v2 signature `Verifies` |
| TC-SEC-01 | Encrypted Credential Vault | Robolectric (`SecurityAndValidationTest`) | PASS | AES-GCM save/retrieve/mask/delete verified |
| TC-SEC-02 | URL & SSRF Validation | JVM (`SecurityAndValidationTest`) | PASS | Blocked `http://`, `127.0.0.1`, `localhost`, `169.254.169.254`, `192.168.1.50`, `javascript:`, `file://` |
| TC-SEC-03 | Allowlisted Tool Registry | JVM (`SecurityAndValidationTest`) | PASS | Allowed `open_url`; rejected `run_shell` & `&&`; gated sensitive text behind confirmation |
| TC-DB-01 | Room Persistence | Robolectric In-Memory Room (`AiGatewayAndTaskEngineTest`) | PASS | Conversations, task runs, task steps, providers, and interrupted-task recovery verified |
| TC-DB-02 | DataStore Preferences | Robolectric (`ServiceAndPrefsTest`) | PASS | Theme, overlay opacity/size, TTS, and custom system prompt preferences verified |
| TC-AI-01 | Gemini REST Client & Uncapped Models Loader | OkHttp Interceptor (`AiGatewayAndTaskEngineTest`) | PASS | Verified `x-goog-api-key` header, multi-page `nextPageToken` `/models?pageSize=1000` returning all models without filtering, and `KALDA GEMINI CONNECTION SUCCESS.` parse |
| TC-AI-02 | OpenRouter & Custom Uncapped Models | OkHttp Interceptor (`AiGatewayAndTaskEngineTest`) | PASS | Verified Bearer auth, `HTTP-Referer`, `X-Title`, `/models` (>500 uncapped models), `/chat/completions` |
| TC-AI-03 | Automatic Provider Failover | OkHttp Interceptor (`AiGatewayAndTaskEngineTest`) | PASS | Simulated primary Gemini HTTP 503 -> automatic failover to OpenRouter succeeded |
| TC-ENG-01 | Multi-Step Autonomous Task Engine | Robolectric (`AiGatewayAndTaskEngineTest`) | PASS | Executed YouTube search, `open google`, and multi-turn Observe->Act loop (fenced JSON -> `openApp:chrome` -> `readScreen` -> `click:Latest Song` + custom instructions) |
| TC-ACC-01 | Accessibility Config, Vol+ & Vol- Summon, Window Routing | Manifest + XML + Robolectric | PASS | `KaldaAccessibilityService` configured with `canRequestFilterKeyEvents`, `flagRetrieveInteractiveWindows`, `ACTION_OPEN_PANEL`, coordinate tap & IME Enter |
| TC-ACC-02 | Controlled UI Playground | Robolectric Compose (`KaldaUiRobolectricTest`) | PASS | Verified button click count, text entry, item selection, and nav event in Accessibility Lab |
| TC-OVL-01 | Overlay Bounds & Permission Guard | Robolectric (`SecurityAndValidationTest`, `ServiceAndPrefsTest`) | PASS | Verified 720x1600 clamping/edge-snap & graceful service stop when overlay permission denied |
| TC-UI-01 | Assistant-First UI, API Customise (No Test) & Routing Badge | Robolectric Compose (`KaldaUiRobolectricTest`) | PASS | Verified Assistant-first launch, quick model search/pick (`gemini-2.5-pro`) & custom model, API endpoint badge, Customise panel + save without test, History, Settings, Permissions, Overlay, Codebase |
| TC-UI-02 | Responsive Bar & Rail | Robolectric Compose (`KaldaUiRobolectricTest`) | PASS | Verified `NavigationBar` at `w411dp-h914dp` and `NavigationRail` at `w900dp-h720dp` |
| TC-PERM-01 | Denied Permission Degradation | Robolectric (`SecurityAndValidationTest`, `KaldaUiRobolectricTest`) | PASS | App launches cleanly with all permissions denied and displays Settings actions |
| TC-VOICE-01 | Voice Controller Degradation | Robolectric (`ServiceAndPrefsTest`) | PASS | Gracefully enters `VoiceUiState.Error` when `RECORD_AUDIO` denied without crash |
| TC-DEV-01 | Physical YouTube Automation | Physical Android 15 Device | BLOCKED | No physical Android device or ADB emulator available in cloud build container |
| TC-DEV-02 | Physical Chrome & Floating Mini-Assistant Over Apps | Physical Android 15 Device | BLOCKED | No physical Android device or ADB emulator available in cloud build container |
| TC-DEV-03 | Live External Gemini/OpenRouter Keys | Live User API Key | NOT_TESTED | No user API keys bundled; client transport verified deterministically via OkHttp Interceptor |
