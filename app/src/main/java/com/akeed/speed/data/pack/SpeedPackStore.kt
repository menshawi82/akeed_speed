package com.akeed.speed.data.pack

import android.content.Context
import java.io.File
import java.io.InputStream

/**
 * Chooses between the base pack bundled in the APK assets and a newer one downloaded into app storage.
 * Inner-street packs are stored per grid cell under [CELLS_DIR].
 */
class SpeedPackStore(context: Context) {

    data class InstalledCell(val cell: GridCell, val version: Int, val file: File)

    private val appContext = context.applicationContext
    private val downloadedFile: File get() = File(appContext.filesDir, DOWNLOADED_FILE)
    private val cellsDir: File get() = File(appContext.filesDir, CELLS_DIR)

    fun installedVersion(): Int = synchronized(IO_LOCK) {
        maxOf(downloadedVersion() ?: 0, bundledVersion() ?: 0)
    }

    fun load(): SpeedPack? = loadBase()

    fun loadBase(): SpeedPack? = synchronized(IO_LOCK) {
        val downloaded = downloadedVersion()
        val bundled = bundledVersion()
        if (downloaded != null && downloaded >= (bundled ?: 0)) {
            runCatching { downloadedFile.inputStream().use(SpeedPack::readGzip) }
                .onSuccess { return it }
            downloadedFile.delete()
        }
        if (bundled == null) return null
        runCatching { openBundled()?.use(SpeedPack::readGzip) }.getOrNull()
    }

    fun loadCells(): List<SpeedPack> = synchronized(IO_LOCK) {
        val files = cellFiles() ?: return emptyList()
        files.mapNotNull { file -> runCatching { file.inputStream().use(SpeedPack::readGzip) }.getOrNull() }
    }

    fun installedCells(): List<InstalledCell> = synchronized(IO_LOCK) {
        val files = cellFiles() ?: return emptyList()
        files.mapNotNull { file ->
            val cell = parseCellFileName(file.name) ?: return@mapNotNull null
            val version = runCatching { file.inputStream().use(SpeedPack::peekGzipVersion) }.getOrNull()
                ?: return@mapNotNull null
            InstalledCell(cell, version, file)
        }.sortedWith(compareBy<InstalledCell> { it.cell.row }.thenBy { it.cell.col })
    }

    fun installedCellVersion(cell: GridCell): Int? = synchronized(IO_LOCK) {
        val file = cellFile(cell)
        if (!file.exists()) return null
        runCatching { file.inputStream().use(SpeedPack::peekGzipVersion) }.getOrNull()
    }

    fun cellsSignature(): String = synchronized(IO_LOCK) {
        installedCells().joinToString(",") { "${it.cell.id}:${it.version}" }
    }

    /** Validates [candidate] fully before it replaces the current base pack. */
    fun install(candidate: File): Boolean = synchronized(IO_LOCK) {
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

    fun installCell(cell: GridCell, candidate: File, expectedVersion: Int): Boolean = synchronized(IO_LOCK) {
        val pack = runCatching { candidate.inputStream().use(SpeedPack::readGzip) }.getOrNull()
        if (pack == null || pack.version != expectedVersion || candidate.length() > RegionGrid.MAX_CELL_BYTES) {
            candidate.delete()
            return false
        }
        val dir = cellsDir
        if (!dir.exists() && !dir.mkdirs()) {
            candidate.delete()
            return false
        }
        val staging = File(dir, "${cell.id}.new")
        val target = cellFile(cell)
        return try {
            candidate.copyTo(staging, overwrite = true)
            if (!staging.renameTo(target)) {
                target.delete()
                staging.renameTo(target)
            } else {
                true
            }
        } finally {
            staging.delete()
            candidate.delete()
        }
    }

    fun removeCell(cell: GridCell) = synchronized(IO_LOCK) {
        cellFile(cell).delete()
        Unit
    }

    fun touchCells(cells: Collection<GridCell>) = synchronized(IO_LOCK) {
        val now = System.currentTimeMillis()
        cells.forEach { cell -> cellFile(cell).takeIf { it.exists() }?.setLastModified(now) }
    }

    fun enforceCellLimit(
        protectedCells: Set<GridCell>,
        maxCells: Int = RegionGrid.MAX_INSTALLED_CELLS
    ) = synchronized(IO_LOCK) {
        val installed = installedCells()
        if (installed.size <= maxCells) return
        val removable = installed
            .filter { it.cell !in protectedCells }
            .sortedBy { it.file.lastModified() }
        var remaining = installed.size
        for (entry in removable) {
            if (remaining <= maxCells) break
            if (entry.file.delete()) remaining -= 1
        }
    }

    private fun cellFiles(): List<File>? {
        val dir = cellsDir
        if (!dir.isDirectory) return null
        return dir.listFiles { file -> file.isFile && parseCellFileName(file.name) != null }?.toList()
    }

    private fun cellFile(cell: GridCell): File = File(cellsDir, "${cell.id}.bin.gz")

    private fun parseCellFileName(name: String): GridCell? {
        val match = CELL_FILE_PATTERN.matchEntire(name) ?: return null
        val row = match.groupValues[1].toIntOrNull() ?: return null
        val col = match.groupValues[2].toIntOrNull() ?: return null
        return GridCell(row, col)
    }

    private fun downloadedVersion(): Int? {
        val file = downloadedFile
        if (!file.exists()) return null
        return runCatching { file.inputStream().use(SpeedPack::peekGzipVersion) }.getOrNull()
    }

    private fun bundledVersion(): Int? = openBundled()?.use(SpeedPack::peekGzipVersion)

    private fun openBundled(): InputStream? = runCatching { appContext.assets.open(ASSET_NAME) }.getOrNull()

    companion object {
        const val ASSET_NAME = "speed_pack.akp"
        const val CELLS_DIR = "speed_cells"
        private const val DOWNLOADED_FILE = "speed_pack.bin.gz"
        private val CELL_FILE_PATTERN = Regex("^r(-?\\d+)_c(-?\\d+)\\.bin\\.gz$")
        private val IO_LOCK = Any()
    }
}
