# KALDA AI — Security Audit Report

**Target Package**: `com.kalda.ai` (v2.3.0, versionCode 6)  
**Audit Date**: 2026-12-15  
**Scope**: Credential storage, exported components, network security, logging, Room/DataStore, custom endpoints, and autonomous agent action validation.

## 1. Security Controls Verified

| Area | Control Implemented | Source Location | Status |
| :--- | :--- | :--- | :--- |
| API Key Storage | AES-256-GCM encryption via `AndroidKeyStore` (`kalda_ai_master_aes_key_v1`) before persisting to `kalda_secure_vault` DataStore. Keys masked (`take(4)••••takeLast(4)`) in UI state. | `security/SecureCredentialVault.kt` | Verified |
| Header Auth Isolation | Gemini keys sent strictly via `x-goog-api-key` header (never URL query params). OpenRouter/Custom keys sent via `Authorization` / custom header. | `ai/GeminiProviderClient.kt`, `ai/OpenAiCompatibleProviderClient.kt` | Verified |
| HTTP Logging Redaction | `AiHttpClientFactory` uses `Level.BASIC` in `BuildConfig.DEBUG` only and calls `redactHeader("Authorization")` and `redactHeader("x-goog-api-key")`. | `ai/AiHttpClientFactory.kt` | Verified |
| Network Security | `cleartextTrafficPermitted="false"` enforced via `network_security_config.xml`. | `res/xml/network_security_config.xml` | Verified |
| Endpoint & SSRF Defense | `UrlAndHostValidator` requires `https://`, rejects `http:`, `javascript:`, `file:`, `intent:`, `localhost`, loopback (`127.0.0.0/8`, `::1`), link-local (`169.254.0.0/16`), RFC1918 private ranges, and URL userinfo (`user@host`). | `security/UrlAndHostValidator.kt` | Verified (Unit Tested) |
| Component Export & Backup | `android:allowBackup="false"`; `KaldaAccessibilityService` & `KaldaOverlayService` both `android:exported="false"`; Accessibility service protected by `BIND_ACCESSIBILITY_SERVICE`. | `AndroidManifest.xml` | Verified |
| Allowlisted Tool Registry | `ToolRegistry` restricts agent actions to 12 explicit `ToolName` enum actions, blocks command delimiters (`;/`, `&&`, `` ` ``), and flags sensitive actions (`password`, `payment`, `delete account`) as `NeedsConfirmation`. | `security/ToolRegistry.kt` | Verified (Unit Tested) |
| No Dynamic Code Loading | Zero `.dex`, `.jar`, or remote `.so` loading; all logic bundled natively in signed APK. | `:app` | Verified |

## 2. Residual Risks & Operational Guidance
1. **Accessibility & Overlay Permissions**: Both permissions are high-privilege Android capabilities gated behind OS Settings consent (`ACTION_ACCESSIBILITY_SETTINGS`, `ACTION_MANAGE_OVERLAY_PERMISSION`). KALDA AI never attempts silent elevation or bypass.
2. **Debug Signing Key**: The current `KALDA-AI-debug.apk` uses the standard debug keystore (`debug.keystore`). Production Play Store distribution requires configuring a private upload keystore via CI secrets (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`).
3. **DNS Rebinding Note**: `UrlAndHostValidator` inspects literal IPs and hostnames prior to OkHttp TLS connection without performing blocking DNS on the main thread; TLS certificate verification by Android system trust anchors prevents MITM on public HTTPS endpoints.
