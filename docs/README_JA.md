<div align="center">

<a href="https://github.com/ssesweb/paceline">
  <img src="../assets/icon.png" width="56" height="56" alt="PaceLine（語速尺）" />
</a>

<h1>PaceLine</h1>

<p><strong>オフライン中国語リアルタイム話速モニター —— Mac・PC・Android 対応。</strong></p>

<p>100% 端末内で完結する軽量な話速フィードバック。16 kHz 音声を Silero VAD（350 ms 超の無音除外）と streaming-zipformer-zh-14M int8 で計測——クラウド送信なし、軽量構成。</p>

<p>
  <a href="https://github.com/ssesweb/paceline/actions/workflows/build.yml"><img src="https://github.com/ssesweb/paceline/actions/workflows/build.yml/badge.svg" alt="Build" /></a>
  <a href="https://github.com/ssesweb/paceline/releases/latest"><img src="https://img.shields.io/badge/Version-0.4.0-dfb053?labelColor=151412" alt="Version 0.4.0" /></a>
  <img src="https://img.shields.io/badge/Platform-macOS%20%7C%20Windows%20%7C%20Android-151412?labelColor=dfb053" alt="Platform" />
  <a href="../LICENSE"><img src="https://img.shields.io/badge/License-Apache--2.0-dfb053?labelColor=151412" alt="Apache-2.0 License" /></a>
</p>

<p>
  <a href="../README.md">English</a> · <a href="README_ZH.md">简体中文</a> · <a href="README_ZH_HANT.md">繁體中文</a> · <strong>日本語</strong>
</p>

</div>

<br>

## ダウンロード

> **リリース**：[GitHub Releases](https://github.com/ssesweb/paceline/releases/latest) · **ビルド**：[Actions](https://github.com/ssesweb/paceline/actions/workflows/build.yml) · **ロードマップ**：[roadmap.md](roadmap.md)

| プラットフォーム | ダウンロード |
| :--- | :--- |
| **macOS** (`arm64`) | [paceline-macos-arm64.dmg](https://github.com/ssesweb/paceline/releases/latest/download/paceline-macos-arm64.dmg) |
| **Windows** (`x64`) | [paceline-windows-x64-setup.exe](https://github.com/ssesweb/paceline/releases/latest/download/paceline-windows-x64-setup.exe) · [paceline-windows-x64.msi](https://github.com/ssesweb/paceline/releases/latest/download/paceline-windows-x64.msi) |
| **Android** (`arm64-v8a`) | [paceline-android-arm64.apk](https://github.com/ssesweb/paceline/releases/latest/download/paceline-android-arm64.apk) |

<br>

## クイックスタート

- **macOS（`arm64`）**：`paceline-macos-arm64.dmg` を開き、`PaceLine.app` を「アプリケーション」へドラッグします。未署名警告が出る場合は `xattr -dr com.apple.quarantine /Applications/PaceLine.app` を実行して起動し、マイク権限を許可してください（初回起動時に約 25 MB のモデルを自動取得）。
- **Windows（`x64`）**：`paceline-windows-x64-setup.exe`（または `paceline-windows-x64.msi`）を実行してインストール後に起動します（初回起動時に約 25 MB のモデルを自動取得）。
- **Android（`arm64-v8a`）**：`paceline-android-arm64.apk`（モデル分離署名版、初回起動時に約 25 MB のモデルを取得）をインストールし、マイク権限を許可してください。

ソースから実行（初回起動時に約 25 MB の量子化モデルをキャッシュ。UI はシステム言語 `en` / `zh` / `zh-Hant` / `ja` に自動追従）：

```bash
cd desktop && pip install -r requirements.txt
python3 paceline_desktop.py               # 最前面ミニ HUD
python3 paceline_desktop.py --cli --lang ja
```

<details>
<summary><strong>アルゴリズムと校正パラメータ</strong></summary>
<br>

パイプライン：`16 kHz mono PCM (32 ms)` -> `Silero VAD (threshold=0.5, min_silence=0.35 s)` -> `sherpa-onnx streaming-zipformer-zh-14M int8` -> 発話時 EMA + 文平均 `R_seg`。

- **主警告（`R_inst`）**：発話時時間減衰 EMA、`τ = 2.0 s`、下限 `W_min = 1.0 s`。
- **ヒステリシス・冷却**：`R_inst > limit + 15` が `180 ms` × `2` フレーム（`360 ms`）継続で警告、`R_inst <= limit` で解除、クールダウン `2.5 s`。
- **補助表示（`R_seg`）**：`>= 350 ms` 無音でリセット、`chars >= 4` かつ `active >= 1.0 s` 時のみ表示（警告なし）。

詳細仕様：[algorithm.md](algorithm.md)。

</details>

<details>
<summary><strong>モデル・パラメータ探索ベンチマーク概要</strong></summary>
<br>

| 指標 | Rolling 4.5 s（従来基準） | EMA `τ = 2.0 s`（`Δ = +15, deb = 2`） |
| :--- | ---: | ---: |
| モデルサイズ（`zh-14M int8`） | 24.8 MB | **24.8 MB**（中国語 MAPE `4.1%`、RTF `0.0215`） |
| 速い区間の検出率（`limit = 250`） | 71.4% | **78.6%** |
| 検出遅延 | 2.14 s | **1.62 s** |
| 誤警報 | 0 | **0** |

完全な比較表：[benchmarks.md](benchmarks.md)。

</details>

<details>
<summary><strong>リポジトリ構成</strong></summary>
<br>

```text
paceline/
├── desktop/                     # Python + sherpa-onnx + sounddevice + tkinter
├── android/                     # Kotlin（arm64-v8a）、res/values*/strings.xml
├── docs/                        # algorithm、benchmarks、roadmap、多言語 README
├── references/                  # 上流ランタイム・参考資料
├── assets/                      # アプリアイコン（icon.png, icon.ico）
├── tmp/                         # ローカル作業用（.gitignore で除外）
└── .github/workflows/build.yml  # macOS・Windows・Android 自動ビルド
```

</details>

<details>
<summary><strong>ライセンスと謝辞</strong></summary>
<br>

Copyright 2026 Tong Li (QuietPhoenix). **Apache License, Version 2.0** の下で公開されています（[LICENSE](../LICENSE) / [NOTICE](../NOTICE) / [references/README.md](../references/README.md)）。

</details>
