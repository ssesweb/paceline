<div align="center">

<a href="https://github.com/ssesweb/paceline">
  <img src="assets/icon.png" width="56" height="56" alt="PaceLine" />
</a>

<h1>PaceLine</h1>

<p><strong>Offline Chinese speaking-rate monitor — across Mac, PC, and Android.</strong></p>

<p>100% local real-time pacing feedback. Captures 16 kHz audio, skips pauses over 350 ms via Silero VAD, and tracks active speech speed with streaming-zipformer-zh-14M int8—zero cloud upload, zero bloat.</p>

<p>
  <a href="https://github.com/ssesweb/paceline/actions/workflows/build.yml"><img src="https://github.com/ssesweb/paceline/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
  <a href="https://github.com/ssesweb/paceline/releases/latest"><img src="https://img.shields.io/badge/Version-0.4.0-dfb053?labelColor=151412" alt="Version 0.4.0" /></a>
  <img src="https://img.shields.io/badge/Platform-macOS%20%7C%20Windows%20%7C%20Android-151412?labelColor=dfb053" alt="Platform" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-dfb053?labelColor=151412" alt="Apache-2.0 License" /></a>
</p>

<p>
  <strong>English</strong> · <a href="docs/README_ZH.md">简体中文</a> · <a href="docs/README_ZH_HANT.md">繁體中文</a> · <a href="docs/README_JA.md">日本語</a>
</p>

</div>

<br>

## Download

> **Releases**: [GitHub Releases](https://github.com/ssesweb/paceline/releases/latest) · **CI**: [Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) · **Roadmap**: [docs/roadmap.md](docs/roadmap.md)

| Platform | Download |
| :--- | :--- |
| **macOS** (`arm64`) | [paceline-macos-arm64.dmg](https://github.com/ssesweb/paceline/releases/latest/download/paceline-macos-arm64.dmg) |
| **Windows** (`x64`) | [paceline-windows-x64-setup.exe](https://github.com/ssesweb/paceline/releases/latest/download/paceline-windows-x64-setup.exe) · [paceline-windows-x64.msi](https://github.com/ssesweb/paceline/releases/latest/download/paceline-windows-x64.msi) |
| **Android** (`arm64-v8a`) | [paceline-android-arm64.apk](https://github.com/ssesweb/paceline/releases/latest/download/paceline-android-arm64.apk) |

<br>

## Quick Start

- **macOS (`arm64`)**: open `paceline-macos-arm64.dmg` and drag `PaceLine.app` to `Applications`. If Gatekeeper flags the unsigned app, run `xattr -dr com.apple.quarantine /Applications/PaceLine.app`, then launch and allow Microphone access (first run auto-downloads ~25 MB offline models).
- **Windows (`x64`)**: run `paceline-windows-x64-setup.exe` (or `paceline-windows-x64.msi`) to install and launch PaceLine (first run auto-downloads ~25 MB offline models).
- **Android (`arm64-v8a`)**: install `paceline-android-arm64.apk` (thin signed APK; first run downloads ~25 MB offline models via direct/mirror CDN) and grant Microphone permission.

Run desktop from source (first run caches ~25 MB of quantized ONNX models; UI auto-follows system locale `en` / `zh` / `zh-Hant` / `ja`):

```bash
cd desktop && pip install -r requirements.txt
python3 paceline_desktop.py               # always-on-top HUD
python3 paceline_desktop.py --cli --lang en
```

<details>
<summary><strong>Algorithm & Calibration Parameters</strong></summary>
<br>

Pipeline: `16 kHz mono PCM (32 ms)` -> `Silero VAD (threshold=0.5, min_silence=0.35 s)` -> `sherpa-onnx streaming-zipformer-zh-14M int8` -> active-speech EMA + auxiliary phrase mean `R_seg`.

- **Primary alert (`R_inst`)**: active-speech time-decayed EMA, `τ = 2.0 s`, warm-up `W_min = 1.0 s`.
- **Hysteresis & cooldown**: enter red alert when `R_inst > limit + 15` for `2` consecutive `180 ms` ticks (`360 ms`); clear at `R_inst <= limit`; `2.5 s` sound/vibration cooldown.
- **Auxiliary readout (`R_seg`)**: resets after `>= 350 ms` silence; shown only when `chars >= 4` and `active >= 1.0 s`; never triggers alerts.

Full specification: [docs/algorithm.md](docs/algorithm.md).

</details>

<details>
<summary><strong>Model & Parameter Sweep Benchmark Summary</strong></summary>
<br>

| Metric | Rolling 4.5 s (baseline) | EMA `τ = 2.0 s` (`Δ = +15, deb = 2`) |
| :--- | ---: | ---: |
| Model size (`zh-14M int8`) | 24.8 MB | **24.8 MB** (`4.1%` ZH MAPE, `0.0215` RTF) |
| Burst catch rate (`limit = 250`) | 71.4% | **78.6%** |
| Burst catch latency | 2.14 s | **1.62 s** |
| False alarms | 0 | **0** |

Full tables (including DSP, bilingual Zipformer, and `SenseVoiceSmall` reference): [docs/benchmarks.md](docs/benchmarks.md).

</details>

<details>
<summary><strong>Repository Structure</strong></summary>
<br>

```text
paceline/
├── desktop/                     # Python + sherpa-onnx + sounddevice + tkinter
├── android/                     # Kotlin app (arm64-v8a), res/values*/strings.xml
├── docs/                        # algorithm, benchmarks, roadmap, localized READMEs
├── references/                  # Upstream runtimes & comparative notes
├── assets/                      # App icons (icon.png, icon.ico)
├── tmp/                         # Local scratch folder (ignored by .gitignore)
└── .github/workflows/build.yml  # macOS, Windows, and Android CI builds
```

</details>

<details>
<summary><strong>License & Attribution</strong></summary>
<br>

Copyright 2026 Tong Li (QuietPhoenix). Licensed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE), [NOTICE](NOTICE), and [references/README.md](references/README.md).

</details>
