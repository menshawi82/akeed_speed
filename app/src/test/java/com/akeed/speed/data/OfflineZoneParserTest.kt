package com.akeed.speed.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineZoneParserTest {

    @Test
    fun `parses wrapped zones with cities and defaults`() {
        val json = """
            {
              "zones": [
                {
                  "id": "riyadh_king_fahd",
                  "city": "الرياض",
                  "name": "طريق الملك فهد",
                  "limit": 100,
                  "path": [[24.7136, 46.6753], [24.7500, 46.6800]]
                },
                {
                  "id": "jeddah_test",
                  "city": "جدة",
                  "name": "شارع تجريبي",
                  "limit": 80,
                  "corridorMeters": 120,
                  "path": [[21.5700, 39.1400], [21.6000, 39.1350]]
                }
              ]
            }
        """.trimIndent()

        val result = OfflineZoneParser.parse(json)

        assertTrue(result.errors.isEmpty())
        assertEquals(2, result.zones.size)

        val riyadh = result.zones[0]
        assertEquals(City.OTHER, riyadh.city)
        assertEquals("الرياض", riyadh.cityNameAr)
        assertEquals(OfflineZoneParser.DEFAULT_CORRIDOR_METERS, riyadh.corridorMeters, 0.0)
        assertEquals(2, riyadh.path.size)

        val jeddah = result.zones[1]
        assertEquals(City.JEDDAH, jeddah.city)
        assertNull(jeddah.cityNameAr)
        assertEquals(120.0, jeddah.corridorMeters, 0.0)
    }

    @Test
    fun `parses top-level array and object points`() {
        val json = """
            [
              {
                "id": "makkah_test",
                "city": "Makkah",
                "name": "طريق تجريبي",
                "limit": 90,
                "path": [{"lat": 21.40, "lon": 39.82}, {"lat": 21.42, "lon": 39.84}]
              }
            ]
        """.trimIndent()

        val result = OfflineZoneParser.parse(json)

        assertTrue(result.errors.isEmpty())
        val zone = result.zones.single()
        assertEquals(City.MAKKAH, zone.city)
        assertEquals(90, zone.limitKmh)
        assertEquals(21.40, zone.path[0].latitude, 0.0)
        assertEquals(39.84, zone.path[1].longitude, 0.0)
    }

    @Test
    fun `skips invalid entries and reports errors while keeping valid zones`() {
        val json = """
            {
              "zones": [
                {"id": "ok", "name": "طريق صالح", "limit": 60, "path": [[21.5, 39.1], [21.6, 39.1]]},
                {"id": "bad_limit", "name": "حد خاطئ", "limit": 0, "path": [[21.5, 39.1], [21.6, 39.1]]},
                {"id": "bad_path", "name": "مسار قصير", "limit": 80, "path": [[21.5, 39.1]]},
                {"id": "ok", "name": "مكرر", "limit": 80, "path": [[21.5, 39.1], [21.6, 39.1]]}
              ]
            }
        """.trimIndent()

        val result = OfflineZoneParser.parse(json)

        assertEquals(1, result.zones.size)
        assertEquals("ok", result.zones.single().id)
        assertEquals(3, result.errors.size)
    }

    @Test
    fun `returns no zones for invalid json or missing zones list`() {
        val broken = OfflineZoneParser.parse("{not json")
        assertFalse(broken.hasZones)
        assertEquals(1, broken.errors.size)

        val noList = OfflineZoneParser.parse("{\"items\": []}")
        assertFalse(noList.hasZones)
        assertTrue(noList.errors.isNotEmpty())
    }

    @Test
    fun `repository merges imported zones and lets them override built-ins`() {
        val custom = listOf(
            SpeedZone(
                id = "riyadh_ring",
                city = City.OTHER,
                nameAr = "الطريق الدائري",
                limitKmh = 120,
                corridorMeters = 150.0,
                path = listOf(GeoPoint(24.70, 46.67), GeoPoint(24.80, 46.70)),
                cityNameAr = "الرياض"
            ),
            SpeedZone(
                id = "jeddah_corniche",
                city = City.JEDDAH,
                nameAr = "كورنيش جدة",
                limitKmh = 90,
                corridorMeters = 95.0,
                path = listOf(GeoPoint(21.52, 39.105), GeoPoint(21.68, 39.12))
            )
        )
        val repository = LocalSpeedLimitRepository(custom)

        val ring = repository.findZone(24.75, 46.685)
        assertNotNull(ring)
        assertEquals("riyadh_ring", ring?.id)
        assertEquals(120, ring?.limitKmh)

        val corniche = repository.findZone(21.56, 39.108)
        assertEquals("jeddah_corniche", corniche?.id)
        assertEquals(90, corniche?.limitKmh)
        assertEquals(1, repository.zonesForCity(City.OTHER).size)
    }
}
