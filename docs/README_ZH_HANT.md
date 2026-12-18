<p align="center">
  <img src="../assets/icon.png" width="64" height="64" alt="PaceLine（語速尺）" />
</p>

# PaceLine（語速尺）

離線、低延遲的跨端即時中文語速偵測工具，支援 macOS、Windows 與 Android。

[English](../README.md) · [简体中文](README_ZH.md) · **繁體中文** · [日本語](README_JA.md) · [建置產物](https://github.com/ssesweb/paceline/actions/workflows/build.yml)

## 快速開始

自 [GitHub Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) 下載最新產物：

- **macOS（`arm64`）**：解壓 `paceline-macos-arm64.zip`，如遇未簽章提示執行 `xattr -dr com.apple.quarantine paceline.app` 後開啟。
- **Windows（`x64`）**：解壓 `paceline-windows-x64.zip` 並執行 `paceline.exe`。
- **Android（`arm64-v8a`）**：安裝 `paceline-zh14m-debug.apk`（內建離線模型）。

桌面端首次啟動自動快取約 25 MB 量化模型；介面依系統語言自動切換（`en` / `zh` / `zh-Hant` / `ja`）。

## 原理與文件

`16 kHz PCM` -> `Silero VAD`（排除 `> 350 ms` 停頓）-> `sherpa-onnx streaming-zipformer-zh-14M int8` -> 活躍發聲 EMA（`τ = 2.0 s`、`W_min = 1.0 s`，超過 `limit + 15` 連續 `360 ms` 警示，`<= limit` 恢復）+ 輔顯句均速 `R_seg`。

- [algorithm.md](algorithm.md) — 平滑公式、遲滯防抖與 `R_seg` 規則
- [benchmarks.md](benchmarks.md) — 實測模型對比與參數掃描數據
- [roadmap.md](roadmap.md) — 鴻蒙評估與後續規劃
- [references/README.md](../references/README.md) — 上游模型與參考資料

## 目錄

- `desktop/` — Python + `sherpa-onnx` + `sounddevice` + `tkinter`
- `android/` — 原生 Kotlin（`arm64-v8a`），四語言 `res/values*/strings.xml`
- `docs/`、`references/`、`assets/`、`tmp/`（`.gitignore` 已忽略）
- `.github/workflows/build.yml` — 三端自動建置

## 授權條款

Copyright 2026 Tong Li (QuietPhoenix). 採用 [Apache-2.0](../LICENSE) 授權（[NOTICE](../NOTICE)）。
