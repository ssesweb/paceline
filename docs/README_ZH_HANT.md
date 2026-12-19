<div align="center">

<a href="https://github.com/ssesweb/paceline">
  <img src="../assets/icon.png" width="56" height="56" alt="PaceLine（語速尺）" />
</a>

<h1>PaceLine</h1>

<p><strong>離線中文即時語速偵測工具 —— 橫跨 Mac、PC 與 Android。</strong></p>

<p>100% 本機端側即時語速回饋。擷取 16 kHz 音訊，透過 Silero VAD 排除超過 350 ms 停頓，搭配 streaming-zipformer-zh-14M int8 追蹤活躍發聲速度——零上傳、零膨脹。</p>

<p>
  <a href="https://github.com/ssesweb/paceline/actions/workflows/build.yml"><img src="https://github.com/ssesweb/paceline/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
  <a href="https://github.com/ssesweb/paceline/releases/latest"><img src="https://img.shields.io/badge/Version-0.4.0-dfb053?labelColor=151412" alt="Version 0.4.0" /></a>
  <img src="https://img.shields.io/badge/Platform-macOS%20%7C%20Windows%20%7C%20Android-151412?labelColor=dfb053" alt="Platform" />
  <a href="../LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-dfb053?labelColor=151412" alt="Apache-2.0 License" /></a>
</p>

<p>
  <a href="../README.md">English</a> · <a href="README_ZH.md">简体中文</a> · <strong>繁體中文</strong> · <a href="README_JA.md">日本語</a>
</p>

</div>

<br>

## 下載

> **發布頁**：[GitHub Releases](https://github.com/ssesweb/paceline/releases/latest) · **建置**：[Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) · **規劃**：[roadmap.md](roadmap.md)

| 平台 | 直鏈下載 |
| :--- | :--- |
| **macOS** (`arm64`) | [paceline-macos-arm64.dmg](https://github.com/ssesweb/paceline/releases/latest/download/paceline-macos-arm64.dmg) |
| **Windows** (`x64`) | [paceline-windows-x64-setup.exe](https://github.com/ssesweb/paceline/releases/latest/download/paceline-windows-x64-setup.exe) · [paceline-windows-x64.msi](https://github.com/ssesweb/paceline/releases/latest/download/paceline-windows-x64.msi) |
| **Android** (`arm64-v8a`) | [paceline-android-arm64.apk](https://github.com/ssesweb/paceline/releases/latest/download/paceline-android-arm64.apk) |

<br>

## 快速開始

- **macOS（`arm64`）**：開啟 `paceline-macos-arm64.dmg`，將 `PaceLine.app` 拖入「應用程式」。若提示未簽章應用，執行 `xattr -dr com.apple.quarantine /Applications/PaceLine.app` 後啟動並允許麥克風權限（首次啟動自動下載約 25 MB 離線模型）。
- **Windows（`x64`）**：執行 `paceline-windows-x64-setup.exe`（或 `paceline-windows-x64.msi`）安裝後啟動（首次啟動自動下載約 25 MB 離線模型）。
- **Android（`arm64-v8a`）**：安裝 `paceline-android-arm64.apk`（殼模分離簽章版，首次啟動透過直連/鏡像自動下載約 25 MB 離線模型）並授權麥克風權限。

桌面端原始碼執行（首次啟動自動快取約 25 MB 量化模型；介面依系統語言自動切換 `en` / `zh` / `zh-Hant` / `ja`）：

```bash
cd desktop && pip install -r requirements.txt
python3 paceline_desktop.py               # 置頂小窗
python3 paceline_desktop.py --cli --lang zh-Hant
```

<details>
<summary><strong>演算法與實測校準參數</strong></summary>
<br>

管線：`16 kHz mono PCM (32 ms)` -> `Silero VAD (threshold=0.5, min_silence=0.35 s)` -> `sherpa-onnx streaming-zipformer-zh-14M int8` -> 活躍發聲 EMA + 輔顯句均速 `R_seg`。

- **主警示（`R_inst`）**：活躍發聲時間衰減 EMA，`τ = 2.0 s`，預熱下限 `W_min = 1.0 s`。
- **遲滯與防抖**：`R_inst > limit + 15` 連續 `2` 幀 `180 ms`（`360 ms`）進入紅燈警示，`R_inst <= limit` 立即恢復，冷卻 `2.5 s`。
- **輔助讀數（`R_seg`）**：靜音 `>= 350 ms` 歸零，僅於 `chars >= 4` 且 `active >= 1.0 s` 時顯示，不觸發警示。

完整規範：[algorithm.md](algorithm.md)。

</details>

<details>
<summary><strong>模型與參數掃描實測摘要</strong></summary>
<br>

| 指標 | Rolling 4.5 s（舊基準） | EMA `τ = 2.0 s`（`Δ = +15, deb = 2`） |
| :--- | ---: | ---: |
| 模型體積（`zh-14M int8`） | 24.8 MB | **24.8 MB**（中文 MAPE `4.1%`，RTF `0.0215`） |
| 快段捕獲率（`limit = 250`） | 71.4% | **78.6%** |
| 捕獲延遲 | 2.14 s | **1.62 s** |
| 正常段誤報 | 0 | **0** |

完整比較表：[benchmarks.md](benchmarks.md)。

</details>

<details>
<summary><strong>儲存庫目錄結構</strong></summary>
<br>

```text
paceline/
├── desktop/                     # Python + sherpa-onnx + sounddevice + tkinter
├── android/                     # 原生 Kotlin（arm64-v8a），res/values*/strings.xml
├── docs/                        # algorithm、benchmarks、roadmap 與多語言 README
├── references/                  # 上游模型與參考資料
├── assets/                      # 應用程式圖示（icon.png, icon.ico）
├── tmp/                         # 本機暫存資料夾（.gitignore 已忽略）
└── .github/workflows/build.yml  # macOS / Windows / Android 三端建置
```

</details>

<details>
<summary><strong>授權條款與鳴謝</strong></summary>
<br>

Copyright 2026 Tong Li (QuietPhoenix). 採用 **Apache License, Version 2.0** 授權，詳見 [LICENSE](../LICENSE)、[NOTICE](../NOTICE) 與 [references/README.md](../references/README.md)。

</details>
