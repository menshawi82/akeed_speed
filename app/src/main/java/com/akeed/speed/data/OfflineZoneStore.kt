package com.akeed.speed.data

import android.content.Context
import java.io.File

class OfflineZoneStore(context: Context) {

    private val appContext = context.applicationContext

    private val file: File
        get() = File(appContext.filesDir, FILE_NAME)

    fun loadZones(): List<SpeedZone> = runCatching {
        val dataFile = file
        if (!dataFile.exists()) emptyList() else OfflineZoneParser.parse(dataFile.readText()).zones
    }.getOrDefault(emptyList())

    fun importedCount(): Int = loadZones().size

    fun importFrom(rawJson: String): OfflineZoneParser.ParseResult {
        val result = OfflineZoneParser.parse(rawJson)
        if (result.hasZones) {
            file.writeText(rawJson)
        }
        return result
    }

    fun clear() {
        val dataFile = file
        if (dataFile.exists()) dataFile.delete()
    }

    companion object {
        private const val FILE_NAME = "offline_zones.json"
    }
}
