#!/usr/bin/env python3
"""PaceLine (语速尺) - Ultra-lightweight cross-platform speaking-rate monitor.

Pipeline:
  16 kHz mono PCM (32ms frames)
  -> Silero VAD (threshold=0.5, min_silence=0.35s)
  -> sherpa-onnx streaming-zipformer-zh-14M int8
  -> Empirically calibrated active-speech EMA (tau=2.0s, W_min=1.0s)
     Alert hysteresis: > limit + 15 for 2 consecutive 180ms ticks (360ms), clear <= limit
     Auxiliary R_seg: phrase mean reset on >=350ms silence (chars >= 4 and active >= 1.0s)

Copyright 2026 Tong Li (QuietPhoenix)
Licensed under the Apache License, Version 2.0.
"""

from __future__ import annotations

import argparse
import locale
import math
import os
import platform
import queue
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import threading
import time
import urllib.request
from pathlib import Path
from typing import Callable

import numpy as np

SAMPLE_RATE = 16000
VAD_WINDOW = 512  # 32 ms
FRAME_S = VAD_WINDOW / SAMPLE_RATE
UI_TICK_S = 0.180

# Empirically calibrated parameters (6-clip real Mandarin dialogue/debate sweep)
EMA_TAU_S = 2.0
EMA_W_MIN_S = 1.0
HYST_DELTA_CPM = 15
DEBOUNCE_TICKS = 2
ALERT_COOLDOWN_S = 2.5
SILENCE_RESET_S = 0.35

MIN_LIMIT = 120
MAX_LIMIT = 340
DEFAULT_LIMIT = 220

ZH_RE = re.compile(r"[\u4e00-\u9fff]")

RELEASE_BASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"
VAD_FILENAME = "silero_vad.onnx"
ZH14M_ARCHIVE = "sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23.tar.bz2"
ZH14M_FOLDER = "sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23"
REQUIRED_FILES = [
    "silero_vad.onnx",
    "encoder-epoch-99-avg-1.int8.onnx",
    "decoder-epoch-99-avg-1.int8.onnx",
    "joiner-epoch-99-avg-1.int8.onnx",
    "tokens.txt",
]

