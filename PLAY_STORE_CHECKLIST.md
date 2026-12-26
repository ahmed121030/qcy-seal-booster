# Google Play Store Publishing Checklist (Ocean Bass Studio — v6.0.0)

## 1. Replace Test AdMob IDs With Your Real IDs
1. Create an account at [AdMob](https://admob.google.com/) and register an Android app named **Ocean Bass Studio** (`com.ahmed.oceanbassstudio`).
2. Create two Ad Units inside AdMob:
   - **Banner** (Adaptive Banner)
   - **Rewarded** (2-Hour Ad-Free Pass)
3. Open `gradle.properties` and uncomment & paste your real IDs:
   ```properties
   OCEAN_ADMOB_APP_ID=ca-app-pub-XXXXXXXXXXXXXXXX~YYYYYYYYYY
   OCEAN_ADMOB_BANNER_ID=ca-app-pub-XXXXXXXXXXXXXXXX/ZZZZZZZZZZ
   OCEAN_ADMOB_REWARDED_ID=ca-app-pub-XXXXXXXXXXXXXXXX/WWWWWWWWWW
   ```
   *(Never click your own live ads during testing — use Test IDs or register your phone as a test device in AdMob.)*

## 2. Generate a Release Keystore & Signed `.aab` Bundle
Google Play requires an **Android App Bundle (`.aab`)** signed with your private upload key:
```powershell
keytool -genkey -v -keystore ocean-studio-upload.jks -keyalg RSA -keysize 2048 -validity 10000 -alias oceanstudio
```
Keep `ocean-studio-upload.jks` and its passwords backed up safely (do NOT commit `.jks` to GitHub), add a `signingConfigs.release` block in `app/build.gradle.kts`, and build:
```powershell
gradle bundlePlaystoreRelease
```
Output bundle path: `app\build\outputs\bundle\playstoreRelease\app-playstore-release.aab`.

## 3. Google Play Console Declarations (To Pass Review First Try)
- **Account Setup:** Pay the $25 one-time registration fee and verify your ID.
- **Privacy Policy URL:** Link `https://github.com/ahmed121030/qcy-seal-booster/blob/main/PRIVACY_POLICY.md` (or enable GitHub Pages on a clean site for the same markdown).
- **App Content / Data Safety:**
  - Declare Google AdMob (`Device or other IDs / Advertising ID` for advertising/analytics, encrypted in transit, user choice via Android Ads ID & UMP).
  - Local audio files & optional MediaSession track metadata stay 100% on-device.
- **Foreground Service Declaration (`mediaPlayback`):** Explain that playback + DSP enhancement run actively only while listening/modifying system audio, and attach a short screen recording showing `Boost ON` + persistent notification + `Kill Off`.
- **Notification Listener Declaration (`BIND_NOTIFICATION_LISTENER_SERVICE`):** Explain clearly that notification access is **optional**, prompted via Prominent Disclosure in-app, and strictly reads active media session metadata (`title`, `artist`, `album art`) in RAM with zero storage or server upload.
- **Closed Testing Requirement (Personal Accounts created after Nov 2023):**
  - Upload your `.aab` to **Closed Testing** first.
  - Invite **15–20 trusted testers** (12 minimum required continuously) via a Google Group opt-in link.
  - Have them keep the app installed and open it periodically for **14 consecutive days** before applying for **Production** access.
