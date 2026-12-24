# QCY Seal Booster (v5.6)

Android DSP Acoustic Seal, **Crash-Proof 120 FPS Unified AGSL & OpenGL ES 2.0/3.0 `v4.5` Liquid Glass**, **Spotify-Style Local Playlists**, **Real Stereo Schroeder Slowed + Reverb (`0.25x–5.0x`)**, **Auto Background Song Detector**, and **up to 1000% Clean Boost** on AMOLED Pure Black for **QCY H3 Lite** over-ear Bluetooth headphones.

## Versions & Releases
- **v5.6.0 (Latest)**:
  - **Fix 2-Second Crash on Switch Toggle / App Switch**: Replaces `LiquidGlassToast`'s floating `WindowStackBackdrop` (`DecorView.draw()` + `2000ms` dismiss crash) with clean native `Toast`, synchronizes `GlLiquidGlassStageView.onSurfaceTextureDestroyed` with `GLRenderThread` `eglSurface` teardown, prevents album-art bitmap recycling races, defers `OnGlobalLayoutListener` cache rebuilds outside `performTraversals()`, and guards `BoostForegroundService` foreground/notification transitions.
- **v5.5.0**:
  - Fixed 120 -> 15 FPS scroll drop by replacing `ScrollEdgeBlurView` with GPU gradients & caching layout bounds (`QCY-Seal-Booster-v5.5.apk` preserved).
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
