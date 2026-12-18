<p align="center">
  <img src="assets/icon.png" width="64" height="64" alt="PaceLine" />
</p>

# PaceLine

Offline, real-time Chinese speaking-rate monitor for macOS, Windows, and Android.

**English** · [简体中文](docs/README_ZH.md) · [繁體中文](docs/README_ZH_HANT.md) · [日本語](docs/README_JA.md) · [Builds](https://github.com/ssesweb/paceline/actions/workflows/build.yml)

## Quick Start

Download the latest artifact from [GitHub Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml):

- **macOS (`arm64`)**: unzip `paceline-macos-arm64.zip`, run `xattr -dr com.apple.quarantine paceline.app` if unsigned, then open `paceline.app`.
- **Windows (`x64`)**: unzip `paceline-windows-x64.zip` and run `paceline.exe`.
- **Android (`arm64-v8a`)**: install `paceline-zh14m-debug.apk` (models bundled).

From source:

```bash
cd desktop && pip install -r requirements.txt
python3 paceline_desktop.py               # GUI
python3 paceline_desktop.py --cli --lang en
```

Desktop downloads ~25 MB of quantized models into the OS cache on first run. UI follows system locale (`en` / `zh` / `zh-Hant` / `ja`).

## How It Works

`16 kHz PCM` -> `Silero VAD` (drops pauses `> 350 ms`) -> `sherpa-onnx streaming-zipformer-zh-14M int8` -> active-speech EMA (`τ = 2.0 s`, `W_min = 1.0 s`, alert `> limit + 15` for `360 ms`, clear `<= limit`) + auxiliary phrase mean `R_seg`.

- [docs/algorithm.md](docs/algorithm.md) — smoothing formula, hysteresis, and `R_seg` rules
- [docs/benchmarks.md](docs/benchmarks.md) — real-audio model comparison and parameter sweep
- [docs/roadmap.md](docs/roadmap.md) — HarmonyOS evaluation and upcoming items
- [references/README.md](references/README.md) — upstream runtimes and prior references

## Layout

- `desktop/` — Python + `sherpa-onnx` + `sounddevice` + `tkinter`
- `android/` — Kotlin app (`arm64-v8a`), localized `res/values*/strings.xml`
- `docs/`, `references/`, `assets/`, `tmp/` (ignored via `.gitignore`)
- `.github/workflows/build.yml` — macOS, Windows, Android builds

## License

Copyright 2026 Tong Li (QuietPhoenix). Licensed under [Apache-2.0](LICENSE) ([NOTICE](NOTICE)).
