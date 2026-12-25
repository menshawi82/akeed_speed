package com.akeed.speed.update

import com.akeed.speed.data.pack.GridCell
import com.akeed.speed.data.pack.RegionGrid
import org.json.JSONObject
import kotlin.math.abs

data class SpeedPackCell(
    val row: Int,
    val col: Int,
    val version: Int,
    val url: String,
    val sha256: String,
    val bytes: Long
) {
    val cell: GridCell get() = GridCell(row, col)
}

data class SpeedPackIndex(
    val version: Int,
    val gridDegrees: Double,
    val cells: List<SpeedPackCell>
) {
    private val byCell: Map<GridCell, SpeedPackCell> by lazy { cells.associateBy { it.cell } }

    fun cellFor(cell: GridCell): SpeedPackCell? = byCell[cell]

    companion object {
        private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")
        private const val MAX_CELLS = 2000

        fun parse(body: String): SpeedPackIndex? = runCatching {
            val json = JSONObject(body.trimStart('\uFEFF'))
            val version = json.optInt("version", 0)
            val gridDegrees = json.optDouble("gridDegrees", Double.NaN)
            val array = json.optJSONArray("cells") ?: return@runCatching null
            if (version <= 0) return@runCatching null
            if (!gridDegrees.isFinite() || abs(gridDegrees - RegionGrid.CELL_DEGREES) > 1e-6) {
                return@runCatching null
            }
            if (array.length() > MAX_CELLS) return@runCatching null

            val seen = HashSet<GridCell>()
            val cells = ArrayList<SpeedPackCell>(array.length())
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: return@runCatching null
                if (!item.has("row") || !item.has("col")) return@runCatching null
                val row = item.optInt("row", 0)
                val col = item.optInt("col", 0)
                val cell = GridCell(row, col)
                val cellVersion = item.optInt("version", 0)
                val url = item.optString("url", "").trim()
                val sha256 = item.optString("sha256", "").trim().lowercase()
                val bytes = item.optLong("bytes", 0L)
                if (cellVersion <= 0) return@runCatching null
                if (!url.startsWith("https://")) return@runCatching null
                if (!SHA256_PATTERN.matches(sha256)) return@runCatching null
                if (bytes <= 0L || bytes > RegionGrid.MAX_CELL_BYTES) return@runCatching null
                if (!seen.add(cell)) return@runCatching null
                cells += SpeedPackCell(row, col, cellVersion, url, sha256, bytes)
            }
            SpeedPackIndex(version, gridDegrees, cells)
        }.getOrNull()
    }
}
