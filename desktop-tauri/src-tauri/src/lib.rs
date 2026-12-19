use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use serde::{Deserialize, Serialize};
use sherpa_onnx::{
    OnlineRecognizer, OnlineRecognizerConfig, SileroVadModelConfig, VadModelConfig,
    VoiceActivityDetector,
};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{mpsc, Arc, Mutex};
use std::thread;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tauri::{AppHandle, Emitter, State};
use zip::ZipArchive;

const APP_VERSION: &str = "0.4.0";
const REPO_SLUG: &str = "ssesweb/paceline";
const API_LATEST_URL: &str = "https://api.github.com/repos/ssesweb/paceline/releases/latest";
const MODEL_BUNDLE_NAME: &str = "paceline-zh14m-models.zip";
const MODEL_DIRECT_URL: &str =
    "https://github.com/ssesweb/paceline/releases/latest/download/paceline-zh14m-models.zip";
const MIRROR_PREFIXES: &[&str] = &["https://ghproxy.net/", "https://mirror.ghproxy.com/"];

const REQUIRED_MODEL_FILES: &[&str] = &[
    "silero_vad.onnx",
    "encoder-epoch-99-avg-1.int8.onnx",
    "decoder-epoch-99-avg-1.int8.onnx",
    "joiner-epoch-99-avg-1.int8.onnx",
    "tokens.txt",
];

// Empirically calibrated speaking-rate engine parameters
const SAMPLE_RATE: u32 = 16_000;
const VAD_WINDOW: usize = 512; // 32 ms
const FRAME_S: f64 = VAD_WINDOW as f64 / SAMPLE_RATE as f64;
const UI_TICK_S: f64 = 0.180;
const EMA_TAU_S: f64 = 2.0;
const EMA_W_MIN_S: f64 = 1.0;
const HYST_DELTA: i32 = 15;
const DEBOUNCE_TICKS: i32 = 2;
const SILENCE_RESET_S: f64 = 0.35;
const SLOW_MIN_CONT_SPEECH_S: f64 = 1.2;
const SLOW_DEBOUNCE_TICKS: i32 = 14; // ~2.52s
const SEG_MIN_CHARS: usize = 4;
const SEG_MIN_ACTIVE_S: f64 = 1.0;
const MAX_SESSIONS: usize = 30;

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PaceSettings {
    pub fast_limit: i32,
    pub slow_enabled: bool,
    pub slow_limit: i32,
    pub sound_enabled: bool,
    pub mirror_mode: String, // "auto" | "direct" | "mirror"
}

