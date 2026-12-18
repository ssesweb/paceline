<p align="center">
  <img src="../assets/icon.png" width="64" height="64" alt="PaceLine（语速尺）" />
</p>

# PaceLine（语速尺）

离线、低延迟的跨端实时中文语速检测工具，支持 macOS、Windows 与 Android。

[English](../README.md) · **简体中文** · [繁體中文](README_ZH_HANT.md) · [日本語](README_JA.md) · [构建产物](https://github.com/ssesweb/paceline/actions/workflows/build.yml)

## 快速开始

从 [GitHub Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) 下载最新产物：

- **macOS（`arm64`）**：解压 `paceline-macos-arm64.zip`，如遇未签名提示执行 `xattr -dr com.apple.quarantine paceline.app` 后打开。
- **Windows（`x64`）**：解压 `paceline-windows-x64.zip` 并运行 `paceline.exe`。
- **Android（`arm64-v8a`）**：安装 `paceline-zh14m-debug.apk`（内置离线模型）。

源码运行：

```bash
cd desktop && pip install -r requirements.txt
python3 paceline_desktop.py               # 置顶小窗
python3 paceline_desktop.py --cli --lang zh
```

桌面端首次启动自动缓存约 25 MB 量化模型；界面随系统语言切换（`en` / `zh` / `zh-Hant` / `ja`）。

## 原理与文档

`16 kHz PCM` -> `Silero VAD`（剔除 `> 350 ms` 停顿）-> `sherpa-onnx streaming-zipformer-zh-14M int8` -> 活跃发声 EMA（`τ = 2.0 s`、`W_min = 1.0 s`，超过 `limit + 15` 连续 `360 ms` 告警，`<= limit` 恢复）+ 辅显句均速 `R_seg`。

- [algorithm.md](algorithm.md) — 平滑公式、滞回防抖与 `R_seg` 规则
- [benchmarks.md](benchmarks.md) — 实录模型对比与参数扫描数据
- [roadmap.md](roadmap.md) — 鸿蒙方案评估与后续计划
- [references/README.md](../references/README.md) — 上游模型与参考资料

## 目录

- `desktop/` — Python + `sherpa-onnx` + `sounddevice` + `tkinter`
- `android/` — 原生 Kotlin（`arm64-v8a`），四语言 `res/values*/strings.xml`
- `docs/`、`references/`、`assets/`、`tmp/`（`.gitignore` 已忽略）
- `.github/workflows/build.yml` — 三端自动构建

## 许可协议

Copyright 2026 Tong Li (QuietPhoenix). 基于 [Apache-2.0](../LICENSE) 开源（[NOTICE](../NOTICE)）。
