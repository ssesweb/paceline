package top.quietphoenix.yusuchi

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.exp
import kotlin.math.roundToInt

class MainActivity : Activity() {

    private companion object {
        const val REQ_AUDIO = 1001
        const val SAMPLE_RATE = 16000
        const val VAD_WINDOW = 512 // 32ms
        const val EMA_TAU_S = 2.0
        const val EMA_W_MIN_S = 1.0
        const val HYST_DELTA = 15
        const val DEBOUNCE_TICKS = 2 // 2 * 180ms = 360ms
        const val SEG_MIN_CHARS = 4
        const val SEG_MIN_ACTIVE_S = 1.0
        const val ALERT_COOLDOWN_MS = 2500L
        const val MIN_LIMIT = 120
        const val MAX_LIMIT = 340
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val running = AtomicBoolean(false)
    private val modelReady = AtomicBoolean(false)

    private var vad: Vad? = null
    private var recognizer: OnlineRecognizer? = null
    private var workerThread: Thread? = null

    private var targetLimit = 220
    private var vibrateEnabled = true
    private var beepEnabled = false
    private var lastAlertAtMs = 0L
    private var overTicks = 0
    private var alertActive = false

    private lateinit var statusCard: LinearLayout
    private lateinit var tvStateBadge: TextView
    private lateinit var tvRate: TextView
    private lateinit var tvRateSub: TextView
    private lateinit var tvSegRate: TextView
    private lateinit var tvVadState: TextView
    private lateinit var tvTranscript: TextView
    private lateinit var tvLimitLabel: TextView
    private lateinit var seekLimit: SeekBar
    private lateinit var btnToggle: Button
    private lateinit var presetButtons: List<Pair<Int, Button>>

    private val zhCharRegex = Regex("[\\u4e00-\\u9fff]")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(buildUi())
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

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0F0F12"))
            isFillViewport = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(42), dp(20), dp(28))
        }
        scroll.addView(root)

        // Header
        root.addView(TextView(this).apply {
            text = getString(R.string.header_title)
            textSize = 26f
            setTextColor(Color.WHITE)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        })
        root.addView(TextView(this).apply {
            text = getString(R.string.header_subtitle)
            textSize = 13f
            setTextColor(Color.parseColor("#9A9AA8"))
            setPadding(0, dp(2), 0, dp(18))
        })

        // Live Rate Card
        statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = roundBg(Color.parseColor("#18181F"), 28)
            setPadding(dp(20), dp(26), dp(20), dp(22))
        }
        tvStateBadge = TextView(this).apply {
            text = getString(R.string.badge_loading)
            textSize = 13f
            setTextColor(Color.parseColor("#D8D8E6"))
            background = roundBg(Color.parseColor("#2A2A35"), 999)
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        statusCard.addView(tvStateBadge)

        tvRate = TextView(this).apply {
            text = "0"
            textSize = 68f
            setTextColor(Color.WHITE)
            fontFeatureSettings = "tnum"
            setPadding(0, dp(10), 0, 0)
        }
        statusCard.addView(tvRate)

        tvRateSub = TextView(this).apply {
            text = getString(R.string.rate_sub)
            textSize = 13f
            setTextColor(Color.parseColor("#9A9AA8"))
        }
        statusCard.addView(tvRateSub)

        tvSegRate = TextView(this).apply {
            text = getString(R.string.seg_rate_empty)
            textSize = 14f
            fontFeatureSettings = "tnum"
            setTextColor(Color.parseColor("#C7C7D4"))
            setPadding(0, dp(6), 0, 0)
        }
        statusCard.addView(tvSegRate)

        tvVadState = TextView(this).apply {
            text = getString(R.string.vad_idle)
            textSize = 13f
            setTextColor(Color.parseColor("#7D7D8C"))
            setPadding(0, dp(10), 0, 0)
        }
        statusCard.addView(tvVadState)

        root.addView(statusCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })

        // Transcript Card
        val txCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(Color.parseColor("#18181F"), 22)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        txCard.addView(TextView(this).apply {
            text = getString(R.string.tx_header)
            textSize = 13f
            setTextColor(Color.parseColor("#8D8D9E"))
        })
        tvTranscript = TextView(this).apply {
            text = getString(R.string.tx_hint)
            textSize = 15f
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextColor(Color.parseColor("#E6E6EE"))
            minLines = 2
            maxLines = 4
            setPadding(0, dp(6), 0, 0)
        }
        txCard.addView(tvTranscript)
        root.addView(txCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })

        // Target Limit Card
        val cfgCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundBg(Color.parseColor("#18181F"), 22)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        tvLimitLabel = TextView(this).apply {
            text = getString(R.string.limit_fmt, targetLimit)
            textSize = 15f
            setTextColor(Color.WHITE)
            fontFeatureSettings = "tnum"
        }
        cfgCard.addView(tvLimitLabel)

        seekLimit = SeekBar(this).apply {
            max = MAX_LIMIT - MIN_LIMIT
            progress = targetLimit - MIN_LIMIT
            setPadding(dp(4), dp(10), dp(4), dp(10))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    targetLimit = MIN_LIMIT + p
                    tvLimitLabel.text = getString(R.string.limit_fmt, targetLimit)
                    refreshPresetHighlight()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        cfgCard.addView(seekLimit)

        val presetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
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
                setPadding(dp(10), dp(6), dp(10), dp(6))
                setOnClickListener {
                    targetLimit = valLimit
                    seekLimit.progress = valLimit - MIN_LIMIT
                    tvLimitLabel.text = getString(R.string.limit_fmt, targetLimit)
                    refreshPresetHighlight()
                }
            }
            val lp = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                if (idx > 0) leftMargin = dp(8)
            }
            presetRow.addView(b, lp)
            valLimit to b
        }
        cfgCard.addView(presetRow)
        refreshPresetHighlight()

        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val cbVib = CheckBox(this).apply {
            text = getString(R.string.opt_vibrate)
            textSize = 14f
            isChecked = vibrateEnabled
            setTextColor(Color.parseColor("#D6D6E2"))
            setOnCheckedChangeListener { _, checked -> vibrateEnabled = checked }
        }
        val cbBeep = CheckBox(this).apply {
            text = getString(R.string.opt_beep)
            textSize = 14f
            isChecked = beepEnabled
            setTextColor(Color.parseColor("#D6D6E2"))
            setOnCheckedChangeListener { _, checked -> beepEnabled = checked }
        }
        toggleRow.addView(cbVib, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        toggleRow.addView(cbBeep, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        cfgCard.addView(toggleRow)

        root.addView(cfgCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        // Start / Stop Button
        btnToggle = Button(this).apply {
            text = getString(R.string.btn_loading)
            textSize = 17f
            isAllCaps = false
            isEnabled = false
            setTextColor(Color.parseColor("#0F0F12"))
            background = roundBg(Color.parseColor("#4F525C"), 999)
            setOnClickListener {
                if (running.get()) stopListening() else checkPermissionAndStart()
            }
        }
        root.addView(btnToggle, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, dp(54)
        ))

        return scroll
    }

    private fun refreshPresetHighlight() {
        presetButtons.forEach { (v, b) ->
            if (v == targetLimit) {
                b.background = roundBg(Color.parseColor("#FFFFFF"), 999)
                b.setTextColor(Color.parseColor("#0F0F12"))
            } else {
                b.background = roundBg(Color.parseColor("#252530"), 999)
                b.setTextColor(Color.parseColor("#D8D8E6"))
            }
        }
    }

    private fun initModelsAsync() {
        Thread {
            try {
                val sileroCfg = SileroVadModelConfig(
                    model = "models/silero_vad.onnx",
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
                vad = Vad(assets, vadCfg)

                val transducer = OnlineTransducerModelConfig(
                    encoder = "models/encoder-epoch-99-avg-1.int8.onnx",
                    decoder = "models/decoder-epoch-99-avg-1.int8.onnx",
                    joiner = "models/joiner-epoch-99-avg-1.int8.onnx"
                )
                val modelCfg = OnlineModelConfig(
                    transducer = transducer,
                    tokens = "models/tokens.txt",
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
                recognizer = OnlineRecognizer(assets, recCfg)
                modelReady.set(true)

                mainHandler.post {
                    tvStateBadge.text = getString(R.string.badge_ready)
                    tvStateBadge.setTextColor(Color.parseColor("#0EBC5F"))
                    tvStateBadge.background = roundBg(Color.parseColor("#15241C"), 999)
                    btnToggle.isEnabled = true
                    btnToggle.text = getString(R.string.btn_start)
                    btnToggle.background = roundBg(Color.parseColor("#FFFFFF"), 999)
                }
            } catch (t: Throwable) {
                mainHandler.post {
                    tvStateBadge.text = getString(R.string.badge_load_failed)
                    tvStateBadge.setTextColor(Color.parseColor("#FF6B66"))
                    tvTranscript.text = getString(R.string.err_fmt, t.message ?: t.javaClass.simpleName)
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
        alertActive = false
        btnToggle.text = getString(R.string.btn_stop)
        btnToggle.background = roundBg(Color.parseColor("#FF6B66"), 999)
        btnToggle.setTextColor(Color.WHITE)
        tvStateBadge.text = getString(R.string.badge_listening)
        tvStateBadge.setTextColor(Color.parseColor("#D8D8E6"))
        tvStateBadge.background = roundBg(Color.parseColor("#2A2A35"), 999)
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
            var prevSpeaking = false
            var silenceRunMs = 0.0
            var committedText = StringBuilder()
            var currentText = ""

            // Active-speech EMA state (τ = 2.0s, W_min = 1.0s)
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
                        mainHandler.post {
                            if (!running.get()) return@post
                            updateLiveUi(uiRate, uiSegRate, uiSpeak, uiActiveS, displaySnippet)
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
        running.set(false)
        overTicks = 0
        alertActive = false
        try { workerThread?.join(500) } catch (_: Throwable) {}
        workerThread = null
        btnToggle.text = getString(R.string.btn_start)
        btnToggle.background = roundBg(Color.parseColor("#FFFFFF"), 999)
        btnToggle.setTextColor(Color.parseColor("#0F0F12"))
        tvVadState.text = getString(R.string.vad_stopped)
        statusCard.background = roundBg(Color.parseColor("#18181F"), 28)
        tvStateBadge.text = getString(R.string.badge_ready)
        tvStateBadge.setTextColor(Color.parseColor("#0EBC5F"))
        tvStateBadge.background = roundBg(Color.parseColor("#15241C"), 999)
    }

    private fun updateLiveUi(rateCpm: Int, segRateCpm: Int?, speaking: Boolean, activeSec: Double, snippet: String) {
        tvRate.text = rateCpm.toString()
        tvSegRate.text = if (segRateCpm != null) getString(R.string.seg_rate_fmt, segRateCpm) else getString(R.string.seg_rate_empty)
        tvVadState.text = if (speaking) {
            getString(R.string.vad_speaking_fmt, activeSec)
        } else {
            getString(R.string.vad_silence_fmt, activeSec)
        }
        if (snippet.isNotEmpty()) tvTranscript.text = snippet

        // Hysteresis + debounce: alert when R_inst > limit + 15 for 2 consecutive 180ms ticks; clear when <= limit
        if (alertActive) {
            if (rateCpm <= targetLimit) {
                alertActive = false
                overTicks = 0
            }
        } else {
            if (rateCpm > targetLimit + HYST_DELTA) {
                overTicks += 1
                if (overTicks >= DEBOUNCE_TICKS) {
                    alertActive = true
                }
            } else {
                overTicks = 0
            }
        }

        when {
            rateCpm == 0 -> {
                statusCard.background = roundBg(Color.parseColor("#18181F"), 28)
                tvStateBadge.text = if (speaking) getString(R.string.badge_sampling) else getString(R.string.badge_waiting)
                tvStateBadge.setTextColor(Color.parseColor("#D8D8E6"))
                tvStateBadge.background = roundBg(Color.parseColor("#2A2A35"), 999)
            }
            alertActive -> {
                statusCard.background = roundBg(Color.parseColor("#2B1517"), 28)
                tvStateBadge.text = getString(R.string.badge_alert)
                tvStateBadge.setTextColor(Color.parseColor("#FF6B66"))
                tvStateBadge.background = roundBg(Color.parseColor("#421E21"), 999)
                triggerAlert()
            }
            rateCpm > targetLimit -> {
                statusCard.background = roundBg(Color.parseColor("#272013"), 28)
                tvStateBadge.text = getString(R.string.badge_fast)
                tvStateBadge.setTextColor(Color.parseColor("#F5B841"))
                tvStateBadge.background = roundBg(Color.parseColor("#3B301B"), 999)
            }
            else -> {
                statusCard.background = roundBg(Color.parseColor("#13231A"), 28)
                tvStateBadge.text = getString(R.string.badge_comfort)
                tvStateBadge.setTextColor(Color.parseColor("#0EBC5F"))
                tvStateBadge.background = roundBg(Color.parseColor("#1B3626"), 999)
            }
        }
    }

    private fun triggerAlert() {
        val now = System.currentTimeMillis()
        if (now - lastAlertAtMs < ALERT_COOLDOWN_MS) return
        lastAlertAtMs = now
        if (vibrateEnabled) {
            try {
                val vib: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib?.vibrate(VibrationEffect.createOneShot(180, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vib?.vibrate(180)
                }
            } catch (_: Throwable) {}
        }
        if (beepEnabled) {
            try {
                val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55)
                tg.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
                mainHandler.postDelayed({ tg.release() }, 250)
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
