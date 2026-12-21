package com.akeed.speed.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TomTomSpeedLimitProviderTest {

    @Test
    fun `parses limit and Arabic road from last route segment`() {
        val body = """
            {"route":[
              {"properties":{"id":"a","speedLimits":{"value":60,"unit":"kmph","type":"Maximum"},"address":{"roadName":"شارع أول","municipality":"جدة"}}},
              {"properties":{"id":"b","speedLimits":{"value":50,"unit":"kmph","type":"Maximum"},"address":{"roadName":"إبراهيم أمين فودة","municipality":"جدة"}}}
            ]}
        """.trimIndent()
        val result = TomTomSpeedLimitProvider.parseResponse(body)
        assertEquals(50, result?.limitKmh)
        assertEquals("إبراهيم أمين فودة", result?.roadName)
        assertEquals("جدة", result?.municipality)
    }

    @Test
    fun `returns null limit but keeps street when segment has no speed limit`() {
        val body = """{"route":[{"properties":{"id":"a","address":{"roadName":null,"municipality":"مكة المكرمة"}}}]}"""
        val result = TomTomSpeedLimitProvider.parseResponse(body)
        assertNull(result?.limitKmh)
        assertNull(result?.roadName)
        assertEquals("مكة المكرمة", result?.municipality)
    }

    @Test
    fun `returns null for empty route`() {
        assertNull(TomTomSpeedLimitProvider.parseResponse("""{"route":[]}"""))
    }

    @Test
    fun `returns null for error payload without route`() {
        val body = """{"detailedError":{"code":"INVALID_REQUEST","message":"Minimum number of points is 2."}}"""
        assertNull(TomTomSpeedLimitProvider.parseResponse(body))
    }

    @Test
    fun `converts miles per hour to km per hour`() {
        assertEquals(80, TomTomSpeedLimitProvider.toKmh(50, "mph"))
        assertEquals(50, TomTomSpeedLimitProvider.toKmh(50, "kmph"))
    }

    @Test
    fun `ignores non maximum limit types`() {
        val body = """{"route":[{"properties":{"speedLimits":{"value":30,"unit":"kmph","type":"Minimum"},"address":{"roadName":"X","municipality":"جدة"}}}]}"""
        val result = TomTomSpeedLimitProvider.parseResponse(body)
        assertNull(result?.limitKmh)
        assertEquals("X", result?.roadName)
    }
}
