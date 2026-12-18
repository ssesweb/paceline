# References

Key upstream components and comparative references used while designing PaceLine:

## Speech Runtime & Models
- **k2-fsa / sherpa-onnx** (Apache-2.0): Cross-platform ONNX streaming speech runtime and Android AAR (`v2.0.4`).
  - `silero_vad.onnx` (~0.6 MB, Silero VAD, MIT)
  - `sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23` int8 (~24.8 MB quantized encoder/decoder/joiner + `tokens.txt`)
  - `SenseVoiceSmall` int8 (used strictly as offline reference baseline during benchmarking)

## Speaking-Rate & DSP References
- **de Jong & Wempe (2009)**: Praat script method for acoustic syllable-nuclei speech rate estimation (benchmarked as Method A baseline).
- **WordPace**: Reference concept for lightweight, real-time speaking-rate coaching and visual pacing feedback.

## Future Platform Notes
- **HarmonyOS Core Speech Kit**: System-level streaming speech recognition API planned for evaluation on HarmonyOS NEXT to minimize app bundle footprint alongside optional `sherpa-onnx` integration.
