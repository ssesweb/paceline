<div align="center">

<a href="https://github.com/ssesweb/paceline">
  <img src="assets/icon.png" width="84" height="84" alt="PaceLine (语速尺)" />
</a>

<h1>PaceLine (语速尺)</h1>

<p><strong>Lightweight, offline, real-time Chinese speaking-rate meter for macOS, Windows, and Android.</strong></p>

<p>
  <a href="https://github.com/ssesweb/paceline/actions/workflows/build.yml"><img src="https://github.com/ssesweb/paceline/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" alt="License: Apache-2.0" /></a>
  <img src="https://img.shields.io/badge/Platforms-macOS%20%7C%20Windows%20%7C%20Android-lightgrey.svg" alt="Platforms" />
</p>

</div>

Pipeline: `16 kHz PCM` → `Silero VAD` (drops pauses `> 350 ms`) → `sherpa-onnx streaming-zipformer-zh-14M int8` → **active-speech EMA smoothing + phrase mean readout**.

## Features

- **100% offline, zero upload**: all audio capture, VAD, and streaming ASR run locally on-device.
- **Minimal footprint**: desktop builds do not bundle model weights and fetch ~25 MB of quantized ONNX models into the OS user cache on first launch; Android bundles models inside the APK for immediate offline use.
- **Empirically calibrated smoothing**: active-speech time-decayed EMA (`τ = 2.0 s`, `W_min = 1.0 s`) with hysteresis (`limit + 15 字/分` for `2` consecutive `180 ms` ticks = `360 ms`, immediate clear at `≤ limit`, `2.5 s` cooldown) reduces false alarms while cutting burst catch latency vs. a 4.5 s rolling window.
- **Live accuracy verification**: displays recognized Chinese text alongside speaking rate, plus three quick target presets (`180` / `220` / `260 字/分`).

## Quick Start

Download the latest build artifact from [GitHub Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml):

### macOS (primary, `arm64`)

1. Unzip `paceline-macos-arm64.zip`.
2. If Gatekeeper flags the unsigned app, clear the quarantine attribute:

```bash
xattr -dr com.apple.quarantine paceline.app
```

3. Open `paceline.app` and grant Microphone access. First launch downloads ~25 MB of models to the user cache.

Run from source (GUI or terminal):

```bash
cd desktop
pip install -r requirements.txt
python3 paceline_desktop.py        # always-on-top mini HUD
python3 paceline_desktop.py --cli  # terminal mode
```

### Windows (`x64`)

Unzip `paceline-windows-x64.zip` and launch `paceline.exe`. First launch caches the offline models automatically.

### Android (`arm64-v8a`)

Install `paceline-zh14m-debug.apk` (models bundled, works offline immediately after install) and allow Microphone permission.

## Algorithm & Benchmarks

### Model Selection (6 real 16 kHz clips, 219.8 s, single-thread CPU)

| Approach | Disk Size | Avg RTF | ZH MAPE | EN MAPE |
| --- | ---: | ---: | ---: | ---: |
| DSP syllable nuclei | 0.0 MB | 0.0014 | 9.0% | 9.7% (syllables) |
| **VAD + zh-14M int8** | **24.8 MB** | **0.0215** | **4.1%** | N/A |
| VAD + bilingual Zipformer int8 | 189.7 MB | 0.0911 | 30.7% | 47.1% (words) |
| VAD + SenseVoiceSmall int8 | 229.1 MB | 0.0721 | reference | reference |

### Smoothing Parameter Sweep (`limit = 250 字/分`, 6 Mandarin dialogue/debate clips, 279.8 s)

| Algorithm | Burst Catch | Catch Latency | Bleed | False Alarms |
| --- | ---: | ---: | ---: | ---: |
| Rolling 4.5 s (baseline, `Δ = 20, deb = 2`) | 71.4% | 2.14 s | 73.2 字/分 | 0 |
| EMA `τ = 1.5 s` (`Δ = 20, deb = 2`) | 78.6% | 1.74 s | 80.3 字/分 | 1 |
| **EMA `τ = 2.0 s` (`W_min = 1.0 s, Δ = 15, deb = 2`)** | **78.6%** | **1.62 s** | **75.6 字/分** | **0** |
| Segment mean `R_seg` (auxiliary display) | 35.7% | 0.28 s | 54.9 字/分 | 0 |

Auxiliary readout `R_seg` resets after `≥ 350 ms` of silence, displays only when `chars ≥ 4` and `active ≥ 1.0 s`, and never triggers alerts.

## Build from Source & Project Layout

```text
paceline/
├── desktop/                    # Python + sherpa-onnx + sounddevice + tkinter
│   ├── requirements.txt
│   └── paceline_desktop.py
├── android/                    # Native Kotlin Android app (arm64-v8a)
│   └── app/src/main/java/top/quietphoenix/yusuchi/MainActivity.kt
├── assets/                     # App icons (icon.png, icon.ico)
├── .github/workflows/build.yml # CI builds for macOS, Windows, and Android
├── LICENSE
└── NOTICE
```

- **Desktop**: `cd desktop && pip install -r requirements.txt && python3 paceline_desktop.py`
- **Android**: download `sherpa-onnx-2.0.4.aar` into `android/app/libs/` and `silero_vad.onnx` + `streaming-zipformer-zh-14M` int8 files into `android/app/src/main/assets/models/`, then run `gradle assembleDebug` inside `android/`.

## License

Copyright 2026 Tong Li (QuietPhoenix). Licensed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
