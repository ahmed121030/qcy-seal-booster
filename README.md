# QCY Seal Booster (v5.3)

Android DSP Acoustic Seal, **OpenGL ES 2.0/3.0 + AGSL Full-GPU & Multi-Core CPU `v4.5` iOS 26 Liquid Glass (`QWEA0/Liquid-Glass-Android`)**, **Spotify-Style Local Playlists**, **Real Stereo Schroeder Slowed + Reverb (`0.25x–5.0x`)**, **Auto Background Song Detector**, and **up to 1000% Clean Boost** on AMOLED Pure Black for **QCY H3 Lite** over-ear Bluetooth headphones.

## Versions & Releases
- **v5.3.0 (Latest)**:
  - **Real OpenGL ES 2.0/3.0 GPU Liquid Glass Pipeline for Android 11 / 9–12 (`GlLiquidGlassStageView`)**: Replaces the slow single-core CPU `renderGlassEffectSync()` fallback on API 28–32 with a dedicated `EGL14` + `GLES20` GLSL shader stage (animated plasma waves, perspective horizon grid, harmonic rings & 28 particles -> dual-iteration 2-pass separable Gaussian blur FBO -> rounded-box SDF lens refraction, RGB chromatic dispersion, 165% saturation, and directional specular bevel rims).
  - **Multi-Core Slider & Dial Offloading**: Moves `LiquidPillSlider` wave path trig & `BoostMeterView` spectrum tick arrays onto `ParallelGlassCoordinator` across all CPU cores with in-flight guards and offscreen `ValueAnimator` pausing.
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
