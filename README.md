# QCY Seal Booster (v5.2)

Android DSP Acoustic Seal, **Multi-Core CPU + GPU Accelerated `v4.5` iOS 26 Liquid Glass (`QWEA0/Liquid-Glass-Android`)**, **Spotify-Style Local Playlists**, **Real Stereo Schroeder Slowed + Reverb (`0.25x–5.0x`)**, **Auto Background Song Detector**, and **up to 1000% Clean Boost** on AMOLED Pure Black for **QCY H3 Lite** over-ear Bluetooth headphones.

## Versions & Releases
- **v5.2.0 (Latest)**:
  - **Multi-Core CPU + GPU Acceleration for Liquid Glass (`ParallelGlassCoordinator` + AGSL)**: Distributes all 40 orbital backdrop particles, acoustic grid/ring triple-buffered overlay synthesis, and 28-bar dial spectrum trig calculations across all available CPU cores while GPU executes AGSL plasma & `RenderEffect` + `LENS_AGSL` lens passes.
  - **Viewport Glass Culling**: Automatically limits dynamic GPU glass updates to widgets currently visible on screen (`activeVisibleGlassCount`), keeping `v4.5.0`'s exact Liquid Glass look while preventing ~45 off-screen widgets from pinning Core #0 or stalling the GPU.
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
