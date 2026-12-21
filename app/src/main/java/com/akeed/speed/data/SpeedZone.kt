package com.akeed.speed.data

data class SpeedZone(
    val id: String,
    val city: City,
    val nameAr: String,
    val limitKmh: Int,
    val corridorMeters: Double,
    val path: List<GeoPoint>,
    val cityNameAr: String? = null
)
