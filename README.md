# QCY Seal Booster

Android DSP Volume Booster & Extreme Bass Seal Tuner crafted for **QCY H3 Lite** over-ear Bluetooth headphones (Android 9+ / API 28–35).

## Features
- **Up to 300% Perceived Loudness Boost**: Multi-stage `DynamicsProcessing` pipeline (`InputGain` → 10-band `PreEQ` → 3-band `Mbc` compressor → 10-band `PostEQ` → Brickwall `Limiter`) that lifts quiet/average dynamics cleanly without harsh digital clipping.
- **Hand-Press Seal Mode (`HAND_PRESS_SEAL`)**: Acoustic tuning curve lifting sub-bass (`45 Hz`) and kick punch (`75–80 Hz`) while cutting boxy `450 Hz` mud and preserving vocal clarity.
- **5 Sound Presets + 5-Zone Custom EQ**: `Hand-Press 300%`, `300% Max Loudness`, `Sub-Bass Quake`, `QCY H3 Balanced`, and `Custom EQ`.
- **Smart Anti-Clip Limiter & Optional Raw Overdrive**: Clean peak protection (`-0.7 dBFS`) with an optional `LoudnessEnhancer` raw overdrive switch.
- **Background Foreground Service & Panic Kill**: Sticky notification with instant **Bypass / Enable** and **Kill Boost** buttons, Bluetooth output detection, and automatic session tracking (`ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION` + `Session 0` global mix fallback).
- **In-App Bass Groove Tester**: Synthesized 808 sub-bass + kick loop or local MP3/audio file picker for immediate A/B testing.

## Download APK
Grab the compiled APK directly from the **[Releases](../../releases/latest)** page (`QCY-Seal-Booster-v1.0.apk`).

## Build from Source
```bash
./gradlew testDebugUnitTest assembleDebug
```