I18N: dict[str, dict[str, str]] = {
    "en": {
        "title": "PaceLine",
        "init_prep": "Preparing offline models…",
        "dl_vad": "First run: downloading Silero VAD (0.6 MB)…",
        "dl_zh14m": "First run: downloading zh-14M int8 (~25 MB)…",
        "dl_pct": "Downloading offline models… {pct}%",
        "extracting": "Extracting offline models…",
        "model_ready": "Models ready (cached)",
        "ready": "Ready · local offline",
        "rate_sub": "CPM (EMA τ=2.0s · drops >350ms pauses)",
        "seg_fmt": "Phrase avg: {seg}  ·  {vad}",
        "seg_unit": "{n} CPM",
        "vad_spk": "Speaking",
        "vad_sil": "Silence",
        "tx_hint": "Click Start and begin speaking.",
        "limit_fmt": "Limit: {v} CPM",
        "preset_calm": "Calm 180",
        "preset_normal": "Normal 220",
        "preset_explain": "Present 260",
        "opt_sound": "Sound alert",
        "opt_top": "Always on top",
        "btn_loading": "Loading…",
        "btn_start": "Start",
        "btn_stop": "Stop",
        "stopped": "Stopped",
        "listening": "Listening…",
        "sampling": "Sampling…",
        "waiting": "Waiting for speech",
        "comfort": "Comfortable",
        "fast": "Fast · breathe",
        "alert": "Too fast · slow down",
        "err_fmt": "Error: {err}",
        "init_fail": "Init failed: {err}",
        "cli_desc": "PaceLine offline real-time Chinese speaking-rate monitor",
        "cli_started": "PaceLine CLI started. Press Ctrl+C to stop.",
        "cli_line": "[{tag:5s}] {vad} EMA={r:3d} CPM | seg={seg:>3s} | {snippet}",
    },
    "zh": {
        "title": "PaceLine · 语速尺",
        "init_prep": "准备初始化离线模型…",
        "dl_vad": "首次运行：下载 Silero VAD (0.6 MB)…",
        "dl_zh14m": "首次运行：下载 zh-14M int8 模型包 (~25 MB)…",
        "dl_pct": "下载离线模型中… {pct}%",
        "extracting": "正在解压离线模型…",
        "model_ready": "模型已就绪（本地缓存）",
        "ready": "就绪 · 本地离线",
        "rate_sub": "字/分（EMA τ=2.0s · 剔除 >350ms 停顿）",
        "seg_fmt": "本句均速：{seg}  ·  {vad}",
        "seg_unit": "{n} 字/分",
        "vad_spk": "发声",
        "vad_sil": "静音",
        "tx_hint": "点击「开始」后开口说话即可。",
        "limit_fmt": "上限: {v} 字/分",
        "preset_calm": "舒缓 180",
        "preset_normal": "正常 220",
        "preset_explain": "讲解 260",
        "opt_sound": "超速提示音",
        "opt_top": "窗口置顶",
        "btn_loading": "加载模型中…",
        "btn_start": "开始检测",
        "btn_stop": "停止检测",
        "stopped": "已停止",
        "listening": "监听中…",
        "sampling": "采样计算中…",
        "waiting": "等待开口",
        "comfort": "节奏舒适",
        "fast": "偏快 · 注意换气",
        "alert": "过快 · 建议放慢",
        "err_fmt": "错误: {err}",
        "init_fail": "初始化失败: {err}",
        "cli_desc": "PaceLine (语速尺) 跨端离线语速检测",
        "cli_started": "PaceLine (语速尺) CLI 已启动，按 Ctrl+C 停止。",
        "cli_line": "[{tag:5s}] {vad} EMA={r:3d} 字/分 | 本句={seg:>3s} | {snippet}",
    },
    "zh-Hant": {
        "title": "PaceLine · 語速尺",
        "init_prep": "準備初始化離線模型…",
        "dl_vad": "首次執行：下載 Silero VAD (0.6 MB)…",
        "dl_zh14m": "首次執行：下載 zh-14M int8 模型包 (~25 MB)…",
        "dl_pct": "下載離線模型中… {pct}%",
        "extracting": "正在解壓離線模型…",
        "model_ready": "模型已就緒（本機快取）",
        "ready": "就緒 · 本機離線",
        "rate_sub": "字/分（EMA τ=2.0s · 排除 >350ms 停頓）",
        "seg_fmt": "本句均速：{seg}  ·  {vad}",
        "seg_unit": "{n} 字/分",
        "vad_spk": "發聲",
        "vad_sil": "靜音",
        "tx_hint": "點擊「開始偵測」後開口說話即可。",
        "limit_fmt": "上限: {v} 字/分",
        "preset_calm": "舒緩 180",
        "preset_normal": "正常 220",
        "preset_explain": "講解 260",
        "opt_sound": "超速提示音",
        "opt_top": "視窗置頂",
        "btn_loading": "載入模型中…",
        "btn_start": "開始偵測",
        "btn_stop": "停止偵測",
        "stopped": "已停止",
        "listening": "監聽中…",
        "sampling": "取樣計算中…",
        "waiting": "等待開口",
        "comfort": "節奏舒適",
        "fast": "偏快 · 注意換氣",
        "alert": "過快 · 建議放慢",
        "err_fmt": "錯誤: {err}",
        "init_fail": "初始化失敗: {err}",
        "cli_desc": "PaceLine (語速尺) 跨端離線語速偵測",
        "cli_started": "PaceLine (語速尺) CLI 已啟動，按 Ctrl+C 停止。",
        "cli_line": "[{tag:5s}] {vad} EMA={r:3d} 字/分 | 本句={seg:>3s} | {snippet}",
    },
    "ja": {
        "title": "PaceLine · 語速尺",
        "init_prep": "オフラインモデルを準備中…",
        "dl_vad": "初回起動: Silero VAD をダウンロード中 (0.6 MB)…",
        "dl_zh14m": "初回起動: zh-14M int8 をダウンロード中 (~25 MB)…",
        "dl_pct": "モデルをダウンロード中… {pct}%",
        "extracting": "モデルを展開中…",
        "model_ready": "モデル準備完了（キャッシュ済）",
        "ready": "準備完了 · オフライン",
        "rate_sub": "字/分（EMA τ=2.0s · >350ms 無音除外）",
        "seg_fmt": "文平均: {seg}  ·  {vad}",
        "seg_unit": "{n} 字/分",
        "vad_spk": "発話",
        "vad_sil": "無音",
        "tx_hint": "「開始」を押して話してください。",
        "limit_fmt": "上限: {v} 字/分",
        "preset_calm": "緩やか 180",
        "preset_normal": "標準 220",
        "preset_explain": "解説 260",
        "opt_sound": "通知音",
        "opt_top": "常に手前",
        "btn_loading": "読込中…",
        "btn_start": "開始",
        "btn_stop": "停止",
        "stopped": "停止",
        "listening": "計測中…",
        "sampling": "計算中…",
        "waiting": "発話待機",
        "comfort": "快適",
        "fast": "やや速い",
        "alert": "速すぎます",
        "err_fmt": "エラー: {err}",
        "init_fail": "初期化失敗: {err}",
        "cli_desc": "PaceLine オフライン中国語話速モニター",
        "cli_started": "PaceLine CLI を開始しました。Ctrl+C で終了します。",
        "cli_line": "[{tag:5s}] {vad} EMA={r:3d} 字/分 | 文平均={seg:>3s} | {snippet}",
    },
}


