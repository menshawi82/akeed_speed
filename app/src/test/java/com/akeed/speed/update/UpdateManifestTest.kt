package com.akeed.speed.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateManifestTest {

    private val sha = "a".repeat(64)

    private fun body(
        versionCode: Any = 4,
        versionName: String = "1.0.3",
        apkUrl: String = "https://github.com/menshawi82/akeed_speed/releases/download/v1.0.3/AkeedSpeed.apk",
        sha256: String = sha,
        notes: String = "تحسينات الأداء"
    ) = """{"versionCode":$versionCode,"versionName":"$versionName","apkUrl":"$apkUrl","sha256":"$sha256","notes":"$notes"}"""

    @Test
    fun `parses valid manifest with Arabic notes`() {
        val manifest = UpdateManifest.parse(body())
        assertNotNull(manifest)
        assertEquals(4, manifest?.versionCode)
        assertEquals("1.0.3", manifest?.versionName)
        assertEquals("تحسينات الأداء", manifest?.notes)
    }

    @Test
    fun `accepts byte order mark and uppercase hash`() {
        val manifest = UpdateManifest.parse("\uFEFF" + body(sha256 = "A".repeat(64)))
        assertEquals(sha, manifest?.sha256)
    }

    @Test
    fun `rejects non https download url`() {
        assertNull(UpdateManifest.parse(body(apkUrl = "http://example.com/AkeedSpeed.apk")))
    }

    @Test
    fun `rejects missing or malformed hash`() {
        assertNull(UpdateManifest.parse(body(sha256 = "")))
        assertNull(UpdateManifest.parse(body(sha256 = "z".repeat(64))))
        assertNull(UpdateManifest.parse(body(sha256 = "a".repeat(63))))
    }

    @Test
    fun `rejects invalid version code and malformed json`() {
        assertNull(UpdateManifest.parse(body(versionCode = 0)))
        assertNull(UpdateManifest.parse(body(versionCode = "\"abc\"")))
        assertNull(UpdateManifest.parse("<html>Not Found</html>"))
    }

    @Test
    fun `compares against installed version code`() {
        val manifest = UpdateManifest.parse(body(versionCode = 4))!!
        assertTrue(manifest.isNewerThan(3))
        assertFalse(manifest.isNewerThan(4))
        assertFalse(manifest.isNewerThan(5))
    }
}
