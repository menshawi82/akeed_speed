package com.akeed.speed.update

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.akeed.speed.data.pack.SpeedPackStore
import java.io.File
import java.util.concurrent.Executors

class SpeedPackUpdater(context: Context) {

    sealed class Result {
        data class Updated(val version: Int) : Result()
        object UpToDate : Result()
        object Failed : Result()
    }

    private val appContext = context.applicationContext
    private val store = SpeedPackStore(appContext)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isAutoCheckDue(nowMs: Long = System.currentTimeMillis()): Boolean {
        val last = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        return nowMs - last >= AUTO_CHECK_INTERVAL_MS || nowMs < last
    }

    fun installedVersion(onResult: (Int) -> Unit) {
        executor.execute {
            val version = runCatching { store.installedVersion() }.getOrDefault(0)
            mainHandler.post { onResult(version) }
        }
    }

    fun checkAndUpdate(onResult: (Result) -> Unit) {
        executor.execute {
            val result = runCatching { checkAndUpdateBlocking() }.getOrDefault(Result.Failed)
            if (result != Result.Failed) {
                prefs.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()
            }
            mainHandler.post { onResult(result) }
        }
    }

    fun shutdown() {
        executor.shutdownNow()
    }

    private fun checkAndUpdateBlocking(): Result {
        val manifest = HttpFiles.readText(MANIFEST_URL, MAX_MANIFEST_CHARS)
            ?.let(SpeedPackManifest::parse)
            ?: return Result.Failed
        if (manifest.version <= store.installedVersion()) return Result.UpToDate
        if (manifest.bytes > MAX_PACK_BYTES) return Result.Failed

        val partial = File(appContext.cacheDir, PARTIAL_FILE)
        try {
            HttpFiles.downloadTo(manifest.url, partial, MAX_PACK_BYTES)
            if (partial.length() != manifest.bytes) return Result.Failed
            if (HttpFiles.sha256Of(partial) != manifest.sha256) return Result.Failed
            return if (store.install(partial)) Result.Updated(manifest.version) else Result.Failed
        } finally {
            partial.delete()
        }
    }

    companion object {
        private const val MANIFEST_URL =
            "https://github.com/menshawi82/akeed_speed/releases/download/speed-pack/speed_pack.json"
        private const val PREFS_NAME = "akeed_speed_pack"
        private const val KEY_LAST_CHECK_MS = "last_check_ms"
        private const val AUTO_CHECK_INTERVAL_MS = 7L * 24 * 60 * 60 * 1000
        private const val PARTIAL_FILE = "speed_pack.part"
        private const val MAX_MANIFEST_CHARS = 4 * 1024
        private const val MAX_PACK_BYTES = 40L * 1024 * 1024
    }
}