def detect_lang(override: str | None = None) -> str:
    if override:
        low = override.lower().replace("_", "-")
        if low in ("zh-hant", "zh-tw", "zh-hk", "zh-mo"):
            return "zh-Hant"
        if low.startswith("zh"):
            return "zh"
        if low.startswith("ja"):
            return "ja"
        return "en"
    raw = os.environ.get("LC_ALL") or os.environ.get("LANG") or ""
    if not raw:
        try:
            raw = locale.getlocale()[0] or ""
        except Exception:
            raw = ""
    low = raw.lower().replace("_", "-")
    if any(k in low for k in ("zh-tw", "zh-hk", "zh-mo", "hant")):
        return "zh-Hant"
    if low.startswith("zh"):
        return "zh"
    if low.startswith("ja"):
        return "ja"
    return "en"


def get_models_dir() -> Path:
    sys_name = platform.system()
    if sys_name == "Darwin":
        base = Path.home() / "Library" / "Application Support" / "paceline" / "models"
    elif sys_name == "Windows":
        local = os.environ.get("LOCALAPPDATA") or str(Path.home() / "AppData" / "Local")
        base = Path(local) / "paceline" / "models"
    else:
        xdg = os.environ.get("XDG_CACHE_HOME") or str(Path.home() / ".cache")
        base = Path(xdg) / "paceline" / "models"
    base.mkdir(parents=True, exist_ok=True)
    return base


def ensure_models(on_status: Callable[[str], None], t: dict[str, str]) -> Path:
    mdir = get_models_dir()
    if all((mdir / f).is_file() for f in REQUIRED_FILES):
        return mdir

    vad_dst = mdir / VAD_FILENAME
    if not vad_dst.is_file():
        on_status(t["dl_vad"])
        urllib.request.urlretrieve(f"{RELEASE_BASE}/{VAD_FILENAME}", str(vad_dst))

    if not all((mdir / f).is_file() for f in REQUIRED_FILES):
        on_status(t["dl_zh14m"])
        with tempfile.TemporaryDirectory() as td:
            arc_path = Path(td) / ZH14M_ARCHIVE

            def _hook(count, block_size, total_size):
                if total_size > 0 and count % 64 == 0:
                    pct = min(100, int(count * block_size * 100 / total_size))
                    on_status(t["dl_pct"].format(pct=pct))

            urllib.request.urlretrieve(f"{RELEASE_BASE}/{ZH14M_ARCHIVE}", str(arc_path), _hook)
            on_status(t["extracting"])
            with tarfile.open(arc_path, "r:bz2") as tf:
                tf.extractall(td)
            src = Path(td) / ZH14M_FOLDER
            for f in REQUIRED_FILES[1:]:
                shutil.copy2(src / f, mdir / f)

    on_status(t["model_ready"])
    return mdir


