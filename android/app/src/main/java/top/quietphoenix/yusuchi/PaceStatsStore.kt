package top.quietphoenix.yusuchi

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class PaceSessionRecord(
    val timestampMs: Long,
    val activeSec: Double,
    val avgCpm: Int,
    val peakCpm: Int,
    val inZonePct: Int,
    val fastAlerts: Int,
    val slowAlerts: Int
)

data class PaceSettings(
    val fastLimit: Int = 220,
    val slowEnabled: Boolean = false,
    val slowLimit: Int = 160,
    val vibrateEnabled: Boolean = true,
    val beepEnabled: Boolean = false,
    val mirrorMode: String = MIRROR_AUTO,
    val langMode: String = LANG_SYSTEM
) {
    companion object {
        const val MIRROR_AUTO = "auto"
        const val MIRROR_DIRECT = "direct"
        const val MIRROR_PROXY = "mirror"
        const val LANG_SYSTEM = "system"
    }
}

class PaceStatsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun loadSettings(): PaceSettings = PaceSettings(
        fastLimit = prefs.getInt(KEY_FAST_LIMIT, 220).coerceIn(120, 340),
        slowEnabled = prefs.getBoolean(KEY_SLOW_ENABLED, false),
        slowLimit = prefs.getInt(KEY_SLOW_LIMIT, 160).coerceIn(80, 240),
        vibrateEnabled = prefs.getBoolean(KEY_VIBRATE, true),
        beepEnabled = prefs.getBoolean(KEY_BEEP, false),
        mirrorMode = prefs.getString(KEY_MIRROR_MODE, PaceSettings.MIRROR_AUTO) ?: PaceSettings.MIRROR_AUTO,
        langMode = prefs.getString(KEY_LANG_MODE, PaceSettings.LANG_SYSTEM) ?: PaceSettings.LANG_SYSTEM
    )

    fun saveSettings(s: PaceSettings) {
        prefs.edit()
            .putInt(KEY_FAST_LIMIT, s.fastLimit)
            .putBoolean(KEY_SLOW_ENABLED, s.slowEnabled)
            .putInt(KEY_SLOW_LIMIT, s.slowLimit)
            .putBoolean(KEY_VIBRATE, s.vibrateEnabled)
            .putBoolean(KEY_BEEP, s.beepEnabled)
            .putString(KEY_MIRROR_MODE, s.mirrorMode)
            .putString(KEY_LANG_MODE, s.langMode)
            .apply()
    }

    fun loadSessions(): List<PaceSessionRecord> {
        val raw = prefs.getString(KEY_SESSIONS, "[]") ?: "[]"
        val out = mutableListOf<PaceSessionRecord>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    PaceSessionRecord(
                        timestampMs = o.optLong("ts", 0L),
                        activeSec = o.optDouble("active_s", 0.0),
                        avgCpm = o.optInt("avg", 0),
                        peakCpm = o.optInt("peak", 0),
                        inZonePct = o.optInt("zone_pct", 0),
                        fastAlerts = o.optInt("fast", 0),
                        slowAlerts = o.optInt("slow", 0)
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun addSession(record: PaceSessionRecord) {
        if (record.activeSec < 2.0 || record.avgCpm <= 0) return
        val list = loadSessions().toMutableList()
        list.add(0, record)
        val trimmed = list.take(MAX_SESSIONS)
        val arr = JSONArray()
        for (r in trimmed) {
            arr.put(JSONObject().apply {
                put("ts", r.timestampMs)
                put("active_s", r.activeSec)
                put("avg", r.avgCpm)
                put("peak", r.peakCpm)
                put("zone_pct", r.inZonePct)
                put("fast", r.fastAlerts)
                put("slow", r.slowAlerts)
            })
        }
        prefs.edit().putString(KEY_SESSIONS, arr.toString()).apply()
    }

    fun clearSessions() {
        prefs.edit().putString(KEY_SESSIONS, "[]").apply()
    }

    private companion object {
        const val PREFS_NAME = "paceline_prefs"
        const val KEY_FAST_LIMIT = "fast_limit"
        const val KEY_SLOW_ENABLED = "slow_enabled"
        const val KEY_SLOW_LIMIT = "slow_limit"
        const val KEY_VIBRATE = "vibrate_enabled"
        const val KEY_BEEP = "beep_enabled"
        const val KEY_MIRROR_MODE = "mirror_mode"
        const val KEY_LANG_MODE = "lang_mode"
        const val KEY_SESSIONS = "sessions_json"
        const val MAX_SESSIONS = 30
    }
}
