package top.quietphoenix.yusuchi

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * Thin-APK model manager: downloads `paceline-zh14m-models.zip` on first run
 * using the same direct + mirror CDN accelerator strategy as UpdateChecker.
 * Atomic `.tmp` download -> ZipInputStream extraction -> directory rename.
 */
object ModelDownloader {
    const val MODEL_BUNDLE_NAME = "paceline-zh14m-models.zip"
    const val MODEL_DIRECT_URL =
        "https://github.com/${UpdateChecker.REPO_SLUG}/releases/latest/download/$MODEL_BUNDLE_NAME"

    val REQUIRED_FILES = listOf(
        "silero_vad.onnx",
        "encoder-epoch-99-avg-1.int8.onnx",
        "decoder-epoch-99-avg-1.int8.onnx",
        "joiner-epoch-99-avg-1.int8.onnx",
        "tokens.txt"
    )

    private const val MIN_ZIP_BYTES = 10L * 1024L * 1024L // ~25 MB expected
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 30_000

    fun getModelsDir(context: Context): File = File(context.filesDir, "models")

    fun isModelReady(context: Context): Boolean {
        val dir = getModelsDir(context)
        return dir.isDirectory && REQUIRED_FILES.all { name ->
            val f = File(dir, name)
            f.isFile && f.length() > 0L
        }
    }

    fun getModelSizeBytes(context: Context): Long {
        val dir = getModelsDir(context)
        if (!dir.isDirectory) return 0L
        return REQUIRED_FILES.sumOf { File(dir, it).let { f -> if (f.isFile) f.length() else 0L } }
    }

    fun deleteModels(context: Context) {
        val dir = getModelsDir(context)
        if (dir.exists()) dir.deleteRecursively()
    }

    fun downloadAndExtract(
        context: Context,
        mirrorMode: String,
        onProgress: (pct: Int, routeLabel: String) -> Unit
    ): File {
        val tmpZip = File(context.cacheDir, "$MODEL_BUNDLE_NAME.tmp")
        val tmpDir = File(context.cacheDir, "models_extract_tmp")
        val targetDir = getModelsDir(context)

        val candidates = UpdateChecker.buildDownloadCandidates(MODEL_DIRECT_URL, mirrorMode)
        if (candidates.isEmpty()) throw IOException("No valid download URLs")

        var lastErr: Exception? = null
        var downloaded = false

        for ((url, label) in candidates) {
            tmpZip.delete()
            try {
                onProgress(0, label)
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    instanceFollowRedirects = true
                    connectTimeout = CONNECT_TIMEOUT_MS
                    readTimeout = READ_TIMEOUT_MS
                    setRequestProperty("User-Agent", "PaceLine-Android/0.3.1")
                }
                try {
                    val code = conn.responseCode
                    if (code !in 200..299) throw IOException("HTTP $code")
                    val total = conn.contentLengthLong
                    conn.inputStream.buffered().use { ins ->
                        FileOutputStream(tmpZip).use { outs ->
                            val buf = ByteArray(16 * 1024)
                            var readSum = 0L
                            var lastPct = -1
                            while (true) {
                                val n = ins.read(buf)
                                if (n <= 0) break
                                outs.write(buf, 0, n)
                                readSum += n
                                if (total > 0) {
                                    val pct = ((readSum * 100L) / total).toInt().coerceIn(0, 99)
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        onProgress(pct, label)
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
                if (tmpZip.length() < MIN_ZIP_BYTES) {
                    throw IOException("Incomplete download (${tmpZip.length()} bytes)")
                }
                downloaded = true
                break
            } catch (e: Exception) {
                lastErr = e
                tmpZip.delete()
            }
        }

        if (!downloaded) {
            throw lastErr ?: IOException("All model mirrors failed")
        }

        // Extract safely to temp dir, guarding against zip-slip
        try {
            if (tmpDir.exists()) tmpDir.deleteRecursively()
            tmpDir.mkdirs()
            val canonicalRoot = tmpDir.canonicalPath + File.separator

            ZipInputStream(BufferedInputStream(tmpZip.inputStream())).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (entry.isDirectory) {
                        zis.closeEntry()
                        continue
                    }
                    val baseName = File(entry.name).name
                    if (baseName !in REQUIRED_FILES) {
                        zis.closeEntry()
                        continue
                    }
                    val outFile = File(tmpDir, baseName)
                    if (!outFile.canonicalPath.startsWith(canonicalRoot)) {
                        throw IOException("Unsafe zip entry: ${entry.name}")
                    }
                    FileOutputStream(outFile).use { outs ->
                        zis.copyTo(outs)
                    }
                    zis.closeEntry()
                }
            }

            if (!REQUIRED_FILES.all { File(tmpDir, it).let { f -> f.isFile && f.length() > 0L } }) {
                throw IOException("Missing required model files in bundle")
            }

            // Atomic swap into filesDir/models
            if (targetDir.exists()) targetDir.deleteRecursively()
            if (!tmpDir.renameTo(targetDir)) {
                targetDir.mkdirs()
                REQUIRED_FILES.forEach { name ->
                    File(tmpDir, name).copyTo(File(targetDir, name), overwrite = true)
                }
                tmpDir.deleteRecursively()
            }
            onProgress(100, "")
            return targetDir
        } finally {
            tmpZip.delete()
            if (tmpDir.exists()) tmpDir.deleteRecursively()
        }
    }
}
