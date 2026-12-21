package com.akeed.speed.data

import com.akeed.speed.util.GeoUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSpeedLimitRepositoryTest {

    private val repository = LocalSpeedLimitRepository()

    @Test
    fun `finds corniche zone on its path`() {
        val zone = repository.findZone(21.5600, 39.1080)
        assertNotNull(zone)
        assertEquals("jeddah_corniche", zone?.id)
        assertEquals(80, zone?.limitKmh)
        assertEquals(City.JEDDAH, zone?.city)
    }

    @Test
    fun `finds tahlia street zone`() {
        val zone = repository.findZone(21.5570, 39.1700)
        assertEquals("jeddah_tahlia", zone?.id)
        assertEquals(60, zone?.limitKmh)
    }

    @Test
    fun `finds makkah ajyad zone`() {
        val zone = repository.findZone(21.4120, 39.8300)
        assertEquals("makkah_ajyad", zone?.id)
        assertEquals(40, zone?.limitKmh)
        assertEquals(City.MAKKAH, zone?.city)
    }

    @Test
    fun `returns null far outside the demo data`() {
        assertNull(repository.findZone(24.7136, 46.6753))
    }

    @Test
    fun `returns null for invalid coordinates`() {
        assertNull(repository.findZone(Double.NaN, 39.1080))
        assertNull(repository.findZone(21.5600, Double.POSITIVE_INFINITY))
    }

    @Test
    fun `zones are grouped by city`() {
        val jeddahZones = repository.zonesForCity(City.JEDDAH)
        val makkahZones = repository.zonesForCity(City.MAKKAH)
        assertTrue(jeddahZones.isNotEmpty())
        assertTrue(makkahZones.isNotEmpty())
        assertTrue(jeddahZones.all { it.city == City.JEDDAH })
        assertTrue(makkahZones.all { it.city == City.MAKKAH })
    }

    @Test
    fun `looks up a zone by identifier`() {
        val zone = repository.zoneById(LocalSpeedLimitRepository.DEFAULT_ZONE_ID)
        assertNotNull(zone)
        assertEquals("كورنيش جدة", zone?.nameAr)
    }

    @Test
    fun `point far from a segment uses the nearest endpoint`() {
        val start = GeoPoint(21.5000, 39.1000)
        val end = GeoPoint(21.5000, 39.1100)
        val point = GeoPoint(21.5100, 39.1200)
        val distance = GeoUtils.distanceToSegmentMeters(point, start, end)
        val endpointDistance = GeoUtils.distanceMeters(point, end)
        assertEquals(endpointDistance, distance, 3.0)
    }
}
