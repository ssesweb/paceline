package top.quietphoenix.yusuchi

import java.util.Locale

data class M3Strings(
    val tabStats: String,
    val tabLive: String,
    val tabMe: String,
    val secMore: String,
    val secSettings: String,
    val updTitle: String,
    val updCheck: String,
    val updChecking: String,
    val updLatest: String,
    val updAvailFmt: String,
    val updFailFmt: String,
    val updOpen: String,
    val guideTitle: String,
    val guideSub: String,
    val guideBody: String,
    val modelTitle: String,
    val modelMissing: String,
    val modelReadyFmt: String,
    val modelRedl: String,
    val thresholdsTitle: String,
    val slowOnFmt: String,
    val slowOff: String,
    val thresholdsSubFmt: String,
    val fastFmt: String,
    val slowToggle: String,
    val slowFmt: String,
    val alertsTitle: String,
    val vibOn: String,
    val vibOff: String,
    val sndOn: String,
    val sndOff: String,
    val optVib: String,
    val optVibSub: String,
    val optSnd: String,
    val optSndSub: String,
    val langTitle: String,
    val langDefault: String,
    val netTitle: String,
    val mAuto: String,
    val mAutoSub: String,
    val mDirect: String,
    val mDirectSub: String,
    val mMirror: String,
    val mMirrorSub: String,
    val aboutTitle: String,
    val aboutSub: String
)

object UiStrings {
    fun resolveCode(mode: String): String {
        if (mode != PaceSettings.LANG_SYSTEM) return mode
        val loc = Locale.getDefault()
        val lang = loc.language.lowercase(Locale.US)
        val country = loc.country.uppercase(Locale.US)
        val script = loc.script.lowercase(Locale.US)
        return when {
            lang == "zh" && (country in listOf("TW", "HK", "MO") || script == "hant") -> "zh-Hant"
            lang == "zh" -> "zh"
            lang == "ja" -> "ja"
            else -> "en"
        }
    }

