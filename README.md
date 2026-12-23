# QCY Seal Booster (v4.5)

Android DSP Acoustic Seal, **Auto Background Song Detector**, **Ocean Depth Immersion**, **Slowed + Reverb Studio (`0.25x–5.0x`)**, **up to 1000% Clean Boost**, and **Full-App iOS 26 Liquid Glass (`QWEA0/Liquid-Glass-Android`)** on AMOLED Pure Black for **QCY H3 Lite** over-ear Bluetooth headphones.

## Versions & Releases
- **v4.5.0 (Latest)**:
  - **Auto Background Now-Playing Detector (`NotificationListenerService` + `MediaSessionManager`)**: Automatically detects the currently playing song, artist, app (`Spotify`, `YouTube Music`, `Samsung Music`, etc.), and live **Album Art** (blended right into the Liquid Glass stage!), plus remote Play/Pause/Prev/Next & 1-tap session hook sync.
  - **Auto-Scanned Phone Music Library (`MediaStore`)**: Lists device songs automatically in Liquid Glass pills + smart-matches background songs for instant `Slowed + Reverb` playback.
  - **Full-App Liquid Glass Saturation**: Every card, option row (`LiquidGlassListGroup` / `LiquidGlassListItem`), slider capsule (`LiquidGlassView` lens wrappers), preset chip, button, and toast (`LiquidGlassToast`) uses live SDF edge refraction & RGB chromatic dispersion (`blurAmount ~0.048`, `refractionHeight 16–20dp`, `dispersionStrength 0.28`).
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
