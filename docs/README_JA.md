<p align="center">
  <img src="../assets/icon.png" width="64" height="64" alt="PaceLine（語速尺）" />
</p>

# PaceLine（語速尺）

macOS・Windows・Android 対応の軽量オフライン中国語話速モニター。

[English](../README.md) · [简体中文](README_ZH.md) · [繁體中文](README_ZH_HANT.md) · **日本語** · [ビルド成果物](https://github.com/ssesweb/paceline/actions/workflows/build.yml)

## クイックスタート

[GitHub Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) から最新成果物を取得します：

- **macOS（`arm64`）**：`paceline-macos-arm64.zip` を展開し、未署名警告時は `xattr -dr com.apple.quarantine paceline.app` を実行して起動します。
- **Windows（`x64`）**：`paceline-windows-x64.zip` を展開し `paceline.exe` を起動します。
- **Android（`arm64-v8a`）**：`paceline-zh14m-debug.apk`（モデル同梱）をインストールします。

デスクトップ版は初回起動時に約 25 MB の量子化モデルをキャッシュします。UI はシステム言語（`en` / `zh` / `zh-Hant` / `ja`）に追従します。

## 仕組みと文書

`16 kHz PCM` -> `Silero VAD`（`> 350 ms` 無音除外）-> `sherpa-onnx streaming-zipformer-zh-14M int8` -> 発話時 EMA（`τ = 2.0 s` / `W_min = 1.0 s`、`limit + 15` が `360 ms` 継続で警告、`<= limit` で解除）+ 文平均 `R_seg`。

- [algorithm.md](algorithm.md) — 平滑式・ヒステリシス・`R_seg` 仕様
- [benchmarks.md](benchmarks.md) — 実測モデル比較・パラメータ探索
- [roadmap.md](roadmap.md) — HarmonyOS 評価・今後の予定
- [references/README.md](../references/README.md) — 上流モデル・参考資料

## 構成

- `desktop/` — Python + `sherpa-onnx` + `sounddevice` + `tkinter`
- `android/` — Kotlin（`arm64-v8a`）、4 言語 `res/values*/strings.xml`
- `docs/`・`references/`・`assets/`・`tmp/`（Git 管理外）
- `.github/workflows/build.yml` — 3 プラットフォーム自動ビルド

## ライセンス

Copyright 2026 Tong Li (QuietPhoenix). [Apache-2.0](../LICENSE)（[NOTICE](../NOTICE)）。
