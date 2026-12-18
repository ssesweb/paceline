# 语速尺 (Yusuchi)

极简、离线、低延迟的跨端实时中文语速检测工具，支持 **macOS（优先）、Windows 与 Android**。

核心管线：`16 kHz PCM` → `Silero VAD`（剔除 `>350 ms` 停顿）→ `sherpa-onnx streaming-zipformer-zh-14M int8` → **时间衰减 EMA 平滑告警 + 句均语速辅助显示**。

## 核心特性

- **极小包体、零 Electron 膨胀**：桌面端首次启动自动拉取约 25 MB 量化模型至用户缓存目录，主程序轻量精简，精度无损。
- **实测标定抗误报算法**（基于 6 段 279.8s 真实中文对话/辩论/专访回放）：
  - **主告警 (`R_inst`)**：活跃发声时间衰减 EMA，`τ = 2.0 s`，预热下限 `W_min = 1.0 s`。
  - **滞回与防抖**：超过 `limit + 15 字/分` 连续 `2` 个 UI tick（`360 ms`）触发红灯/提示，回落至 `R_inst ≤ limit` 立即恢复；告警冷却 `2.5 s`。
  - **辅助读数 (`R_seg`)**：≥350 ms 静音自动清零，仅在 `chars ≥ 4` 且 `active ≥ 1.0 s` 时显示本句均速，不触发误震。
- **功能优先**：常驻顶置小窗 / 暗色单屏，提供 `舒缓 180` / `正常 220` / `讲解 260` 三档预设与实时识别文本预览，用于直观校验识别准确度。

## 基准实测数据

### 模型选型对比（6 段 16kHz 中英文实录，单线程 CPU）

| 方案 | 磁盘体积 | 平均 RTF | 中文 MAPE | 英文 MAPE |
| --- | ---: | ---: | ---: | ---: |
| DSP 音节核 | 0.0 MB | 0.0014 | 9.0% | 9.7%（音节） |
| **VAD + zh-14M int8** | **24.8 MB** | **0.0215** | **4.1%** | 失效 |
| VAD + 双语 Zipformer int8 | 189.7 MB | 0.0911 | 30.7% | 47.1%（词） |
| VAD + SenseVoiceSmall int8 | 229.1 MB | 0.0721 | 基准 | 基准 |

### 平滑参数扫描（limit = 250 字/分，真实对话/辩论/专访集）

| 算法 | 快段捕获率 | 捕获延迟 | 跨句污染 | 正常段误报 |
| --- | ---: | ---: | ---: | ---: |
| Rolling 4.5s（旧基线） | 71.4% | 2.14 s | 73.2 字/分 | 0 |
| EMA τ=1.5s (Δ=20, deb=2) | 78.6% | 1.74 s | 80.3 字/分 | 1 |
| **EMA τ=2.0s (Δ=15, deb=2)** | **78.6%** | **1.62 s** | **75.6 字/分** | **0** |
| 纯句均值 R_seg | 35.7% | 0.28 s | 54.9 字/分 | 0 |

## 使用与构建

下载对应平台的 GitHub Actions 构建产物（Artifacts）：

- **macOS（`arm64` 优先）**：解压 `yusuchi-macos-arm64.zip`，首次运行若提示未签名执行 `xattr -dr com.apple.quarantine yusuchi.app` 后打开并允许麦克风权限。源码直跑：`cd desktop && pip install -r requirements.txt && python3 yusuchi_desktop.py`（加 `--cli` 可纯终端运行）。
- **Windows（`x64`）**：解压 `yusuchi-windows-x64.zip` 运行 `yusuchi.exe`，首次启动自动缓存模型。
- **Android（`arm64-v8a`）**：安装 `yusuchi-zh14m-debug.apk`（内置离线模型，开箱即用）。

## 目录结构

- `desktop/` — 跨端轻量桌面客户端（Python + `sherpa-onnx` + `sounddevice` + `tkinter`）
- `android/` — 原生 Kotlin Android 端（`Silero VAD` + `zh-14M int8`）
- `assets/` — 统一应用图标（`icon.png` / `icon.ico`）
- `.github/workflows/build.yml` — Android / macOS / Windows 三端自动构建

## License

Copyright 2026 Tong Li (QuietPhoenix). Licensed under the **Apache License, Version 2.0**. See [LICENSE](LICENSE) and [NOTICE](NOTICE).
