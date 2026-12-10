# Zoya AI Android APK

This branch packages the existing Zoya web interface in a native Android WebView shell.

## Build
Pushing to `zoya-agent-improvements` starts the GitHub Actions workflow named **Build Zoya Android APK**. When it completes, open the workflow run and download the **Zoya-AI-debug-APK** artifact ZIP. Extract it to get `app-debug.apk`.

## Install
Transfer `app-debug.apk` to an Android device, open it, and allow installation when Android asks. Only install builds from this repository/branch.

## Notes and limitations
- This is a debug APK for testing, not a Play Store-signed release.
- Internet is required for remote AI providers and the page's CDN assets.
- The app asks for microphone permission only when the web content requests audio capture. Speech recognition support depends on the Android System WebView version; the web speech-recognition API is not guaranteed on every device.
- Phone/WhatsApp links open the relevant external app; the app does not silently place calls or send messages.
- Provider API keys remain in the web app's local storage. Do not use a personal production key in a shared/test build; a secure backend proxy is recommended before public distribution.
- SOS is an on-screen feature only and does not automatically contact emergency services.
