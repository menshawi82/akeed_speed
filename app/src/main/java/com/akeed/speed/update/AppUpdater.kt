package com.akeed.speed.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.FileProvider
import com.akeed.speed.BuildConfig
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors

class AppUpdater(context: Context) {

    sealed class CheckResult {
        data class Available(val manifest: UpdateManifest) : CheckResult()
        object UpToDate : CheckResult()
        object Failed : CheckResult()
    }

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val updatesDir = File(appContext.cacheDir, UPDATES_DIR)

    val installedVersionCode: Int get() = BuildConfig.VERSION_CODE
    val installedVersionName: String get() = BuildConfig.VERSION_NAME

    fun isAutoCheckDue(nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        return nowMs - last >= AUTO_CHECK_INTERVAL_MS || nowMs < last
    }

    fun checkForUpdate(onResult: (CheckResult) -> Unit) {
        executor.execute {
            val body = runCatching { readText(MANIFEST_URL) }.getOrNull()
            val manifest = body?.let { UpdateManifest.parse(it) }
            val result = when {
                manifest == null -> CheckResult.Failed
                manifest.isNewerThan(installedVersionCode) -> CheckResult.Available(manifest)
                else -> CheckResult.UpToDate
            }
            if (result != CheckResult.Failed) {
                prefs.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()
            }
            mainHandler.post { onResult(result) }
        }
    }

    fun download(
        manifest: UpdateManifest,
        onProgress: (percent: Int) -> Unit,
        onResult: (File?) -> Unit
    ) {
        executor.execute {
            val target = apkFileFor(manifest.versionCode)
            val ok = runCatching {
                if (target.exists() && sha256Of(target) == manifest.sha256) return@runCatching true
                updatesDir.mkdirs()
                val partial = File(updatesDir, target.name + ".part")
                downloadTo(manifest.apkUrl, partial) { percent -> mainHandler.post { onProgress(percent) } }
                if (sha256Of(partial) != manifest.sha256) {
                    partial.delete()
                    return@runCatching false
                }
                target.delete()
                partial.renameTo(target)
            }.getOrDefault(false)
            mainHandler.post { onResult(if (ok) target else null) }
        }
    }

    fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || appContext.packageManager.canRequestPackageInstalls()

    fun installPermissionIntent(): Intent =
        Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}")
        )

    fun installIntent(apk: File): Intent {
        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.updates", apk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, APK_MIME_TYPE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun deleteInstalledDownloads() {
        executor.execute {
            updatesDir.listFiles()?.forEach { file ->
                val code = file.name.removePrefix(APK_PREFIX).substringBefore('.').toIntOrNull()
                if (code == null || code <= installedVersionCode) file.delete()
            }
        }
    }

    fun shutdown() {
        executor.shutdownNow()
    }

    private fun apkFileFor(versionCode: Int) = File(updatesDir, "$APK_PREFIX$versionCode.apk")

    private fun openConnection(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("User-Agent", "AkeedSpeed/${BuildConfig.VERSION_NAME}")
        }

    private fun readText(url: String): String? {
        val connection = openConnection(url)
        return try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val builder = StringBuilder()
                val buffer = CharArray(4096)
                while (true) {
                    val read = reader.read(buffer)
                    if (read < 0) break
                    builder.append(buffer, 0, read)
                    if (builder.length > MAX_MANIFEST_CHARS) return null
                }
                builder.toString()
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadTo(url: String, target: File, onProgress: (Int) -> Unit) {
        val connection = openConnection(url)
        try {
            check(connection.responseCode == HttpURLConnection.HTTP_OK)
            val total = connection.contentLengthLong
            check(total <= MAX_APK_BYTES)
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var written = 0L
                    var lastPercent = -1
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        written += read
                        check(written <= MAX_APK_BYTES)
                        if (total > 0) {
                            val percent = (written * 100 / total).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent)
                            }
                        }
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun sha256Of(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val MANIFEST_URL =
            "https://github.com/menshawi82/akeed_speed/releases/latest/download/version.json"
        private const val PREFS_NAME = "akeed_speed_updates"
        private const val KEY_LAST_CHECK_MS = "last_check_ms"
        private const val AUTO_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
        private const val UPDATES_DIR = "updates"
        private const val APK_PREFIX = "AkeedSpeed-"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 20_000
        private const val MAX_MANIFEST_CHARS = 16 * 1024
        private const val MAX_APK_BYTES = 100L * 1024 * 1024
    }
}
