# KALDA AI 2.3.0 — Installation & Setup Guide

## 1. Install the APK on Android (Android 7.0 – Android 15+)
1. Extract `KALDA-AI-2.3.0.apk` from `KALDA-AI-2.3.0.zip` (or use `release/KALDA-AI-debug.apk`).
2. Open the `.apk` file on your phone and allow **Install unknown apps** when prompted.
3. Launch **KALDA AI** (`v2.3.0`).

> Note: This build is signed with the debug keystore (`debug.keystore`). Uninstall any differently signed build of `com.kalda.ai` first if Android asks.

## 2. Configure Permissions (Permissions Checklist)
Open **Settings -> Permissions Checklist** inside KALDA AI. Granted permissions turn green automatically; tap any missing item to fix it in one tap:
1. **Accessibility Service**: Enable **KALDA AI** so the assistant can read screens, click, type, scroll, and summon with **Volume Up + Volume Down**.
2. **Display Over Other Apps**: Enable to show the 56dp **K** floating bubble, draggable mini bar, and panel over any app.
3. **Microphone / Notifications / Battery Unrestricted (Optional)**: Recommended for voice commands and stable background overlay operation.

## 3. Configure API Keys (Leader & Helper)
1. Open the **API Keys** tab.
2. Select **Google Gemini · Leader**, enter your Gemini key, and tap **Test Key** or **Save Key & Model**.
3. Optionally select **OpenRouter · Helper**, enter your OpenRouter key, and save—Gemini stays **Leader** regardless of key entry order and automatically fails over to OpenRouter if rate limited.
