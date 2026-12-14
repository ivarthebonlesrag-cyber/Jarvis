# KALDA AI — Installation & Permission Onboarding Guide

## 1. Install the APK on Android (Android 7.0 – Android 15+)
1. Download `KALDA-AI-debug.apk` onto your Android device (e.g., Samsung Galaxy A05 running Android 15).
2. Open the downloaded `.apk` file and allow **Install unknown apps** for your file manager or browser when prompted.
3. Launch **KALDA AI** from your home screen.

> Note: This artifact is a `DEBUG` build signed with the standard debug keystore. It cannot overwrite an existing release-signed install of `com.kalda.ai` without uninstalling first.

## 2. Configure Required Permissions (In-App Permissions Center)
Open **Settings -> Permissions Center** inside KALDA AI:
1. **Accessibility Service**: Tap **Open Accessibility Settings** -> Installed apps -> **KALDA AI Automation Engine** -> Toggle **On**. *(Required for cross-app UI inspection, clicking, scrolling, and Back actions.)*
2. **Display Over Other Apps**: Tap **Open Overlay Settings** -> Allow **KALDA AI** to draw over other apps. *(Required for the floating assistant bubble over Chrome/YouTube.)*
3. **Microphone (Optional)**: Tap **Request Microphone** to enable speech-to-text commands.
4. **Notifications (Optional)**: Allow notifications so the floating overlay foreground control remains visible.
5. **Battery Optimization (Optional)**: On 4 GB RAM / Android 15 devices, exempt KALDA AI if you want longer background overlay persistence.

## 3. Configure AI Providers
1. Open the **API** (Marketplace) tab.
2. Tap **Configure** on **Google Gemini** or **OpenRouter**, or tap **Add API** for a Custom OpenAI-compatible HTTPS endpoint.
3. Paste your API key (encrypted locally with Android Keystore AES-256-GCM) and tap **Save**, then **Test** to verify live connectivity.
