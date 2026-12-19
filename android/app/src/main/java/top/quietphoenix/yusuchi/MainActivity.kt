package top.quietphoenix.yusuchi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private companion object {
        const val REQ_AUDIO = 1001
        const val SAMPLE_RATE = 16000
        const val VAD_WINDOW = 512 // 32ms

        // Empirically calibrated active-speech EMA
        const val EMA_TAU_S = 2.0
        const val EMA_W_MIN_S = 1.0
        const val HYST_DELTA = 15
        const val DEBOUNCE_TICKS = 2 // 2 * 180ms = 360ms
        const val FAST_ALERT_COOLDOWN_MS = 2500L

        // Asymmetric slow-pace detection (optional, default OFF)
        const val SLOW_MIN_CONT_SPEECH_S = 1.2
        const val SLOW_DEBOUNCE_TICKS = 14 // ~2.52s continuously below low_limit
        const val SLOW_ALERT_COOLDOWN_MS = 4000L

        const val SEG_MIN_CHARS = 4
        const val SEG_MIN_ACTIVE_S = 1.0

        const val MIN_LIMIT = 120
        const val MAX_LIMIT = 340
        const val MIN_SLOW_LIMIT = 80
        const val MAX_SLOW_LIMIT = 240

        const val TAB_STATS = 0
        const val TAB_LIVE = 1
        const val TAB_ME = 2
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val modelReady = AtomicBoolean(false)
    private val modelDownloading = AtomicBoolean(false)

    private var vad: Vad? = null
    private var recognizer: OnlineRecognizer? = null
    private var workerThread: Thread? = null

    private lateinit var store: PaceStatsStore
    private var settings = PaceSettings()

    // Live alert state
    private var lastFastAlertMs = 0L
    private var lastSlowAlertMs = 0L
    private var overTicks = 0
    private var slowTicks = 0
    private var fastAlertActive = false
    private var slowAlertActive = false

    // Session metrics
    private var sessActiveSec = 0.0
    private var sessRateSum = 0L
    private var sessRateSamples = 0
    private var sessInZoneSamples = 0
    private var sessPeakCpm = 0
    private var sessFastAlerts = 0
    private var sessSlowAlerts = 0

    // Navigation views
    private var activeTab = TAB_LIVE
    private var activeSubPage: View? = null
    private lateinit var tabViews: List<View>
    private lateinit var subPageFrame: FrameLayout
    private lateinit var navBarContainer: LinearLayout
    private lateinit var navDividerView: View
    private lateinit var navPillViews: List<FrameLayout>
    private lateinit var navIconViews: List<LineIconView>
    private lateinit var navLabelViews: List<TextView>
    private lateinit var meScrollContainer: FrameLayout
    private var meRootView: View? = null

    // Live tab views
    private lateinit var statusCard: LinearLayout
    private lateinit var tvStateBadge: TextView
    private lateinit var tvRate: TextView
    private lateinit var tvZoneLabel: TextView
    private lateinit var zoneBar: ZoneBarView
    private lateinit var tvSegRate: TextView
    private lateinit var tvVadState: TextView
    private lateinit var tvTranscript: TextView
    private lateinit var modelProgressBar: ProgressBar
    private lateinit var btnToggle: Button

    // Stats tab views
    private lateinit var tvStatSessions: TextView
    private lateinit var tvStatAvg: TextView
    private lateinit var tvStatPeak: TextView
    private lateinit var tvStatZone: TextView
    private lateinit var tvStatAlerts: TextView
    private lateinit var btnClearStats: TextView
    private lateinit var statsListContainer: LinearLayout

    // Me tab views (two-level FlClash M3 flat design)
    private var tvUpdateStatus: TextView? = null
    private var tvUpdateNotes: TextView? = null
    private var btnCheckUpdate: Button? = null
    private var btnDownloadApk: Button? = null
    private var tvModelStatus: TextView? = null
    private var tvMeModelSub: TextView? = null
    private var tvMeThresholdsSub: TextView? = null
    private var tvMeAlertsSub: TextView? = null
    private var tvMeLangSub: TextView? = null
    private var tvMeNetSub: TextView? = null
    private var tvLimitLabel: TextView? = null
    private var seekLimit: SeekBar? = null
    private var presetButtons: List<Pair<Int, Button>> = emptyList()
    private var slowContainer: LinearLayout? = null
    private var tvSlowLimitLabel: TextView? = null
    private var seekSlowLimit: SeekBar? = null
    private var pendingRelease: ReleaseCheckResult? = null
    private var currentVersionName: String = "0.4.0" 

    private val zhCharRegex = Regex("[\\u4e00-\\u9fff]")

    private val colBg = Color.parseColor("#141312")
    private val colSurface = Color.parseColor("#1D1B19")
    private val colElevated = Color.parseColor("#2A2623")
    private val colPill = Color.parseColor("#3B3430")
    private val colStroke = Color.parseColor("#2C2825")
    private val colDivider = Color.parseColor("#262321")
    private val colNavBg = Color.parseColor("#1D1A18")
    private val colText = Color.parseColor("#F0ECE6")
    private val colIcon = Color.parseColor("#CFCBC6")
    private val colMuted = Color.parseColor("#9B958E")
    private val colDim = Color.parseColor("#7C7770")
    private val colGreen = Color.parseColor("#0EBC5F")
    private val colAmber = Color.parseColor("#F5B841")
    private val colRed = Color.parseColor("#FF6B66")
    private val colBlue = Color.parseColor("#5B9BF0")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store = PaceStatsStore(this)
        settings = store.loadSettings()
        setContentView(buildRootUi())
        switchTab(TAB_LIVE)
        refreshStatsUi()
        initModelsAsync()
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    private fun roundBg(colorHex: Int, radiusDp: Int = 20, strokeHex: Int? = null, strokeDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(colorHex)
            if (strokeHex != null) setStroke(dp(strokeDp), strokeHex)
        }
    }

    private fun buildRootUi(): View {
        val pkgInfo = try { packageManager.getPackageInfo(packageName, 0) } catch (_: Throwable) { null }
        currentVersionName = pkgInfo?.versionName ?: "0.4.0"

        val shell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colBg)
        }

        val contentFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
            )
        }

        val statsView = buildStatsTab()
        val liveView = buildLiveTab()
        meScrollContainer = FrameLayout(this).apply { setBackgroundColor(colBg) }
        meRootView = buildMeTab()
        meScrollContainer.addView(meRootView)

        subPageFrame = FrameLayout(this).apply {
            setBackgroundColor(colBg)
            visibility = View.GONE
        }

        tabViews = listOf(statsView, liveView, meScrollContainer)
        tabViews.forEach { contentFrame.addView(it) }
        contentFrame.addView(subPageFrame)
        shell.addView(contentFrame)

        navDividerView = View(this).apply { setBackgroundColor(colDivider) }
        shell.addView(navDividerView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        val s = UiStrings.get(settings.langMode)
        navBarContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(colNavBg)
            setPadding(dp(8), dp(8), dp(8), dp(14))
        }
        val items = listOf(
            Triple(LineIconView.ICON_STATS, s.tabStats, TAB_STATS),
            Triple(LineIconView.ICON_GAUGE, s.tabLive, TAB_LIVE),
            Triple(LineIconView.ICON_USER, s.tabMe, TAB_ME)
        )
        val pills = mutableListOf<FrameLayout>()
        val icons = mutableListOf<LineIconView>()
        val labels = mutableListOf<TextView>()

        items.forEach { (iconType, lbl, idx) ->
            val btn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(2), dp(4), dp(2))
                setOnClickListener { switchTab(idx) }
            }
            val pill = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(64), dp(32))
            }
            val icon = LineIconView(this, iconType, colMuted).apply {
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            }
            pill.addView(icon)
            val tv = TextView(this).apply {
                text = lbl
                textSize = 12f
                gravity = Gravity.CENTER
                setTextColor(colMuted)
                setPadding(0, dp(4), 0, 0)
            }
            btn.addView(pill)
            btn.addView(tv)
            navBarContainer.addView(btn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            pills.add(pill)
            icons.add(icon)
            labels.add(tv)
        }
        navPillViews = pills
        navIconViews = icons
        navLabelViews = labels
        shell.addView(navBarContainer)
        return shell
    }

    private fun refreshNavLabels() {
        val s = UiStrings.get(settings.langMode)
        if (::navLabelViews.isInitialized && navLabelViews.size == 3) {
            navLabelViews[0].text = s.tabStats
            navLabelViews[1].text = s.tabLive
            navLabelViews[2].text = s.tabMe
        }
    }

    private fun switchTab(idx: Int) {
        activeTab = idx
        closeSubPage()
        tabViews.forEachIndexed { i, v -> v.visibility = if (i == idx) View.VISIBLE else View.GONE }
        navPillViews.forEachIndexed { i, pill ->
            val active = (i == idx)
            pill.background = if (active) roundBg(colPill, 16) else null
            navIconViews[i].setTint(if (active) colText else colMuted)
            navLabelViews[i].setTextColor(if (active) colText else colMuted)
        }
        if (idx == TAB_STATS) refreshStatsUi()
        if (idx == TAB_ME) refreshMeRowSummaries()
    }

    private fun openSubPage(page: View) {
        activeSubPage = page
        subPageFrame.removeAllViews()
        subPageFrame.addView(page)
        subPageFrame.visibility = View.VISIBLE
        tabViews.forEach { it.visibility = View.GONE }
        navBarContainer.visibility = View.GONE
        navDividerView.visibility = View.GONE
    }

    private fun closeSubPage() {
        if (activeSubPage != null) {
            activeSubPage = null
            subPageFrame.removeAllViews()
            subPageFrame.visibility = View.GONE
        }
        navBarContainer.visibility = View.VISIBLE
        navDividerView.visibility = View.VISIBLE
        tabViews.forEachIndexed { i, v -> v.visibility = if (i == activeTab) View.VISIBLE else View.GONE }
        refreshMeRowSummaries()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (activeSubPage != null) {
            closeSubPage()
            return
        }
        super.onBackPressed()
    }

    private fun buildLiveTab(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(colBg)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(42), dp(20), dp(20))
        }
        scroll.addView(root)

        // Compact header
        root.addView(TextView(this).apply {
            text = getString(R.string.header_title)
            textSize = 22f
            setTextColor(colText)
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.header_subtitle)
            textSize = 12f
            setTextColor(colMuted)
            setPadding(0, dp(2), 0, dp(22))
        })

        // Main live readout card (zero layout shift: fixed sizes + tnum)
        statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = roundBg(colSurface, 28)
            setPadding(dp(20), dp(28), dp(20), dp(24))
        }
        tvStateBadge = TextView(this).apply {
            text = getString(R.string.badge_loading)
            textSize = 13f
            gravity = Gravity.CENTER
            minWidth = dp(96)
            setTextColor(Color.parseColor("#D8D3CC"))
            background = roundBg(colStroke, 999)
            setPadding(dp(14), dp(5), dp(14), dp(5))
        }
        statusCard.addView(tvStateBadge)

        tvRate = TextView(this).apply {
            text = "0"
            textSize = 72f
            gravity = Gravity.CENTER
            minWidth = dp(160)
            includeFontPadding = false
            setTextColor(colText)
            fontFeatureSettings = "tnum"
            setPadding(0, dp(16), 0, dp(2))
        }
        statusCard.addView(tvRate)

        statusCard.addView(TextView(this).apply {
            text = getString(R.string.rate_sub)
            textSize = 12f
            setTextColor(colMuted)
        })

        zoneBar = ZoneBarView(this)
        zoneBar.configure(settings.fastLimit, settings.slowLimit, settings.slowEnabled)
        statusCard.addView(zoneBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(18)
        ).apply {
            topMargin = dp(20)
            bottomMargin = dp(6)
        })

        tvZoneLabel = TextView(this).apply {
            text = formatZoneLabel()
            textSize = 12f
            fontFeatureSettings = "tnum"
            setTextColor(colDim)
        }
        statusCard.addView(tvZoneLabel)

        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        }
        tvSegRate = TextView(this).apply {
            text = getString(R.string.seg_rate_empty)
            textSize = 13f
            fontFeatureSettings = "tnum"
            minWidth = dp(116)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#C7C2BC"))
        }
        tvVadState = TextView(this).apply {
            text = getString(R.string.vad_idle)
            textSize = 13f
            fontFeatureSettings = "tnum"
            minWidth = dp(116)
            gravity = Gravity.CENTER
            setTextColor(colDim)
        }
        metaRow.addView(tvSegRate)
        metaRow.addView(View(this).apply {
            setBackgroundColor(colStroke)
        }, LinearLayout.LayoutParams(dp(1), dp(14)).apply {
            leftMargin = dp(10)
            rightMargin = dp(10)
        })
        metaRow.addView(tvVadState)
        statusCard.addView(metaRow)

        root.addView(statusCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) })

        // Quiet 2-line transcript snippet (fixed minHeight prevents jumps)
        val txCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(colSurface, 20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        tvTranscript = TextView(this).apply {
            text = getString(R.string.tx_hint)
            textSize = 14f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(Color.parseColor("#D8D3CC"))
            setLines(2)
            ellipsize = TextUtils.TruncateAt.START
        }
        txCard.addView(tvTranscript)
        modelProgressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            visibility = View.GONE
        }
        txCard.addView(modelProgressBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(6)
        ).apply { topMargin = dp(8) })
        root.addView(txCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(20) })

        // Primary Start / Stop / Download Model CTA
        btnToggle = Button(this).apply {
            text = getString(R.string.btn_loading)
            textSize = 16f
            isAllCaps = false
            isEnabled = false
            setTextColor(colBg)
            background = roundBg(Color.parseColor("#4F525C"), 999)
            setOnClickListener {
                when {
                    running.get() -> stopListening()
                    !modelReady.get() -> startModelDownloadAsync()
                    else -> checkPermissionAndStart()
                }
            }
        }
        root.addView(btnToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(54)
        ))

        return scroll
    }

    private fun buildStatsTab(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(colBg)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(42), dp(20), dp(24))
        }
        scroll.addView(root)

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(18))
        }
        headerRow.addView(TextView(this).apply {
            text = getString(R.string.stats_title)
            textSize = 24f
            setTextColor(colText)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        btnClearStats = TextView(this).apply {
            text = getString(R.string.stats_clear)
            textSize = 13f
            setTextColor(colMuted)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener {
                store.clearSessions()
                refreshStatsUi()
            }
        }
        headerRow.addView(btnClearStats)
        root.addView(headerRow)

        // 2x2 summary grid
        fun makeMetricCard(labelRes: Int): Pair<LinearLayout, TextView> {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundBg(colSurface, 20)
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }
            val tvVal = TextView(this).apply {
                text = "--"
                textSize = 28f
                fontFeatureSettings = "tnum"
                setTextColor(colText)
            }
            card.addView(tvVal)
            card.addView(TextView(this).apply {
                text = getString(labelRes)
                textSize = 12f
                setTextColor(colMuted)
                setPadding(0, dp(4), 0, 0)
            })
            return card to tvVal
        }

        val (c1, v1) = makeMetricCard(R.string.stats_sessions)
        val (c2, v2) = makeMetricCard(R.string.stats_avg)
        val (c3, v3) = makeMetricCard(R.string.stats_peak)
        val (c4, v4) = makeMetricCard(R.string.stats_zone)
        tvStatSessions = v1
        tvStatAvg = v2
        tvStatPeak = v3
        tvStatZone = v4

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(c1, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        row1.addView(c2, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        root.addView(row1, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(c3, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(6) })
        row2.addView(c4, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(6) })
        root.addView(row2, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })

        // Alert summary strip
        tvStatAlerts = TextView(this).apply {
            text = getString(R.string.stats_alerts_fmt, 0, 0, 0.0)
            textSize = 13f
            fontFeatureSettings = "tnum"
            setTextColor(colMuted)
            background = roundBg(colSurface, 16)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        root.addView(tvStatAlerts, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(20) })

        root.addView(TextView(this).apply {
            text = getString(R.string.stats_recent)
            textSize = 13f
            setTextColor(colMuted)
            setPadding(dp(2), 0, 0, dp(10))
        })

        statsListContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(statsListContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        return scroll
    }

    private fun refreshStatsUi() {
        val sessions = store.loadSessions()
        btnClearStats.visibility = if (sessions.isEmpty()) View.GONE else View.VISIBLE
        statsListContainer.removeAllViews()

        if (sessions.isEmpty()) {
            tvStatSessions.text = "0"
            tvStatAvg.text = "--"
            tvStatPeak.text = "--"
            tvStatZone.text = "--"
            tvStatAlerts.text = getString(R.string.stats_alerts_fmt, 0, 0, 0.0)
            statsListContainer.addView(TextView(this).apply {
                text = getString(R.string.stats_empty)
                textSize = 13f
                setTextColor(colDim)
                setPadding(dp(2), dp(8), dp(2), dp(8))
            })
            return
        }

        val totalSec = sessions.sumOf { it.activeSec }
        val avg = if (totalSec > 0) (sessions.sumOf { it.avgCpm * it.activeSec } / totalSec).roundToInt() else 0
        val peak = sessions.maxOf { it.peakCpm }
        val zoneAvg = (sessions.map { it.inZonePct }.average()).roundToInt()
        val fastSum = sessions.sumOf { it.fastAlerts }
        val slowSum = sessions.sumOf { it.slowAlerts }

        tvStatSessions.text = sessions.size.toString()
        tvStatAvg.text = avg.toString()
        tvStatPeak.text = peak.toString()
        tvStatZone.text = "${zoneAvg}%"
        tvStatAlerts.text = getString(R.string.stats_alerts_fmt, fastSum, slowSum, totalSec)

        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        sessions.forEach { s ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundBg(colSurface, 16)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            top.addView(TextView(this).apply {
                text = fmt.format(Date(s.timestampMs))
                textSize = 13f
                fontFeatureSettings = "tnum"
                setTextColor(colText)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(TextView(this).apply {
                text = getString(R.string.stats_row_fmt, s.avgCpm, s.peakCpm, s.inZonePct)
                textSize = 13f
                fontFeatureSettings = "tnum"
                setTextColor(colMuted)
            })
            row.addView(top)
            row.addView(TextView(this).apply {
                text = getString(R.string.stats_row_sub_fmt, s.activeSec, s.fastAlerts, s.slowAlerts)
                textSize = 12f
                fontFeatureSettings = "tnum"
                setTextColor(colDim)
                setPadding(0, dp(4), 0, 0)
            })
            statsListContainer.addView(row, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) })
        }
    }

    private fun addHairline(parent: LinearLayout) {
        parent.addView(View(this).apply { setBackgroundColor(colDivider) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))
    }

    private fun addSectionHeader(parent: LinearLayout, title: String) {
        parent.addView(TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(colMuted)
            setPadding(dp(20), dp(16), dp(20), dp(8))
        })
    }

    private fun addM3Row(
        parent: LinearLayout,
        iconType: Int,
        title: String,
        subtitle: String,
        onClick: () -> Unit
    ): TextView {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(68)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setOnClickListener { onClick() }
        }
        val icon = LineIconView(this, iconType, colIcon).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { rightMargin = dp(20) }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(colText)
        })
        val tvSub = TextView(this).apply {
            text = subtitle
            textSize = 13f
            fontFeatureSettings = "tnum"
            setTextColor(colMuted)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(3), 0, 0)
        }
        col.addView(tvSub)
        row.addView(icon)
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(row)
        addHairline(parent)
        return tvSub
    }

    private fun buildSubPageShell(title: String): Pair<ScrollView, LinearLayout> {
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(colBg)
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(12), dp(28), dp(20), dp(10))
        }
        val backIcon = LineIconView(this, LineIconView.ICON_BACK, colText).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24))
        }
        val backBtn = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(8) }
            addView(backIcon, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            setOnClickListener { closeSubPage() }
        }
        topBar.addView(backBtn)
        topBar.addView(TextView(this).apply {
            text = title
            textSize = 20f
            setTextColor(colText)
        })
        outer.addView(topBar)

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(28))
        }
        scroll.addView(body)
        outer.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        val wrapper = ScrollView(this).apply {
            isFillViewport = true
            addView(outer)
        }
        return wrapper to body
    }

    private fun buildMeTab(): View {
        val s = UiStrings.get(settings.langMode)
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(colBg)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(36), 0, dp(24))
        }
        scroll.addView(root)

        root.addView(TextView(this).apply {
            text = s.tabMe
            textSize = 22f
            setTextColor(colText)
            setPadding(dp(20), dp(6), dp(20), dp(8))
        })

        // Group 1: More
        addSectionHeader(root, s.secMore)
        addM3Row(root, LineIconView.ICON_UPDATE, s.updTitle, "v$currentVersionName") {
            openSubPage(buildUpdatesSubPage())
        }
        addM3Row(root, LineIconView.ICON_BOOK, s.guideTitle, s.guideSub) {
            openSubPage(buildGuideSubPage())
        }
        tvMeModelSub = addM3Row(root, LineIconView.ICON_DB, s.modelTitle, modelSummaryText(s)) {
            openSubPage(buildModelSubPage())
        }

        // Group 2: Settings
        addSectionHeader(root, s.secSettings)
        tvMeThresholdsSub = addM3Row(root, LineIconView.ICON_GAUGE, s.thresholdsTitle, thresholdsSummaryText(s)) {
            openSubPage(buildThresholdsSubPage())
        }
        tvMeAlertsSub = addM3Row(root, LineIconView.ICON_BELL, s.alertsTitle, alertsSummaryText(s)) {
            openSubPage(buildAlertsSubPage())
        }
        tvMeLangSub = addM3Row(root, LineIconView.ICON_GLOBE, s.langTitle, UiStrings.langLabel(settings.langMode, s)) {
            openSubPage(buildLanguageSubPage())
        }
        tvMeNetSub = addM3Row(root, LineIconView.ICON_NET, s.netTitle, UiStrings.mirrorLabel(settings.mirrorMode, s)) {
            openSubPage(buildNetworkSubPage())
        }
        addM3Row(root, LineIconView.ICON_INFO, s.aboutTitle, s.aboutSub) {
            openSubPage(buildAboutSubPage())
        }

        return scroll
    }

    private fun modelSummaryText(s: M3Strings): String =
        if (ModelDownloader.isModelReady(this)) {
            val mb = ModelDownloader.getModelSizeBytes(this) / 1048576.0
            String.format(Locale.US, s.modelReadyFmt, mb)
        } else s.modelMissing

    private fun thresholdsSummaryText(s: M3Strings): String {
        val slow = if (settings.slowEnabled) String.format(Locale.US, s.slowOnFmt, settings.slowLimit) else s.slowOff
        return String.format(Locale.US, s.thresholdsSubFmt, settings.fastLimit, slow)
    }

    private fun alertsSummaryText(s: M3Strings): String {
        val v = if (settings.vibrateEnabled) s.vibOn else s.vibOff
        val b = if (settings.beepEnabled) s.sndOn else s.sndOff
        return "$v · $b"
    }

    private fun refreshMeRowSummaries() {
        val s = UiStrings.get(settings.langMode)
        tvMeModelSub?.text = modelSummaryText(s)
        tvMeThresholdsSub?.text = thresholdsSummaryText(s)
        tvMeAlertsSub?.text = alertsSummaryText(s)
        tvMeLangSub?.text = UiStrings.langLabel(settings.langMode, s)
        tvMeNetSub?.text = UiStrings.mirrorLabel(settings.mirrorMode, s)
    }

    private fun buildUpdatesSubPage(): View {
        val s = UiStrings.get(settings.langMode)
        val (page, body) = buildSubPageShell(s.updTitle)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(16))
        }
        wrap.addView(TextView(this).apply {
            text = "PaceLine v$currentVersionName"
            textSize = 16f
            fontFeatureSettings = "tnum"
            setTextColor(colText)
        })
        tvUpdateStatus = TextView(this).apply {
            text = ""
            textSize = 14f
            setTextColor(colMuted)
            setPadding(0, dp(8), 0, 0)
        }
        wrap.addView(tvUpdateStatus)
        tvUpdateNotes = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(colMuted)
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        wrap.addView(tvUpdateNotes)
        btnCheckUpdate = Button(this).apply {
            text = s.updCheck
            textSize = 14f
            isAllCaps = false
            setTextColor(colBg)
            background = roundBg(colText, 999)
            setOnClickListener { runUpdateCheck(currentVersionName) }
        }
        wrap.addView(btnCheckUpdate, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(16) })
        btnDownloadApk = Button(this).apply {
            text = s.updOpen
            textSize = 14f
            isAllCaps = false
            setTextColor(colBg)
            background = roundBg(colGreen, 999)
            visibility = View.GONE
            setOnClickListener { downloadLatestApk() }
        }
        wrap.addView(btnDownloadApk, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)).apply { topMargin = dp(10) })
        body.addView(wrap)
        return page
    }

    private fun buildGuideSubPage(): View {
        val s = UiStrings.get(settings.langMode)
        val (page, body) = buildSubPageShell(s.guideTitle)
        body.addView(TextView(this).apply {
            text = s.guideBody
            textSize = 14f
            setLineSpacing(dp(5).toFloat(), 1f)
            setTextColor(colText)
            setPadding(dp(20), dp(12), dp(20), dp(20))
        })
        return page
    }

    private fun buildModelSubPage(): View {
        val s = UiStrings.get(settings.langMode)
        val (page, body) = buildSubPageShell(s.modelTitle)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(16))
        }
        wrap.addView(TextView(this).apply {
            text = "streaming-zipformer-zh-14M int8"
            textSize = 15f
            setTextColor(colText)
        })
        tvModelStatus = TextView(this).apply {
            text = modelSummaryText(s)
            textSize = 13f
            fontFeatureSettings = "tnum"
            setTextColor(colMuted)
            setPadding(0, dp(6), 0, dp(16))
        }
        wrap.addView(tvModelStatus)
        val btn = Button(this).apply {
            text = s.modelRedl
            textSize = 14f
            isAllCaps = false
            setTextColor(colBg)
            background = roundBg(colText, 999)
            setOnClickListener {
                if (running.get()) stopListening()
                modelReady.set(false)
                ModelDownloader.deleteModels(this@MainActivity)
                refreshModelStatusUi()
                switchTab(TAB_LIVE)
                startModelDownloadAsync()
            }
        }
        wrap.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))
        body.addView(wrap)
        return page
    }

    private fun buildThresholdsSubPage(): View {
        val s = UiStrings.get(settings.langMode)
        val (page, body) = buildSubPageShell(s.thresholdsTitle)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(16))
        }
        tvLimitLabel = TextView(this).apply {
            text = String.format(Locale.US, s.fastFmt, settings.fastLimit)
            textSize = 15f
            fontFeatureSettings = "tnum"
            setTextColor(colText)
        }
        wrap.addView(tvLimitLabel)
        seekLimit = SeekBar(this).apply {
            max = MAX_LIMIT - MIN_LIMIT
            progress = settings.fastLimit - MIN_LIMIT
            setPadding(dp(4), dp(10), dp(4), dp(10))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = MIN_LIMIT + p
                    settings = settings.copy(fastLimit = v)
                    tvLimitLabel?.text = String.format(Locale.US, s.fastFmt, v)
                    refreshPresetHighlight()
                    syncZoneUi()
                    if (fromUser) store.saveSettings(settings)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        wrap.addView(seekLimit)

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(16))
        }
        presetButtons = listOf(180, 220, 260).mapIndexed { idx, valLimit ->
            val b = Button(this).apply {
                text = valLimit.toString()
                textSize = 13f
                isAllCaps = false
                setOnClickListener {
                    settings = settings.copy(fastLimit = valLimit)
                    seekLimit?.progress = valLimit - MIN_LIMIT
                    tvLimitLabel?.text = String.format(Locale.US, s.fastFmt, valLimit)
                    refreshPresetHighlight()
                    syncZoneUi()
                    store.saveSettings(settings)
                }
            }
            presetRow.addView(b, LinearLayout.LayoutParams(0, dp(38), 1f).apply { if (idx > 0) leftMargin = dp(8) })
            valLimit to b
        }
        wrap.addView(presetRow)
        refreshPresetHighlight()
        addHairline(wrap)

        val cbSlow = CheckBox(this).apply {
            text = s.slowToggle
            textSize = 15f
            isChecked = settings.slowEnabled
            setTextColor(colText)
            setPadding(dp(4), dp(14), 0, dp(14))
            setOnCheckedChangeListener { _, checked ->
                val suggestedLow = if (checked && settings.slowLimit >= settings.fastLimit - 20) {
                    (settings.fastLimit * 0.72).roundToInt().coerceIn(MIN_SLOW_LIMIT, MAX_SLOW_LIMIT)
                } else settings.slowLimit
                settings = settings.copy(slowEnabled = checked, slowLimit = suggestedLow)
                slowContainer?.visibility = if (checked) View.VISIBLE else View.GONE
                seekSlowLimit?.progress = settings.slowLimit - MIN_SLOW_LIMIT
                tvSlowLimitLabel?.text = String.format(Locale.US, s.slowFmt, settings.slowLimit)
                syncZoneUi()
                store.saveSettings(settings)
            }
        }
        wrap.addView(cbSlow)

        slowContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (settings.slowEnabled) View.VISIBLE else View.GONE
            setPadding(0, dp(4), 0, dp(8))
        }
        tvSlowLimitLabel = TextView(this).apply {
            text = String.format(Locale.US, s.slowFmt, settings.slowLimit)
            textSize = 14f
            fontFeatureSettings = "tnum"
            setTextColor(colBlue)
        }
        slowContainer?.addView(tvSlowLimitLabel)
        seekSlowLimit = SeekBar(this).apply {
            max = MAX_SLOW_LIMIT - MIN_SLOW_LIMIT
            progress = settings.slowLimit - MIN_SLOW_LIMIT
            setPadding(dp(4), dp(10), dp(4), dp(10))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = (MIN_SLOW_LIMIT + p).coerceAtMost(settings.fastLimit - 20)
                    settings = settings.copy(slowLimit = v)
                    tvSlowLimitLabel?.text = String.format(Locale.US, s.slowFmt, v)
                    syncZoneUi()
                    if (fromUser) store.saveSettings(settings)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        slowContainer?.addView(seekSlowLimit)
        wrap.addView(slowContainer)
        body.addView(wrap)
        return page
    }

    private fun buildAlertsSubPage(): View {
        val s = UiStrings.get(settings.langMode)
        val (page, body) = buildSubPageShell(s.alertsTitle)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(16))
        }
        val cbVib = CheckBox(this).apply {
            text = "${s.optVib}\n${s.optVibSub}"
            textSize = 15f
            isChecked = settings.vibrateEnabled
            setTextColor(colText)
            setPadding(dp(6), dp(14), 0, dp(14))
            setOnCheckedChangeListener { _, checked ->
                settings = settings.copy(vibrateEnabled = checked)
                store.saveSettings(settings)
            }
        }
        wrap.addView(cbVib)
        addHairline(wrap)
        val cbBeep = CheckBox(this).apply {
            text = "${s.optSnd}\n${s.optSndSub}"
            textSize = 15f
            isChecked = settings.beepEnabled
            setTextColor(colText)
            setPadding(dp(6), dp(14), 0, dp(14))
            setOnCheckedChangeListener { _, checked ->
                settings = settings.copy(beepEnabled = checked)
                store.saveSettings(settings)
            }
        }
        wrap.addView(cbBeep)
        body.addView(wrap)
        return page
    }

    private fun addRadioOptionRow(parent: LinearLayout, title: String, subtitle: String?, selected: Boolean, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(60)
            setPadding(dp(20), dp(14), dp(20), dp(14))
            setOnClickListener { onClick() }
        }
        val dot = RadioDotView(this, selected, colText, colMuted).apply {
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { rightMargin = dp(18) }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(colText)
        })
        if (!subtitle.isNullOrEmpty()) {
            col.addView(TextView(this).apply {
                text = subtitle
                textSize = 13f
                setTextColor(colMuted)
                setPadding(0, dp(2), 0, 0)
            })
        }
        row.addView(dot)
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        parent.addView(row)
        addHairline(parent)
    }

    private fun buildLanguageSubPage(): View {
        val s = UiStrings.get(settings.langMode)
        val (page, body) = buildSubPageShell(s.langTitle)
        val opts = listOf(
            PaceSettings.LANG_SYSTEM to s.langDefault,
            "en" to "English",
            "zh" to "简体中文",
            "zh-Hant" to "繁體中文",
            "ja" to "日本語"
        )
        opts.forEach { (code, label) ->
            addRadioOptionRow(body, label, null, settings.langMode == code) {
                settings = settings.copy(langMode = code)
                store.saveSettings(settings)
                refreshNavLabels()
                meScrollContainer.removeAllViews()
                meRootView = buildMeTab()
                meScrollContainer.addView(meRootView)
                openSubPage(buildLanguageSubPage())
            }
        }
        return page
    }

    private fun buildNetworkSubPage(): View {
        val s = UiStrings.get(settings.langMode)
        val (page, body) = buildSubPageShell(s.netTitle)
        val opts = listOf(
            Triple(PaceSettings.MIRROR_AUTO, s.mAuto, s.mAutoSub),
            Triple(PaceSettings.MIRROR_DIRECT, s.mDirect, s.mDirectSub),
            Triple(PaceSettings.MIRROR_PROXY, s.mMirror, s.mMirrorSub)
        )
        opts.forEach { (mode, title, sub) ->
            addRadioOptionRow(body, title, sub, settings.mirrorMode == mode) {
                settings = settings.copy(mirrorMode = mode)
                store.saveSettings(settings)
                openSubPage(buildNetworkSubPage())
            }
        }
        return page
    }

    private fun buildAboutSubPage(): View {
        val s = UiStrings.get(settings.langMode)
        val (page, body) = buildSubPageShell(s.aboutTitle)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        wrap.addView(TextView(this).apply {
            text = "PaceLine v$currentVersionName"
            textSize = 16f
            fontFeatureSettings = "tnum"
            setTextColor(colText)
        })
        wrap.addView(TextView(this).apply {
            text = "Apache-2.0 · © 2026 Tong Li (QuietPhoenix)"
            textSize = 13f
            setTextColor(colMuted)
            setPadding(0, dp(6), 0, dp(12))
        })
        wrap.addView(TextView(this).apply {
            text = "github.com/${UpdateChecker.REPO_SLUG}"
            textSize = 14f
            setTextColor(colBlue)
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${UpdateChecker.REPO_SLUG}")))
                } catch (_: Throwable) {}
            }
        })
        body.addView(wrap)
        return page
    }

    private fun runUpdateCheck(currentVersion: String) {
        val s = UiStrings.get(settings.langMode)
        btnCheckUpdate?.isEnabled = false
        btnCheckUpdate?.text = s.updChecking
        btnDownloadApk?.visibility = View.GONE
        tvUpdateNotes?.visibility = View.GONE
        tvUpdateStatus?.setTextColor(colMuted)
        tvUpdateStatus?.text = s.updChecking

        val mode = settings.mirrorMode
        Thread {
            try {
                val res = UpdateChecker.checkLatestRelease(currentVersion, mode)
                pendingRelease = res
                mainHandler.post {
                    btnCheckUpdate?.isEnabled = true
                    btnCheckUpdate?.text = s.updCheck
                    if (res.hasUpdate) {
                        val sizeMb = if (res.apkSizeBytes > 0) String.format(Locale.US, "%.1f MB", res.apkSizeBytes / 1048576.0) else "APK"
                        tvUpdateStatus?.setTextColor(colGreen)
                        tvUpdateStatus?.text = "${String.format(Locale.US, s.updAvailFmt, res.latestTag)} ($sizeMb) · ${res.routeLabel}"
                        if (res.notes.isNotBlank()) {
                            tvUpdateNotes?.text = res.notes
                            tvUpdateNotes?.visibility = View.VISIBLE
                        }
                        btnDownloadApk?.visibility = View.VISIBLE
                    } else {
                        tvUpdateStatus?.setTextColor(colMuted)
                        tvUpdateStatus?.text = "${s.updLatest} (${res.latestTag}) · ${res.routeLabel}"
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    btnCheckUpdate?.isEnabled = true
                    btnCheckUpdate?.text = s.updCheck
                    tvUpdateStatus?.setTextColor(colRed)
                    tvUpdateStatus?.text = String.format(Locale.US, s.updFailFmt, (t.message ?: "network").take(48))
                }
            }
        }.start()
    }

    private fun downloadLatestApk() {
        val rel = pendingRelease ?: return
        btnDownloadApk?.isEnabled = false
        val mode = settings.mirrorMode
        Thread {
            val (bestUrl, _) = UpdateChecker.pickFastestUrl(rel.apkDownloadUrl, mode)
            mainHandler.post {
                btnDownloadApk?.isEnabled = true
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(bestUrl)))
                } catch (_: Throwable) {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(rel.releasePageUrl)))
                    } catch (_: Throwable) {}
                }
            }
        }.start()
    }

    private fun formatZoneLabel(): String =
        if (settings.slowEnabled) {
            getString(R.string.zone_fmt, settings.slowLimit, settings.fastLimit)
        } else {
            getString(R.string.zone_max_fmt, settings.fastLimit)
        }

    private fun syncZoneUi() {
        if (::zoneBar.isInitialized) {
            zoneBar.configure(settings.fastLimit, settings.slowLimit, settings.slowEnabled)
        }
        if (::tvZoneLabel.isInitialized) {
            tvZoneLabel.text = formatZoneLabel()
        }
    }

    private fun refreshPresetHighlight() {
        presetButtons.forEach { (v, b) ->
            if (v == settings.fastLimit) {
                b.background = roundBg(colText, 999)
                b.setTextColor(colBg)
            } else {
                b.background = roundBg(colElevated, 999)
                b.setTextColor(colText)
            }
        }
    }

    private fun refreshModelStatusUi() {
        val s = UiStrings.get(settings.langMode)
        val txt = modelSummaryText(s)
        tvModelStatus?.text = txt
        tvMeModelSub?.text = txt
    }

    private fun initModelsAsync() {
        refreshModelStatusUi()
        if (!ModelDownloader.isModelReady(this)) {
            mainHandler.post {
                tvStateBadge.text = getString(R.string.badge_need_model)
                tvStateBadge.setTextColor(colAmber)
                tvStateBadge.background = roundBg(Color.parseColor("#3B301B"), 999)
                btnToggle.isEnabled = true
                btnToggle.text = getString(R.string.btn_download_model)
                btnToggle.background = roundBg(colText, 999)
                btnToggle.setTextColor(colBg)
            }
            return
        }
        loadModelsFromDiskAsync()
    }

    private fun startModelDownloadAsync() {
        if (modelDownloading.getAndSet(true)) return
        btnToggle.isEnabled = false
        btnToggle.text = getString(R.string.btn_loading)
        btnToggle.background = roundBg(Color.parseColor("#4F525C"), 999)
        modelProgressBar.visibility = View.VISIBLE
        modelProgressBar.progress = 0
        tvStateBadge.text = getString(R.string.badge_loading)
        tvStateBadge.setTextColor(Color.parseColor("#D8D3CC"))
        tvStateBadge.background = roundBg(colStroke, 999)

        val mode = settings.mirrorMode
        Thread {
            try {
                ModelDownloader.downloadAndExtract(this, mode) { pct, route ->
                    mainHandler.post {
                        modelProgressBar.progress = pct
                        if (pct >= 100 || route.isEmpty()) {
                            tvTranscript.text = getString(R.string.model_extracting)
                        } else {
                            tvTranscript.text = getString(R.string.model_downloading_fmt, pct, route)
                        }
                    }
                }
                modelDownloading.set(false)
                mainHandler.post {
                    modelProgressBar.visibility = View.GONE
                    refreshModelStatusUi()
                    loadModelsFromDiskAsync()
                }
            } catch (t: Throwable) {
                modelDownloading.set(false)
                mainHandler.post {
                    modelProgressBar.visibility = View.GONE
                    tvStateBadge.text = getString(R.string.badge_load_failed)
                    tvStateBadge.setTextColor(colRed)
                    tvTranscript.text = getString(R.string.model_failed_fmt, (t.message ?: "network").take(64))
                    btnToggle.isEnabled = true
                    btnToggle.text = getString(R.string.model_retry)
                    btnToggle.background = roundBg(colText, 999)
                    btnToggle.setTextColor(colBg)
                }
            }
        }.start()
    }

    private fun loadModelsFromDiskAsync() {
        val modelDir = ModelDownloader.getModelsDir(this).absolutePath
        Thread {
            try {
                val sileroCfg = SileroVadModelConfig(
                    model = "$modelDir/silero_vad.onnx",
                    threshold = 0.5f,
                    minSilenceDuration = 0.35f,
                    minSpeechDuration = 0.15f,
                    windowSize = VAD_WINDOW,
                    maxSpeechDuration = 20.0f
                )
                val vadCfg = VadModelConfig(
                    sileroVadModelConfig = sileroCfg,
                    sampleRate = SAMPLE_RATE,
                    numThreads = 1,
                    provider = "cpu",
                    debug = false
                )
                vad = Vad(null, vadCfg)

                val transducer = OnlineTransducerModelConfig(
                    encoder = "$modelDir/encoder-epoch-99-avg-1.int8.onnx",
                    decoder = "$modelDir/decoder-epoch-99-avg-1.int8.onnx",
                    joiner = "$modelDir/joiner-epoch-99-avg-1.int8.onnx"
                )
                val modelCfg = OnlineModelConfig(
                    transducer = transducer,
                    tokens = "$modelDir/tokens.txt",
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                )
                val featCfg = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80)
                val recCfg = OnlineRecognizerConfig(
                    featConfig = featCfg,
                    modelConfig = modelCfg,
                    enableEndpoint = false,
                    decodingMethod = "greedy_search"
                )
                recognizer = OnlineRecognizer(null, recCfg)
                modelReady.set(true)

                mainHandler.post {
                    refreshModelStatusUi()
                    tvStateBadge.text = getString(R.string.badge_ready)
                    tvStateBadge.setTextColor(colGreen)
                    tvStateBadge.background = roundBg(Color.parseColor("#15241C"), 999)
                    tvTranscript.text = getString(R.string.tx_hint)
                    btnToggle.isEnabled = true
                    btnToggle.text = getString(R.string.btn_start)
                    btnToggle.background = roundBg(colText, 999)
                    btnToggle.setTextColor(colBg)
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    tvStateBadge.text = getString(R.string.badge_load_failed)
                    tvStateBadge.setTextColor(colRed)
                    tvTranscript.text = getString(R.string.err_fmt, t.message ?: t.javaClass.simpleName)
                    btnToggle.isEnabled = true
                    btnToggle.text = getString(R.string.model_retry)
                    btnToggle.background = roundBg(colText, 999)
                    btnToggle.setTextColor(colBg)
                }
            }
        }.start()
    }

    private fun checkPermissionAndStart() {
        if (!modelReady.get()) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
            return
        }
        startListening()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_AUDIO && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startListening()
        } else {
            tvTranscript.text = getString(R.string.tx_need_perm)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startListening() {
        if (running.getAndSet(true)) return
        overTicks = 0
        slowTicks = 0
        fastAlertActive = false
        slowAlertActive = false

        sessActiveSec = 0.0
        sessRateSum = 0L
        sessRateSamples = 0
        sessInZoneSamples = 0
        sessPeakCpm = 0
        sessFastAlerts = 0
        sessSlowAlerts = 0

        btnToggle.text = getString(R.string.btn_stop)
        btnToggle.background = roundBg(colRed, 999)
        btnToggle.setTextColor(colText)
        tvStateBadge.text = getString(R.string.badge_listening)
        tvStateBadge.setTextColor(Color.parseColor("#D8D3CC"))
        tvStateBadge.background = roundBg(colStroke, 999)
        tvSegRate.text = getString(R.string.seg_rate_empty)
        tvTranscript.text = getString(R.string.tx_waiting)

        workerThread = Thread {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
            )
            val recordBufSize = maxOf(minBuf, VAD_WINDOW * 8 * 2)
            val audioRecord = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                recordBufSize
            )
            val shortBuf = ShortArray(VAD_WINDOW)
            val floatBuf = FloatArray(VAD_WINDOW)
            val localVad = vad ?: run {
                running.set(false)
                return@Thread
            }
            val localRec = recognizer ?: run {
                running.set(false)
                return@Thread
            }
            localVad.reset()
            var stream: OnlineStream = localRec.createStream()
            var prevSegChars = 0
            var segActiveS = 0.0
            var activeTimeMs = 0.0
            var continuousSpeechS = 0.0
            var prevSpeaking = false
            var silenceRunMs = 0.0
            val committedText = StringBuilder()
            var currentText = ""

            var emaS = 0.0
            var emaW = 0.0
            var lastUiMs = 0L

            try {
                audioRecord.startRecording()
                while (running.get()) {
                    val read = audioRecord.read(shortBuf, 0, VAD_WINDOW)
                    if (read <= 0) continue
                    for (i in 0 until read) {
                        floatBuf[i] = shortBuf[i] / 32768.0f
                    }
                    val frame = if (read == VAD_WINDOW) floatBuf else floatBuf.copyOf(read)
                    val frameMs = (read * 1000.0) / SAMPLE_RATE
                    val dtS = frameMs / 1000.0

                    localVad.acceptWaveform(frame)
                    while (!localVad.empty()) {
                        localVad.pop()
                    }
                    val speaking = localVad.isSpeechDetected()
                    var dChars = 0
                    if (speaking) {
                        activeTimeMs += frameMs
                        segActiveS += dtS
                        continuousSpeechS += dtS
                        silenceRunMs = 0.0
                        stream.acceptWaveform(frame, SAMPLE_RATE)
                        while (localRec.isReady(stream)) {
                            localRec.decode(stream)
                        }
                        val txt = localRec.getResult(stream).text.trim()
                        currentText = txt
                        val charsNow = zhCharRegex.findAll(txt).count()
                        if (charsNow > prevSegChars) {
                            dChars = charsNow - prevSegChars
                            prevSegChars = charsNow
                        }
                        val decay = exp(-dtS / EMA_TAU_S)
                        emaS = emaS * decay + dChars
                        emaW = emaW * decay + dtS
                    } else {
                        continuousSpeechS = 0.0
                        if (prevSpeaking) {
                            silenceRunMs += frameMs
                            if (silenceRunMs >= 350.0) {
                                if (currentText.isNotEmpty()) {
                                    if (committedText.isNotEmpty()) committedText.append(" ")
                                    committedText.append(currentText)
                                    if (committedText.length > 140) {
                                        committedText.delete(0, committedText.length - 120)
                                    }
                                    currentText = ""
                                }
                                stream.release()
                                stream = localRec.createStream()
                                prevSegChars = 0
                                segActiveS = 0.0
                                silenceRunMs = 0.0
                            } else {
                                stream.acceptWaveform(frame, SAMPLE_RATE)
                                while (localRec.isReady(stream)) {
                                    localRec.decode(stream)
                                }
                            }
                        }
                    }
                    prevSpeaking = speaking

                    val rateCpm = if (emaW >= EMA_W_MIN_S) {
                        ((emaS / emaW) * 60.0).roundToInt()
                    } else 0

                    val segRateCpm = if (prevSegChars >= SEG_MIN_CHARS && segActiveS >= SEG_MIN_ACTIVE_S) {
                        ((prevSegChars / segActiveS) * 60.0).roundToInt()
                    } else null

                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastUiMs >= 180L) {
                        lastUiMs = nowMs
                        val displaySnippet = buildString {
                            if (committedText.isNotEmpty()) append(committedText)
                            if (currentText.isNotEmpty()) {
                                if (isNotEmpty()) append(" ")
                                append(currentText)
                            }
                        }.takeLast(68)
                        val uiRate = rateCpm
                        val uiSegRate = segRateCpm
                        val uiSpeak = speaking
                        val uiActiveS = activeTimeMs / 1000.0
                        val uiContS = continuousSpeechS
                        mainHandler.post {
                            if (!running.get()) return@post
                            updateLiveUi(uiRate, uiSegRate, uiSpeak, uiActiveS, uiContS, displaySnippet)
                        }
                    }
                }
            } finally {
                try { audioRecord.stop() } catch (_: Throwable) {}
                audioRecord.release()
                try { stream.release() } catch (_: Throwable) {}
            }
        }.apply { start() }
    }

    private fun stopListening() {
        val wasRunning = running.getAndSet(false)
        overTicks = 0
        slowTicks = 0
        fastAlertActive = false
        slowAlertActive = false
        try { workerThread?.join(500) } catch (_: Throwable) {}
        workerThread = null

        if (wasRunning && sessRateSamples > 0 && sessActiveSec >= 2.0) {
            val avg = (sessRateSum.toDouble() / sessRateSamples).roundToInt()
            val zonePct = ((sessInZoneSamples.toDouble() / sessRateSamples) * 100.0).roundToInt()
            store.addSession(
                PaceSessionRecord(
                    timestampMs = System.currentTimeMillis(),
                    activeSec = sessActiveSec,
                    avgCpm = avg,
                    peakCpm = sessPeakCpm,
                    inZonePct = zonePct,
                    fastAlerts = sessFastAlerts,
                    slowAlerts = sessSlowAlerts
                )
            )
            refreshStatsUi()
        }

        btnToggle.text = getString(R.string.btn_start)
        btnToggle.background = roundBg(colText, 999)
        btnToggle.setTextColor(colBg)
        tvVadState.text = getString(R.string.vad_stopped)
        zoneBar.updateRate(0)
        statusCard.background = roundBg(colSurface, 28)
        tvStateBadge.text = getString(R.string.badge_ready)
        tvStateBadge.setTextColor(colGreen)
        tvStateBadge.background = roundBg(Color.parseColor("#15241C"), 999)
    }

    private fun updateLiveUi(
        rateCpm: Int,
        segRateCpm: Int?,
        speaking: Boolean,
        activeSec: Double,
        contSpeechS: Double,
        snippet: String
    ) {
        sessActiveSec = activeSec
        tvRate.text = rateCpm.toString()
        zoneBar.updateRate(rateCpm)
        tvSegRate.text = if (segRateCpm != null) getString(R.string.seg_rate_fmt, segRateCpm) else getString(R.string.seg_rate_empty)
        tvVadState.text = if (speaking) {
            getString(R.string.vad_speaking_fmt, activeSec)
        } else {
            getString(R.string.vad_silence_fmt, activeSec)
        }
        if (snippet.isNotEmpty()) tvTranscript.text = snippet

        val fastLim = settings.fastLimit
        val slowEnabled = settings.slowEnabled
        val slowLim = settings.slowLimit

        if (rateCpm > 0 && speaking) {
            sessRateSum += rateCpm
            sessRateSamples += 1
            if (rateCpm > sessPeakCpm) sessPeakCpm = rateCpm
            val inZone = rateCpm <= fastLim && (!slowEnabled || rateCpm >= slowLim)
            if (inZone) sessInZoneSamples += 1
        }

        // Fast alert hysteresis + debounce
        val wasFastAlert = fastAlertActive
        if (fastAlertActive) {
            if (rateCpm <= fastLim) {
                fastAlertActive = false
                overTicks = 0
            }
        } else {
            if (rateCpm > fastLim + HYST_DELTA) {
                overTicks += 1
                if (overTicks >= DEBOUNCE_TICKS) {
                    fastAlertActive = true
                }
            } else {
                overTicks = 0
            }
        }
        if (fastAlertActive && !wasFastAlert) sessFastAlerts += 1

        // Asymmetric slow-pace detection (continuous active speech >= 1.2s + ~2.5s debounce)
        val wasSlowAlert = slowAlertActive
        if (slowEnabled && speaking && contSpeechS >= SLOW_MIN_CONT_SPEECH_S && rateCpm in 1 until slowLim) {
            slowTicks += 1
            if (slowTicks >= SLOW_DEBOUNCE_TICKS) {
                slowAlertActive = true
            }
        } else {
            slowTicks = 0
            slowAlertActive = false
        }
        if (slowAlertActive && !wasSlowAlert) sessSlowAlerts += 1

        when {
            rateCpm == 0 -> {
                statusCard.background = roundBg(colSurface, 28)
                tvStateBadge.text = if (speaking) getString(R.string.badge_sampling) else getString(R.string.badge_waiting)
                tvStateBadge.setTextColor(Color.parseColor("#D8D3CC"))
                tvStateBadge.background = roundBg(colStroke, 999)
            }
            fastAlertActive -> {
                statusCard.background = roundBg(Color.parseColor("#2B1517"), 28)
                tvStateBadge.text = getString(R.string.badge_alert)
                tvStateBadge.setTextColor(colRed)
                tvStateBadge.background = roundBg(Color.parseColor("#421E21"), 999)
                triggerFastAlert()
            }
            rateCpm > fastLim -> {
                statusCard.background = roundBg(Color.parseColor("#272013"), 28)
                tvStateBadge.text = getString(R.string.badge_fast)
                tvStateBadge.setTextColor(colAmber)
                tvStateBadge.background = roundBg(Color.parseColor("#3B301B"), 999)
            }
            slowAlertActive -> {
                statusCard.background = roundBg(Color.parseColor("#131E2D"), 28)
                tvStateBadge.text = getString(R.string.badge_slow)
                tvStateBadge.setTextColor(colBlue)
                tvStateBadge.background = roundBg(Color.parseColor("#1A2B42"), 999)
                triggerSlowCue()
            }
            else -> {
                statusCard.background = roundBg(Color.parseColor("#13231A"), 28)
                tvStateBadge.text = getString(R.string.badge_comfort)
                tvStateBadge.setTextColor(colGreen)
                tvStateBadge.background = roundBg(Color.parseColor("#1B3626"), 999)
            }
        }
    }

    private fun getVibrator(): Vibrator? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    } catch (_: Throwable) {
        null
    }

    private fun triggerFastAlert() {
        val now = System.currentTimeMillis()
        if (now - lastFastAlertMs < FAST_ALERT_COOLDOWN_MS) return
        lastFastAlertMs = now
        if (settings.vibrateEnabled) {
            try {
                val vib = getVibrator()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib?.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vib?.vibrate(180)
                }
            } catch (_: Throwable) {}
        }
        if (settings.beepEnabled) {
            try {
                val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55)
                tg.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                mainHandler.postDelayed({ tg.release() }, 250)
            } catch (_: Throwable) {}
        }
    }

    private fun triggerSlowCue() {
        val now = System.currentTimeMillis()
        if (now - lastSlowAlertMs < SLOW_ALERT_COOLDOWN_MS) return
        lastSlowAlertMs = now
        if (settings.vibrateEnabled) {
            try {
                val vib = getVibrator()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib?.vibrate(VibrationEffect.createOneShot(60, 80))
                } else {
                    @Suppress("DEPRECATION")
                    vib?.vibrate(60)
                }
            } catch (_: Throwable) {}
        }
    }

    override fun onDestroy() {
        stopListening()
        try { vad?.release() } catch (_: Throwable) {}
        try { recognizer?.release() } catch (_: Throwable) {}
        super.onDestroy()
    }
}

