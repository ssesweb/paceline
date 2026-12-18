# Speaking-Rate Smoothing Algorithm

PaceLine uses a single unified streaming pipeline across macOS, Windows, and Android:

```text
16 kHz mono PCM (32 ms / 512 samples)
  -> Silero VAD (threshold=0.5, min_silence=0.35 s, min_speech=0.15 s)
  -> sherpa-onnx streaming-zipformer-zh-14M int8 (greedy_search)
  -> Active-speech EMA (R_inst) + hysteresis alert + auxiliary phrase mean (R_seg)
```

## Active-Speech EMA (`R_inst`, primary alert)

Only active-speech frames (`speaking == true`) advance the estimator; pauses longer than `350 ms` are skipped so breathing or thinking gaps do not artificially drag down speaking rate:

```text
decay = exp(-dt / tau)
S     = S * decay + d_chars
W     = W * decay + dt
R_inst = (S / W) * 60    if W >= W_min else 0
```

Verified winning parameters:
- `tau = 2.0 s`
- `W_min = 1.0 s`

## Alert Hysteresis & Cooldown

Evaluated every UI tick (`180 ms`):
- Enter alert (red): `R_inst > limit + 15` for `2` consecutive ticks (`360 ms`).
- Clear alert: `R_inst <= limit`.
- Amber caution: `limit < R_inst <= limit + 15` (or first tick above `limit + 15`).
- Sound / vibration cooldown debounce: `2.5 s`.

## Auxiliary Phrase Mean (`R_seg`, display only)

Accumulates characters (`seg_chars`) and active duration (`seg_active_s`) within the current utterance:
- Resets to zero after `>= 350 ms` of continuous silence.
- Displayed only when `seg_chars >= 4` and `seg_active_s >= 1.0 s`.
- Never triggers sound or vibration alerts.
