package com.akeed.speed.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeedPackManifestTest {

    private val sha = "a".repeat(64)

    @Test
    fun `parses a valid manifest`() {
        val manifest = SpeedPackManifest.parse(
            """{"version":20261221,"url":"https://example.com/p.gz","sha256":"${sha.uppercase()}","bytes":123}"""
        )
        assertEquals(SpeedPackManifest(20261221, "https://example.com/p.gz", sha, 123L), manifest)
    }

    @Test
    fun `rejects invalid manifests`() {
        assertNull(SpeedPackManifest.parse("""{"version":0,"url":"https://e/p","sha256":"$sha","bytes":1}"""))
        assertNull(SpeedPackManifest.parse("""{"version":1,"url":"http://e/p","sha256":"$sha","bytes":1}"""))
        assertNull(SpeedPackManifest.parse("""{"version":1,"url":"https://e/p","sha256":"abc","bytes":1}"""))
        assertNull(SpeedPackManifest.parse("""{"version":1,"url":"https://e/p","sha256":"$sha","bytes":0}"""))
        assertNull(SpeedPackManifest.parse("not json"))
    }
}
