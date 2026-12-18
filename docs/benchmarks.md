# Real-Audio Benchmarks

All measurements were collected offline on real 16 kHz mono speech excerpts using single-thread x86 CPU execution.

## 1. Model Selection (6 clips, 219.8 s)

| Approach | Disk Size | Avg RTF | Peak RAM | ZH MAPE | EN MAPE |
| --- | ---: | ---: | ---: | ---: | ---: |
| DSP syllable nuclei (de Jong & Wempe style) | 0.0 MB | 0.0014 | 82.0 MB | 9.0% | 9.7% (syllables) |
| **Silero VAD + streaming-zipformer-zh-14M int8** | **24.8 MB** | **0.0215** | **153.8 MB** | **4.1%** | N/A |
| Silero VAD + streaming bilingual Zipformer int8 | 189.7 MB | 0.0911 | 353.9 MB | 30.7% | 47.1% (words) |
| Silero VAD + SenseVoiceSmall int8 (reference) | 229.1 MB | 0.0721 | 452.6 MB | reference | reference |

Selection rationale: `streaming-zipformer-zh-14M int8` gives the best accuracy-to-size ratio for Chinese speaking rate (`4.1%` MAPE at `24.8 MB` and `0.0215` RTF).

## 2. Smoothing Parameter Sweep (6 Mandarin dialogue/debate clips, 279.8 s, 42 segments)

Evaluation threshold: `limit = 250 字/分`.

| Algorithm | Burst Catch | Catch Latency | Bleed | MAE | False Alarms |
| --- | ---: | ---: | ---: | ---: | ---: |
| Rolling 4.5 s (baseline, `Δ = 20, deb = 2`) | 71.4% | 2.14 s | 73.2 字/分 | 83.1 | 0 |
| EMA `τ = 1.0 s` (`Δ = 20, deb = 2`) | 85.7% | 1.53 s | 89.2 字/分 | — | 1 |
| EMA `τ = 1.5 s` (`Δ = 20, deb = 2`) | 78.6% | 1.74 s | 80.3 字/分 | — | 1 |
| **EMA `τ = 2.0 s` (`W_min = 1.0 s, Δ = 15, deb = 2`)** | **78.6%** | **1.62 s** | **75.6 字/分** | **83.1** | **0** |
| Segment mean `R_seg` (auxiliary display only) | 35.7% | 0.28 s | 54.9 字/分 | — | 0 |

Result: `EMA τ = 2.0 s / W_min = 1.0 s / Δ = +15 / debounce = 2` improves burst catch (`+7.2 pp`) and cuts latency (`-0.52 s`) over the 4.5 s rolling window with zero false alarms.
