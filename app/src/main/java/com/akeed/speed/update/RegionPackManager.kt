package com.akeed.speed.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.akeed.speed.data.pack.GridCell
import com.akeed.speed.data.pack.RegionGrid
import com.akeed.speed.data.pack.SpeedPackStore
import java.io.File
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors

class RegionPackManager private constructor(context: Context) {

    enum class Phase { WAITING_LOCATION, READY, NEEDS_DOWNLOAD, SYNCING, OFFLINE, FAILED }

    data class Status(
        val phase: Phase = Phase.WAITING_LOCATION,
        val requiredCells: Int = 0,
        val readyCells: Int = 0,
        val installedCells: Int = 0
    )

    interface Listener {
        fun onStatusChanged(status: Status) = Unit
        fun onCellsChanged() = Unit
    }

    private data class Outcome(val failed: Boolean, val checkedCell: GridCell)

    private val appContext = context.applicationContext
    private val store = SpeedPackStore(appContext)
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val indexCache = File(appContext.filesDir, INDEX_CACHE_FILE)
    private val partialFile = File(appContext.cacheDir, PARTIAL_FILE)
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()
    private val stateLock = Any()
    private val connectivityManager by lazy {
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    }

    private var lastLatitude: Double? = null
    private var lastLongitude: Double? = null
    private var lastCell: GridCell? = null
    private var allowAuto = false
    private var manualRequested = false
    private var forceRequested = false
    private var workerQueued = false
    private var lastAttemptElapsedMs = 0L
    private var lastAttemptFailed = false
    private var status = Status()

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            synchronized(stateLock) {
                lastAttemptElapsedMs = 0L
                lastAttemptFailed = false
                if (lastLatitude != null && (allowAuto || manualRequested || forceRequested)) {
                    queueWorkerLocked()
                }
            }
        }
    }

    init {
        runCatching { connectivityManager?.registerDefaultNetworkCallback(networkCallback) }
    }

    fun addListener(listener: Listener) {
        listeners += listener
        val current = status()
        mainHandler.post { if (listener in listeners) listener.onStatusChanged(current) }
    }

    fun removeListener(listener: Listener) {
        listeners -= listener
    }

    fun status(): Status = synchronized(stateLock) { status }

    fun onLocation(latitude: Double, longitude: Double, allowAutoDownload: Boolean) {
        if (!latitude.isFinite() || !longitude.isFinite()) return
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return
        val cell = RegionGrid.cellAt(latitude, longitude)
        val nowElapsedMs = SystemClock.elapsedRealtime()
        synchronized(stateLock) {
            val cellChanged = cell != lastCell
            lastLatitude = latitude
            lastLongitude = longitude
            lastCell = cell
            allowAuto = allowAutoDownload
            val retryDelay = if (lastAttemptFailed) FAILED_RETRY_MS else AUTO_RECHECK_MS
            val due = cellChanged || nowElapsedMs - lastAttemptElapsedMs >= retryDelay
            if (manualRequested || due) {
                if (manualRequested) {
                    manualRequested = false
                    forceRequested = true
                }
                queueWorkerLocked()
            }
        }
    }

    fun requestSync() {
        synchronized(stateLock) {
            if (lastLatitude == null || lastLongitude == null) {
                manualRequested = true
                updateStatusLocked(Status(Phase.WAITING_LOCATION, status.requiredCells, status.readyCells, status.installedCells))
                return
            }
            forceRequested = true
            queueWorkerLocked()
        }
    }

    fun enableAutoDownloads() {
        synchronized(stateLock) {
            allowAuto = true
            lastAttemptElapsedMs = 0L
            lastAttemptFailed = false
            if (lastLatitude != null) queueWorkerLocked()
        }
    }

    private fun queueWorkerLocked() {
        if (workerQueued) return
        workerQueued = true
        executor.execute { runWorker() }
    }

    private fun runWorker() {
        val latitude: Double
        val longitude: Double
        val force: Boolean
        val autoAllowed: Boolean
        synchronized(stateLock) {
            workerQueued = false
            val lat = lastLatitude
            val lon = lastLongitude
            if (lat == null || lon == null) {
                manualRequested = true
                updateStatusLocked(Status(Phase.WAITING_LOCATION, status.requiredCells, status.readyCells, installedCount()))
                return
            }
            latitude = lat
            longitude = lon
            force = forceRequested || manualRequested
            autoAllowed = allowAuto
            forceRequested = false
            manualRequested = false
            lastAttemptElapsedMs = SystemClock.elapsedRealtime()
        }
        val outcome = runCatching { syncBlocking(latitude, longitude, force, autoAllowed) }
        synchronized(stateLock) {
            lastAttemptFailed = outcome.isFailure || outcome.getOrNull()?.failed == true
            val checkedCell = outcome.getOrNull()?.checkedCell
            val currentLat = lastLatitude
            val currentLon = lastLongitude
            if (forceRequested || manualRequested) {
                queueWorkerLocked()
            } else if (allowAuto && currentLat != null && currentLon != null &&
                RegionGrid.cellAt(currentLat, currentLon) != checkedCell
            ) {
                queueWorkerLocked()
            }
        }
    }

    private fun syncBlocking(
        latitude: Double,
        longitude: Double,
        force: Boolean,
        autoAllowed: Boolean
    ): Outcome {
        val checkedCell = RegionGrid.cellAt(latitude, longitude)
        val selectedCells = RegionGrid.cellsForLocation(latitude, longitude)
        val nowMs = System.currentTimeMillis()
        var index = loadCachedIndex()
        val needsFreshIndex = force || index == null || indexDue(nowMs)
        if (needsFreshIndex) {
            val wantsNetwork = force || autoAllowed
            if (wantsNetwork && hasInternet()) {
                val fetched = runCatching { fetchIndex() }.getOrNull()
                if (fetched != null) {
                    index = fetched
                } else if (index == null) {
                    updateStatus(Status(Phase.FAILED, 0, 0, installedCount()))
                    return Outcome(failed = true, checkedCell)
                }
            } else if (index == null) {
                val phase = when {
                    !wantsNetwork -> Phase.NEEDS_DOWNLOAD
                    hasInternet() -> Phase.FAILED
                    else -> Phase.OFFLINE
                }
                updateStatus(Status(phase, 0, 0, installedCount()))
                return Outcome(failed = phase == Phase.FAILED, checkedCell)
            }
        }
        val required = selectedCells.mapNotNull { index.cellFor(it) }.distinctBy { it.cell }
        if (required.isEmpty()) {
            updateStatus(Status(Phase.READY, 0, 0, installedCount()))
            return Outcome(failed = false, checkedCell)
        }
        var ready = readyCount(required)
        var missing = missingCells(required)
        if (missing.isEmpty()) {
            store.touchCells(required.map { it.cell })
            updateStatus(Status(Phase.READY, required.size, required.size, installedCount()))
            return Outcome(failed = false, checkedCell)
        }
        if (!force && !autoAllowed) {
            updateStatus(Status(Phase.NEEDS_DOWNLOAD, required.size, ready, installedCount()))
            return Outcome(failed = false, checkedCell)
        }
        if (!hasInternet()) {
            updateStatus(Status(Phase.OFFLINE, required.size, ready, installedCount()))
            return Outcome(failed = true, checkedCell)
        }

        updateStatus(Status(Phase.SYNCING, required.size, ready, installedCount()))
        var downloadedBytes = 0L
        var failedCount = 0
        val maxSessionBytes = if (force) MAX_MANUAL_SESSION_BYTES else MAX_AUTO_SESSION_BYTES
        for (entry in missing) {
            if (downloadedBytes + entry.bytes > maxSessionBytes) break
            if (!hasInternet()) {
                failedCount += 1
                break
            }
            val installed = runCatching { downloadCell(entry) }.getOrDefault(false)
            if (installed) {
                downloadedBytes += entry.bytes
                ready = readyCount(required)
                updateStatus(Status(Phase.SYNCING, required.size, ready, installedCount()))
            } else {
                failedCount += 1
            }
        }
        if (downloadedBytes > 0L) notifyCellsChanged()
        store.enforceCellLimit(protectedCells = required.map { it.cell }.toSet())
        store.touchCells(required.map { it.cell })
        ready = readyCount(required)
        missing = missingCells(required)
        val phase = when {
            missing.isEmpty() -> Phase.READY
            failedCount > 0 && !hasInternet() -> Phase.OFFLINE
            failedCount > 0 -> Phase.FAILED
            else -> Phase.NEEDS_DOWNLOAD
        }
        updateStatus(Status(phase, required.size, ready, installedCount()))
        return Outcome(failed = failedCount > 0 || missing.isNotEmpty(), checkedCell)
    }

    private fun readyCount(required: List<SpeedPackCell>): Int =
        required.count { entry -> (store.installedCellVersion(entry.cell) ?: 0) >= entry.version }

    private fun missingCells(required: List<SpeedPackCell>): List<SpeedPackCell> =
        required.filter { entry -> (store.installedCellVersion(entry.cell) ?: 0) < entry.version }

    private fun downloadCell(entry: SpeedPackCell): Boolean {
        val partial = partialFile
        partial.parentFile?.mkdirs()
        return try {
            HttpFiles.downloadTo(entry.url, partial, entry.bytes)
            if (partial.length() != entry.bytes) return false
            if (HttpFiles.sha256Of(partial) != entry.sha256) return false
            store.installCell(entry.cell, partial, entry.version)
        } catch (error: Exception) {
            partial.delete()
            false
        } finally {
            if (partial.exists()) partial.delete()
        }
    }

    private fun loadCachedIndex(): SpeedPackIndex? = runCatching {
        if (!indexCache.exists()) return null
        SpeedPackIndex.parse(indexCache.readText())
    }.getOrNull()

    private fun fetchIndex(): SpeedPackIndex? {
        val body = HttpFiles.readText(INDEX_URL, MAX_INDEX_CHARS) ?: return null
        val index = SpeedPackIndex.parse(body) ?: return null
        val temp = File(appContext.filesDir, "$INDEX_CACHE_FILE.new")
        runCatching {
            temp.writeText(body)
            if (!temp.renameTo(indexCache)) {
                indexCache.delete()
                temp.renameTo(indexCache)
            }
        }
        temp.delete()
        prefs.edit().putLong(KEY_INDEX_FETCHED_MS, System.currentTimeMillis()).apply()
        return index
    }

    private fun indexDue(nowMs: Long): Boolean {
        val last = prefs.getLong(KEY_INDEX_FETCHED_MS, 0L)
        return !indexCache.exists() || nowMs - last >= INDEX_REFRESH_MS || nowMs < last
    }

    private fun hasInternet(): Boolean {
        val manager = connectivityManager ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun installedCount(): Int = store.installedCells().size

    private fun updateStatus(newStatus: Status) {
        synchronized(stateLock) { updateStatusLocked(newStatus) }
    }

    private fun updateStatusLocked(newStatus: Status) {
        if (newStatus == status) return
        status = newStatus
        mainHandler.post { listeners.forEach { it.onStatusChanged(newStatus) } }
    }

    private fun notifyCellsChanged() {
        mainHandler.post { listeners.forEach { it.onCellsChanged() } }
    }

    companion object {
        private const val INDEX_URL =
            "https://github.com/menshawi82/akeed_speed/releases/download/speed-pack/speed_pack_index.json"
        private const val PREFS_NAME = "akeed_speed_region_packs"
        private const val KEY_INDEX_FETCHED_MS = "index_fetched_ms"
        private const val INDEX_CACHE_FILE = "speed_pack_index.json"
        private const val PARTIAL_FILE = "region_pack.part"
        private const val MAX_INDEX_CHARS = 512 * 1024
        private const val INDEX_REFRESH_MS = 7L * 24 * 60 * 60 * 1000
        private const val AUTO_RECHECK_MS = 30L * 60 * 1000
        private const val FAILED_RETRY_MS = 5L * 60 * 1000
        private const val MAX_AUTO_SESSION_BYTES = 50L * 1024 * 1024
        private const val MAX_MANUAL_SESSION_BYTES = 120L * 1024 * 1024

        @Volatile
        private var instance: RegionPackManager? = null

        fun get(context: Context): RegionPackManager =
            instance ?: synchronized(this) {
                instance ?: RegionPackManager(context.applicationContext).also { instance = it }
            }
    }
}
