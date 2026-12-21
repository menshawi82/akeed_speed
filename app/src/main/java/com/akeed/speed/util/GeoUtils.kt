package com.akeed.speed.util

import com.akeed.speed.data.GeoPoint
import kotlin.math.cos
import kotlin.math.sqrt

object GeoUtils {

    private const val METERS_PER_DEGREE_LATITUDE = 111_320.0

    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val deltaLat = lat2 - lat1
        val deltaLon = Math.toRadians(b.longitude - a.longitude)
        val sinLat = kotlin.math.sin(deltaLat / 2.0)
        val sinLon = kotlin.math.sin(deltaLon / 2.0)
        val h = sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon
        return 2.0 * 6_371_000.0 * kotlin.math.asin(kotlin.math.sqrt(h).coerceAtMost(1.0))
    }

    fun distanceToPathMeters(point: GeoPoint, path: List<GeoPoint>): Double {
        if (path.isEmpty()) return Double.MAX_VALUE
        if (path.size == 1) return distanceMeters(point, path.first())

        var best = Double.MAX_VALUE
        for (index in 0 until path.lastIndex) {
            val distance = distanceToSegmentMeters(point, path[index], path[index + 1])
            if (distance < best) best = distance
        }
        return best
    }

    fun distanceToSegmentMeters(point: GeoPoint, start: GeoPoint, end: GeoPoint): Double {
        val metersPerDegreeLongitude = METERS_PER_DEGREE_LATITUDE * cos(Math.toRadians(point.latitude))
        val ax = (start.longitude - point.longitude) * metersPerDegreeLongitude
        val ay = (start.latitude - point.latitude) * METERS_PER_DEGREE_LATITUDE
        val bx = (end.longitude - point.longitude) * metersPerDegreeLongitude
        val by = (end.latitude - point.latitude) * METERS_PER_DEGREE_LATITUDE

        val abx = bx - ax
        val aby = by - ay
        val lengthSquared = abx * abx + aby * aby
        if (lengthSquared <= 1e-9) return sqrt(ax * ax + ay * ay)

        val t = (-(ax * abx + ay * aby) / lengthSquared).coerceIn(0.0, 1.0)
        val closestX = ax + abx * t
        val closestY = ay + aby * t
        return sqrt(closestX * closestX + closestY * closestY)
    }
}