def play_alert_chime() -> None:
    def _run():
        sys_name = platform.system()
        try:
            if sys_name == "Darwin":
                sound = "/System/Library/Sounds/Ping.aiff"
                if os.path.exists(sound):
                    subprocess.Popen(["afplay", sound], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                else:
                    sys.stdout.write("\a")
                    sys.stdout.flush()
            elif sys_name == "Windows":
                import winsound
                winsound.Beep(880, 120)
            else:
                sys.stdout.write("\a")
                sys.stdout.flush()
        except Exception:
            pass

    threading.Thread(target=_run, daemon=True).start()


class PaceLineEngine:
    def __init__(self, models_dir: Path, on_update: Callable[[dict], None]):
        import sherpa_onnx

        self.on_update = on_update
        self.running = False
        self.target_limit = DEFAULT_LIMIT
        self.sound_enabled = True
        self._stop_event = threading.Event()
        self._thread: threading.Thread | None = None
        self._audio_q: queue.Queue[np.ndarray] = queue.Queue(maxsize=200)

        vad_cfg = sherpa_onnx.VadModelConfig()
        vad_cfg.silero_vad.model = str(models_dir / "silero_vad.onnx")
        vad_cfg.silero_vad.threshold = 0.5
        vad_cfg.silero_vad.min_silence_duration = SILENCE_RESET_S
        vad_cfg.silero_vad.min_speech_duration = 0.15
        vad_cfg.silero_vad.window_size = VAD_WINDOW
        vad_cfg.sample_rate = SAMPLE_RATE
        self.vad_cfg = vad_cfg

        self.recognizer = sherpa_onnx.OnlineRecognizer.from_transducer(
            encoder=str(models_dir / "encoder-epoch-99-avg-1.int8.onnx"),
            decoder=str(models_dir / "decoder-epoch-99-avg-1.int8.onnx"),
            joiner=str(models_dir / "joiner-epoch-99-avg-1.int8.onnx"),
            tokens=str(models_dir / "tokens.txt"),
            num_threads=2,
            sample_rate=SAMPLE_RATE,
            feature_dim=80,
            decoding_method="greedy_search",
        )

    def start(self) -> None:
        if self.running:
            return
        self.running = True
        self._stop_event.clear()
        self._thread = threading.Thread(target=self._loop, daemon=True)
        self._thread.start()

    def stop(self) -> None:
        self.running = False
        self._stop_event.set()
        if self._thread is not None:
            self._thread.join(timeout=1.5)
            self._thread = None

    def _loop(self) -> None:
        import sherpa_onnx
        import sounddevice as sd

        vad = sherpa_onnx.VoiceActivityDetector(self.vad_cfg, buffer_size_in_seconds=60)
        stream = self.recognizer.create_stream()

        prev_seg_chars = 0
        seg_chars = 0
        seg_active_s = 0.0
        ema_s = 0.0
        ema_w = 0.0
        active_total_s = 0.0
        prev_speaking = False
        silence_run_s = 0.0
        committed = ""
        current_txt = ""

        alert_active = False
        above_streak = 0
        last_alert_at = 0.0
        last_ui_at = 0.0

        def _callback(indata, frames, time_info, status):
            if not self._stop_event.is_set():
                try:
                    self._audio_q.put_nowait(indata[:, 0].copy())
                except queue.Full:
                    pass

        try:
            with sd.InputStream(
                samplerate=SAMPLE_RATE,
                channels=1,
                dtype="float32",
                blocksize=VAD_WINDOW,
                callback=_callback,
            ):
                while not self._stop_event.is_set():
                    try:
                        frame = self._audio_q.get(timeout=0.1)
                    except queue.Empty:
                        continue

                    vad.accept_waveform(frame)
                    while not vad.empty():
                        vad.pop()
                    speaking = vad.is_speech_detected()
                    d_chars = 0

                    if speaking:
                        active_total_s += FRAME_S
                        seg_active_s += FRAME_S
                        silence_run_s = 0.0
                        stream.accept_waveform(SAMPLE_RATE, frame)
                        while self.recognizer.is_ready(stream):
                            self.recognizer.decode_stream(stream)
                        txt = self.recognizer.get_result(stream).strip()
                        current_txt = txt
                        c_now = len(ZH_RE.findall(txt))
                        if c_now > prev_seg_chars:
                            d_chars = c_now - prev_seg_chars
                            seg_chars += d_chars
                            prev_seg_chars = c_now

                        decay = math.exp(-FRAME_S / EMA_TAU_S)
                        ema_s = ema_s * decay + d_chars
                        ema_w = ema_w * decay + FRAME_S
                    else:
                        if prev_speaking:
                            silence_run_s += FRAME_S
                            if silence_run_s >= SILENCE_RESET_S:
                                if current_txt:
                                    committed = (committed + " " + current_txt).strip()[-100:]
                                    current_txt = ""
                                stream = self.recognizer.create_stream()
                                prev_seg_chars = 0
                                seg_chars = 0
                                seg_active_s = 0.0
                                silence_run_s = 0.0
                            else:
                                stream.accept_waveform(SAMPLE_RATE, frame)
                                while self.recognizer.is_ready(stream):
                                    self.recognizer.decode_stream(stream)
                    prev_speaking = speaking

                    r_inst = int(round((ema_s / ema_w) * 60.0)) if ema_w >= EMA_W_MIN_S else 0
                    r_seg = int(round((seg_chars / seg_active_s) * 60.0)) if (seg_chars >= 4 and seg_active_s >= 1.0) else None

                    now = time.monotonic()
                    if now - last_ui_at >= UI_TICK_S:
                        last_ui_at = now
                        lim = self.target_limit
                        if r_inst > lim + HYST_DELTA_CPM:
                            above_streak += 1
                            if not alert_active and above_streak >= DEBOUNCE_TICKS:
                                alert_active = True
                        elif r_inst <= lim:
                            above_streak = 0
                            alert_active = False
                        else:
                            above_streak = 0

                        triggered = False
                        if alert_active and (now - last_alert_at >= ALERT_COOLDOWN_S):
                            last_alert_at = now
                            triggered = True
                            if self.sound_enabled:
                                play_alert_chime()

                        snippet = (committed + " " + current_txt).strip()[-58:]
                        self.on_update(
                            {
                                "r_inst": r_inst,
                                "r_seg": r_seg,
                                "speaking": speaking,
                                "active_s": active_total_s,
                                "alert": alert_active,
                                "triggered": triggered,
                                "snippet": snippet,
                                "limit": lim,
                            }
                        )
        except Exception as exc:
            self.on_update({"error": str(exc)})
        finally:
            self.running = False


def run_cli(limit: int, no_sound: bool, t: dict[str, str]) -> None:
    models_dir = ensure_models(lambda msg: print(msg, flush=True), t)

    def _on_update(st: dict) -> None:
        if "error" in st:
            print(f"[ERROR] {st['error']}", file=sys.stderr, flush=True)
            return
        tag = "ALERT" if st["alert"] else ("WARN" if st["r_inst"] > st["limit"] else "OK")
        seg = f"{st['r_seg']}" if st["r_seg"] is not None else "--"
        vad = "SPK" if st["speaking"] else "SIL"
        print(t["cli_line"].format(tag=tag, vad=vad, r=st["r_inst"], seg=seg, snippet=st["snippet"]), flush=True)

    engine = PaceLineEngine(models_dir, _on_update)
    engine.target_limit = limit
    engine.sound_enabled = not no_sound
    engine.start()
    print(t["cli_started"])
    try:
        while engine.running:
            time.sleep(0.2)
    except KeyboardInterrupt:
        pass
    finally:
        engine.stop()


def run_gui(t: dict[str, str]) -> None:
    import tkinter as tk

    root = tk.Tk()
    root.title(t["title"])
    root.geometry("330x310")
    root.configure(bg="#0F0F12")
    root.attributes("-topmost", True)
    root.resizable(False, False)

    state_var = tk.StringVar(value=t["init_prep"])
    rate_var = tk.StringVar(value="0")
    seg_var = tk.StringVar(value=t["seg_fmt"].format(seg="--", vad=t["vad_sil"]))
    tx_var = tk.StringVar(value=t["tx_hint"])
    limit_var = tk.IntVar(value=DEFAULT_LIMIT)
    sound_var = tk.BooleanVar(value=True)
    top_var = tk.BooleanVar(value=True)

    card = tk.Frame(root, bg="#18181F", padx=14, pady=10)
    card.pack(fill="x", padx=12, pady=(12, 8))

    badge = tk.Label(card, textvariable=state_var, bg="#2A2A35", fg="#D8D8E6", font=("PingFang SC", 10), padx=8, pady=2)
    badge.pack()
    lbl_rate = tk.Label(card, textvariable=rate_var, bg="#18181F", fg="#FFFFFF", font=("Helvetica", 40, "bold"))
    lbl_rate.pack(pady=(2, 0))
    tk.Label(card, text=t["rate_sub"], bg="#18181F", fg="#9A9AA8", font=("PingFang SC", 9)).pack()
    tk.Label(card, textvariable=seg_var, bg="#18181F", fg="#C4C4D4", font=("PingFang SC", 10)).pack(pady=(4, 0))

    tx_lbl = tk.Label(root, textvariable=tx_var, bg="#18181F", fg="#E6E6EE", font=("PingFang SC", 10), wraplength=290, justify="left", anchor="nw", height=2, padx=10, pady=6)
    tx_lbl.pack(fill="x", padx=12, pady=(0, 8))

    ctrl = tk.Frame(root, bg="#0F0F12")
    ctrl.pack(fill="x", padx=12)

    engine_holder: list[PaceLineEngine | None] = [None]

    def _on_limit_change(_val=None):
        v = limit_var.get()
        lbl_lim.config(text=t["limit_fmt"].format(v=v))
        if engine_holder[0]:
            engine_holder[0].target_limit = v

    lbl_lim = tk.Label(ctrl, text=t["limit_fmt"].format(v=DEFAULT_LIMIT), bg="#0F0F12", fg="#FFFFFF", font=("PingFang SC", 10))
    lbl_lim.pack(anchor="w")
    scale = tk.Scale(ctrl, from_=MIN_LIMIT, to=MAX_LIMIT, orient="horizontal", variable=limit_var, showvalue=False, bg="#0F0F12", fg="#FFFFFF", highlightthickness=0, troughcolor="#2A2A35", command=_on_limit_change)
    scale.pack(fill="x")

    presets = tk.Frame(ctrl, bg="#0F0F12")
    presets.pack(fill="x", pady=(2, 6))
    for label, val in [(t["preset_calm"], 180), (t["preset_normal"], 220), (t["preset_explain"], 260)]:
        tk.Button(presets, text=label, command=lambda v=val: (limit_var.set(v), _on_limit_change()), bg="#252530", fg="#E6E6EE", relief="flat", font=("PingFang SC", 9)).pack(side="left", expand=True, fill="x", padx=2)

    opts = tk.Frame(ctrl, bg="#0F0F12")
    opts.pack(fill="x", pady=(0, 6))
    tk.Checkbutton(opts, text=t["opt_sound"], variable=sound_var, bg="#0F0F12", fg="#D6D6E2", selectcolor="#252530", activebackground="#0F0F12", command=lambda: setattr(engine_holder[0], "sound_enabled", sound_var.get()) if engine_holder[0] else None).pack(side="left")
    tk.Checkbutton(opts, text=t["opt_top"], variable=top_var, bg="#0F0F12", fg="#D6D6E2", selectcolor="#252530", activebackground="#0F0F12", command=lambda: root.attributes("-topmost", top_var.get())).pack(side="right")

    btn = tk.Button(root, text=t["btn_loading"], state="disabled", bg="#4F525C", fg="#0F0F12", relief="flat", font=("PingFang SC", 11, "bold"), height=1)
    btn.pack(fill="x", padx=12, pady=(0, 10))

    def _apply_ui(st: dict):
        if "error" in st:
            state_var.set(t["err_fmt"].format(err=str(st["error"])[:24]))
            badge.config(bg="#421E21", fg="#FF6B66")
            return
        r = st["r_inst"]
        lim = st["limit"]
        rate_var.set(str(r))
        seg_txt = t["seg_unit"].format(n=st["r_seg"]) if st["r_seg"] is not None else "--"
        seg_var.set(t["seg_fmt"].format(seg=seg_txt, vad=t["vad_spk"] if st["speaking"] else t["vad_sil"]))
        if st["snippet"]:
            tx_var.set(st["snippet"])
        if r == 0:
            card.config(bg="#18181F")
            lbl_rate.config(bg="#18181F", fg="#FFFFFF")
            badge.config(bg="#2A2A35", fg="#D8D8E6")
            state_var.set(t["sampling"] if st["speaking"] else t["waiting"])
        elif st["alert"]:
            card.config(bg="#2B1517")
            lbl_rate.config(bg="#2B1517", fg="#FF6B66")
            badge.config(bg="#421E21", fg="#FF6B66")
            state_var.set(t["alert"])
        elif r > lim:
            card.config(bg="#272013")
            lbl_rate.config(bg="#272013", fg="#F5B841")
            badge.config(bg="#3B301B", fg="#F5B841")
            state_var.set(t["fast"])
        else:
            card.config(bg="#13231A")
            lbl_rate.config(bg="#13231A", fg="#0EBC5F")
            badge.config(bg="#1B3626", fg="#0EBC5F")
            state_var.set(t["comfort"])

    def _toggle():
        eng = engine_holder[0]
        if eng is None:
            return
        if eng.running:
            eng.stop()
            btn.config(text=t["btn_start"], bg="#FFFFFF", fg="#0F0F12")
            state_var.set(t["stopped"])
        else:
            eng.target_limit = limit_var.get()
            eng.sound_enabled = sound_var.get()
            eng.start()
            btn.config(text=t["btn_stop"], bg="#FF6B66", fg="#FFFFFF")
            state_var.set(t["listening"])

    btn.config(command=_toggle)

    def _init_bg():
        try:
            mdir = ensure_models(lambda msg: root.after(0, state_var.set, msg), t)
            eng = PaceLineEngine(mdir, lambda st: root.after(0, _apply_ui, st))
            engine_holder[0] = eng

            def _ready():
                state_var.set(t["ready"])
                badge.config(bg="#15241C", fg="#0EBC5F")
                btn.config(state="normal", text=t["btn_start"], bg="#FFFFFF", fg="#0F0F12")

            root.after(0, _ready)
        except Exception as exc:
            root.after(0, state_var.set, t["init_fail"].format(err=exc))

    threading.Thread(target=_init_bg, daemon=True).start()

    def _on_close():
        if engine_holder[0]:
            engine_holder[0].stop()
        root.destroy()

    root.protocol("WM_DELETE_WINDOW", _on_close)
    root.mainloop()


def main() -> None:
    pre = argparse.ArgumentParser(add_help=False)
    pre.add_argument("--lang", choices=["en", "zh", "zh-Hant", "ja"], default=None)
    pre_args, _ = pre.parse_known_args()
    t = I18N[detect_lang(pre_args.lang)]

    parser = argparse.ArgumentParser(description=t["cli_desc"])
    parser.add_argument("--cli", action="store_true", help="Run in terminal mode")
    parser.add_argument("--limit", type=int, default=DEFAULT_LIMIT, help="Target CPM limit")
    parser.add_argument("--no-sound", action="store_true", help="Disable alert chime")
    parser.add_argument("--lang", choices=["en", "zh", "zh-Hant", "ja"], default=None, help="UI language")
    args = parser.parse_args()
    if args.cli:
        run_cli(args.limit, args.no_sound, t)
    else:
        run_gui(t)


if __name__ == "__main__":
    main()
