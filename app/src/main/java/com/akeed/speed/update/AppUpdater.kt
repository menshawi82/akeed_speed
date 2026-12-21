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
            val body = runCatching { HttpFiles.readText(MANIFEST_URL, MAX_MANIFEST_CHARS) }.getOrNull()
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
                if (target.exists() && HttpFiles.sha256Of(target) == manifest.sha256) return@runCatching true
                updatesDir.mkdirs()
                val partial = File(updatesDir, target.name + ".part")
                HttpFiles.downloadTo(manifest.apkUrl, partial, MAX_APK_BYTES) { percent ->
                    mainHandler.post { onProgress(percent) }
                }
                if (HttpFiles.sha256Of(partial) != manifest.sha256) {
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

    companion object {
        private const val MANIFEST_URL =
            "https://github.com/menshawi82/akeed_speed/releases/latest/download/version.json"
        private const val PREFS_NAME = "akeed_speed_updates"
        private const val KEY_LAST_CHECK_MS = "last_check_ms"
        private const val AUTO_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
        private const val UPDATES_DIR = "updates"
        private const val APK_PREFIX = "AkeedSpeed-"
        private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
        private const val MAX_MANIFEST_CHARS = 16 * 1024
        private const val MAX_APK_BYTES = 100L * 1024 * 1024
    }
}
