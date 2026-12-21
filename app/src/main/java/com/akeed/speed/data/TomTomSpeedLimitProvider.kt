package com.akeed.speed.data

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

class TomTomSpeedLimitProvider(private val apiKey: String) : SpeedLimitProvider {

    override fun lookup(start: GeoPoint, end: GeoPoint): SpeedLimitResult? {
        if (apiKey.isBlank()) return null
        if (!start.isValid() || !end.isValid()) return null
        val body = runCatching { request(start, end) }.getOrNull() ?: return null
        return runCatching { parseResponse(body) }.getOrNull()
    }

    private fun request(start: GeoPoint, end: GeoPoint): String? {
        val points = "${start.longitude},${start.latitude};${end.longitude},${end.latitude}"
        val url = URL(
            "$ENDPOINT?key=${encode(apiKey)}" +
                "&points=${encode(points)}" +
                "&fields=${encode(RESPONSE_FIELDS)}" +
                "&vehicleType=PassengerCar"
        )
        val connection = url.openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "GET"
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        private const val ENDPOINT = "https://api.tomtom.com/snapToRoads/1"
        private const val RESPONSE_FIELDS =
            "{route{properties{id,speedLimits{value,unit,type},address{roadName,municipality}}}}"
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 6_000

        internal fun parseResponse(body: String): SpeedLimitResult? {
            val route = JSONObject(body).optJSONArray("route") ?: return null
            if (route.length() == 0) return null
            val properties = route.optJSONObject(route.length() - 1)?.optJSONObject("properties")
                ?: return null
            val address = properties.optJSONObject("address")
            val speedLimits = properties.optJSONObject("speedLimits")
            val limitKmh = speedLimits?.let { limit ->
                val type = limit.optString("type", "")
                val value = limit.optInt("value", 0)
                if (value <= 0 || (type.isNotEmpty() && type != "Maximum")) {
                    null
                } else {
                    toKmh(value, limit.optString("unit", "kmph"))
                }
            }
            return SpeedLimitResult(
                limitKmh = limitKmh,
                roadName = address.nullableString("roadName"),
                municipality = address.nullableString("municipality")
            )
        }

        internal fun toKmh(value: Int, unit: String): Int =
            if (unit.equals("mph", ignoreCase = true)) (value * 1.609344).roundToInt() else value

        private fun JSONObject?.nullableString(name: String): String? =
            if (this == null || isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

        private fun encode(value: String): String =
            URLEncoder.encode(value, "UTF-8").replace("+", "%20")

        private fun GeoPoint.isValid(): Boolean =
            latitude.isFinite() && longitude.isFinite() &&
                latitude in -90.0..90.0 && longitude in -180.0..180.0
    }
}
