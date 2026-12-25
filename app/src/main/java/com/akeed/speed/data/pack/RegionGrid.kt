package com.akeed.speed.data.pack

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sqrt

data class GridCell(val row: Int, val col: Int) {
    val id: String get() = "r${row}_c${col}"
    val minLat: Double get() = row * RegionGrid.CELL_DEGREES - 90.0
    val maxLat: Double get() = minLat + RegionGrid.CELL_DEGREES
    val minLon: Double get() = col * RegionGrid.CELL_DEGREES - 180.0
    val maxLon: Double get() = minLon + RegionGrid.CELL_DEGREES

    companion object {
        private val ID_PATTERN = Regex("^r(-?\\d+)_c(-?\\d+)$")

        fun fromId(id: String): GridCell? {
            val match = ID_PATTERN.matchEntire(id) ?: return null
            val row = match.groupValues[1].toIntOrNull() ?: return null
            val col = match.groupValues[2].toIntOrNull() ?: return null
            return GridCell(row, col)
        }
    }
}

object RegionGrid {
    const val CELL_DEGREES = 0.5
    const val SELECTION_RADIUS_METERS = 25_000.0
    const val CELL_BUFFER_METERS = 3_000.0
    const val MAX_INSTALLED_CELLS = 12
    const val MAX_CELL_BYTES = 30L * 1024 * 1024

    private const val METERS_PER_DEGREE_LATITUDE = 111_320.0

    fun cellAt(latitude: Double, longitude: Double): GridCell {
        require(latitude.isFinite() && longitude.isFinite()) { "Invalid coordinates" }
        return GridCell(
            row = floor((latitude + 90.0) / CELL_DEGREES).toInt(),
            col = floor((longitude + 180.0) / CELL_DEGREES).toInt()
        )
    }

    fun cellsForLocation(
        latitude: Double,
        longitude: Double,
        radiusMeters: Double = SELECTION_RADIUS_METERS
    ): List<GridCell> {
        if (!latitude.isFinite() || !longitude.isFinite() || !radiusMeters.isFinite() || radiusMeters <= 0.0) {
            return emptyList()
        }
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return emptyList()

        val metersPerDegreeLon = METERS_PER_DEGREE_LATITUDE * cos(Math.toRadians(latitude)).coerceAtLeast(0.01)
        val latDelta = radiusMeters / METERS_PER_DEGREE_LATITUDE
        val lonDelta = radiusMeters / metersPerDegreeLon
        val minRow = floor((latitude - latDelta + 90.0) / CELL_DEGREES).toInt()
        val maxRow = floor((latitude + latDelta + 90.0) / CELL_DEGREES).toInt()
        val minCol = floor((longitude - lonDelta + 180.0) / CELL_DEGREES).toInt()
        val maxCol = floor((longitude + lonDelta + 180.0) / CELL_DEGREES).toInt()

        val matches = ArrayList<Pair<GridCell, Double>>()
        for (row in minRow..maxRow) {
            for (col in minCol..maxCol) {
                val cell = GridCell(row, col)
                val closestLat = latitude.coerceIn(cell.minLat, cell.maxLat)
                val closestLon = longitude.coerceIn(cell.minLon, cell.maxLon)
                val dy = (closestLat - latitude) * METERS_PER_DEGREE_LATITUDE
                val dx = (closestLon - longitude) * metersPerDegreeLon
                val distance = sqrt(dx * dx + dy * dy)
                if (distance <= radiusMeters + 1e-6) matches += cell to distance
            }
        }
        return matches
            .sortedWith(compareBy<Pair<GridCell, Double>> { it.second }.thenBy { it.first.row }.thenBy { it.first.col })
            .map { it.first }
    }
}
