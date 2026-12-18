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
    private lateinit var tabViews: List<View>
    private lateinit var navButtons: List<TextView>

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

    // Me tab views
    private lateinit var tvUpdateStatus: TextView
    private lateinit var tvUpdateNotes: TextView
    private lateinit var btnCheckUpdate: Button
    private lateinit var btnDownloadApk: Button
    private lateinit var tvModelStatus: TextView
    private lateinit var btnRedownloadModel: Button
    private lateinit var tvLimitLabel: TextView
    private lateinit var seekLimit: SeekBar
    private lateinit var presetButtons: List<Pair<Int, Button>>
    private lateinit var slowContainer: LinearLayout
    private lateinit var tvSlowLimitLabel: TextView
    private lateinit var seekSlowLimit: SeekBar
    private lateinit var mirrorButtons: List<Pair<String, Button>>
    private var pendingRelease: ReleaseCheckResult? = null

    private val zhCharRegex = Regex("[\\u4e00-\\u9fff]")

    private val colBg = Color.parseColor("#0F0F12")
    private val colSurface = Color.parseColor("#18181F")
    private val colElevated = Color.parseColor("#252530")
    private val colStroke = Color.parseColor("#2A2A35")
    private val colText = Color.WHITE
    private val colMuted = Color.parseColor("#9A9AA8")
    private val colDim = Color.parseColor("#7D7D8C")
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
        val meView = buildMeTab()

        tabViews = listOf(statsView, liveView, meView)
        tabViews.forEach { contentFrame.addView(it) }
        shell.addView(contentFrame)

        // Subtle divider above bottom nav
        shell.addView(View(this).apply {
            setBackgroundColor(Color.parseColor("#1F1F28"))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        // 3-tab bottom navigation bar
        val navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#131319"))
            setPadding(dp(8), dp(6), dp(8), dp(14))
        }
        val labels = listOf(R.string.tab_stats, R.string.tab_live, R.string.tab_me)
        navButtons = labels.mapIndexed { idx, resId ->
            TextView(this).apply {
                text = getString(resId)
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(10), dp(8), dp(10))
                setOnClickListener { switchTab(idx) }
            }.also {
                navBar.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
        }
        shell.addView(navBar)
        return shell
    }

    private fun switchTab(idx: Int) {
        activeTab = idx
        tabViews.forEachIndexed { i, v -> v.visibility = if (i == idx) View.VISIBLE else View.GONE }
        navButtons.forEachIndexed { i, b ->
            if (i == idx) {
                b.setTextColor(colText)
                b.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                b.background = roundBg(colElevated, 14)
            } else {
                b.setTextColor(colMuted)
                b.typeface = Typeface.DEFAULT
                b.background = null
            }
        }
        if (idx == TAB_STATS) refreshStatsUi()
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
            setTextColor(Color.parseColor("#D8D8E6"))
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
            setTextColor(Color.parseColor("#C7C7D4"))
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
            setTextColor(Color.parseColor("#D8D8E6"))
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

    private fun buildMeTab(): View {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(colBg)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(42), dp(20), dp(28))
        }
        scroll.addView(root)

        // Header / Version
        val pkgInfo = try { packageManager.getPackageInfo(packageName, 0) } catch (_: Throwable) { null }
        val vName = pkgInfo?.versionName ?: "0.3.0"
        val vCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) (pkgInfo?.longVersionCode ?: 3L) else 3L
        root.addView(TextView(this).apply {
            text = getString(R.string.header_title)
            textSize = 24f
            setTextColor(colText)
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.me_version_fmt, vName, vCode)
            textSize = 13f
            fontFeatureSettings = "tnum"
            setTextColor(colMuted)
            setPadding(0, dp(2), 0, dp(18))
        })

        // 1. Check for Updates card (prominent at top)
        val updateCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(colSurface, 20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val updHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        updHeader.addView(TextView(this).apply {
            text = getString(R.string.me_update_title)
            textSize = 15f
            setTextColor(colText)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        btnCheckUpdate = Button(this).apply {
            text = getString(R.string.me_update_check)
            textSize = 13f
            isAllCaps = false
            setTextColor(colBg)
            background = roundBg(colText, 999)
            setPadding(dp(14), dp(4), dp(14), dp(4))
            setOnClickListener { runUpdateCheck(vName) }
        }
        updHeader.addView(btnCheckUpdate, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)
        ))
        updateCard.addView(updHeader)

        tvUpdateStatus = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(colMuted)
            visibility = View.GONE
            setPadding(0, dp(8), 0, 0)
        }
        updateCard.addView(tvUpdateStatus)

        tvUpdateNotes = TextView(this).apply {
            text = ""
            textSize = 12f
            setTextColor(colDim)
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        updateCard.addView(tvUpdateNotes)

        btnDownloadApk = Button(this).apply {
            text = getString(R.string.me_update_download)
            textSize = 13f
            isAllCaps = false
            setTextColor(colBg)
            background = roundBg(colGreen, 999)
            visibility = View.GONE
            setOnClickListener { downloadLatestApk() }
        }
        updateCard.addView(btnDownloadApk, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(40)
        ).apply { topMargin = dp(10) })

        root.addView(updateCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })

        // 2. Usage Guide row
        val guideCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg(colSurface, 20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(getString(R.string.me_guide_title))
                    .setMessage(getString(R.string.me_guide_body))
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
        guideCard.addView(TextView(this).apply {
            text = getString(R.string.me_guide_title)
            textSize = 15f
            setTextColor(colText)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        guideCard.addView(TextView(this).apply {
            text = getString(R.string.me_guide_open)
            textSize = 13f
            setTextColor(colMuted)
        })
        root.addView(guideCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })

        // 2.5 Offline Model management row (thin APK)
        val modelCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundBg(colSurface, 20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val modelCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        modelCol.addView(TextView(this).apply {
            text = getString(R.string.me_model_title)
            textSize = 15f
            setTextColor(colText)
        })
        tvModelStatus = TextView(this).apply {
            text = getString(R.string.me_model_missing)
            textSize = 12f
            fontFeatureSettings = "tnum"
            setTextColor(colMuted)
            setPadding(0, dp(2), 0, 0)
        }
        modelCol.addView(tvModelStatus)
        modelCard.addView(modelCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        btnRedownloadModel = Button(this).apply {
            text = getString(R.string.me_model_redownload)
            textSize = 12f
            isAllCaps = false
            setTextColor(colText)
            background = roundBg(colElevated, 999)
            setPadding(dp(12), dp(4), dp(12), dp(4))
            setOnClickListener {
                if (running.get()) stopListening()
                modelReady.set(false)
                ModelDownloader.deleteModels(this@MainActivity)
                refreshModelStatusUi()
                switchTab(TAB_LIVE)
                startModelDownloadAsync()
            }
        }
        modelCard.addView(btnRedownloadModel, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)
        ))
        root.addView(modelCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })

        // 3. Pace Settings card
        val cfgCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(colSurface, 20)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        cfgCard.addView(TextView(this).apply {
            text = getString(R.string.me_settings_title)
            textSize = 15f
            setTextColor(colText)
            setPadding(0, 0, 0, dp(10))
        })

        tvLimitLabel = TextView(this).apply {
            text = getString(R.string.limit_fmt, settings.fastLimit)
            textSize = 14f
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#D8D8E6"))
        }
        cfgCard.addView(tvLimitLabel)

        seekLimit = SeekBar(this).apply {
            max = MAX_LIMIT - MIN_LIMIT
            progress = settings.fastLimit - MIN_LIMIT
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = MIN_LIMIT + p
                    settings = settings.copy(fastLimit = v)
                    tvLimitLabel.text = getString(R.string.limit_fmt, v)
                    refreshPresetHighlight()
                    syncZoneUi()
                    if (fromUser) store.saveSettings(settings)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        cfgCard.addView(seekLimit)

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(12))
        }
        val presets = listOf(
            180 to getString(R.string.preset_calm),
            220 to getString(R.string.preset_normal),
            260 to getString(R.string.preset_explain)
        )
        presetButtons = presets.mapIndexed { idx, (valLimit, label) ->
            val b = Button(this).apply {
                text = label
                textSize = 13f
                isAllCaps = false
                setOnClickListener {
                    settings = settings.copy(fastLimit = valLimit)
                    seekLimit.progress = valLimit - MIN_LIMIT
                    tvLimitLabel.text = getString(R.string.limit_fmt, valLimit)
                    refreshPresetHighlight()
                    syncZoneUi()
                    store.saveSettings(settings)
                }
            }
            presetRow.addView(b, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                if (idx > 0) leftMargin = dp(8)
            })
            valLimit to b
        }
        cfgCard.addView(presetRow)
        refreshPresetHighlight()

        // Optional slow-pace cue
        val cbSlow = CheckBox(this).apply {
            text = getString(R.string.slow_toggle)
            textSize = 14f
            isChecked = settings.slowEnabled
            setTextColor(Color.parseColor("#D6D6E2"))
            setOnCheckedChangeListener { _, checked ->
                val suggestedLow = if (checked && settings.slowLimit >= settings.fastLimit - 20) {
                    (settings.fastLimit * 0.72).roundToInt().coerceIn(MIN_SLOW_LIMIT, MAX_SLOW_LIMIT)
                } else settings.slowLimit
                settings = settings.copy(slowEnabled = checked, slowLimit = suggestedLow)
                slowContainer.visibility = if (checked) View.VISIBLE else View.GONE
                seekSlowLimit.progress = settings.slowLimit - MIN_SLOW_LIMIT
                tvSlowLimitLabel.text = getString(R.string.slow_limit_fmt, settings.slowLimit)
                syncZoneUi()
                store.saveSettings(settings)
            }
        }
        cfgCard.addView(cbSlow)

        slowContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (settings.slowEnabled) View.VISIBLE else View.GONE
            setPadding(0, dp(4), 0, dp(8))
        }
        tvSlowLimitLabel = TextView(this).apply {
            text = getString(R.string.slow_limit_fmt, settings.slowLimit)
            textSize = 13f
            fontFeatureSettings = "tnum"
            setTextColor(colBlue)
        }
        slowContainer.addView(tvSlowLimitLabel)
        seekSlowLimit = SeekBar(this).apply {
            max = MAX_SLOW_LIMIT - MIN_SLOW_LIMIT
            progress = settings.slowLimit - MIN_SLOW_LIMIT
            setPadding(dp(4), dp(8), dp(4), dp(8))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = (MIN_SLOW_LIMIT + p).coerceAtMost(settings.fastLimit - 20)
                    settings = settings.copy(slowLimit = v)
                    tvSlowLimitLabel.text = getString(R.string.slow_limit_fmt, v)
                    syncZoneUi()
                    if (fromUser) store.saveSettings(settings)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        slowContainer.addView(seekSlowLimit)
        cfgCard.addView(slowContainer)

        // Alert toggles
        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val cbVib = CheckBox(this).apply {
            text = getString(R.string.opt_vibrate)
            textSize = 14f
            isChecked = settings.vibrateEnabled
            setTextColor(Color.parseColor("#D6D6E2"))
            setOnCheckedChangeListener { _, checked ->
                settings = settings.copy(vibrateEnabled = checked)
                store.saveSettings(settings)
            }
        }
        val cbBeep = CheckBox(this).apply {
            text = getString(R.string.opt_beep)
            textSize = 14f
            isChecked = settings.beepEnabled
            setTextColor(Color.parseColor("#D6D6E2"))
            setOnCheckedChangeListener { _, checked ->
                settings = settings.copy(beepEnabled = checked)
                store.saveSettings(settings)
            }
        }
        toggleRow.addView(cbVib, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        toggleRow.addView(cbBeep, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        cfgCard.addView(toggleRow)

        // Download route / mirror selector
        cfgCard.addView(TextView(this).apply {
            text = getString(R.string.mirror_label)
            textSize = 13f
            setTextColor(colMuted)
            setPadding(0, dp(6), 0, dp(6))
        })
        val mirrorRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val mirrors = listOf(
            PaceSettings.MIRROR_AUTO to getString(R.string.mirror_auto),
            PaceSettings.MIRROR_DIRECT to getString(R.string.mirror_direct),
            PaceSettings.MIRROR_PROXY to getString(R.string.mirror_proxy)
        )
        mirrorButtons = mirrors.mapIndexed { idx, (mode, label) ->
            val b = Button(this).apply {
                text = label
                textSize = 12f
                isAllCaps = false
                setOnClickListener {
                    settings = settings.copy(mirrorMode = mode)
                    refreshMirrorHighlight()
                    store.saveSettings(settings)
                }
            }
            mirrorRow.addView(b, LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                if (idx > 0) leftMargin = dp(8)
            })
            mode to b
        }
        cfgCard.addView(mirrorRow)
        refreshMirrorHighlight()

        root.addView(cfgCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        // Attribution footer
        root.addView(TextView(this).apply {
            text = getString(R.string.about_license)
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(colDim)
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.about_repo)
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(colMuted)
            setPadding(0, dp(4), 0, dp(8))
            setOnClickListener {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/${UpdateChecker.REPO_SLUG}")))
                } catch (_: Throwable) {}
            }
        })

        return scroll
    }

    private fun runUpdateCheck(currentVersion: String) {
        btnCheckUpdate.isEnabled = false
        btnCheckUpdate.text = getString(R.string.me_update_checking)
        btnDownloadApk.visibility = View.GONE
        tvUpdateNotes.visibility = View.GONE
        tvUpdateStatus.visibility = View.VISIBLE
        tvUpdateStatus.setTextColor(colMuted)
        tvUpdateStatus.text = getString(R.string.me_update_checking)

        val mode = settings.mirrorMode
        Thread {
            try {
                val res = UpdateChecker.checkLatestRelease(currentVersion, mode)
                pendingRelease = res
                mainHandler.post {
                    btnCheckUpdate.isEnabled = true
                    btnCheckUpdate.text = getString(R.string.me_update_check)
                    val routeStr = getString(R.string.me_update_route_fmt, res.routeLabel)
                    if (res.hasUpdate) {
                        val sizeMb = if (res.apkSizeBytes > 0) String.format(Locale.US, "%.1f MB", res.apkSizeBytes / 1048576.0) else "APK"
                        tvUpdateStatus.setTextColor(colGreen)
                        tvUpdateStatus.text = "${getString(R.string.me_update_available_fmt, res.latestTag, sizeMb)} · $routeStr"
                        if (res.notes.isNotBlank()) {
                            tvUpdateNotes.text = res.notes
                            tvUpdateNotes.visibility = View.VISIBLE
                        }
                        btnDownloadApk.visibility = View.VISIBLE
                    } else {
                        tvUpdateStatus.setTextColor(colMuted)
                        tvUpdateStatus.text = "${getString(R.string.me_update_latest)} (${res.latestTag}) · $routeStr"
                    }
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    btnCheckUpdate.isEnabled = true
                    btnCheckUpdate.text = getString(R.string.me_update_check)
                    tvUpdateStatus.setTextColor(colRed)
                    tvUpdateStatus.text = getString(R.string.me_update_error_fmt, (t.message ?: "network").take(48))
                }
            }
        }.start()
    }

    private fun downloadLatestApk() {
        val rel = pendingRelease ?: return
        btnDownloadApk.isEnabled = false
        val mode = settings.mirrorMode
        Thread {
            val (bestUrl, _) = UpdateChecker.pickFastestUrl(rel.apkDownloadUrl, mode)
            mainHandler.post {
                btnDownloadApk.isEnabled = true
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
                b.setTextColor(Color.parseColor("#D8D8E6"))
            }
        }
    }

    private fun refreshMirrorHighlight() {
        mirrorButtons.forEach { (mode, b) ->
            if (mode == settings.mirrorMode) {
                b.background = roundBg(colText, 999)
                b.setTextColor(colBg)
            } else {
                b.background = roundBg(colElevated, 999)
                b.setTextColor(Color.parseColor("#D8D8E6"))
            }
        }
    }

    private fun refreshModelStatusUi() {
        if (!::tvModelStatus.isInitialized) return
        if (ModelDownloader.isModelReady(this)) {
            val mb = ModelDownloader.getModelSizeBytes(this) / 1048576.0
            tvModelStatus.text = getString(R.string.me_model_ready_fmt, mb)
        } else {
            tvModelStatus.text = getString(R.string.me_model_missing)
        }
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
        tvStateBadge.setTextColor(Color.parseColor("#D8D8E6"))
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
        tvStateBadge.setTextColor(Color.parseColor("#D8D8E6"))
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
                tvStateBadge.setTextColor(Color.parseColor("#D8D8E6"))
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
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2A2A35") }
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
