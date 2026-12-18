<div align="center">

<a href="https://github.com/ssesweb/paceline">
  <img src="../assets/icon.png" width="84" height="84" alt="PaceLine（語速尺）" />
</a>

<h1>PaceLine（語速尺）</h1>

<p><strong>輕量、離線、低延遲的跨端即時中文語速偵測工具，支援 macOS、Windows 與 Android。</strong></p>

<p>
  <a href="https://github.com/ssesweb/paceline/actions/workflows/build.yml"><img src="https://github.com/ssesweb/paceline/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" alt="License: Apache-2.0" /></a>
  <img src="https://img.shields.io/badge/Platforms-macOS%20%7C%20Windows%20%7C%20Android-lightgrey.svg" alt="Platforms" />
</p>

<p>
  <a href="../README.md">English</a> · <a href="README_ZH.md">简体中文</a> · <strong>繁體中文</strong> · <a href="README_JA.md">日本語</a>
</p>

</div>

處理管線：`16 kHz PCM` -> `Silero VAD`（排除 `> 350 ms` 停頓）-> `sherpa-onnx streaming-zipformer-zh-14M int8` -> **活躍發聲 EMA 平滑告警 + 本句均速輔助顯示**。

## 核心特性

- **100% 離線、零上傳**：音訊擷取、VAD 與串流辨識皆於裝置本機完成。
- **極小體積**：桌面端不內建模型，首次啟動自動下載約 25 MB 量化模型至使用者快取；Android 端內建離線模型，安裝即用。
- **實測校準抗誤報**：活躍發聲時間衰減 EMA（`τ = 2.0 s`、`W_min = 1.0 s`），搭配遲滯防抖（超過 `limit + 15 字/分` 連續 `2` 幀 `180 ms` = `360 ms` 觸發，`<= limit` 恢復，冷卻 `2.5 s`）。詳見 [algorithm.md](algorithm.md) 與 [benchmarks.md](benchmarks.md)。
- **內建多語言介面**：零額外相依套件支援 English、简体中文、繁體中文、日本語（桌面端支援 `--lang`，Android 隨系統語言自動切換）。

## 快速開始

自 [GitHub Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) 下載最新建置產物：

- **macOS（優先，`arm64`）**：解壓 `paceline-macos-arm64.zip`，若提示未簽章請執行 `xattr -dr com.apple.quarantine paceline.app` 後開啟並允許麥克風權限。
- **Windows（`x64`）**：解壓 `paceline-windows-x64.zip` 並執行 `paceline.exe`。
- **Android（`arm64-v8a`）**：安裝 `paceline-zh14m-debug.apk`（內建模型）並授權麥克風權限。

## 目錄結構

```text
paceline/
├── desktop/                     # Python + sherpa-onnx + sounddevice + tkinter
│   ├── requirements.txt
│   └── paceline_desktop.py
├── android/                     # 原生 Kotlin Android 端（arm64-v8a）
│   └── app/src/main/
│       ├── java/top/quietphoenix/yusuchi/MainActivity.kt
│       └── res/values{,-zh-rCN,-zh-rTW,-ja}/strings.xml
├── docs/                        # 技術文件與多語言 README
│   ├── algorithm.md
│   ├── benchmarks.md
│   ├── roadmap.md
│   ├── README_ZH.md
│   ├── README_ZH_HANT.md
│   └── README_JA.md
├── references/                  # 上游模型與參考資料
│   └── README.md
├── assets/                      # 應用程式圖示（icon.png, icon.ico）
├── tmp/                         # 本機暫存資料夾（Git 忽略）
│   └── .gitkeep
├── .github/workflows/build.yml  # 三端自動建置
├── LICENSE
└── NOTICE
```

## 授權條款

Copyright 2026 Tong Li (QuietPhoenix). 採用 **Apache License, Version 2.0** 授權，詳見 [LICENSE](../LICENSE) 與 [NOTICE](../NOTICE)。
