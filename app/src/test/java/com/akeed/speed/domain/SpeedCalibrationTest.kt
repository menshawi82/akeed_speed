package com.akeed.speed.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedCalibrationTest {

    @Test
    fun `zero percent keeps raw speed`() {
        assertEquals(100f, SpeedCalibration.apply(100f, 0), 0.001f)
    }

    @Test
    fun `positive percent scales speed up`() {
        assertEquals(106f, SpeedCalibration.apply(100f, 6), 0.001f)
    }

    @Test
    fun `negative percent scales speed down`() {
        assertEquals(90f, SpeedCalibration.apply(100f, -10), 0.001f)
    }

    @Test
    fun `fractional raw speed scales proportionally`() {
        assertEquals(63.6f, SpeedCalibration.apply(60f, 6), 0.001f)
    }

    @Test
    fun `zero speed stays zero`() {
        assertEquals(0f, SpeedCalibration.apply(0f, 15), 0.001f)
    }

    @Test
    fun `negative or non finite input returns zero`() {
        assertEquals(0f, SpeedCalibration.apply(-5f, 5), 0.001f)
        assertEquals(0f, SpeedCalibration.apply(Float.NaN, 5), 0.001f)
        assertEquals(0f, SpeedCalibration.apply(Float.POSITIVE_INFINITY, 5), 0.001f)
    }
}
