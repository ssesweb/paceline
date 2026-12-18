<div align="center">

<a href="https://github.com/ssesweb/paceline">
  <img src="assets/icon.png" width="84" height="84" alt="PaceLine" />
</a>

<h1>PaceLine</h1>

<p><strong>Lightweight, offline, real-time Chinese speaking-rate meter for macOS, Windows, and Android.</strong></p>

<p>
  <a href="https://github.com/ssesweb/paceline/actions/workflows/build.yml"><img src="https://github.com/ssesweb/paceline/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" alt="License: Apache-2.0" /></a>
  <img src="https://img.shields.io/badge/Platforms-macOS%20%7C%20Windows%20%7C%20Android-lightgrey.svg" alt="Platforms" />
</p>

<p>
  <strong>English</strong> · <a href="docs/README_ZH.md">简体中文</a> · <a href="docs/README_ZH_HANT.md">繁體中文</a> · <a href="docs/README_JA.md">日本語</a>
</p>

</div>

Pipeline: `16 kHz PCM` -> `Silero VAD` (drops pauses `> 350 ms`) -> `sherpa-onnx streaming-zipformer-zh-14M int8` -> **active-speech EMA smoothing + phrase mean readout**.

## Features

- **100% offline, zero upload**: all audio capture, VAD, and streaming ASR run locally on-device.
- **Minimal footprint**: desktop builds fetch ~25 MB of quantized ONNX models into the OS user cache on first launch; Android bundles models inside the APK for immediate offline use.
- **Empirically calibrated smoothing**: active-speech time-decayed EMA (`τ = 2.0 s`, `W_min = 1.0 s`) with hysteresis (`limit + 15 CPM` for `2` consecutive `180 ms` ticks = `360 ms`, clear at `<= limit`, `2.5 s` cooldown). See [docs/algorithm.md](docs/algorithm.md) and [docs/benchmarks.md](docs/benchmarks.md).
- **Multi-language UI**: built-in English, Simplified Chinese, Traditional Chinese, and Japanese (`--lang en|zh|zh-Hant|ja` on desktop; automatic system locale on Android) with zero extra dependencies.

## Quick Start

Download the latest build artifact from [GitHub Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml):

### macOS (primary, `arm64`)

1. Unzip `paceline-macos-arm64.zip`.
2. If Gatekeeper flags the unsigned app, clear quarantine:

```bash
xattr -dr com.apple.quarantine paceline.app
```

3. Open `paceline.app` and grant Microphone access. First launch downloads ~25 MB of models to the user cache.

Run from source:

```bash
cd desktop
pip install -r requirements.txt
python3 paceline_desktop.py              # always-on-top mini HUD
python3 paceline_desktop.py --cli --lang en
```

### Windows (`x64`)

Unzip `paceline-windows-x64.zip` and launch `paceline.exe`.

### Android (`arm64-v8a`)

Install `paceline-zh14m-debug.apk` (models bundled, works offline immediately) and grant Microphone permission.

## Algorithm & Benchmarks

Summary from real 16 kHz Mandarin speech benchmarks (full tables in [docs/benchmarks.md](docs/benchmarks.md)):

| Metric | Rolling 4.5 s (baseline) | EMA `τ = 2.0 s` (`Δ = 15, deb = 2`) |
| --- | ---: | ---: |
| Model size (`zh-14M int8`) | 24.8 MB | **24.8 MB** |
| Burst catch rate (`limit = 250`) | 71.4% | **78.6%** |
| Burst catch latency | 2.14 s | **1.62 s** |
| False alarms | 0 | **0** |

Auxiliary readout `R_seg` resets after `>= 350 ms` of silence, displays only when `chars >= 4` and `active >= 1.0 s`, and never triggers alerts.

## Project Layout

```text
paceline/
├── desktop/                     # Python + sherpa-onnx + sounddevice + tkinter
│   ├── requirements.txt
│   └── paceline_desktop.py
├── android/                     # Native Kotlin Android app (arm64-v8a)
│   └── app/src/main/
│       ├── java/top/quietphoenix/yusuchi/MainActivity.kt
│       └── res/values{,-zh-rCN,-zh-rTW,-ja}/strings.xml
├── docs/                        # Docs & localized READMEs
│   ├── algorithm.md
│   ├── benchmarks.md
│   ├── roadmap.md
│   ├── README_ZH.md
│   ├── README_ZH_HANT.md
│   └── README_JA.md
├── references/                  # Upstream models & comparative notes
│   └── README.md
├── assets/                      # App icons (icon.png, icon.ico)
├── tmp/                         # Local scratch folder (git-ignored)
│   └── .gitkeep
├── .github/workflows/build.yml  # CI builds for macOS, Windows, Android
├── LICENSE
└── NOTICE
```

See [docs/roadmap.md](docs/roadmap.md) for planned platforms (including HarmonyOS Core Speech Kit evaluation) and [references/README.md](references/README.md) for upstream credits.

## Build from Source

- **Desktop**: `cd desktop && pip install -r requirements.txt && python3 paceline_desktop.py`
- **Android**: download `sherpa-onnx-2.0.4.aar` into `android/app/libs/` and `silero_vad.onnx` + `streaming-zipformer-zh-14M` int8 files into `android/app/src/main/assets/models/`, then run `gradle assembleDebug` inside `android/`.

## License

Copyright 2026 Tong Li (QuietPhoenix). Licensed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
