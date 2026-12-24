# QCY Seal Booster (v5.4)

Android DSP Acoustic Seal, **Unified 120 FPS AGSL + OpenGL ES 2.0/3.0 & Multi-Core CPU `v4.5` iOS 26 Liquid Glass (`QWEA0/Liquid-Glass-Android`)**, **Spotify-Style Local Playlists**, **Real Stereo Schroeder Slowed + Reverb (`0.25x–5.0x`)**, **Auto Background Song Detector**, and **up to 1000% Clean Boost** on AMOLED Pure Black for **QCY H3 Lite** over-ear Bluetooth headphones.

## Versions & Releases
- **v5.4.0 (Latest)**:
  - **120 FPS Unlock on Android 11 & Android 13+ (`preferredDisplayModeId` + `Choreographer` VSync)**: Locks the window to the display's maximum refresh rate (`120 Hz+`), eliminates the `22ms` (`~45 FPS`) timer cap in `LiquidBackdropView`, and replaces per-frame CPU overlay `Bitmap` uploads on Android 13+ with direct HWUI GPU canvas calls.
  - **Pixel-Identical Android 11 Visuals (`GlLiquidGlassStageView`)**: Ports the exact `BACKDROP_AGSL` plasma equations, `54dp` square grid, 3 harmonic rings, 40 golden-ratio particles (`< 0.1ms` GPU geometry batch), `adaptiveLensScale`, `GlassLensRenderer.LENS_AGSL` inverse-power compression, vibrancy saturation, Clear dimming, and live gravity sensor two-lobe specular highlights cleanly to `GLES20`.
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
