<div align="center">

<a href="https://github.com/ssesweb/paceline">
  <img src="../assets/icon.png" width="56" height="56" alt="PaceLine（语速尺）" />
</a>

<h1>PaceLine</h1>

<p><strong>离线中文实时语速检测工具 —— 覆盖 Mac、PC 与 Android。</strong></p>

<p>100% 本地端侧实时语速反馈。采集 16 kHz 音频，通过 Silero VAD 剔除超过 350 ms 停顿，配合 streaming-zipformer-zh-14M int8 追踪活跃发声速度——零上传、零膨胀。</p>

<p>
  <a href="https://github.com/ssesweb/paceline/actions/workflows/build.yml"><img src="https://github.com/ssesweb/paceline/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
  <a href="https://github.com/ssesweb/paceline/releases/latest"><img src="https://img.shields.io/badge/Version-0.4.0-dfb053?labelColor=151412" alt="Version 0.4.0" /></a>
  <img src="https://img.shields.io/badge/Platform-macOS%20%7C%20Windows%20%7C%20Android-151412?labelColor=dfb053" alt="Platform" />
  <a href="../LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-dfb053?labelColor=151412" alt="Apache-2.0 License" /></a>
</p>

<p>
  <a href="../README.md">English</a> · <strong>简体中文</strong> · <a href="README_ZH_HANT.md">繁體中文</a> · <a href="README_JA.md">日本語</a>
</p>

</div>

<br>

## 下载

> **发布页**：[GitHub Releases](https://github.com/ssesweb/paceline/releases/latest) · **构建**：[Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) · **规划**：[roadmap.md](roadmap.md)

| 平台 | 直链下载 |
| :--- | :--- |
| **macOS** (`arm64`) | [paceline-macos-arm64.dmg](https://github.com/ssesweb/paceline/releases/latest/download/paceline-macos-arm64.dmg) |
| **Windows** (`x64`) | [paceline-windows-x64-setup.exe](https://github.com/ssesweb/paceline/releases/latest/download/paceline-windows-x64-setup.exe) · [paceline-windows-x64.msi](https://github.com/ssesweb/paceline/releases/latest/download/paceline-windows-x64.msi) |
| **Android** (`arm64-v8a`) | [paceline-android-arm64.apk](https://github.com/ssesweb/paceline/releases/latest/download/paceline-android-arm64.apk) |

<br>

## 快速开始

- **macOS（`arm64`）**：打开 `paceline-macos-arm64.dmg`，将 `PaceLine.app` 拖入「应用程序」。如提示未签名应用，执行 `xattr -dr com.apple.quarantine /Applications/PaceLine.app` 后启动并允许麦克风权限（首次启动自动下载约 25 MB 离线模型）。
- **Windows（`x64`）**：运行 `paceline-windows-x64-setup.exe`（或 `paceline-windows-x64.msi`）安装后启动（首次启动自动下载约 25 MB 离线模型）。
- **Android（`arm64-v8a`）**：安装 `paceline-android-arm64.apk`（壳模分离签名版，首次启动通过直连/镜像自动下载约 25 MB 离线模型）并授权麦克风权限。

桌面端源码运行（首次启动自动缓存约 25 MB 量化模型；界面自动匹配系统语言 `en` / `zh` / `zh-Hant` / `ja`）：

```bash
cd desktop && pip install -r requirements.txt
python3 paceline_desktop.py               # 置顶小窗
python3 paceline_desktop.py --cli --lang zh
```

<details>
<summary><strong>算法与实测标定参数</strong></summary>
<br>

管线：`16 kHz mono PCM (32 ms)` -> `Silero VAD (threshold=0.5, min_silence=0.35 s)` -> `sherpa-onnx streaming-zipformer-zh-14M int8` -> 活跃发声 EMA + 辅显句均速 `R_seg`。

- **主告警（`R_inst`）**：活跃发声时间衰减 EMA，`τ = 2.0 s`，预热下限 `W_min = 1.0 s`。
- **滞回与防抖**：`R_inst > limit + 15` 连续 `2` 帧 `180 ms`（`360 ms`）进入红灯告警，`R_inst <= limit` 立即恢复，提示音/震动冷却 `2.5 s`。
- **辅助读数（`R_seg`）**：静音 `>= 350 ms` 清零，仅在 `chars >= 4` 且 `active >= 1.0 s` 时显示，不触发告警。

完整规范：[algorithm.md](algorithm.md)。

</details>

<details>
<summary><strong>模型选型与参数扫描实测摘要</strong></summary>
<br>

| 指标 | Rolling 4.5 s（旧基线） | EMA `τ = 2.0 s`（`Δ = +15, deb = 2`） |
| :--- | ---: | ---: |
| 模型体积（`zh-14M int8`） | 24.8 MB | **24.8 MB**（中文 MAPE `4.1%`，RTF `0.0215`） |
| 快段捕获率（`limit = 250`） | 71.4% | **78.6%** |
| 捕获延迟 | 2.14 s | **1.62 s** |
| 正常段误报 | 0 | **0** |

完整对比表（含 DSP、双语 Zipformer 与 `SenseVoiceSmall` 基准）：[benchmarks.md](benchmarks.md)。

</details>

<details>
<summary><strong>仓库目录结构</strong></summary>
<br>

```text
paceline/
├── desktop/                     # Python + sherpa-onnx + sounddevice + tkinter
├── android/                     # 原生 Kotlin（arm64-v8a），res/values*/strings.xml
├── docs/                        # algorithm、benchmarks、roadmap 与多语言 README
├── references/                  # 上游模型与参考资料
├── assets/                      # 应用图标（icon.png, icon.ico）
├── tmp/                         # 本地临时目录（.gitignore 已忽略）
└── .github/workflows/build.yml  # macOS / Windows / Android 三端构建
```

</details>

<details>
<summary><strong>许可协议与鸣谢</strong></summary>
<br>

Copyright 2026 Tong Li (QuietPhoenix). 基于 **Apache License, Version 2.0** 开源，详见 [LICENSE](../LICENSE)、[NOTICE](../NOTICE) 与 [references/README.md](../references/README.md)。

</details>
