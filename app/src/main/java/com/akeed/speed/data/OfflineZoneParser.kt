package com.akeed.speed.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.abs

object OfflineZoneParser {

    const val DEFAULT_CORRIDOR_METERS = 100.0
    private const val MIN_CORRIDOR_METERS = 10.0
    private const val MAX_CORRIDOR_METERS = 5000.0
    private const val MIN_LIMIT_KMH = 1
    private const val MAX_LIMIT_KMH = 300

    data class ParseResult(
        val zones: List<SpeedZone>,
        val errors: List<String>
    ) {
        val hasZones: Boolean get() = zones.isNotEmpty()
    }

    fun parse(rawJson: String): ParseResult {
        val text = rawJson.trim().removePrefix("\uFEFF").trim()
        if (text.isEmpty()) {
            return ParseResult(emptyList(), listOf("الملف فارغ"))
        }
        val root = try {
            when {
                text.startsWith("[") -> JSONArray(text)
                else -> JSONObject(text)
            }
        } catch (e: JSONException) {
            return ParseResult(emptyList(), listOf("تعذّر قراءة ملف JSON"))
        }

        val entries: JSONArray = when (root) {
            is JSONArray -> root
            is JSONObject -> root.optJSONArray("zones")
                ?: return ParseResult(emptyList(), listOf("الملف يجب أن يحتوي على قائمة zones"))
            else -> return ParseResult(emptyList(), listOf("صيغة الملف غير مدعومة"))
        }

        val zones = ArrayList<SpeedZone>()
        val errors = ArrayList<String>()
        val seenIds = HashSet<String>()
        for (index in 0 until entries.length()) {
            val entry = entries.optJSONObject(index)
            if (entry == null) {
                errors.add("العنصر رقم ${index + 1}: ليس كائن JSON صالح")
                continue
            }
            val result = parseZone(entry, index)
            result.fold(
                onSuccess = { zone ->
                    if (seenIds.add(zone.id)) {
                        zones.add(zone)
                    } else {
                        errors.add("الطريق رقم ${index + 1}: معرف مكرر ${zone.id}")
                    }
                },
                onFailure = { error ->
                    errors.add(error.message ?: "العنصر رقم ${index + 1}: بيانات غير صالحة")
                }
            )
        }
        return ParseResult(zones, errors)
    }

    private fun parseZone(
        entry: JSONObject,
        index: Int
    ): Result<SpeedZone> {
        val label = "الطريق رقم ${index + 1}"
        val id = entry.optString("id").trim()
        if (id.isEmpty()) return Result.failure(IllegalArgumentException("$label: حقل id مطلوب"))

        val name = (entry.optString("name").ifBlank { entry.optString("nameAr") }).trim()
        if (name.isEmpty()) return Result.failure(IllegalArgumentException("$label: حقل name مطلوب"))

        val limit = readInt(entry.opt("limit"))
            ?: return Result.failure(IllegalArgumentException("$label: حقل limit مطلوب"))
        if (limit !in MIN_LIMIT_KMH..MAX_LIMIT_KMH) {
            return Result.failure(
                IllegalArgumentException("$label: حد السرعة يجب أن يكون بين $MIN_LIMIT_KMH و $MAX_LIMIT_KMH")
            )
        }

        val corridor = if (entry.has("corridorMeters") && !entry.isNull("corridorMeters")) {
            val value = readDouble(entry.opt("corridorMeters"))
                ?: return Result.failure(IllegalArgumentException("$label: قيمة corridorMeters غير صالحة"))
            if (!value.isFinite() || value !in MIN_CORRIDOR_METERS..MAX_CORRIDOR_METERS) {
                return Result.failure(
                    IllegalArgumentException("$label: نصف عرض الطريق يجب أن يكون بين $MIN_CORRIDOR_METERS و $MAX_CORRIDOR_METERS متر")
                )
            }
            value
        } else {
            DEFAULT_CORRIDOR_METERS
        }

        val pathArray = entry.optJSONArray("path")
            ?: return Result.failure(IllegalArgumentException("$label: حقل path مطلوب"))
        if (pathArray.length() < 2) {
            return Result.failure(IllegalArgumentException("$label: المسار يحتاج نقطتين على الأقل"))
        }
        val points = ArrayList<GeoPoint>(pathArray.length())
        for (pointIndex in 0 until pathArray.length()) {
            val point = parsePoint(pathArray.opt(pointIndex))
                ?: return Result.failure(
                    IllegalArgumentException("$label: النقطة رقم ${pointIndex + 1} غير صالحة (خط العرض، خط الطول)")
                )
            points.add(point)
        }

        val rawCity = entry.optString("city").trim()
        val (city, cityName) = resolveCity(rawCity)
        return Result.success(
            SpeedZone(
                id = id,
                city = city,
                nameAr = name,
                limitKmh = limit,
                corridorMeters = corridor,
                path = points,
                cityNameAr = cityName
            )
        )
    }

    private fun parsePoint(value: Any?): GeoPoint? {
        val latitude: Double
        val longitude: Double
        when (value) {
            is JSONArray -> {
                if (value.length() < 2) return null
                latitude = readDouble(value.opt(0)) ?: return null
                longitude = readDouble(value.opt(1)) ?: return null
            }
            is JSONObject -> {
                latitude = readDouble(value.opt("lat") ?: value.opt("latitude")) ?: return null
                longitude = readDouble(value.opt("lon") ?: value.opt("lng") ?: value.opt("longitude"))
                    ?: return null
            }
            else -> return null
        }
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        return GeoPoint(latitude, longitude)
    }

    private fun resolveCity(rawCity: String): Pair<City, String?> {
        val normalized = rawCity.lowercase()
        return when (normalized) {
            "jeddah", "jiddah", "جدة" -> City.JEDDAH to null
            "makkah", "mecca", "مكة", "مكة المكرمة" -> City.MAKKAH to null
            else -> City.OTHER to rawCity.ifBlank { "أخرى" }
        }
    }

    private fun readInt(value: Any?): Int? = when (value) {
        is Number -> {
            val double = value.toDouble()
            if (double.isFinite() && abs(double - Math.rint(double)) < 1e-9) double.toInt() else null
        }
        is String -> value.trim().toIntOrNull()
        else -> null
    }

    private fun readDouble(value: Any?): Double? = when (value) {
        is Number -> value.toDouble()
        is String -> value.trim().toDoubleOrNull()
        else -> null
    }
}
