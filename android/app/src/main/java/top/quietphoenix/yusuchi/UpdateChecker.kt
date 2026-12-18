package top.quietphoenix.yusuchi

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class ReleaseCheckResult(
    val currentVersion: String,
    val latestTag: String,
    val latestVersion: String,
    val hasUpdate: Boolean,
    val releasePageUrl: String,
    val apkDownloadUrl: String,
    val apkName: String,
    val apkSizeBytes: Long,
    val notes: String,
    val viaMirror: Boolean,
    val routeLabel: String
)

/**
 * Mirror/CDN release resolver and semver updater mirroring local-mcp's
 * ordered-candidate + short-timeout fallback strategy.
 */
object UpdateChecker {
    const val REPO_SLUG = "ssesweb/paceline"
    const val API_LATEST_URL = "https://api.github.com/repos/$REPO_SLUG/releases/latest"
    const val RELEASES_PAGE_URL = "https://github.com/$REPO_SLUG/releases"
    const val DEFAULT_APK_NAME = "paceline-android-arm64.apk"

    private val PROXY_PREFIXES = listOf(
        "https://ghproxy.net/",
        "https://mirror.ghproxy.com/"
    )

    private const val API_CONNECT_TIMEOUT_MS = 5000
    private const val API_READ_TIMEOUT_MS = 8000
    private const val PROBE_TIMEOUT_MS = 2500
    private const val MAX_JSON_BYTES = 256 * 1024

    fun normalizeVersion(raw: String): String =
        raw.trim().removePrefix("v").removePrefix("V").substringBefore("-").trim()

    fun compareSemver(a: String, b: String): Int {
        val pa = normalizeVersion(a).split(".").map { it.toIntOrNull() ?: 0 }
        val pb = normalizeVersion(b).split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size, 3)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun isSafeHttpsUrl(raw: String): Boolean {
        val s = raw.trim()
        if (!s.startsWith("https://") || s.length > 2048 || s.contains("\\")) return false
        if (Regex("(?:^|[/?#])\\.\\.(?:[/?#]|$)").containsMatchIn(s)) return false
        return try {
            val u = URL(s)
            u.protocol == "https" && u.userInfo == null
        } catch (_: Throwable) {
            false
        }
    }

    fun buildDownloadCandidates(directUrl: String, mirrorMode: String): List<Pair<String, String>> {
        val clean = directUrl.trim()
        if (!isSafeHttpsUrl(clean)) return emptyList()
        val mirrored = PROXY_PREFIXES.mapIndexed { idx, prefix ->
            Pair("${prefix}${clean}", "Mirror ${idx + 1}")
        }
        val direct = Pair(clean, "GitHub Direct")
        return when (mirrorMode) {
            PaceSettings.MIRROR_DIRECT -> listOf(direct)
            PaceSettings.MIRROR_PROXY -> mirrored + direct
            else -> listOf(direct) + mirrored
        }
    }

    fun pickFastestUrl(directUrl: String, mirrorMode: String): Pair<String, Boolean> {
        val candidates = buildDownloadCandidates(directUrl, mirrorMode)
        if (candidates.isEmpty()) return Pair(directUrl, false)
        if (candidates.size == 1) {
            return Pair(candidates[0].first, candidates[0].second != "GitHub Direct")
        }
        val pool = Executors.newFixedThreadPool(candidates.size)
        return try {
            val tasks = candidates.map { (url, label) ->
                Callable<Triple<String, String, Long>> {
                    val start = System.currentTimeMillis()
                    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                        requestMethod = "HEAD"
                        instanceFollowRedirects = true
                        connectTimeout = PROBE_TIMEOUT_MS
                        readTimeout = PROBE_TIMEOUT_MS
                        setRequestProperty("User-Agent", "PaceLine-Android/0.3.0")
                    }
                    try {
                        val code = conn.responseCode
                        if (code in 200..399) {
                            Triple(url, label, System.currentTimeMillis() - start)
                        } else {
                            throw IOException("HTTP $code")
                        }
                    } finally {
                        conn.disconnect()
                    }
                }
            }
            val best = pool.invokeAny(tasks, PROBE_TIMEOUT_MS + 400L, TimeUnit.MILLISECONDS)
            Pair(best.first, best.second != "GitHub Direct")
        } catch (_: Throwable) {
            val first = candidates.first()
            Pair(first.first, first.second != "GitHub Direct")
        } finally {
            pool.shutdownNow()
        }
    }

    fun checkLatestRelease(currentVersion: String, mirrorMode: String): ReleaseCheckResult {
        val apiCandidates = when (mirrorMode) {
            PaceSettings.MIRROR_DIRECT -> listOf(Pair(API_LATEST_URL, "GitHub API"))
            PaceSettings.MIRROR_PROXY -> PROXY_PREFIXES.mapIndexed { idx, p -> Pair("${p}$API_LATEST_URL", "Mirror ${idx + 1}") } +
                listOf(Pair(API_LATEST_URL, "GitHub API"))
            else -> listOf(Pair(API_LATEST_URL, "GitHub API")) +
                PROXY_PREFIXES.mapIndexed { idx, p -> Pair("${p}$API_LATEST_URL", "Mirror ${idx + 1}") }
        }

        var lastErr: Exception? = null
        var body = ""
        var usedLabel = "GitHub API"
        var usedMirror = false

        for ((url, label) in apiCandidates) {
            try {
                body = fetchText(url)
                usedLabel = label
                usedMirror = label != "GitHub API"
                break
            } catch (e: Exception) {
                lastErr = e
            }
        }
        if (body.isEmpty()) {
            throw lastErr ?: IOException("Unable to reach GitHub releases")
        }

        val obj = JSONObject(body)
        val tag = obj.optString("tag_name", "").trim()
        val latestVer = normalizeVersion(tag)
        if (latestVer.isEmpty()) throw IOException("Missing tag_name")

        val pageUrl = obj.optString("html_url", "$RELEASES_PAGE_URL/tag/$tag").ifBlank { "$RELEASES_PAGE_URL/tag/$tag" }
        val notes = obj.optString("body", "").trim().take(600)

        var apkUrl = "https://github.com/$REPO_SLUG/releases/download/$tag/$DEFAULT_APK_NAME"
        var apkName = DEFAULT_APK_NAME
        var apkSize = 0L

        val assets = obj.optJSONArray("assets")
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val n = a.optString("name", "")
                if (n.endsWith(".apk")) {
                    apkName = n
                    apkUrl = a.optString("browser_download_url", apkUrl).ifBlank { apkUrl }
                    apkSize = a.optLong("size", 0L)
                    break
                }
            }
        }

        val hasUpdate = compareSemver(latestVer, currentVersion) > 0
        return ReleaseCheckResult(
            currentVersion = currentVersion,
            latestTag = tag,
            latestVersion = latestVer,
            hasUpdate = hasUpdate,
            releasePageUrl = pageUrl,
            apkDownloadUrl = apkUrl,
            apkName = apkName,
            apkSizeBytes = apkSize,
            notes = notes,
            viaMirror = usedMirror,
            routeLabel = usedLabel
        )
    }

    private fun fetchText(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = API_CONNECT_TIMEOUT_MS
            readTimeout = API_READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "PaceLine-Android/0.3.0")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            conn.inputStream.buffered().use { ins ->
                val buf = ByteArray(8192)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > MAX_JSON_BYTES) throw IOException("Response too large")
                    out.write(buf, 0, n)
                }
                out.toString("UTF-8")
            }
        } finally {
            conn.disconnect()
        }
    }
}
