package com.akeed.speed.update

import org.json.JSONObject

data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String,
    val sha256: String,
    val notes: String
) {
    fun isNewerThan(installedVersionCode: Int): Boolean = versionCode > installedVersionCode

    companion object {
        private val SHA256_PATTERN = Regex("^[0-9a-f]{64}$")

        fun parse(body: String): UpdateManifest? = runCatching {
            val json = JSONObject(body.trimStart('\uFEFF'))
            val versionCode = json.optInt("versionCode", 0)
            val versionName = json.optString("versionName", "").trim()
            val apkUrl = json.optString("apkUrl", "").trim()
            val sha256 = json.optString("sha256", "").trim().lowercase()
            val notes = json.optString("notes", "").trim()
            if (versionCode <= 0) return@runCatching null
            if (versionName.isEmpty()) return@runCatching null
            if (!apkUrl.startsWith("https://")) return@runCatching null
            if (!SHA256_PATTERN.matches(sha256)) return@runCatching null
            UpdateManifest(versionCode, versionName, apkUrl, sha256, notes)
        }.getOrNull()
    }
}
