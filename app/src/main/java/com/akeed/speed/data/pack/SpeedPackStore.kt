package com.akeed.speed.data.pack

import android.content.Context
import java.io.File
import java.io.InputStream

/**
 * Chooses between the pack bundled in the APK assets and a newer one downloaded into app storage.
 */
class SpeedPackStore(context: Context) {

    private val appContext = context.applicationContext
    private val downloadedFile: File get() = File(appContext.filesDir, DOWNLOADED_FILE)

    fun installedVersion(): Int = maxOf(downloadedVersion() ?: 0, bundledVersion() ?: 0)

    fun load(): SpeedPack? {
        val downloaded = downloadedVersion()
        val bundled = bundledVersion()
        if (downloaded != null && downloaded >= (bundled ?: 0)) {
            runCatching { downloadedFile.inputStream().use(SpeedPack::readGzip) }
                .onSuccess { return it }
            downloadedFile.delete()
        }
        if (bundled == null) return null
        return runCatching { openBundled()?.use(SpeedPack::readGzip) }.getOrNull()
    }

    /** Validates [candidate] fully before it replaces the current downloaded pack. */
    fun install(candidate: File): Boolean {
        val pack = runCatching { candidate.inputStream().use(SpeedPack::readGzip) }.getOrNull()
        if (pack == null || pack.version <= installedVersion()) {
            candidate.delete()
            return false
        }
        val staging = File(appContext.filesDir, "$DOWNLOADED_FILE.new")
        return try {
            candidate.copyTo(staging, overwrite = true)
            staging.renameTo(downloadedFile)
        } finally {
            staging.delete()
            candidate.delete()
        }
    }

    private fun downloadedVersion(): Int? {
        val file = downloadedFile
        if (!file.exists()) return null
        return file.inputStream().use(SpeedPack::peekGzipVersion)
    }

    private fun bundledVersion(): Int? = openBundled()?.use(SpeedPack::peekGzipVersion)

    private fun openBundled(): InputStream? = runCatching { appContext.assets.open(ASSET_NAME) }.getOrNull()

    companion object {
        // A ".gz" asset would be decompressed and renamed by the Android build tools.
        const val ASSET_NAME = "speed_pack.akp"
        private const val DOWNLOADED_FILE = "speed_pack.bin.gz"
    }
}
