package com.akeed.speed.domain

import kotlin.math.round

data class AlertEvaluation(
    val active: Boolean,
    val shouldAlarm: Boolean,
    val overByKmh: Int?,
    val visualActive: Boolean = false
)

class AlertEngine(private val config: AlertConfig = AlertConfig()) {

    private var currentLimitKmh: Int? = null
    private var overLimitSinceMs: Long? = null
    private var active = false
    private var lastAlarmAtMs: Long? = null
    private var visualOverSinceMs: Long? = null
    private var visualActive = false

    fun evaluate(speedKmh: Float?, limitKmh: Int?, nowMs: Long): AlertEvaluation {
        if (speedKmh == null || !speedKmh.isFinite() || limitKmh == null) {
            currentLimitKmh = null
            overLimitSinceMs = null
            active = false
            resetVisual()
            return AlertEvaluation(active = false, shouldAlarm = false, overByKmh = null, visualActive = false)
        }

        if (currentLimitKmh != limitKmh) {
            currentLimitKmh = limitKmh
            overLimitSinceMs = null
            active = false
            lastAlarmAtMs = null
            resetVisual()
        }

        val visual = evaluateVisual(speedKmh, limitKmh, nowMs)

        val thresholdKmh = limitKmh + config.toleranceKmh
        val clearThresholdKmh = thresholdKmh - config.clearHysteresisKmh

        if (active) {
            if (speedKmh <= clearThresholdKmh) {
                active = false
                overLimitSinceMs = null
                return AlertEvaluation(active = false, shouldAlarm = false, overByKmh = null, visualActive = visual)
            }
            if (speedKmh > thresholdKmh && isCooldownElapsed(nowMs)) {
                lastAlarmAtMs = nowMs
                return AlertEvaluation(
                    active = true,
                    shouldAlarm = true,
                    overByKmh = overByKmh(speedKmh, limitKmh),
                    visualActive = visual
                )
            }
            return AlertEvaluation(
                active = true,
                shouldAlarm = false,
                overByKmh = overByKmh(speedKmh, limitKmh),
                visualActive = visual
            )
        }

        if (speedKmh > thresholdKmh) {
            val since = overLimitSinceMs ?: nowMs.also { overLimitSinceMs = it }
            if (nowMs - since >= config.overspeedDurationMs) {
                active = true
                val shouldAlarm = isCooldownElapsed(nowMs)
                if (shouldAlarm) lastAlarmAtMs = nowMs
                return AlertEvaluation(
                    active = true,
                    shouldAlarm = shouldAlarm,
                    overByKmh = overByKmh(speedKmh, limitKmh),
                    visualActive = visual
                )
            }
        } else {
            overLimitSinceMs = null
        }

        return AlertEvaluation(active = false, shouldAlarm = false, overByKmh = null, visualActive = visual)
    }

    fun reset() {
        currentLimitKmh = null
        overLimitSinceMs = null
        active = false
        lastAlarmAtMs = null
        resetVisual()
    }

    private fun evaluateVisual(speedKmh: Float, limitKmh: Int, nowMs: Long): Boolean {
        val thresholdKmh = limitKmh + config.visualMarginKmh
        val clearThresholdKmh = limitKmh - config.visualClearHysteresisKmh
        if (visualActive) {
            if (speedKmh <= clearThresholdKmh) {
                resetVisual()
            }
        } else if (speedKmh > thresholdKmh) {
            val since = visualOverSinceMs ?: nowMs.also { visualOverSinceMs = it }
            if (nowMs - since >= config.visualDurationMs) {
                visualActive = true
            }
        } else {
            visualOverSinceMs = null
        }
        return visualActive
    }

    private fun resetVisual() {
        visualOverSinceMs = null
        visualActive = false
    }

    private fun isCooldownElapsed(nowMs: Long): Boolean {
        val last = lastAlarmAtMs ?: return true
        return nowMs - last >= config.cooldownMs
    }

    private fun overByKmh(speedKmh: Float, limitKmh: Int): Int =
        maxOf(0, round(speedKmh - limitKmh).toInt())
}
