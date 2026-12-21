package com.akeed.speed.update

import org.json.JSONObject

data class SpeedPackManifest(
    val version: Int,
    val url: String,
    val sha256: String,
    val bytes: Long
) {
    companion object {
        private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")

        fun parse(body: String): SpeedPackManifest? = runCatching {
            val json = JSONObject(body.trimStart('\uFEFF'))
            val version = json.optInt("version", 0)
            val url = json.optString("url", "").trim()
            val sha256 = json.optString("sha256", "").trim().lowercase()
            val bytes = json.optLong("bytes", 0L)
            if (version <= 0) return@runCatching null
            if (!url.startsWith("https://")) return@runCatching null
            if (!SHA256_PATTERN.matches(sha256)) return@runCatching null
            if (bytes <= 0L) return@runCatching null
            SpeedPackManifest(version, url, sha256, bytes)
        }.getOrNull()
    }
}
