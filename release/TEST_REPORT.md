# KALDA AI 2.3.0 — Test Execution Results

**Execution Date**: 2026-12-15  
**Build & Test Command**: `./gradlew assembleDebug testDebugUnitTest --no-daemon`  
**Automated JVM / Robolectric Tests Executed**: 20  
**Passed**: 20  
**Failed**: 0  
**Blocked (Physical Android Device / ADB Unavailable in Container)**: Physical handset / emulator touch, drag, and live app-switching tests (`TC-DEV-01`, `TC-DEV-02`)  
**Not Tested (Requires Live User API Key)**: Live Gemini / OpenRouter network calls (`TC-DEV-03`, covered in automated tests via OkHttp Interceptor)

| Test ID | Feature | Environment | Status | Evidence |
| :--- | :--- | :--- | :--- | :--- |
| TC-BUILD-01 | Clean Gradle & APK Build | Linux Container / Gradle 9.3.1 | PASS | `BUILD SUCCESSFUL`; `release/KALDA-AI-debug.apk` (65,027,891 bytes) |
| TC-BUILD-02 | Unit & Robolectric Suite | JVM + Robolectric 4.16.1 (SDK 36) | PASS | 20/20 tests passed across `KaldaUiRobolectricTest`, `ServiceAndPrefsTest`, `AiGatewayAndTaskEngineTest`, `SecurityAndValidationTest` |
| TC-SEC-01 | Encrypted Credential Vault | Robolectric (`SecurityAndValidationTest`) | PASS | AES-GCM save/retrieve/mask/delete verified |
| TC-SEC-02 | URL & SSRF Validation | JVM (`SecurityAndValidationTest`) | PASS | Blocked `http://`, `127.0.0.1`, `localhost`, `169.254.169.254`, `192.168.1.50`, `javascript:`, `file://` |
| TC-SEC-03 | Allowlisted Tool Registry | JVM (`SecurityAndValidationTest`) | PASS | Allowed `open_url`; rejected `run_shell` & `&&`; gated sensitive text behind confirmation |
| TC-AI-01 | Gemini Client, Leader Lock & Smart Routing | OkHttp Interceptor (`AiGatewayAndTaskEngineTest`) | PASS | Verified Gemini stays Leader regardless of key entry order, SSE streaming, fast-to-strong escalation |
| TC-AI-02 | OpenRouter Helper & Automatic Failover | OkHttp Interceptor (`AiGatewayAndTaskEngineTest`) | PASS | Verified Bearer auth, uncapped `/models`, and HTTP 503 failover to OpenRouter |
| TC-ENG-01 | Multi-Step Autonomous Task Engine | Robolectric (`AiGatewayAndTaskEngineTest`) | PASS | Verified YouTube play, Chrome search, Settings switch toggle, scroll-until-found, and Room persistence |
| TC-FMT-01 | Friendly Errors & Step Formatting | JVM (`ServiceAndPrefsTest`) | PASS | Verified rate-limit message `"Gemini is rate limited, using OpenRouter for now."`, stack-trace stripping, and step timings |
| TC-UI-01 | 2.3.0 Redesign (Home, API Keys, History, Settings, Permissions) | Robolectric Compose (`KaldaUiRobolectricTest`) | PASS | Verified Home chat, Leader/Helper API Keys + Test Key, History, Settings `v2.3.0` + Self-Test Lab, Permissions Checklist |
| TC-UI-02 | Small Phone + Large Font Scale | Robolectric Compose (`w360dp-h640dp`, `fontScale=1.4f`) | PASS | Verified all tabs, buttons, and checklists render cleanly on small screens with 1.4x font size |
| TC-UI-03 | Desktop / Tablet NavigationRail | Robolectric Compose (`w900dp-h720dp`) | PASS | Verified `NavigationRail` renders on expanded width |
| TC-OVL-01 | Overlay Service Version & Permission Guard | Robolectric (`ServiceAndPrefsTest`) | PASS | Verified `2.3.0` (`versionCode = 6`), start/stop/panel actions, and graceful stop when overlay permission denied |
| TC-DEV-01 | Physical Overlay Drag, Bubble Glow & Quick Chips | Physical Android Device | BLOCKED | No physical Android device or ADB emulator available in cloud build container |
| TC-DEV-02 | Physical Accessibility Over Chrome / YouTube / Settings | Physical Android Device | BLOCKED | No physical Android device or ADB emulator available in cloud build container |
| TC-DEV-03 | Live External Gemini/OpenRouter Keys | Live User API Key | NOT_TESTED | No user API keys bundled; client transport verified deterministically via OkHttp Interceptor |
