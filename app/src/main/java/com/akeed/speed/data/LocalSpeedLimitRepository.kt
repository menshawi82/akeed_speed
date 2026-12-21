package com.akeed.speed.data

import com.akeed.speed.util.GeoUtils

class LocalSpeedLimitRepository(extraZones: List<SpeedZone> = emptyList()) {

    private val zones: List<SpeedZone> = run {
        val extraIds = extraZones.mapTo(HashSet()) { it.id }
        buildZones().filterNot { it.id in extraIds } + extraZones
    }
    private val importedZones: List<SpeedZone> = extraZones
    private val zonesById: Map<String, SpeedZone> = zones.associateBy { it.id }

    fun findZone(latitude: Double, longitude: Double, importedOnly: Boolean = false): SpeedZone? {
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        val point = GeoPoint(latitude, longitude)

        var best: SpeedZone? = null
        var bestDistance = Double.MAX_VALUE
        var secondBest: SpeedZone? = null
        var secondDistance = Double.MAX_VALUE

        for (zone in if (importedOnly) importedZones else zones) {
            val distance = GeoUtils.distanceToPathMeters(point, zone.path)
            if (distance <= zone.corridorMeters && distance < bestDistance) {
                secondBest = best
                secondDistance = bestDistance
                best = zone
                bestDistance = distance
            } else if (distance <= zone.corridorMeters && distance < secondDistance) {
                secondBest = zone
                secondDistance = distance
            }
        }

        if (best != null && secondBest != null &&
            secondDistance - bestDistance < AMBIGUITY_MARGIN_METERS &&
            secondBest.limitKmh < best.limitKmh
        ) {
            return secondBest
        }
        return best
    }

    fun zoneById(id: String): SpeedZone? = zonesById[id]

    fun zonesForCity(city: City): List<SpeedZone> = zones.filter { it.city == city }

    private fun buildZones(): List<SpeedZone> = listOf(
        SpeedZone(
            id = "jeddah_corniche",
            city = City.JEDDAH,
            nameAr = "كورنيش جدة",
            limitKmh = 80,
            corridorMeters = 95.0,
            path = points(
                21.5250 to 39.1050,
                21.5600 to 39.1080,
                21.6000 to 39.1080,
                21.6400 to 39.1150,
                21.6750 to 39.1200
            )
        ),
        SpeedZone(
            id = "jeddah_king_fahd",
            city = City.JEDDAH,
            nameAr = "طريق الملك فهد",
            limitKmh = 100,
            corridorMeters = 110.0,
            path = points(
                21.5200 to 39.1650,
                21.5700 to 39.1650,
                21.6100 to 39.1600,
                21.6500 to 39.1500
            )
        ),
        SpeedZone(
            id = "jeddah_tahlia",
            city = City.JEDDAH,
            nameAr = "شارع التحلية",
            limitKmh = 60,
            corridorMeters = 75.0,
            path = points(
                21.5570 to 39.1430,
                21.5570 to 39.1700,
                21.5580 to 39.1950
            )
        ),
        SpeedZone(
            id = "jeddah_king_abdulaziz",
            city = City.JEDDAH,
            nameAr = "طريق الملك عبدالعزيز",
            limitKmh = 80,
            corridorMeters = 100.0,
            path = points(
                21.5150 to 39.1350,
                21.5600 to 39.1400,
                21.6000 to 39.1450,
                21.6450 to 39.1580
            )
        ),
        SpeedZone(
            id = "jeddah_old_makkah_road",
            city = City.JEDDAH,
            nameAr = "طريق مكة القديم",
            limitKmh = 80,
            corridorMeters = 100.0,
            path = points(
                21.5050 to 39.1900,
                21.4750 to 39.2650,
                21.4450 to 39.3400,
                21.4150 to 39.4100
            )
        ),
        SpeedZone(
            id = "jeddah_sari",
            city = City.JEDDAH,
            nameAr = "شارع صاري",
            limitKmh = 60,
            corridorMeters = 80.0,
            path = points(
                21.5680 to 39.1450,
                21.5750 to 39.1800,
                21.5850 to 39.2100
            )
        ),
        SpeedZone(
            id = "makkah_ajyad",
            city = City.MAKKAH,
            nameAr = "شارع أجياد",
            limitKmh = 40,
            corridorMeters = 65.0,
            path = points(
                21.4200 to 39.8260,
                21.4120 to 39.8300,
                21.4050 to 39.8340
            )
        ),
        SpeedZone(
            id = "makkah_king_abdullah",
            city = City.MAKKAH,
            nameAr = "طريق الملك عبدالله",
            limitKmh = 100,
            corridorMeters = 110.0,
            path = points(
                21.3850 to 39.8500,
                21.4100 to 39.8700,
                21.4300 to 39.9000
            )
        ),
        SpeedZone(
            id = "makkah_third_ring",
            city = City.MAKKAH,
            nameAr = "الطريق الدائري الثالث",
            limitKmh = 80,
            corridorMeters = 110.0,
            path = points(
                21.3700 to 39.8400,
                21.3900 to 39.8150,
                21.4200 to 39.8100,
                21.4450 to 39.8350,
                21.4500 to 39.8700
            )
        ),
        SpeedZone(
            id = "makkah_aziziyah",
            city = City.MAKKAH,
            nameAr = "شارع العزيزية",
            limitKmh = 60,
            corridorMeters = 75.0,
            path = points(
                21.4080 to 39.8280,
                21.3950 to 39.8250,
                21.3800 to 39.8230
            )
        )
    )

    private fun points(vararg pairs: Pair<Double, Double>): List<GeoPoint> =
        pairs.map { (latitude, longitude) -> GeoPoint(latitude, longitude) }

    companion object {
        const val DEFAULT_ZONE_ID = "jeddah_corniche"
        const val BUILT_IN_ZONE_COUNT = 10
        private const val AMBIGUITY_MARGIN_METERS = 15.0
    }
}
