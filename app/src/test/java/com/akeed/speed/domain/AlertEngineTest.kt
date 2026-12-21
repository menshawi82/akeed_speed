package com.akeed.speed.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertEngineTest {

    private val config = AlertConfig(
        toleranceKmh = 10,
        overspeedDurationMs = 3_000L,
        cooldownMs = 30_000L,
        clearHysteresisKmh = 2
    )

    @Test
    fun `stays inactive without speed limit`() {
        val engine = AlertEngine(config)
        val result = engine.evaluate(120f, null, 10_000L)
        assertFalse(result.active)
        assertFalse(result.shouldAlarm)
    }

    @Test
    fun `stays inactive at or below tolerance threshold`() {
        val engine = AlertEngine(config)
        val atThreshold = engine.evaluate(90f, 80, 0L)
        val afterDelay = engine.evaluate(90f, 80, 5_000L)
        assertFalse(atThreshold.active)
        assertFalse(afterDelay.active)
        assertFalse(afterDelay.shouldAlarm)
    }

    @Test
    fun `alerts only after overspeed is sustained for the configured duration`() {
        val engine = AlertEngine(config)
        assertFalse(engine.evaluate(95f, 80, 0L).active)
        assertFalse(engine.evaluate(95f, 80, 2_999L).active)

        val triggered = engine.evaluate(95f, 80, 3_000L)
        assertTrue(triggered.active)
        assertTrue(triggered.shouldAlarm)
        assertEquals(15, triggered.overByKmh)
    }

    @Test
    fun `continuous overspeed re-alarms only after cooldown`() {
        val engine = AlertEngine(config)
        engine.evaluate(95f, 80, 0L)
        assertTrue(engine.evaluate(95f, 80, 3_000L).shouldAlarm)

        val duringCooldown = engine.evaluate(95f, 80, 10_000L)
        assertTrue(duringCooldown.active)
        assertFalse(duringCooldown.shouldAlarm)

        val justBeforeCooldownEnd = engine.evaluate(95f, 80, 32_999L)
        assertTrue(justBeforeCooldownEnd.active)
        assertFalse(justBeforeCooldownEnd.shouldAlarm)

        val afterCooldown = engine.evaluate(95f, 80, 33_000L)
        assertTrue(afterCooldown.active)
        assertTrue(afterCooldown.shouldAlarm)
    }

    @Test
    fun `short speed spike resets the duration timer`() {
        val engine = AlertEngine(config)
        engine.evaluate(95f, 80, 0L)
        engine.evaluate(95f, 80, 2_000L)

        val backBelowThreshold = engine.evaluate(85f, 80, 2_500L)
        assertFalse(backBelowThreshold.active)

        engine.evaluate(95f, 80, 3_000L)
        assertFalse(engine.evaluate(95f, 80, 5_999L).active)

        val triggered = engine.evaluate(95f, 80, 6_000L)
        assertTrue(triggered.active)
        assertTrue(triggered.shouldAlarm)
    }

    @Test
    fun `hysteresis keeps the alert active until speed clears the lower boundary`() {
        val engine = AlertEngine(config)
        engine.evaluate(95f, 80, 0L)
        engine.evaluate(95f, 80, 3_000L)

        val inHysteresis = engine.evaluate(89f, 80, 4_000L)
        assertTrue(inHysteresis.active)
        assertFalse(inHysteresis.shouldAlarm)
        assertEquals(9, inHysteresis.overByKmh)

        val cleared = engine.evaluate(88f, 80, 4_500L)
        assertFalse(cleared.active)
    }

    @Test
    fun `recrossing shortly after clearing does not bypass cooldown`() {
        val engine = AlertEngine(config)
        engine.evaluate(95f, 80, 0L)
        assertTrue(engine.evaluate(95f, 80, 3_000L).shouldAlarm)
        assertFalse(engine.evaluate(80f, 80, 4_000L).active)

        engine.evaluate(95f, 80, 5_000L)
        val reactivated = engine.evaluate(95f, 80, 8_000L)
        assertTrue(reactivated.active)
        assertFalse(reactivated.shouldAlarm)

        val reAlarm = engine.evaluate(95f, 80, 33_000L)
        assertTrue(reAlarm.active)
        assertTrue(reAlarm.shouldAlarm)
    }

    @Test
    fun `changing the speed limit resets the engine and cooldown`() {
        val engine = AlertEngine(config)
        engine.evaluate(95f, 80, 0L)
        assertTrue(engine.evaluate(95f, 80, 3_000L).shouldAlarm)

        val newLimit = engine.evaluate(95f, 100, 3_500L)
        assertFalse(newLimit.active)

        engine.evaluate(95f, 80, 4_000L)
        val triggeredAgain = engine.evaluate(95f, 80, 7_000L)
        assertTrue(triggeredAgain.active)
        assertTrue(triggeredAgain.shouldAlarm)
    }

    @Test
    fun `missing data resets the active alert`() {
        val engine = AlertEngine(config)
        engine.evaluate(95f, 80, 0L)
        assertTrue(engine.evaluate(95f, 80, 3_000L).active)

        val lostFix = engine.evaluate(null, null, 3_500L)
        assertFalse(lostFix.active)
        assertFalse(lostFix.shouldAlarm)

        engine.evaluate(95f, 80, 4_000L)
        val triggeredAgain = engine.evaluate(95f, 80, 7_000L)
        assertTrue(triggeredAgain.active)
        assertTrue(triggeredAgain.shouldAlarm)
    }

    @Test
    fun `visual alert activates at the limit after visual hold without audio alarm`() {
        val engine = AlertEngine(config)
        assertFalse(engine.evaluate(85f, 80, 0L).visualActive)
        assertFalse(engine.evaluate(85f, 80, 499L).visualActive)

        val triggered = engine.evaluate(85f, 80, 500L)
        assertTrue(triggered.visualActive)
        assertFalse(triggered.active)
        assertFalse(triggered.shouldAlarm)
    }

    @Test
    fun `visual alert stays off at or below the limit`() {
        val engine = AlertEngine(config)
        assertFalse(engine.evaluate(80f, 80, 0L).visualActive)
        assertFalse(engine.evaluate(80f, 80, 2_000L).visualActive)
        assertFalse(engine.evaluate(79f, 80, 2_500L).visualActive)
    }

    @Test
    fun `visual alert clears only below limit minus hysteresis`() {
        val engine = AlertEngine(config)
        engine.evaluate(85f, 80, 0L)
        assertTrue(engine.evaluate(85f, 80, 500L).visualActive)

        assertTrue(engine.evaluate(79.5f, 80, 1_000L).visualActive)
        assertFalse(engine.evaluate(79f, 80, 1_500L).visualActive)
    }

    @Test
    fun `short spike resets the visual hold timer`() {
        val engine = AlertEngine(config)
        engine.evaluate(85f, 80, 0L)
        engine.evaluate(85f, 80, 300L)
        assertFalse(engine.evaluate(80f, 80, 450L).visualActive)

        engine.evaluate(85f, 80, 1_000L)
        assertFalse(engine.evaluate(85f, 80, 1_400L).visualActive)
        assertTrue(engine.evaluate(85f, 80, 1_500L).visualActive)
    }

    @Test
    fun `missing data resets the visual alert`() {
        val engine = AlertEngine(config)
        engine.evaluate(85f, 80, 0L)
        assertTrue(engine.evaluate(85f, 80, 500L).visualActive)

        val lostFix = engine.evaluate(null, null, 1_000L)
        assertFalse(lostFix.visualActive)

        assertFalse(engine.evaluate(85f, 80, 1_200L).visualActive)
        assertTrue(engine.evaluate(85f, 80, 1_700L).visualActive)
    }

    @Test
    fun `changing the speed limit resets the visual alert`() {
        val engine = AlertEngine(config)
        engine.evaluate(85f, 80, 0L)
        assertTrue(engine.evaluate(85f, 80, 500L).visualActive)

        assertFalse(engine.evaluate(85f, 100, 1_000L).visualActive)
    }
}
