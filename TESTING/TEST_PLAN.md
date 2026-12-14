# KALDA AI — Complete Test Plan & Verification Matrix

Environment Constraints:
- **Build & JVM Verification Environment**: Linux container with JDK, Gradle, Android SDK Build-Tools 36.0.0, Robolectric 4.16.1 (`@Config(sdk = [36])`), Compose UI Test (`composeTestRule`), and JUnit4.
- **Physical Device / ADB Availability**: No Android Emulator or ADB daemon is attached inside the cloud build container; tests requiring live system Settings UI, third-party apps (YouTube, Chrome), or `WindowManager` system overlay rendering across external apps are explicitly separated and marked `BLOCKED` where no physical device/emulator is attached.

| Test ID | Feature | Test Description | Environment | Expected Result |
| :--- | :--- | :--- | :--- | :--- |
| TC-BUILD-01 | Clean Gradle & APK Build | Run `./gradlew clean assembleDebug` | Container Build | Debug APK generated at `app/build/outputs/apk/debug/app-debug.apk` |
| TC-BUILD-02 | Unit & Robolectric Suite | Run `./gradlew testDebugUnitTest` | JVM + Robolectric | All unit & Robolectric UI tests pass |
| TC-BUILD-03 | Android Lint | Run `./gradlew lintDebug` | Container Build | Lint completes with 0 fatal errors |
| TC-BUILD-04 | APK Integrity & Badging | Inspect APK with `aapt2` & `apksigner` | SDK Build-Tools | `package='com.kalda.ai'`, valid `minSdk=24`, `targetSdk=36`, valid v2/v3 signature |
| TC-SEC-01 | Encrypted Credential Vault | Store, read, mask, and delete API keys via `SecureCredentialVault` | Robolectric / JVM | Keys encrypted with AES-GCM; raw secret never stored in plaintext preferences or logs |
| TC-SEC-02 | URL & SSRF Validation | Validate custom provider endpoints & browser URLs | JVM Unit | Rejects `http://`, `file://`, `javascript:`, `127.0.0.1`, `10.x`, `169.254.x`; allows valid `https://` |
| TC-SEC-03 | Allowlisted Tool Registry | Validate AI/user actions through `ToolRegistry` | JVM Unit | Accepts allowlisted tools; blocks unapproved sensitive actions & unknown tool names |
| TC-DB-01 | Room Persistence | Save/load conversations, messages, task runs, steps, and providers | Robolectric Room | All CRUD, cascading/ordered queries, and interrupted-task recovery work |
| TC-DB-02 | DataStore Preferences | Persist theme, overlay config, TTS, and provider defaults | Robolectric | Preferences persist across repository re-instantiation |
| TC-AI-01 | Gemini REST Client | Build & parse Gemini `generateContent` requests & error payloads (`401`/`429`/`503`) via `MockWebServer` | JVM Unit + OkHttp | Sends `x-goog-api-key` header (never query param), parses text, handles invalid key/rate limit |
| TC-AI-02 | OpenRouter Client & Model Listing | Verify `/chat/completions`, `/models`, Bearer auth, and error handling via `MockWebServer` | JVM Unit + OkHttp | Sends Bearer token, parses completion & model list cleanly |
| TC-AI-03 | Custom Provider & Fallback | Switch primary/fallback providers; verify automatic failover on primary HTTP 503/429 | JVM Unit + OkHttp | Secondary provider completes request and reports fallback metadata |
| TC-ENG-01 | Autonomous Task Engine | Plan, validate, execute, observe, cancel, and record task steps | JVM + Robolectric | Executes allowlisted steps, updates statuses, cancels cleanly via Job cancellation |
| TC-ACC-01 | Accessibility Engine & Node Tree | Verify `KaldaAccessibilityService` manifest registration, config XML, node inspection & action dispatch logic | Robolectric + Unit | Service declared with `BIND_ACCESSIBILITY_SERVICE`, config XML valid, node search & action dispatcher work |
| TC-ACC-02 | Controlled UI Playground | Interact with in-app Accessibility Test Playground (button, text field, scrollable list, selectable item, back nav) | Robolectric Compose | Button click, text entry, scroll, item selection, and back navigation trigger real UI state updates |
| TC-OVL-01 | Floating Overlay Service & Clamping | Verify `KaldaOverlayService` foreground notification, bounds clamping on `720x1600`, edge snap math, and permission checks | Robolectric | Clamps coordinates cleanly within screen bounds; stops gracefully if overlay permission denied |
| TC-UI-01 | Material 3 Navigation & All Screens | Render & navigate Home, Assistant, Marketplace, History, Settings, Permissions, Overlay Settings, Codebase Explorer | Robolectric Compose | All screens render without overflow, inputs accept text, dialogs open/close, back nav works |
| TC-UI-02 | Responsive Rail & Compact Bar | Verify `NavigationBar` at `360x800` / `720x1600` dp-equivalent and `NavigationRail` at `840x900` | Robolectric Compose | Bottom bar shown on compact width; navigation rail shown on medium/expanded width |
| TC-PERM-01 | Permission Detection & Degradation | Launch with Microphone, Overlay, Accessibility, Notifications denied; check explanation & graceful degradation | Robolectric | Zero crashes; clear status badges/text and Android Settings intent launchers work |
| TC-VOICE-01 | Voice Controller Degradation | Initialize `VoiceController` without mic permission or recognizer | Robolectric | Surfaces actionable status without crashing; routes speech text into task engine |
| TC-DEV-01 | Physical YouTube Automation | Launch real YouTube app, search "The Weeknd", verify official vs fan video results | Physical Android 15 Device | `BLOCKED` in headless build container (requires physical device / emulator with YouTube & Accessibility enabled) |
| TC-DEV-02 | Physical Chrome & Overlay Over Apps | Draw `KaldaOverlayService` over Chrome & YouTube, visit `https://openrouter.ai`, verify rotation & background limits | Physical Android 15 Device | `BLOCKED` in headless build container (requires physical Android 15 device / emulator) |
| TC-DEV-03 | Live External Network API Keys | Execute live Gemini / OpenRouter prompts (`KALDA GEMINI CONNECTION SUCCESS`) with user keys | Physical Device / User Key | `NOT_TESTED` in automated build (no user API credentials stored in repo; verified via `MockWebServer` in TC-AI-01..03) |