impl Default for PaceSettings {
    fn default() -> Self {
        Self {
            fast_limit: 220,
            slow_enabled: false,
            slow_limit: 160,
            sound_enabled: true,
            mirror_mode: "auto".to_string(),
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PaceSessionRecord {
    pub ts_ms: u64,
    pub active_s: f64,
    pub avg_cpm: i32,
    pub peak_cpm: i32,
    pub zone_pct: i32,
    pub fast_alerts: i32,
    pub slow_alerts: i32,
}

#[derive(Debug, Clone, Serialize)]
pub struct LiveTick {
    pub rate: i32,
    pub seg_rate: Option<i32>,
    pub speaking: bool,
    pub active_s: f64,
    pub state: String, // "waiting"|"sampling"|"slow"|"comfort"|"fast"|"alert"
    pub snippet: String,
}

#[derive(Debug, Clone, Serialize)]
pub struct ModelStatus {
    pub ready: bool,
    pub size_mb: f64,
}

#[derive(Debug, Clone, Serialize)]
pub struct ModelProgress {
    pub pct: i32,
    pub route: String,
    pub done: bool,
    pub error: Option<String>,
}

#[derive(Debug, Clone, Serialize)]
pub struct UpdateCheckResult {
    pub current_version: String,
    pub latest_tag: String,
    pub has_update: bool,
    pub release_url: String,
    pub route: String,
    pub notes: String,
}

struct SharedState {
    running: Arc<AtomicBool>,
    downloading: Arc<AtomicBool>,
    settings: Arc<Mutex<PaceSettings>>,
    sessions: Arc<Mutex<Vec<PaceSessionRecord>>>,
    worker: Mutex<Option<thread::JoinHandle<()>>>,
}

fn app_data_dir() -> PathBuf {
    let base = dirs::data_local_dir().unwrap_or_else(|| PathBuf::from("."));
    let dir = base.join("paceline");
    let _ = fs::create_dir_all(&dir);
    dir
}

fn models_dir() -> PathBuf {
    app_data_dir().join("models")
}

fn settings_path() -> PathBuf {
    app_data_dir().join("settings.json")
}

fn sessions_path() -> PathBuf {
    app_data_dir().join("sessions.json")
}

fn load_settings_disk() -> PaceSettings {
    fs::read_to_string(settings_path())
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_settings_disk(s: &PaceSettings) {
    if let Ok(json) = serde_json::to_string_pretty(s) {
        let _ = fs::write(settings_path(), json);
    }
}

fn load_sessions_disk() -> Vec<PaceSessionRecord> {
    fs::read_to_string(sessions_path())
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn save_sessions_disk(list: &[PaceSessionRecord]) {
    if let Ok(json) = serde_json::to_string(list) {
        let _ = fs::write(sessions_path(), json);
    }
}

fn is_model_ready() -> bool {
    let dir = models_dir();
    dir.is_dir()
        && REQUIRED_MODEL_FILES.iter().all(|f| {
            let p = dir.join(f);
            p.is_file() && p.metadata().map(|m| m.len() > 0).unwrap_or(false)
        })
}

fn model_size_mb() -> f64 {
    let dir = models_dir();
    let bytes: u64 = REQUIRED_MODEL_FILES
        .iter()
        .map(|f| dir.join(f).metadata().map(|m| m.len()).unwrap_or(0))
        .sum();
    bytes as f64 / 1_048_576.0
}

fn build_candidates(direct_url: &str, mode: &str) -> Vec<(String, String)> {
    let direct = (direct_url.to_string(), "GitHub Direct".to_string());
    let mirrors: Vec<(String, String)> = MIRROR_PREFIXES
        .iter()
        .enumerate()
        .map(|(i, p)| (format!("{p}{direct_url}"), format!("Mirror {}", i + 1)))
        .collect();
    match mode {
        "direct" => vec![direct],
        "mirror" => {
            let mut v = mirrors;
            v.push(direct);
            v
        }
        _ => {
            let mut v = vec![direct];
            v.extend(mirrors);
            v
        }
    }
}

fn parse_semver(raw: &str) -> (u64, u64, u64) {
    let clean = raw
        .trim()
        .trim_start_matches('v')
        .trim_start_matches('V')
        .split('-')
        .next()
        .unwrap_or("0");
    let mut it = clean.split('.').map(|s| s.parse::<u64>().unwrap_or(0));
    (
        it.next().unwrap_or(0),
        it.next().unwrap_or(0),
        it.next().unwrap_or(0),
    )
}

fn count_zh_chars(s: &str) -> usize {
    s.chars()
        .filter(|&c| ('\u{4e00}'..='\u{9fff}').contains(&c))
        .count()
}

fn resample_to_16k(input: &[f32], in_rate: u32, channels: u16) -> Vec<f32> {
    let ch = channels.max(1) as usize;
    let mono_len = input.len() / ch;
    if mono_len == 0 {
        return Vec::new();
    }
    let mono: Vec<f32> = if ch == 1 {
        input.to_vec()
    } else {
        (0..mono_len)
            .map(|i| {
                let mut sum = 0.0f32;
                for c in 0..ch {
                    sum += input[i * ch + c];
                }
                sum / ch as f32
            })
            .collect()
    };
    if in_rate == SAMPLE_RATE {
        return mono;
    }
    let ratio = in_rate as f64 / SAMPLE_RATE as f64;
    let out_len = (mono.len() as f64 / ratio).floor() as usize;
    let mut out = Vec::with_capacity(out_len);
    for i in 0..out_len {
        let src_pos = i as f64 * ratio;
        let idx = src_pos.floor() as usize;
        let frac = (src_pos - idx as f64) as f32;
        let s0 = mono[idx.min(mono.len() - 1)];
        let s1 = mono[(idx + 1).min(mono.len() - 1)];
        out.push(s0 + (s1 - s0) * frac);
    }
    out
}

#[tauri::command]
fn get_app_version() -> String {
    APP_VERSION.to_string()
}

#[tauri::command]
fn get_settings(state: State<SharedState>) -> PaceSettings {
    state.settings.lock().unwrap().clone()
}

#[tauri::command]
fn save_settings(state: State<SharedState>, settings: PaceSettings) {
    let mut guard = state.settings.lock().unwrap();
    *guard = settings.clone();
    save_settings_disk(&settings);
}

#[tauri::command]
fn get_sessions(state: State<SharedState>) -> Vec<PaceSessionRecord> {
    state.sessions.lock().unwrap().clone()
}

#[tauri::command]
fn clear_sessions(state: State<SharedState>) {
    let mut guard = state.sessions.lock().unwrap();
    guard.clear();
    save_sessions_disk(&guard);
}

#[tauri::command]
fn get_model_status() -> ModelStatus {
    ModelStatus {
        ready: is_model_ready(),
        size_mb: model_size_mb(),
    }
}

#[tauri::command]
fn open_external_url(url: String) -> Result<(), String> {
    if !url.starts_with("https://") {
        return Err("Only HTTPS URLs allowed".into());
    }
    #[cfg(target_os = "macos")]
    std::process::Command::new("open")
        .arg(&url)
        .spawn()
        .map_err(|e| e.to_string())?;
    #[cfg(target_os = "windows")]
    std::process::Command::new("cmd")
        .args(["/C", "start", "", &url])
        .spawn()
        .map_err(|e| e.to_string())?;
    #[cfg(target_os = "linux")]
    std::process::Command::new("xdg-open")
        .arg(&url)
        .spawn()
        .map_err(|e| e.to_string())?;
    Ok(())
}

#[tauri::command]
fn check_for_updates(state: State<SharedState>) -> Result<UpdateCheckResult, String> {
    let mode = state.settings.lock().unwrap().mirror_mode.clone();
    let client = reqwest::blocking::Client::builder()
        .timeout(Duration::from_secs(8))
        .user_agent(format!("PaceLine-Desktop/{APP_VERSION}"))
        .build()
        .map_err(|e| e.to_string())?;

    let mut last_err = String::from("network error");
    for (url, route) in build_candidates(API_LATEST_URL, &mode) {
        match client
            .get(&url)
            .header("Accept", "application/vnd.github+json")
            .send()
        {
            Ok(resp) if resp.status().is_success() => {
                let json: serde_json::Value = resp.json().map_err(|e| e.to_string())?;
                let tag = json["tag_name"].as_str().unwrap_or("").trim().to_string();
                let html_url = json["html_url"]
                    .as_str()
                    .unwrap_or("https://github.com/ssesweb/paceline/releases")
                    .to_string();
                let notes = json["body"].as_str().unwrap_or("").trim().chars().take(500).collect();
                let has_update = parse_semver(&tag) > parse_semver(APP_VERSION);
                return Ok(UpdateCheckResult {
                    current_version: APP_VERSION.to_string(),
                    latest_tag: tag,
                    has_update,
                    release_url: html_url,
                    route,
                    notes,
                });
            }
            Ok(resp) => last_err = format!("HTTP {}", resp.status()),
            Err(e) => last_err = e.to_string(),
        }
    }
    Err(last_err)
}

#[tauri::command]
fn download_models(app: AppHandle, state: State<SharedState>, force: bool) -> Result<(), String> {
    if state.downloading.swap(true, Ordering::SeqCst) {
        return Ok(());
    }
    if force {
        let _ = fs::remove_dir_all(models_dir());
    }
    let mode = state.settings.lock().unwrap().mirror_mode.clone();
    let downloading = state.downloading.clone();

    thread::spawn(move || {
        let res = download_and_extract_models(&app, &mode);
        downloading.store(false, Ordering::SeqCst);
        match res {
            Ok(()) => {
                let _ = app.emit(
                    "model-progress",
                    ModelProgress {
                        pct: 100,
                        route: String::new(),
                        done: true,
                        error: None,
                    },
                );
            }
            Err(err) => {
                let _ = app.emit(
                    "model-progress",
                    ModelProgress {
                        pct: 0,
                        route: String::new(),
                        done: false,
                        error: Some(err),
                    },
                );
            }
        }
    });
    Ok(())
}

fn download_and_extract_models(app: &AppHandle, mode: &str) -> Result<(), String> {
    let client = reqwest::blocking::Client::builder()
        .connect_timeout(Duration::from_secs(10))
        .timeout(Duration::from_secs(120))
        .user_agent(format!("PaceLine-Desktop/{APP_VERSION}"))
        .build()
        .map_err(|e| e.to_string())?;

    let tmp_zip = app_data_dir().join(format!("{MODEL_BUNDLE_NAME}.tmp"));
    let mut last_err = String::from("all mirrors failed");
    let mut ok = false;

    for (url, route) in build_candidates(MODEL_DIRECT_URL, mode) {
        let _ = fs::remove_file(&tmp_zip);
        let _ = app.emit(
            "model-progress",
            ModelProgress {
                pct: 0,
                route: route.clone(),
                done: false,
                error: None,
            },
        );
        match client.get(&url).send() {
            Ok(mut resp) if resp.status().is_success() => {
                let total = resp.content_length().unwrap_or(0);
                let mut file = File::create(&tmp_zip).map_err(|e| e.to_string())?;
                let mut buf = vec![0u8; 16 * 1024];
                let mut read_sum = 0u64;
                let mut last_pct = -1i32;
                let mut failed = false;
                loop {
                    match resp.read(&mut buf) {
                        Ok(0) => break,
                        Ok(n) => {
                            if let Err(e) = file.write_all(&buf[..n]) {
                                last_err = e.to_string();
                                failed = true;
                                break;
                            }
                            read_sum += n as u64;
                            if total > 0 {
                                let pct = ((read_sum * 100) / total).min(99) as i32;
                                if pct != last_pct {
                                    last_pct = pct;
                                    let _ = app.emit(
                                        "model-progress",
                                        ModelProgress {
                                            pct,
                                            route: route.clone(),
                                            done: false,
                                            error: None,
                                        },
                                    );
                                }
                            }
                        }
                        Err(e) => {
                            last_err = e.to_string();
                            failed = true;
                            break;
                        }
                    }
                }
                if !failed && read_sum > 10 * 1024 * 1024 {
                    ok = true;
                    break;
                }
                let _ = fs::remove_file(&tmp_zip);
            }
            Ok(resp) => last_err = format!("HTTP {}", resp.status()),
            Err(e) => last_err = e.to_string(),
        }
    }

    if !ok {
        return Err(last_err);
    }

    let tmp_dir = app_data_dir().join("models_tmp");
    let _ = fs::remove_dir_all(&tmp_dir);
    fs::create_dir_all(&tmp_dir).map_err(|e| e.to_string())?;

    let file = File::open(&tmp_zip).map_err(|e| e.to_string())?;
    let mut archive = ZipArchive::new(file).map_err(|e| e.to_string())?;
    for i in 0..archive.len() {
        let mut entry = archive.by_index(i).map_err(|e| e.to_string())?;
        if entry.is_dir() {
            continue;
        }
        let name = Path::new(entry.name())
            .file_name()
            .and_then(|s| s.to_str())
            .unwrap_or("")
            .to_string();
        if !REQUIRED_MODEL_FILES.contains(&name.as_str()) {
            continue;
        }
        let mut out = File::create(tmp_dir.join(&name)).map_err(|e| e.to_string())?;
        std::io::copy(&mut entry, &mut out).map_err(|e| e.to_string())?;
    }

    let _ = fs::remove_file(&tmp_zip);
    let target = models_dir();
    let _ = fs::remove_dir_all(&target);
    fs::rename(&tmp_dir, &target).map_err(|e| e.to_string())?;
    if !is_model_ready() {
        return Err("missing model files after extraction".into());
    }
    Ok(())
}

#[tauri::command]
fn start_monitoring(app: AppHandle, state: State<SharedState>) -> Result<(), String> {
    if !is_model_ready() {
        return Err("MODEL_MISSING".into());
    }
    if state.running.swap(true, Ordering::SeqCst) {
        return Ok(());
    }

    let running = state.running.clone();
    let settings = state.settings.clone();
    let sessions = state.sessions.clone();

    let handle = thread::spawn(move || {
        if let Err(err) = run_audio_worker(app.clone(), running.clone(), settings, sessions) {
            running.store(false, Ordering::SeqCst);
            let _ = app.emit("pace-error", err);
        }
    });
    *state.worker.lock().unwrap() = Some(handle);
    Ok(())
}

#[tauri::command]
fn stop_monitoring(state: State<SharedState>) {
    state.running.store(false, Ordering::SeqCst);
    if let Some(h) = state.worker.lock().unwrap().take() {
        let _ = h.join();
    }
}

fn run_audio_worker(
    app: AppHandle,
    running: Arc<AtomicBool>,
    settings_arc: Arc<Mutex<PaceSettings>>,
    sessions_arc: Arc<Mutex<Vec<PaceSessionRecord>>>,
) -> Result<(), String> {
    let mdir = models_dir();
    let mut vad_cfg = VadModelConfig::default();
    vad_cfg.silero_vad = SileroVadModelConfig {
        model: Some(mdir.join("silero_vad.onnx").to_string_lossy().into_owned()),
        threshold: 0.5,
        min_silence_duration: SILENCE_RESET_S as f32,
        min_speech_duration: 0.15,
        window_size: VAD_WINDOW as i32,
        ..Default::default()
    };
    vad_cfg.sample_rate = SAMPLE_RATE as i32;
    vad_cfg.num_threads = 1;

    let vad = VoiceActivityDetector::create(&vad_cfg, 60.0)
        .ok_or_else(|| "Failed to initialize Silero VAD".to_string())?;

    let mut rec_cfg = OnlineRecognizerConfig::default();
    rec_cfg.model_config.transducer.encoder = Some(
        mdir.join("encoder-epoch-99-avg-1.int8.onnx")
            .to_string_lossy()
            .into_owned(),
    );
    rec_cfg.model_config.transducer.decoder = Some(
        mdir.join("decoder-epoch-99-avg-1.int8.onnx")
            .to_string_lossy()
            .into_owned(),
    );
    rec_cfg.model_config.transducer.joiner = Some(
        mdir.join("joiner-epoch-99-avg-1.int8.onnx")
            .to_string_lossy()
            .into_owned(),
    );
    rec_cfg.model_config.tokens = Some(mdir.join("tokens.txt").to_string_lossy().into_owned());
    rec_cfg.model_config.num_threads = 2;
    rec_cfg.feat_config.sample_rate = SAMPLE_RATE as i32;
    rec_cfg.feat_config.feature_dim = 80;
    rec_cfg.decoding_method = Some("greedy_search".to_string());

    let recognizer = OnlineRecognizer::create(&rec_cfg)
        .ok_or_else(|| "Failed to initialize OnlineRecognizer".to_string())?;
    let mut stream = recognizer.create_stream();

    let host = cpal::default_host();
    let device = host
        .default_input_device()
        .ok_or_else(|| "No microphone input device".to_string())?;
    let cfg = device
        .default_input_config()
        .map_err(|e| format!("Input config error: {e}"))?;
    let in_rate = cfg.sample_rate().0;
    let in_ch = cfg.channels();

    let (tx, rx) = mpsc::channel::<Vec<f32>>();
    let mic_stream = match cfg.sample_format() {
        cpal::SampleFormat::F32 => {
            let tx = tx.clone();
            device.build_input_stream(
                &cfg.into(),
                move |data: &[f32], _| {
                    let _ = tx.send(resample_to_16k(data, in_rate, in_ch));
                },
                |_| {},
                None,
            )
        }
        cpal::SampleFormat::I16 => {
            let tx = tx.clone();
            device.build_input_stream(
                &cfg.into(),
                move |data: &[i16], _| {
                    let f: Vec<f32> = data.iter().map(|&s| s as f32 / 32768.0).collect();
                    let _ = tx.send(resample_to_16k(&f, in_rate, in_ch));
                },
                |_| {},
                None,
            )
        }
        _ => return Err("Unsupported microphone sample format".into()),
    }
    .map_err(|e| format!("Mic stream error: {e}"))?;

    mic_stream.play().map_err(|e| format!("Mic play error: {e}"))?;

    let mut pending: Vec<f32> = Vec::with_capacity(VAD_WINDOW * 4);
    let mut prev_seg_chars = 0usize;
    let mut seg_active_s = 0.0f64;
    let mut active_total_s = 0.0f64;
    let mut cont_speech_s = 0.0f64;
    let mut ema_s = 0.0f64;
    let mut ema_w = 0.0f64;
    let mut prev_speaking = false;
    let mut silence_run_s = 0.0f64;
    let mut committed = String::new();
    let mut current_txt = String::new();

    let mut over_ticks = 0i32;
    let mut slow_ticks = 0i32;
    let mut fast_alert = false;
    let mut slow_alert = false;
    let mut last_ui = Instant::now();

    let mut sess_sum = 0i64;
    let mut sess_samples = 0i64;
    let mut sess_zone = 0i64;
    let mut sess_peak = 0i32;
    let mut sess_fast = 0i32;
    let mut sess_slow = 0i32;

    while running.load(Ordering::SeqCst) {
        match rx.recv_timeout(Duration::from_millis(80)) {
            Ok(chunk) => pending.extend(chunk),
            Err(mpsc::RecvTimeoutError::Timeout) => continue,
            Err(mpsc::RecvTimeoutError::Disconnected) => break,
        }

        while pending.len() >= VAD_WINDOW {
            let frame: Vec<f32> = pending.drain(..VAD_WINDOW).collect();
            vad.accept_waveform(&frame);
            while !vad.is_empty() {
                vad.pop();
            }
            let speaking = vad.detected();
            let mut d_chars = 0usize;

            if speaking {
                active_total_s += FRAME_S;
                seg_active_s += FRAME_S;
                cont_speech_s += FRAME_S;
                silence_run_s = 0.0;
                stream.accept_waveform(SAMPLE_RATE as i32, &frame);
                while recognizer.is_ready(&stream) {
                    recognizer.decode(&stream);
                }
                if let Some(res) = recognizer.get_result(&stream) {
                    let txt = res.text.trim().to_string();
                    current_txt = txt.clone();
                    let c_now = count_zh_chars(&txt);
                    if c_now > prev_seg_chars {
                        d_chars = c_now - prev_seg_chars;
                        prev_seg_chars = c_now;
                    }
                }
                let decay = (-FRAME_S / EMA_TAU_S).exp();
                ema_s = ema_s * decay + d_chars as f64;
                ema_w = ema_w * decay + FRAME_S;
            } else {
                cont_speech_s = 0.0;
                if prev_speaking {
                    silence_run_s += FRAME_S;
                    if silence_run_s >= SILENCE_RESET_S {
                        if !current_txt.is_empty() {
                            if !committed.is_empty() {
                                committed.push(' ');
                            }
                            committed.push_str(&current_txt);
                            if committed.chars().count() > 100 {
                                let tail: String = committed
                                    .chars()
                                    .rev()
                                    .take(80)
                                    .collect::<String>()
                                    .chars()
                                    .rev()
                                    .collect();
                                committed = tail;
                            }
                            current_txt.clear();
                        }
                        stream = recognizer.create_stream();
                        prev_seg_chars = 0;
                        seg_active_s = 0.0;
                        silence_run_s = 0.0;
                    } else {
                        stream.accept_waveform(SAMPLE_RATE as i32, &frame);
                        while recognizer.is_ready(&stream) {
                            recognizer.decode(&stream);
                        }
                    }
                }
            }
            prev_speaking = speaking;

            if last_ui.elapsed().as_secs_f64() >= UI_TICK_S {
                last_ui = Instant::now();
                let rate = if ema_w >= EMA_W_MIN_S {
                    ((ema_s / ema_w) * 60.0).round() as i32
                } else {
                    0
                };
                let seg_rate = if prev_seg_chars >= SEG_MIN_CHARS && seg_active_s >= SEG_MIN_ACTIVE_S {
                    Some(((prev_seg_chars as f64 / seg_active_s) * 60.0).round() as i32)
                } else {
                    None
                };

                let cfg = settings_arc.lock().unwrap().clone();
                if rate > 0 && speaking {
                    sess_sum += rate as i64;
                    sess_samples += 1;
                    if rate > sess_peak {
                        sess_peak = rate;
                    }
                    let in_zone =
                        rate <= cfg.fast_limit && (!cfg.slow_enabled || rate >= cfg.slow_limit);
                    if in_zone {
                        sess_zone += 1;
                    }
                }

                let was_fast = fast_alert;
                if fast_alert {
                    if rate <= cfg.fast_limit {
                        fast_alert = false;
                        over_ticks = 0;
                    }
                } else if rate > cfg.fast_limit + HYST_DELTA {
                    over_ticks += 1;
                    if over_ticks >= DEBOUNCE_TICKS {
                        fast_alert = true;
                    }
                } else {
                    over_ticks = 0;
                }
                if fast_alert && !was_fast {
                    sess_fast += 1;
                }

                let was_slow = slow_alert;
                if cfg.slow_enabled
                    && speaking
                    && cont_speech_s >= SLOW_MIN_CONT_SPEECH_S
                    && rate > 0
                    && rate < cfg.slow_limit
                {
                    slow_ticks += 1;
                    if slow_ticks >= SLOW_DEBOUNCE_TICKS {
                        slow_alert = true;
                    }
                } else {
                    slow_ticks = 0;
                    slow_alert = false;
                }
                if slow_alert && !was_slow {
                    sess_slow += 1;
                }

                let state_str = if rate == 0 {
                    if speaking { "sampling" } else { "waiting" }
                } else if fast_alert {
                    "alert"
                } else if rate > cfg.fast_limit {
                    "fast"
                } else if slow_alert {
                    "slow"
                } else {
                    "comfort"
                };

                let snippet = format!("{} {}", committed, current_txt)
                    .trim()
                    .chars()
                    .rev()
                    .take(64)
                    .collect::<String>()
                    .chars()
                    .rev()
                    .collect::<String>();

                let _ = app.emit(
                    "pace-tick",
                    LiveTick {
                        rate,
                        seg_rate,
                        speaking,
                        active_s: active_total_s,
                        state: state_str.to_string(),
                        snippet,
                    },
                );
            }
        }
    }

    drop(mic_stream);
    if sess_samples > 0 && active_total_s >= 2.0 {
        let now_ms = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_millis() as u64)
            .unwrap_or(0);
        let rec = PaceSessionRecord {
            ts_ms: now_ms,
            active_s: active_total_s,
            avg_cpm: (sess_sum as f64 / sess_samples as f64).round() as i32,
            peak_cpm: sess_peak,
            zone_pct: ((sess_zone as f64 / sess_samples as f64) * 100.0).round() as i32,
            fast_alerts: sess_fast,
            slow_alerts: sess_slow,
        };
        let mut guard = sessions_arc.lock().unwrap();
        guard.insert(0, rec);
        guard.truncate(MAX_SESSIONS);
        save_sessions_disk(&guard);
    }
    Ok(())
}

pub fn run() {
    let shared = SharedState {
        running: Arc::new(AtomicBool::new(false)),
        downloading: Arc::new(AtomicBool::new(false)),
        settings: Arc::new(Mutex::new(load_settings_disk())),
        sessions: Arc::new(Mutex::new(load_sessions_disk())),
        worker: Mutex::new(None),
    };

    tauri::Builder::default()
        .manage(shared)
        .invoke_handler(tauri::generate_handler![
            get_app_version,
            get_settings,
            save_settings,
            get_sessions,
            clear_sessions,
            get_model_status,
            open_external_url,
            check_for_updates,
            download_models,
            start_monitoring,
            stop_monitoring,
        ])
        .run(tauri::generate_context!())
        .expect("error while running PaceLine");
}