    fun get(mode: String): M3Strings = when (resolveCode(mode)) {
        "zh" -> M3Strings(
            tabStats = "统计", tabLive = "测速", tabMe = "我",
            secMore = "更多", secSettings = "设置",
            updTitle = "检查更新", updCheck = "检查更新", updChecking = "检查中…",
            updLatest = "已是最新版本", updAvailFmt = "发现新版本 %1\$s", updFailFmt = "检查失败：%1\$s",
            updOpen = "下载 APK",
            guideTitle = "使用说明", guideSub = "查看算法参数、提醒规则与离线说明",
            guideBody = "1. 采用有效发声 EMA（τ=2.0s），自动剔除 >350ms 停顿，正常换气不拉低语速。\n\n2. 过快提醒：连续 360ms 超过上限 +15 字/分触发，回落至上限内解除。\n\n3. 过慢提示（可选）：仅在连续发声 ≥1.2s 时评估，持续偏慢 2.5s 后柔和提示，停顿不误报。\n\n4. 语音与识别 100% 本地离线运行（Silero VAD + zh-14M int8）。",
            modelTitle = "模型管理", modelMissing = "未下载（~25 MB）", modelReadyFmt = "已缓存 · %1\$.1f MB",
            modelRedl = "重新下载模型",
            thresholdsTitle = "语速阈值", slowOnFmt = "慢速 %1\$d", slowOff = "慢速关",
            thresholdsSubFmt = "上限 %1\$d · %2\$s",
            fastFmt = "快限：%1\$d 字/分", slowToggle = "慢速提醒（可选）", slowFmt = "慢限：%1\$d 字/分",
            alertsTitle = "提醒方式", vibOn = "震动", vibOff = "震动关", sndOn = "提示音", sndOff = "提示音关",
            optVib = "震动提醒", optVibSub = "过快强震，过慢轻震",
            optSnd = "提示音", optSndSub = "过快时播放短促提示音",
            langTitle = "语言", langDefault = "默认",
            netTitle = "网络与加速",
            mAuto = "自动竞速", mAutoSub = "自动测试直连与镜像节点",
            mDirect = "直连 GitHub", mDirectSub = "直接连接 github.com",
            mMirror = "镜像加速", mMirrorSub = "优先使用 ghproxy 镜像加速",
            aboutTitle = "关于", aboutSub = "Apache-2.0 · PaceLine"
        )
        "zh-Hant" -> M3Strings(
            tabStats = "統計", tabLive = "測速", tabMe = "我",
            secMore = "更多", secSettings = "設定",
            updTitle = "檢查更新", updCheck = "檢查更新", updChecking = "檢查中…",
            updLatest = "已是最新版本", updAvailFmt = "發現新版本 %1\$s", updFailFmt = "檢查失敗：%1\$s",
            updOpen = "下載 APK",
            guideTitle = "使用說明", guideSub = "檢視演算法參數、提醒規則與離線說明",
            guideBody = "1. 採用有效發聲 EMA（τ=2.0s），自動排除 >350ms 停頓。\n\n2. 過快提醒：連續 360ms 超過上限 +15 字/分觸發，回落至上限內解除。\n\n3. 過慢提示（可選）：僅於連續發聲 ≥1.2s 時評估，持續偏慢 2.5s 後柔和提示。\n\n4. 語音與辨識 100% 本機離線執行。",
            modelTitle = "模型管理", modelMissing = "尚未下載（~25 MB）", modelReadyFmt = "已快取 · %1\$.1f MB",
            modelRedl = "重新下載模型",
            thresholdsTitle = "語速閾值", slowOnFmt = "慢速 %1\$d", slowOff = "慢速關",
            thresholdsSubFmt = "上限 %1\$d · %2\$s",
            fastFmt = "快限：%1\$d 字/分", slowToggle = "慢速提醒（可選）", slowFmt = "慢限：%1\$d 字/分",
            alertsTitle = "提醒方式", vibOn = "震動", vibOff = "震動關", sndOn = "提示音", sndOff = "提示音關",
            optVib = "震動提醒", optVibSub = "過快強震，過慢輕震",
            optSnd = "提示音", optSndSub = "過快時播放提示音",
            langTitle = "語言", langDefault = "預設",
            netTitle = "網路與加速",
            mAuto = "自動競速", mAutoSub = "自動測試直連與鏡像節點",
            mDirect = "直連 GitHub", mDirectSub = "直接連線 github.com",
            mMirror = "鏡像加速", mMirrorSub = "優先使用 ghproxy 鏡像加速",
            aboutTitle = "關於", aboutSub = "Apache-2.0 · PaceLine"
        )
        "ja" -> M3Strings(
            tabStats = "統計", tabLive = "計測", tabMe = "我",
            secMore = "その他", secSettings = "設定",
            updTitle = "更新を確認", updCheck = "更新を確認", updChecking = "確認中…",
            updLatest = "最新です", updAvailFmt = "新バージョン %1\$s", updFailFmt = "確認失敗：%1\$s",
            updOpen = "APK をダウンロード",
            guideTitle = "使い方", guideSub = "アルゴリズムと通知ルールの確認",
            guideBody = "1. 発話区間 EMA（τ=2.0s）は 350ms 以上の無音を除外します。\n\n2. 速すぎ通知は上限 +15 字/分を 360ms 継続で発動します。\n\n3. 遅すぎ通知（任意）は連続発話 1.2s 以上かつ 2.5s 継続時のみ控えめに通知します。\n\n4. 処理はすべて端末内オフラインで動作します。",
            modelTitle = "モデル管理", modelMissing = "未取得 (~25 MB)", modelReadyFmt = "保存済 · %1\$.1f MB",
            modelRedl = "モデルを再取得",
            thresholdsTitle = "話速のしきい値", slowOnFmt = "低速 %1\$d", slowOff = "低速オフ",
            thresholdsSubFmt = "上限 %1\$d · %2\$s",
            fastFmt = "上限：%1\$d 字/分", slowToggle = "低速通知（任意）", slowFmt = "下限：%1\$d 字/分",
            alertsTitle = "通知方法", vibOn = "バイブ", vibOff = "バイブオフ", sndOn = "通知音", sndOff = "通知音オフ",
            optVib = "バイブレーション", optVibSub = "速すぎは強め、遅すぎは控えめ",
            optSnd = "通知音", optSndSub = "速すぎ時に短い音を鳴らす",
            langTitle = "言語", langDefault = "デフォルト",
            netTitle = "ネットワークと加速",
            mAuto = "自動選択", mAutoSub = "直接接続とミラーを自動判定",
            mDirect = "GitHub 直接", mDirectSub = "github.com に直接接続",
            mMirror = "ミラー CDN", mMirrorSub = "ghproxy ミラーを優先使用",
            aboutTitle = "情報", aboutSub = "Apache-2.0 · PaceLine"
        )
        else -> M3Strings(
            tabStats = "Stats", tabLive = "Live", tabMe = "Me",
            secMore = "More", secSettings = "Settings",
            updTitle = "Check Updates", updCheck = "Check for updates", updChecking = "Checking…",
            updLatest = "Up to date", updAvailFmt = "New version %1\$s", updFailFmt = "Check failed: %1\$s",
            updOpen = "Download APK",
            guideTitle = "Usage Guide", guideSub = "Algorithm, alerts, and local ASR notes",
            guideBody = "1. Active-speech EMA (τ=2.0s) skips pauses >350ms so natural breathing does not distort pace.\n\n2. Fast alert triggers after 360ms above limit + 15 CPM; clears at or below limit.\n\n3. Optional slow-pace cue only evaluates during continuous speech ≥1.2s with a 2.5s debounce.\n\n4. All audio and ASR run 100% locally via Silero VAD + streaming-zipformer-zh-14M.",
            modelTitle = "Model Management", modelMissing = "Not downloaded (~25 MB)", modelReadyFmt = "Cached · %1\$.1f MB",
            modelRedl = "Redownload model",
            thresholdsTitle = "Pace Thresholds", slowOnFmt = "Slow %1\$d", slowOff = "Slow off",
            thresholdsSubFmt = "Fast %1\$d · %2\$s",
            fastFmt = "Fast limit: %1\$d CPM", slowToggle = "Slow-pace cue (optional)", slowFmt = "Slow limit: %1\$d CPM",
            alertsTitle = "Alerts", vibOn = "Vibrate", vibOff = "Vibrate off", sndOn = "Sound", sndOff = "Sound off",
            optVib = "Vibration", optVibSub = "Strong pulse for fast, gentle for slow",
            optSnd = "Sound alert", optSndSub = "Short tone when speaking too fast",
            langTitle = "Language", langDefault = "Default",
            netTitle = "Network & Mirrors",
            mAuto = "Auto race", mAutoSub = "Test direct and mirror endpoints automatically",
            mDirect = "Direct GitHub", mDirectSub = "Connect directly to github.com",
            mMirror = "Mirror CDN", mMirrorSub = "Prefer ghproxy mirror CDN",
            aboutTitle = "About", aboutSub = "Apache-2.0 · PaceLine"
        )
    }

    fun langLabel(mode: String, s: M3Strings): String = when (mode) {
        "en" -> "English"
        "zh" -> "简体中文"
        "zh-Hant" -> "繁體中文"
        "ja" -> "日本語"
        else -> s.langDefault
    }

    fun mirrorLabel(mode: String, s: M3Strings): String = when (mode) {
        PaceSettings.MIRROR_DIRECT -> s.mDirect
        PaceSettings.MIRROR_PROXY -> s.mMirror
        else -> s.mAuto
    }
}