/**
 * Minimal horizontal target-zone strip with a live pace marker dot.
 */
private class ZoneBarView(context: Context) : View(context) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2C2825") }
    private val zonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1D4E34") }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val rect = RectF()

    private var fastLimit = 220
    private var slowLimit = 160
    private var slowEnabled = false
    private var currentRate = 0

    private val minScale = 60f
    private val maxScale = 360f

    fun configure(fast: Int, slow: Int, slowOn: Boolean) {
        fastLimit = fast
        slowLimit = slow
        slowEnabled = slowOn
        invalidate()
    }

    fun updateRate(rate: Int) {
        if (currentRate != rate) {
            currentRate = rate
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val barH = h * 0.36f
        val top = (h - barH) / 2f
        val radius = barH / 2f

        rect.set(0f, top, w, top + barH)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)

        fun frac(v: Float): Float = ((v - minScale) / (maxScale - minScale)).coerceIn(0f, 1f)

        val zoneStart = if (slowEnabled) frac(slowLimit.toFloat()) * w else 0f
        val zoneEnd = frac(fastLimit.toFloat()) * w
        rect.set(zoneStart, top, zoneEnd.coerceAtLeast(zoneStart + barH), top + barH)
        canvas.drawRoundRect(rect, radius, radius, zonePaint)

        if (currentRate > 0) {
            val x = frac(currentRate.toFloat()) * w
            dotPaint.color = when {
                currentRate > fastLimit + 15 -> Color.parseColor("#FF6B66")
                currentRate > fastLimit -> Color.parseColor("#F5B841")
                slowEnabled && currentRate < slowLimit -> Color.parseColor("#5B9BF0")
                else -> Color.parseColor("#0EBC5F")
            }
            val dotR = h * 0.42f
            canvas.drawCircle(x.coerceIn(dotR, w - dotR), h / 2f, dotR, dotPaint)
        }
    }
}


