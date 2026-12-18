<div align="center">

<a href="https://github.com/ssesweb/paceline">
  <img src="../assets/icon.png" width="84" height="84" alt="PaceLine（语速尺）" />
</a>

<h1>PaceLine（语速尺）</h1>

<p><strong>轻量、离线、低延迟的跨端实时中文语速检测工具，支持 macOS、Windows 与 Android。</strong></p>

<p>
  <a href="https://github.com/ssesweb/paceline/actions/workflows/build.yml"><img src="https://github.com/ssesweb/paceline/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" alt="License: Apache-2.0" /></a>
  <img src="https://img.shields.io/badge/Platforms-macOS%20%7C%20Windows%20%7C%20Android-lightgrey.svg" alt="Platforms" />
</p>

<p>
  <a href="../README.md">English</a> · <strong>简体中文</strong> · <a href="README_ZH_HANT.md">繁體中文</a> · <a href="README_JA.md">日本語</a>
</p>

</div>

处理管线：`16 kHz PCM` -> `Silero VAD`（剔除 `> 350 ms` 停顿）-> `sherpa-onnx streaming-zipformer-zh-14M int8` -> **活跃发声 EMA 平滑告警 + 本句均速辅助显示**。

## 核心特性

- **100% 离线、零数据上传**：音频采集、VAD 与流式识别全部在本地端侧完成。
- **极小包体**：桌面端不内置模型，首次启动自动拉取约 25 MB 量化模型至用户缓存目录；Android 端内置离线模型，开箱即用。
- **实测标定抗误报**：活跃发声时间衰减 EMA（`τ = 2.0 s`、`W_min = 1.0 s`），配合滞回防抖（超过 `limit + 15 字/分` 连续 `2` 帧 `180 ms` = `360 ms` 告警，`<= limit` 恢复，冷却 `2.5 s`）。详见 [algorithm.md](algorithm.md) 与 [benchmarks.md](benchmarks.md)。
- **内置多语言界面**：零额外依赖支持简体中文、繁體中文、English、日本語（桌面端自动匹配系统语言或 `--lang` 指定，Android 随系统语言切换）。

## 快速开始

从 [GitHub Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) 下载最新构建产物：

### macOS（优先，`arm64`）

1. 解压 `paceline-macos-arm64.zip`。
2. 如提示未签名应用，执行：

```bash
xattr -dr com.apple.quarantine paceline.app
```

3. 打开 `paceline.app` 并允许麦克风权限，首次运行自动缓存约 25 MB 模型。

源码直跑：

```bash
cd desktop
pip install -r requirements.txt
python3 paceline_desktop.py
python3 paceline_desktop.py --cli --lang zh
```

### Windows（`x64`）

解压 `paceline-windows-x64.zip` 并运行 `paceline.exe`。

### Android（`arm64-v8a`）

安装 `paceline-zh14m-debug.apk`（内置模型，离线直用）并授权麦克风权限。

## 算法与实测摘要

完整数据见 [benchmarks.md](benchmarks.md)：

| 指标 | Rolling 4.5 s（旧基线） | EMA `τ = 2.0 s`（`Δ = 15, deb = 2`） |
| --- | ---: | ---: |
| 模型体积（`zh-14M int8`） | 24.8 MB | **24.8 MB** |
| 快段捕获率（`limit = 250`） | 71.4% | **78.6%** |
| 捕获延迟 | 2.14 s | **1.62 s** |
| 正常段误报 | 0 | **0** |

辅助读数 `R_seg` 在静音 `>= 350 ms` 时清零，仅在 `chars >= 4` 且 `active >= 1.0 s` 时显示，不触发提示音或震动。

## 目录结构

```text
paceline/
├── desktop/                     # 桌面端（Python + sherpa-onnx + sounddevice + tkinter）
│   ├── requirements.txt
│   └── paceline_desktop.py
├── android/                     # 原生 Kotlin Android 端（arm64-v8a）
│   └── app/src/main/
│       ├── java/top/quietphoenix/yusuchi/MainActivity.kt
│       └── res/values{,-zh-rCN,-zh-rTW,-ja}/strings.xml
├── docs/                        # 技术文档与多语言 README
│   ├── algorithm.md
│   ├── benchmarks.md
│   ├── roadmap.md
│   ├── README_ZH.md
│   ├── README_ZH_HANT.md
│   └── README_JA.md
├── references/                  # 上游模型与对比参考
│   └── README.md
├── assets/                      # 应用图标（icon.png, icon.ico）
├── tmp/                         # 本地临时目录（已忽略提交）
│   └── .gitkeep
├── .github/workflows/build.yml  # macOS / Windows / Android 三端构建
├── LICENSE
└── NOTICE
```

后续规划（含鸿蒙 Core Speech Kit 评估）见 [roadmap.md](roadmap.md)，上游参考见 [references/README.md](../references/README.md)。

## 许可协议

Copyright 2026 Tong Li (QuietPhoenix). 基于 **Apache License, Version 2.0** 开源，详见 [LICENSE](../LICENSE) 与 [NOTICE](../NOTICE)。
