package com.akeed.speed.data.pack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.GZIPOutputStream
import kotlin.math.floor
import kotlin.math.roundToLong

class SpeedPackTest {

    private data class TestWay(
        val forward: Int,
        val backward: Int,
        val direction: Int,
        val roadClass: Int,
        val name: String?,
        val points: List<Pair<Double, Double>>
    )

    private val northbound = TestWay(
        forward = 100, backward = 0, direction = 1, roadClass = 1, name = "طريق الاختبار",
        points = listOf(21.5000 to 39.2000, 21.5050 to 39.2000)
    )
    private val crossing = TestWay(
        forward = 0, backward = 0, direction = 0, roadClass = 4, name = null,
        points = listOf(21.5020 to 39.1990, 21.5020 to 39.2010)
    )

    @Test
    fun `finds nearby roads with limits names and bearing`() {
        val pack = SpeedPack.parse(encode(listOf(northbound, crossing), version = 20261221))
        assertEquals(20261221, pack.version)
        assertEquals(2, pack.roadCount)

        val roads = pack.roadsNear(21.5010, 39.20005, 30.0).sortedBy { it.distanceMeters }
        assertEquals(1, roads.size)
        val road = roads.single()
        assertEquals(100, road.limitForwardKmh)
        assertNull(road.limitBackwardKmh)
        assertEquals(RoadDirection.FORWARD, road.direction)
        assertEquals("طريق الاختبار", road.name)
        assertEquals(5.2, road.distanceMeters, 0.5)
        assertEquals(0.0, road.segmentBearingDegrees, 0.5)
    }

    @Test
    fun `untagged roads are returned without a limit`() {
        val pack = SpeedPack.parse(encode(listOf(northbound, crossing), version = 1))
        val roads = pack.roadsNear(21.5020, 39.2005, 30.0)
        val untagged = roads.single { it.roadClass == 4 }
        assertNull(untagged.limitForwardKmh)
        assertNull(untagged.name)
        assertEquals(90.0, untagged.segmentBearingDegrees, 0.5)
    }

    @Test
    fun `returns nothing outside indexed tiles or for invalid points`() {
        val pack = SpeedPack.parse(encode(listOf(northbound), version = 1))
        assertTrue(pack.roadsNear(24.7, 46.6, 40.0).isEmpty())
        assertTrue(pack.roadsNear(Double.NaN, 39.2, 40.0).isEmpty())
    }

    @Test
    fun `gzip round trip and header peek`() {
        val gz = gzip(encode(listOf(northbound), version = 20270105))
        assertEquals(20270105, SpeedPack.peekGzipVersion(ByteArrayInputStream(gz)))
        assertEquals(20270105, SpeedPack.readGzip(ByteArrayInputStream(gz)).version)
    }

    @Test
    fun `rejects corrupt data`() {
        val bytes = encode(listOf(northbound), version = 1)
        assertRejected(bytes.copyOf(bytes.size - 3))
        assertRejected(bytes.copyOf().also { it[0] = 'X'.code.toByte() })
        assertNull(SpeedPack.peekGzipVersion(ByteArrayInputStream(gzip("not a pack".toByteArray()))))
    }

    @Test
    fun `generated pack resolves a known Riyadh junction`() {
        val file = File("src/main/assets/speed_pack.akp")
        assumeTrue("generated pack not present", file.exists())
        val pack = file.inputStream().use(SpeedPack::readGzip)
        val roads = pack.roadsNear(24.7136, 46.6753, 40.0)
        assertFalse(roads.isEmpty())
        assertNotNull(roads.firstOrNull { it.limitForwardKmh == 90 && it.name == "طريق العروبة" })
        assertTrue(pack.roadsNear(25.2048, 55.2708, 40.0).isEmpty())
    }

    private fun assertRejected(bytes: ByteArray) {
        try {
            SpeedPack.parse(bytes)
            fail("expected corrupt pack to be rejected")
        } catch (expected: IllegalArgumentException) {
        }
    }

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    private fun encode(ways: List<TestWay>, version: Int): ByteArray {
        val tileDeg = 0.01
        val margin = 0.0004
        val names = ways.mapNotNull { it.name }.distinct()
        val tiles = sortedMapOf<Long, MutableSet<Int>>()
        val points = ByteArrayOutputStream()
        val wayRecords = ByteArrayOutputStream()
        val wayOut = DataOutputStream(wayRecords)
        ways.forEachIndexed { id, way ->
            way.points.zipWithNext().forEach { (a, b) ->
                val r0 = floor((minOf(a.first, b.first) - margin + 90) / tileDeg).toInt()
                val r1 = floor((maxOf(a.first, b.first) + margin + 90) / tileDeg).toInt()
                val c0 = floor((minOf(a.second, b.second) - margin + 180) / tileDeg).toInt()
                val c1 = floor((maxOf(a.second, b.second) + margin + 180) / tileDeg).toInt()
                for (r in r0..r1) for (c in c0..c1) tiles.getOrPut(r.toLong() shl 32 or c.toLong()) { sortedSetOf() } += id
            }
            wayOut.writeShort(way.forward)
            wayOut.writeShort(way.backward)
            wayOut.writeByte(way.direction)
            wayOut.writeByte(way.roadClass)
            wayOut.writeInt(way.name?.let(names::indexOf) ?: -1)
            wayOut.writeInt(points.size())
            wayOut.writeByte(way.points.size)
            var prevLat = 0L
            var prevLon = 0L
            way.points.forEach { (lat, lon) ->
                val latE6 = (lat * 1e6).roundToLong()
                val lonE6 = (lon * 1e6).roundToLong()
                writeVarint(points, latE6 - prevLat)
                writeVarint(points, lonE6 - prevLon)
                prevLat = latE6
                prevLon = lonE6
            }
        }

        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        val idCount = tiles.values.sumOf { it.size }
        data.write("AKSP".toByteArray())
        data.writeShort(1)
        data.writeInt(version)
        data.writeInt((tileDeg * 1e6).toInt())
        data.writeInt(names.size)
        data.writeInt(ways.size)
        data.writeInt(points.size())
        data.writeInt(tiles.size)
        data.writeInt(idCount)
        names.forEach { name ->
            val raw = name.toByteArray(Charsets.UTF_8)
            data.writeShort(raw.size)
            data.write(raw)
        }
        data.write(wayRecords.toByteArray())
        data.write(points.toByteArray())
        var cursor = 0
        tiles.forEach { (key, ids) ->
            data.writeInt((key shr 32).toInt())
            data.writeInt(key.toInt())
            data.writeInt(cursor)
            data.writeInt(ids.size)
            cursor += ids.size
        }
        tiles.values.forEach { ids -> ids.forEach(data::writeInt) }
        return out.toByteArray()
    }

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var zigzag = (value shl 1) xor (value shr 63)
        while (true) {
            val byte = (zigzag and 0x7F).toInt()
            zigzag = zigzag ushr 7
            if (zigzag != 0L) {
                out.write(byte or 0x80)
            } else {
                out.write(byte)
                return
            }
        }
    }
}
