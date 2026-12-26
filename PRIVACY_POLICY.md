# Privacy Policy — Ocean Bass Studio

**Last updated:** December 26, 2026  
**Developer:** Ahmed Mohamed Zakaria (`com.ahmed.oceanbassstudio`)

## 1. Overview
Ocean Bass Studio processes audio locally on your Android device to provide bass enhancement, equalization, soft-limiter protection, and local slowed + reverb playlist playback.

## 2. Information We Access On-Device
- **Audio Library (`READ_MEDIA_AUDIO` / `READ_EXTERNAL_STORAGE`):** Used solely on your device to scan and play your local audio files inside custom playlists. No audio files or track lists are uploaded or shared.
- **Audio Settings (`MODIFY_AUDIO_SETTINGS`) & Media Playback Foreground Service:** Used solely to apply real-time DSP effects (`Equalizer`, `LoudnessEnhancer`, `DynamicsProcessing`) while music plays.
- **Optional Notification Listener Access (`BIND_NOTIFICATION_LISTENER_SERVICE`):** Completely optional. When explicitly granted by you in Android Settings, Ocean Bass Studio inspects active media session notifications in memory only to show the currently playing song title, artist, and album cover. Personal messages and non-media notifications are ignored, never stored, and never transmitted off your device.
- **Microphone (`RECORD_AUDIO`):** Not requested and not used.

## 3. Advertising & Consent (Google Play Store Edition)
The Play Store edition uses **Google AdMob** and the **Google User Messaging Platform (UMP)** SDK to display:
- A docked banner ad at the bottom of the screen.
- User-initiated rewarded video ads when you choose to unlock a temporary ad-free pass.

Depending on your region and consent choices, Google AdMob may collect or process the Android Advertising ID, IP address, coarse diagnostics, and ad interaction data in accordance with Google's Privacy Policy (`https://policies.google.com/privacy`). You can review or update your consent preferences anytime inside the app via **Ad Privacy** (where applicable by region) or in Android Settings under **Privacy > Ads**.

## 4. Data Retention & Children's Privacy
Preferences, equalizer presets, and custom playlists are stored strictly in local `SharedPreferences` on your device and are deleted automatically when you uninstall the app. This app is not directed at children under 13.

## 5. Contact
For privacy inquiries or support, open an issue on the project repository:  
https://github.com/ahmed121030/qcy-seal-booster
