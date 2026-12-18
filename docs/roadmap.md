# Roadmap

## Completed
- **macOS (`arm64`)**: Lightweight Python + `sherpa-onnx` + `sounddevice` + `tkinter` floating HUD and `--cli` mode, CI-packaged `.app` with first-run model cache.
- **Windows (`x64`)**: CI-packaged single-file `.exe` with first-run model cache and native beep alerts.
- **Android (`arm64-v8a`)**: Native Kotlin offline APK with bundled `Silero VAD` + `streaming-zipformer-zh-14M int8`, vibration/beep alerts.
- **Core calibration**: Real-audio verified `EMA τ = 2.0 s / W_min = 1.0 s / Δ = +15 / debounce = 2` and auxiliary `R_seg`.
- **i18n**: Built-in English, Simplified Chinese, Traditional Chinese, and Japanese UI & documentation.

## Planned
- **HarmonyOS**: Evaluate system-native **Core Speech Kit** streaming ASR for ultra-small HAP size, with `sherpa-onnx` native fallback for consistent cross-platform accuracy.
- **Optional English mode**: Explore lightweight streaming English or non-ASR DSP syllable-nuclei fallback when English speech is detected.
- **Signed releases**: Add automated GitHub Releases publishing and optional macOS notarization.