private class RadioDotView(
    context: Context,
    private val selected: Boolean,
    private val activeColor: Int,
    private val idleColor: Int
) : View(context) {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.resources.displayMetrics.density * 2f
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = (minOf(width, height) / 2f) - stroke.strokeWidth
        stroke.color = if (selected) activeColor else idleColor
        canvas.drawCircle(cx, cy, r, stroke)
        if (selected) {
            fill.color = activeColor
            canvas.drawCircle(cx, cy, r * 0.52f, fill)
        }
    }
}

private class LineIconView(
    context: Context,
    private val type: Int,
    initialTint: Int
) : View(context) {
    companion object {
        const val ICON_STATS = 1
        const val ICON_GAUGE = 2
        const val ICON_USER = 3
        const val ICON_UPDATE = 4
        const val ICON_BOOK = 5
        const val ICON_DB = 6
        const val ICON_BELL = 7
        const val ICON_GLOBE = 8
        const val ICON_NET = 9
        const val ICON_INFO = 10
        const val ICON_BACK = 11
    }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = initialTint
    }
    private val path = Path()
    private val rect = RectF()

    fun setTint(c: Int) {
        p.color = c
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val s = minOf(w, h) / 24f
        p.strokeWidth = 1.9f * s
        path.reset()

        when (type) {
            ICON_STATS -> {
                canvas.drawLine(3*s, 20*s, 21*s, 20*s, p)
                canvas.drawLine(7*s, 17*s, 7*s, 11*s, p)
                canvas.drawLine(12*s, 17*s, 12*s, 6*s, p)
                canvas.drawLine(17*s, 17*s, 17*s, 13*s, p)
            }
            ICON_GAUGE -> {
                rect.set(3*s, 5*s, 21*s, 23*s)
                canvas.drawArc(rect, 195f, 150f, false, p)
                canvas.drawLine(12*s, 15*s, 16*s, 10*s, p)
            }
            ICON_USER -> {
                canvas.drawCircle(12*s, 8*s, 4*s, p)
                rect.set(5*s, 15*s, 19*s, 26*s)
                canvas.drawArc(rect, 180f, 180f, false, p)
            }
            ICON_UPDATE -> {
                rect.set(4*s, 4*s, 20*s, 20*s)
                canvas.drawArc(rect, 210f, 290f, false, p)
                canvas.drawLine(4*s, 4*s, 4*s, 9*s, p)
                canvas.drawLine(4*s, 9*s, 9*s, 9*s, p)
            }
            ICON_BOOK -> {
                rect.set(5*s, 3*s, 19*s, 21*s)
                canvas.drawRoundRect(rect, 2*s, 2*s, p)
                canvas.drawLine(9*s, 8*s, 15*s, 8*s, p)
                canvas.drawLine(9*s, 12*s, 15*s, 12*s, p)
            }
            ICON_DB -> {
                rect.set(4*s, 4*s, 20*s, 9*s)
                canvas.drawOval(rect, p)
                canvas.drawLine(4*s, 6.5f*s, 4*s, 17.5f*s, p)
                canvas.drawLine(20*s, 6.5f*s, 20*s, 17.5f*s, p)
                rect.set(4*s, 10*s, 20*s, 15*s)
                canvas.drawArc(rect, 0f, 180f, false, p)
                rect.set(4*s, 15*s, 20*s, 20*s)
                canvas.drawArc(rect, 0f, 180f, false, p)
            }
            ICON_BELL -> {
                rect.set(6*s, 4*s, 18*s, 16*s)
                canvas.drawArc(rect, 180f, 180f, false, p)
                canvas.drawLine(6*s, 10*s, 4.5f*s, 17*s, p)
                canvas.drawLine(18*s, 10*s, 19.5f*s, 17*s, p)
                canvas.drawLine(4*s, 17*s, 20*s, 17*s, p)
                canvas.drawLine(10*s, 20*s, 14*s, 20*s, p)
            }
            ICON_GLOBE -> {
                canvas.drawCircle(12*s, 12*s, 9*s, p)
                canvas.drawLine(3*s, 12*s, 21*s, 12*s, p)
                rect.set(8*s, 3*s, 16*s, 21*s)
                canvas.drawOval(rect, p)
            }
            ICON_NET -> {
                canvas.drawCircle(12*s, 12*s, 3*s, p)
                canvas.drawLine(12*s, 3*s, 12*s, 7*s, p)
                canvas.drawLine(12*s, 17*s, 12*s, 21*s, p)
                canvas.drawLine(3*s, 12*s, 7*s, 12*s, p)
                canvas.drawLine(17*s, 12*s, 21*s, 12*s, p)
            }
            ICON_INFO -> {
                canvas.drawCircle(12*s, 12*s, 9*s, p)
                canvas.drawLine(12*s, 11*s, 12*s, 16.5f*s, p)
                canvas.drawLine(12*s, 7.5f*s, 12*s, 8.2f*s, p)
            }
            ICON_BACK -> {
                canvas.drawLine(15*s, 5*s, 8*s, 12*s, p)
                canvas.drawLine(8*s, 12*s, 15*s, 19*s, p)
            }
        }
    }
}
