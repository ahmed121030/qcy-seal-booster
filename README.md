# Ocean Bass Studio / QCY Seal Booster (v6.0)

Android DSP Acoustic Seal, **Crash-Free 120 FPS Smooth-Scroll Unified AGSL & OpenGL ES 2.0/3.0 `v4.5` Liquid Glass**, **Spotify-Style Local Playlists**, **Real Stereo Schroeder Slowed + Reverb (`0.25x–5.0x`)**, **Auto Background Song Detector**, and **up to 1000% Clean Boost** on AMOLED Pure Black.

## Versions & Releases
- **v6.0.0 — Ocean Bass Studio Play Store Edition (Latest)**:
  - **Dual Distribution Flavors**: Independent `playstore` flavor (`com.ahmed.oceanbassstudio`, `targetSdk = 36`, trademark-free branding) alongside `personal` (`com.ahmed.qcysealbooster`, ad-free).
  - **Non-Intrusive AdMob + UMP Consent**: Zero forced interstitial popups; docked adaptive bottom banner + optional **Rewarded Video for 2-Hour Ad-Free Listening Pass** + Google UMP privacy controls (configured with official Google Test Ad IDs ready for production swap in `gradle.properties`).
  - **Competitive User Features**: Instant **Hold-to-Compare A/B Bypass**, **Sleep Timer** (`15m–60m` with 10s smooth fade-out), **Acoustic Device Calibration** (`Over-Ear ANC`, `In-Ear / TWS`, `Speaker / AUX`, `Studio Flat`), **Welcome Onboarding**, **Prominent Notification Disclosure**, and full **English (`values`) + Arabic (`values-ar`)** localization.
  - Added [`PRIVACY_POLICY.md`](PRIVACY_POLICY.md) & [`PLAY_STORE_CHECKLIST.md`](PLAY_STORE_CHECKLIST.md) with MIT attribution for `pandadog` Liquid Glass.
- **v5.7.0**:
  - **Fix Scroll Crash (`RenderNode` Parent Fallback)**: Eliminates the `backdropSource = null` scroll transition under `NATIVE_AGSL_33`, which caused `LiquidGlassView.backdropView` to fall back to its `parent` container (`contentContainer` / `card`) and crash on scroll when cards crossed viewport boundaries (`Screen_Recording` bug). Keeps `backdropSource = liquidBackdrop` permanently on Android 13+ while throttling offscreen views via `enableDynamicBackground = false` + `cachedGlassEntries`.
  - Surfaces any caught `last_crash.txt` report cleanly in a startup dialog + Diagnostics.
- **v5.6.0**:
  - Replaced `LiquidGlassToast` (`2000ms` window crash), synchronized `GlLiquidGlassStageView` surface teardown, and guarded FGS transitions (`QCY-Seal-Booster-v5.6.apk` preserved).
- **v5.4.0**:
  - Locked 120 Hz `preferredDisplayModeId`, Choreographer VSync backdrop, and exact Android 11 `GlLiquidGlassStageView` optics (`QCY-Seal-Booster-v5.4.apk` preserved).
- **v5.3.0**:
  - Initial Android 11 OpenGL ES GPU Liquid Glass compositor (`QCY-Seal-Booster-v5.3.apk` preserved).
- **v5.2.0**:
  - Multi-core CPU pool (`ParallelGlassCoordinator`) + viewport culling + AGSL shader enhancements (`QCY-Seal-Booster-v5.2.apk` preserved).
- **v5.0.0**: `v4.5.0` Liquid Glass + toggle + Spotify-style Local Playlists with Stereo Slowed+Reverb (`QCY-Seal-Booster-v5.0.apk` preserved).
- **v4.5.0**: Auto background Now-Playing detector & full-app Liquid Glass (`QCY-Seal-Booster-v4.5.apk` preserved).
- **v4.0.0**: Real `LiquidGlassView` + 1000% DSP + Slowed & Reverb (`QCY-Seal-Booster-v4.0.apk` preserved).
- **v3.5.0**: AMOLED Pure Black + animated sliders up to 500% (`QCY-Seal-Booster-v3.5.apk` preserved).
- **v3.0.0**: Ocean Depth underwater immersion DSP (`QCY-Seal-Booster-v3.0.apk` preserved).
- **v2.0.0**: Initial Liquid Glass UI + Clean Seal DSP (`QCY-Seal-Booster-v2.0.apk` preserved).
- **v1.0.0**: Initial release (`QCY-Seal-Booster-v1.0.apk` preserved).

Download any version directly from **[Releases](../../releases)**.

## Build from Source
```bash
./gradlew testDebugUnitTest assembleDebug
```
