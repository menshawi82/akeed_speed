package com.akeed.speed.data.pack

import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sqrt

data class RoadCandidate(
    val roadId: Int,
    val limitForwardKmh: Int?,
    val limitBackwardKmh: Int?,
    val direction: RoadDirection,
    val roadClass: Int,
    val name: String?,
    val distanceMeters: Double,
    val segmentBearingDegrees: Double
)

enum class RoadDirection { BOTH, FORWARD, BACKWARD }

/**
 * Offline road speed limits built from OpenStreetMap by tools/speed_pack/build_speed_pack.py.
 * The byte layout must stay in sync with that script.
 */
class SpeedPack private constructor(
    val version: Int,
    private val tileDegrees: Double,
    private val names: Array<String>,
    private val data: ByteBuffer,
    private val waysOffset: Int,
    private val wayCount: Int,
    private val pointsOffset: Int,
    private val pointsLength: Int,
    private val tileRows: IntArray,
    private val tileCols: IntArray,
    private val tileStarts: IntArray,
    private val tileCounts: IntArray,
    private val tileIdsOffset: Int
) {

    val roadCount: Int get() = wayCount

    fun roadsNear(latitude: Double, longitude: Double, radiusMeters: Double): List<RoadCandidate> {
        if (!latitude.isFinite() || !longitude.isFinite()) return emptyList()
        val row = floor((latitude + 90.0) / tileDegrees).toInt()
        val col = floor((longitude + 180.0) / tileDegrees).toInt()
        val tile = findTile(row, col)
        if (tile < 0) return emptyList()

        val metersPerDegreeLon = METERS_PER_DEGREE_LATITUDE * cos(Math.toRadians(latitude))
        val result = ArrayList<RoadCandidate>()
        val start = tileStarts[tile]
        for (index in 0 until tileCounts[tile]) {
            val wayId = data.getInt(tileIdsOffset + (start + index) * 4)
            val candidate = measureWay(wayId, latitude, longitude, metersPerDegreeLon) ?: continue
            if (candidate.distanceMeters <= radiusMeters) result += candidate
        }
        return result
    }

    private fun findTile(row: Int, col: Int): Int {
        var low = 0
        var high = tileRows.size - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val cmp = when {
                tileRows[mid] != row -> tileRows[mid].compareTo(row)
                else -> tileCols[mid].compareTo(col)
            }
            when {
                cmp < 0 -> low = mid + 1
                cmp > 0 -> high = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    private fun measureWay(
        wayId: Int,
        latitude: Double,
        longitude: Double,
        metersPerDegreeLon: Double
    ): RoadCandidate? {
        if (wayId !in 0 until wayCount) return null
        val base = waysOffset + wayId * WAY_RECORD_BYTES
        val forward = data.getShort(base).toInt() and 0xFFFF
        val backward = data.getShort(base + 2).toInt() and 0xFFFF
        val direction = when (data.get(base + 4).toInt()) {
            1 -> RoadDirection.FORWARD
            2 -> RoadDirection.BACKWARD
            else -> RoadDirection.BOTH
        }
        val roadClass = data.get(base + 5).toInt() and 0xFF
        val nameIndex = data.getInt(base + 6)
        var cursor = pointsOffset + data.getInt(base + 10)
        val pointCount = data.get(base + 14).toInt() and 0xFF
        val pointsEnd = pointsOffset + pointsLength

        var latE6 = 0L
        var lonE6 = 0L
        var prevX = 0.0
        var prevY = 0.0
        var bestDistance = Double.MAX_VALUE
        var bestBearing = 0.0
        for (index in 0 until pointCount) {
            if (cursor >= pointsEnd) return null
            var shift = 0
            var raw = 0L
            while (true) {
                val byte = data.get(cursor++).toInt()
                raw = raw or ((byte and 0x7F).toLong() shl shift)
                if (byte and 0x80 == 0) break
                shift += 7
            }
            latE6 += (raw ushr 1) xor -(raw and 1)
            shift = 0
            raw = 0L
            while (true) {
                val byte = data.get(cursor++).toInt()
                raw = raw or ((byte and 0x7F).toLong() shl shift)
                if (byte and 0x80 == 0) break
                shift += 7
            }
            lonE6 += (raw ushr 1) xor -(raw and 1)

            val x = (lonE6 / 1e6 - longitude) * metersPerDegreeLon
            val y = (latE6 / 1e6 - latitude) * METERS_PER_DEGREE_LATITUDE
            if (index > 0) {
                val dx = x - prevX
                val dy = y - prevY
                val lengthSquared = dx * dx + dy * dy
                val t = if (lengthSquared <= 1e-9) 0.0 else (-(prevX * dx + prevY * dy) / lengthSquared).coerceIn(0.0, 1.0)
                val cx = prevX + dx * t
                val cy = prevY + dy * t
                val distance = sqrt(cx * cx + cy * cy)
                if (distance < bestDistance && lengthSquared > 1e-9) {
                    bestDistance = distance
                    bestBearing = (Math.toDegrees(atan2(dx, dy)) + 360.0) % 360.0
                }
            }
            prevX = x
            prevY = y
        }
        if (bestDistance == Double.MAX_VALUE) return null
        return RoadCandidate(
            roadId = wayId,
            limitForwardKmh = forward.takeIf { it > 0 },
            limitBackwardKmh = backward.takeIf { it > 0 },
            direction = direction,
            roadClass = roadClass,
            name = names.getOrNull(nameIndex),
            distanceMeters = bestDistance,
            segmentBearingDegrees = bestBearing
        )
    }

    companion object {
        private const val MAGIC = 0x414B5350 // "AKSP"
        private const val FORMAT_VERSION = 1
        private const val HEADER_BYTES = 4 + 2 + 4 * 7
        private const val WAY_RECORD_BYTES = 15
        private const val TILE_RECORD_BYTES = 16
        private const val METERS_PER_DEGREE_LATITUDE = 111_320.0
        const val MAX_RAW_BYTES = 64 * 1024 * 1024

        fun readGzip(input: InputStream): SpeedPack =
            parse(GZIPInputStream(input, 64 * 1024).use { readLimited(it, MAX_RAW_BYTES) })

        /** Reads only the header to get the data version without loading the whole pack. */
        fun peekGzipVersion(input: InputStream): Int? = runCatching {
            GZIPInputStream(input).use { stream ->
                val header = readLimited(stream, HEADER_BYTES, exact = true)
                val buffer = ByteBuffer.wrap(header)
                if (buffer.getInt(0) != MAGIC) return@runCatching null
                if (buffer.getShort(4).toInt() != FORMAT_VERSION) return@runCatching null
                buffer.getInt(6).takeIf { it > 0 }
            }
        }.getOrNull()

        fun parse(bytes: ByteArray): SpeedPack {
            val buffer = ByteBuffer.wrap(bytes)
            require(bytes.size >= HEADER_BYTES) { "Truncated header" }
            require(buffer.getInt(0) == MAGIC) { "Not a speed pack" }
            require(buffer.getShort(4).toInt() == FORMAT_VERSION) { "Unsupported format" }
            val version = buffer.getInt(6)
            val tileDegrees = buffer.getInt(10) / 1e6
            val nameCount = buffer.getInt(14)
            val wayCount = buffer.getInt(18)
            val pointsLength = buffer.getInt(22)
            val tileCount = buffer.getInt(26)
            val tileIdCount = buffer.getInt(30)
            require(version > 0 && tileDegrees > 0.0) { "Invalid header" }
            require(nameCount >= 0 && wayCount > 0 && pointsLength > 0 && tileCount > 0 && tileIdCount > 0) {
                "Invalid counts"
            }

            var offset = HEADER_BYTES
            val names = Array(nameCount) {
                require(offset + 2 <= bytes.size) { "Truncated names" }
                val length = buffer.getShort(offset).toInt() and 0xFFFF
                require(offset + 2 + length <= bytes.size) { "Truncated names" }
                String(bytes, offset + 2, length, Charsets.UTF_8).also { offset += 2 + length }
            }
            val waysOffset = offset
            offset += checkedSize(wayCount, WAY_RECORD_BYTES)
            val pointsOffset = offset
            offset += pointsLength
            val tilesOffset = offset
            offset += checkedSize(tileCount, TILE_RECORD_BYTES)
            val tileIdsOffset = offset
            offset += checkedSize(tileIdCount, 4)
            require(offset == bytes.size) { "Unexpected pack size" }

            val tileRows = IntArray(tileCount)
            val tileCols = IntArray(tileCount)
            val tileStarts = IntArray(tileCount)
            val tileCounts = IntArray(tileCount)
            for (index in 0 until tileCount) {
                val base = tilesOffset + index * TILE_RECORD_BYTES
                tileRows[index] = buffer.getInt(base)
                tileCols[index] = buffer.getInt(base + 4)
                tileStarts[index] = buffer.getInt(base + 8)
                tileCounts[index] = buffer.getInt(base + 12)
                require(tileStarts[index] >= 0 && tileCounts[index] >= 0 &&
                    tileStarts[index].toLong() + tileCounts[index] <= tileIdCount
                ) { "Invalid tile" }
            }
            return SpeedPack(
                version, tileDegrees, names, buffer, waysOffset, wayCount, pointsOffset, pointsLength,
                tileRows, tileCols, tileStarts, tileCounts, tileIdsOffset
            )
        }

        private fun checkedSize(count: Int, recordBytes: Int): Int {
            val size = count.toLong() * recordBytes
            require(size <= MAX_RAW_BYTES) { "Section too large" }
            return size.toInt()
        }

        private fun readLimited(input: InputStream, limit: Int, exact: Boolean = false): ByteArray {
            val out = java.io.ByteArrayOutputStream(if (exact) limit else 1 shl 20)
            val buffer = ByteArray(64 * 1024)
            var total = 0
            while (total < limit || !exact) {
                val read = input.read(buffer, 0, if (exact) minOf(buffer.size, limit - total) else buffer.size)
                if (read < 0) break
                total += read
                require(total <= limit) { "Pack too large" }
                out.write(buffer, 0, read)
                if (exact && total == limit) break
            }
            require(!exact || total == limit) { "Truncated pack" }
            return out.toByteArray()
        }
    }
}
