<div align="center">

<a href="https://github.com/ssesweb/paceline">
  <img src="../assets/icon.png" width="84" height="84" alt="PaceLine（語速尺）" />
</a>

<h1>PaceLine（語速尺）</h1>

<p><strong>macOS・Windows・Android 対応の軽量オフライン中国語話速モニター。</strong></p>

<p>
  <a href="https://github.com/ssesweb/paceline/actions/workflows/build.yml"><img src="https://github.com/ssesweb/paceline/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
  <a href="../LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-blue.svg" alt="License: Apache-2.0" /></a>
  <img src="https://img.shields.io/badge/Platforms-macOS%20%7C%20Windows%20%7C%20Android-lightgrey.svg" alt="Platforms" />
</p>

<p>
  <a href="../README.md">English</a> · <a href="README_ZH.md">简体中文</a> · <a href="README_ZH_HANT.md">繁體中文</a> · <strong>日本語</strong>
</p>

</div>

パイプライン：`16 kHz PCM` -> `Silero VAD`（`> 350 ms` の無音を除外）-> `sherpa-onnx streaming-zipformer-zh-14M int8` -> **発話時 EMA 平滑アラート + 文平均表示**。

## 主な機能

- **完全オフライン**：音声取得・VAD・ストリーミング認識はすべて端末内で完結します。
- **軽量パッケージ**：デスクトップ版は初回起動時に約 25 MB の量子化モデルをキャッシュし、Android 版は APK にモデルを同梱します。
- **実測校正済みアルゴリズム**：`EMA τ = 2.0 s` / `W_min = 1.0 s`、ヒステリシス（`limit + 15 字/分` が `2` フレーム連続 `360 ms` で警告、`<= limit` で解除、クールダウン `2.5 s`）。詳細は [algorithm.md](algorithm.md)・[benchmarks.md](benchmarks.md) を参照してください。
- **多言語 UI**：追加依存なしで English / 简体中文 / 繁體中文 / 日本語 に対応（デスクトップ版は `--lang` 指定可、Android 版はシステム言語に自動追従）。

## クイックスタート

[GitHub Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) から最新成果物を取得してください：

- **macOS（優先・`arm64`）**：`paceline-macos-arm64.zip` を展開し、未署名警告が出る場合は `xattr -dr com.apple.quarantine paceline.app` を実行してください。
- **Windows（`x64`）**：`paceline-windows-x64.zip` を展開し `paceline.exe` を起動します。
- **Android（`arm64-v8a`）**：`paceline-zh14m-debug.apk` をインストールし、マイク権限を許可してください。

## ディレクトリ構成

```text
paceline/
├── desktop/                     # Python + sherpa-onnx + sounddevice + tkinter
│   ├── requirements.txt
│   └── paceline_desktop.py
├── android/                     # ネイティブ Kotlin Android（arm64-v8a）
│   └── app/src/main/
│       ├── java/top/quietphoenix/yusuchi/MainActivity.kt
│       └── res/values{,-zh-rCN,-zh-rTW,-ja}/strings.xml
├── docs/                        # 技術文書・多言語 README
│   ├── algorithm.md
│   ├── benchmarks.md
│   ├── roadmap.md
│   ├── README_ZH.md
│   ├── README_ZH_HANT.md
│   └── README_JA.md
├── references/                  # 上流モデル・参考資料
│   └── README.md
├── assets/                      # アプリアイコン（icon.png, icon.ico）
├── tmp/                         # ローカル作業用（Git 管理外）
│   └── .gitkeep
├── .github/workflows/build.yml  # 3 プラットフォーム自動ビルド
├── LICENSE
└── NOTICE
```

## ライセンス

Copyright 2026 Tong Li (QuietPhoenix). **Apache License, Version 2.0** の下で公開されています（[LICENSE](../LICENSE) / [NOTICE](../NOTICE)）。
