package com.akeed.speed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.akeed.speed.R
import com.akeed.speed.domain.SpeedStatus
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class SpeedGaugeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Style {
        CLASSIC,
        MINIMAL,
        SPORT,
        MODERN;

        companion object {
            fun fromIndex(index: Int): Style = values().getOrElse(index) { MODERN }
        }
    }

    private val density = resources.displayMetrics.density
    private val colorAccent = ContextCompat.getColor(context, R.color.accent)
    private val colorWarning = ContextCompat.getColor(context, R.color.warning)
    private val colorOrange = ContextCompat.getColor(context, R.color.orange)
    private val colorDanger = ContextCompat.getColor(context, R.color.danger)
    private val colorTextPrimary = ContextCompat.getColor(context, R.color.text_primary)
    private val colorTextSecondary = ContextCompat.getColor(context, R.color.text_secondary)
    private val colorSignRed = ContextCompat.getColor(context, R.color.sign_red_alert)
    private val colorGaugeTrack = ContextCompat.getColor(context, R.color.gauge_track)
    private val colorGaugeSafe = ContextCompat.getColor(context, R.color.gauge_safe)
    private val colorGaugeRingOutline = ContextCompat.getColor(context, R.color.gauge_ring_outline)
    private val colorGaugeLabel = ContextCompat.getColor(context, R.color.gauge_label)
    private val colorGaugeTickMajor = ContextCompat.getColor(context, R.color.gauge_tick_major)
    private val colorGaugeTickMinor = ContextCompat.getColor(context, R.color.gauge_tick_minor)
    private val colorWhite = ContextCompat.getColor(context, R.color.white)
    private val colorGaugeNeedle = ContextCompat.getColor(context, R.color.gauge_needle)
    private val colorGaugeNeedleOutline = ContextCompat.getColor(context, R.color.gauge_needle_outline)

    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val modernLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val needlePath = Path()
    private val oval = RectF()

    private var style = Style.CLASSIC
    private var targetSpeedKmh: Float? = null
    private var drawnSpeedKmh = 0f
    private var limitKmh: Int? = null
    private var status = SpeedStatus.NORMAL
    private var drawnStatusColor: Int = colorAccent
    private var ringShader: SweepGradient? = null
    private var ringShaderLimit: Int? = null
    private var shaderRadius = 0f

    fun setStyle(newStyle: Style) {
        if (style == newStyle) return
        style = newStyle
        invalidate()
    }

    fun setState(speedKmh: Float?, limitKmh: Int?, status: SpeedStatus) {
        val target = speedKmh
            ?.takeIf { it.isFinite() && it > 0f }
            ?.coerceAtMost(MAX_SPEED_KMH)
        if (target == targetSpeedKmh && limitKmh == this.limitKmh && status == this.status) return
        targetSpeedKmh = target
        this.limitKmh = limitKmh
        this.status = status
        postInvalidateOnAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val widthF = width.toFloat()
        val heightF = height.toFloat()
        if (widthF <= 0f || heightF <= 0f) return
        val cx = widthF / 2f
        val cy = heightF / 2f
        val radius = min(widthF, heightF) / 2f / OUTER_RADIUS_FACTOR
        if (radius <= 0f) return

        val target = targetSpeedKmh ?: 0f
        val diff = target - drawnSpeedKmh
        if (abs(diff) > SPEED_EPSILON_KMH) {
            drawnSpeedKmh += diff * ANIM_FACTOR
            postInvalidateOnAnimation()
        } else {
            drawnSpeedKmh = target
        }

        if (style == Style.MODERN) {
            drawModern(canvas, widthF, heightF)
            return
        }

        val targetColor = when (status) {
            SpeedStatus.NORMAL -> colorAccent
            SpeedStatus.APPROACHING -> colorWarning
            SpeedStatus.EXCEEDING -> colorDanger
        }
        if (drawnStatusColor != targetColor) {
            val maxDelta = maxOf(
                abs(Color.red(drawnStatusColor) - Color.red(targetColor)),
                abs(Color.green(drawnStatusColor) - Color.green(targetColor)),
                abs(Color.blue(drawnStatusColor) - Color.blue(targetColor))
            )
            drawnStatusColor = if (maxDelta <= COLOR_EPSILON) {
                targetColor
            } else {
                ColorUtils.blendARGB(drawnStatusColor, targetColor, COLOR_ANIM_FACTOR)
            }
            postInvalidateOnAnimation()
        }

        ensureRingShader(cx, cy, radius)
        oval.set(cx - radius, cy - radius, cx + radius, cy + radius)
        drawRing(canvas, radius)
        drawTicksAndLabels(canvas, cx, cy, radius)
        drawLimitMarker(canvas, cx, cy, radius)
        drawNeedle(canvas, cx, cy, radius, angleFor(drawnSpeedKmh), drawnStatusColor)
    }

    private fun drawModern(canvas: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val cy = h * 0.57f
        val r = min(h * 0.52f, w * 0.42f)
        if (r <= 0f) return
        val limit = limitKmh?.takeIf { it > 0 }?.toFloat()?.coerceAtMost(MAX_SPEED_KMH)
        val speed = drawnSpeedKmh.coerceIn(0f, MAX_SPEED_KMH)
        val safeEnd = if (limit != null) min(speed, limit) else speed
        val over = limit != null && speed > limit + 0.01f

        arcPaint.shader = null
        arcPaint.alpha = 255
        arcPaint.color = colorGaugeRingOutline
        arcPaint.strokeCap = Paint.Cap.BUTT
        arcPaint.strokeWidth = maxOf(density, r * 0.004f)
        val outerOval = r * 1.075f
        oval.set(cx - outerOval, cy - outerOval, cx + outerOval, cy + outerOval)
        canvas.drawArc(oval, START_ANGLE, SWEEP_ANGLE, false, arcPaint)

        oval.set(cx - r, cy - r, cx + r, cy + r)
        arcPaint.strokeCap = Paint.Cap.ROUND
        arcPaint.strokeWidth = r * 0.056f
        arcPaint.color = colorGaugeTrack
        canvas.drawArc(oval, START_ANGLE, SWEEP_ANGLE, false, arcPaint)

        if (safeEnd > 0.2f) {
            arcPaint.color = colorAccent
            canvas.drawArc(oval, START_ANGLE, SWEEP_ANGLE * (safeEnd / MAX_SPEED_KMH), false, arcPaint)
        }
        if (limit != null && speed > limit) {
            arcPaint.color = colorDanger
            canvas.drawArc(oval, angleFor(limit), SWEEP_ANGLE * ((speed - limit) / MAX_SPEED_KMH), false, arcPaint)
        }

        tickPaint.strokeCap = Paint.Cap.BUTT
        val tickOuter = r * 0.914f
        val tickMajorInner = r * 0.843f
        val tickMinorInner = r * 0.880f
        var value = 0
        while (value <= MAX_SPEED_KMH.toInt()) {
            val major = value % 20 == 0
            val rad = Math.toRadians(angleFor(value.toFloat()).toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            val inner = if (major) tickMajorInner else tickMinorInner
            tickPaint.alpha = 255
            tickPaint.color = when {
                value <= speed + 0.01f -> if (limit != null && value > limit + 0.01f) colorDanger else colorAccent
                major -> colorGaugeTickMajor
                else -> colorGaugeTickMinor
            }
            tickPaint.strokeWidth = if (major) r * 0.0112f else r * 0.0075f
            canvas.drawLine(
                cx + inner * cosA,
                cy + inner * sinA,
                cx + tickOuter * cosA,
                cy + tickOuter * sinA,
                tickPaint
            )
            value += 4
        }

        if (limit != null) {
            val limitRad = Math.toRadians(angleFor(limit).toDouble())
            val limitCos = cos(limitRad).toFloat()
            val limitSin = sin(limitRad).toFloat()
            val markerInner = r * 0.84f
            val markerOuter = r * 1.06f
            tickPaint.strokeCap = Paint.Cap.ROUND
            tickPaint.color = colorSignRed
            tickPaint.alpha = 60
            tickPaint.strokeWidth = r * 0.05f
            canvas.drawLine(
                cx + markerInner * limitCos,
                cy + markerInner * limitSin,
                cx + markerOuter * limitCos,
                cy + markerOuter * limitSin,
                tickPaint
            )
            tickPaint.alpha = 255
            tickPaint.strokeWidth = r * 0.022f
            canvas.drawLine(
                cx + markerInner * limitCos,
                cy + markerInner * limitSin,
                cx + markerOuter * limitCos,
                cy + markerOuter * limitSin,
                tickPaint
            )
        }

        modernLabelPaint.textSize = r * 0.0746f
        modernLabelPaint.color = colorGaugeLabel
        val metrics = modernLabelPaint.fontMetrics
        val baselineOffset = -(metrics.ascent + metrics.descent) / 2f
        val labelRadius = r * 0.75f
        value = 0
        while (value <= MAX_SPEED_KMH.toInt()) {
            val rad = Math.toRadians(angleFor(value.toFloat()).toDouble())
            canvas.drawText(
                value.toString(),
                cx + labelRadius * cos(rad).toFloat(),
                cy + labelRadius * sin(rad).toFloat() + baselineOffset,
                modernLabelPaint
            )
            value += 20
        }

        val dotRad = Math.toRadians(angleFor(speed).toDouble())
        val dotX = cx + r * cos(dotRad).toFloat()
        val dotY = cy + r * sin(dotRad).toFloat()
        val dotColor = if (over) colorDanger else colorAccent
        val dotRadius = r * 0.041f
        fillPaint.color = dotColor
        fillPaint.alpha = 36
        canvas.drawCircle(dotX, dotY, dotRadius * 2.7f, fillPaint)
        fillPaint.alpha = 68
        canvas.drawCircle(dotX, dotY, dotRadius * 1.8f, fillPaint)
        fillPaint.color = colorWhite
        fillPaint.alpha = 255
        canvas.drawCircle(dotX, dotY, dotRadius, fillPaint)
        arcPaint.color = dotColor
        arcPaint.strokeWidth = r * 0.0187f
        arcPaint.strokeCap = Paint.Cap.ROUND
        canvas.drawCircle(dotX, dotY, dotRadius, arcPaint)
    }

    private fun drawRing(canvas: Canvas, r: Float) {
        val stroke = r * when (style) {
            Style.CLASSIC -> 0.085f
            Style.MINIMAL -> 0.060f
            Style.SPORT -> 0.115f
            Style.MODERN -> 0.085f
        }
        val shader = ringShader ?: return

        arcPaint.shader = shader
        arcPaint.alpha = 45
        arcPaint.strokeWidth = stroke + r * 0.045f
        arcPaint.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(oval, START_ANGLE, SWEEP_ANGLE, false, arcPaint)
        arcPaint.shader = null

        arcPaint.color = colorGaugeTrack
        arcPaint.alpha = 235
        arcPaint.strokeWidth = stroke + r * 0.022f
        arcPaint.strokeCap = Paint.Cap.ROUND
        canvas.drawArc(oval, START_ANGLE, SWEEP_ANGLE, false, arcPaint)

        arcPaint.shader = shader
        arcPaint.alpha = 255
        arcPaint.strokeWidth = stroke
        canvas.drawArc(oval, START_ANGLE, SWEEP_ANGLE, false, arcPaint)
        arcPaint.shader = null
    }

    private fun drawTicksAndLabels(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        tickPaint.strokeCap = Paint.Cap.ROUND
        val minimal = style == Style.MINIMAL
        val tickOuter = if (minimal) 0.905f else 0.925f
        val tickInnerMajor = if (minimal) 0.83f else 0.805f
        val tickInnerMinor = if (minimal) 0.87f else 0.855f

        var value = 0
        while (value <= MAX_SPEED_KMH.toInt()) {
            val isMajor = value % 40 == 0
            if (!minimal || isMajor || value % 20 == 0) {
                val angleRad = Math.toRadians(angleFor(value.toFloat()).toDouble())
                val cosA = cos(angleRad).toFloat()
                val sinA = sin(angleRad).toFloat()
                val inner = r * if (isMajor) tickInnerMajor else tickInnerMinor
                val outer = r * tickOuter
                tickPaint.color = ringColorAt(value.toFloat() / MAX_SPEED_KMH)
                tickPaint.alpha = if (isMajor) 245 else 175
                tickPaint.strokeWidth = when {
                    minimal -> r * 0.011f
                    isMajor -> r * 0.020f
                    else -> r * 0.010f
                }
                canvas.drawLine(
                    cx + inner * cosA,
                    cy + inner * sinA,
                    cx + outer * cosA,
                    cy + outer * sinA,
                    tickPaint
                )
            }
            value += 10
        }

        labelPaint.textSize = r * if (minimal) 0.092f else 0.112f
        labelPaint.color = if (minimal) colorTextSecondary else colorTextPrimary
        labelPaint.alpha = 255
        val metrics = labelPaint.fontMetrics
        val baselineOffset = -(metrics.ascent + metrics.descent) / 2f
        val labelRadius = r * if (minimal) 0.70f else 0.715f
        value = 0
        while (value <= MAX_SPEED_KMH.toInt()) {
            val angleRad = Math.toRadians(angleFor(value.toFloat()).toDouble())
            canvas.drawText(
                value.toString(),
                cx + labelRadius * cos(angleRad).toFloat(),
                cy + labelRadius * sin(angleRad).toFloat() + baselineOffset,
                labelPaint
            )
            value += 40
        }
        labelPaint.alpha = 255
    }

    private fun drawLimitMarker(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        val limit = limitKmh ?: return
        if (limit <= 0) return
        val clampedLimit = limit.toFloat().coerceAtMost(MAX_SPEED_KMH)
        val angleRad = Math.toRadians(angleFor(clampedLimit).toDouble())
        val cosA = cos(angleRad).toFloat()
        val sinA = sin(angleRad).toFloat()
        val inner = r * 0.80f
        val outer = r * 0.985f
        tickPaint.strokeCap = Paint.Cap.ROUND
        tickPaint.color = colorSignRed
        tickPaint.alpha = 55
        tickPaint.strokeWidth = r * 0.046f
        canvas.drawLine(
            cx + inner * cosA,
            cy + inner * sinA,
            cx + outer * cosA,
            cy + outer * sinA,
            tickPaint
        )
        tickPaint.alpha = 255
        tickPaint.strokeWidth = r * 0.022f
        canvas.drawLine(
            cx + inner * cosA,
            cy + inner * sinA,
            cx + outer * cosA,
            cy + outer * sinA,
            tickPaint
        )
    }

    private fun drawNeedle(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        r: Float,
        angleDeg: Float,
        glowColor: Int
    ) {
        val rad = Math.toRadians(angleDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val perpX = -sinA
        val perpY = cosA

        val glowStart = r * 0.24f
        val glowEnd = r * 0.92f
        needlePaint.color = glowColor
        needlePaint.alpha = 45
        needlePaint.strokeWidth = r * 0.085f
        canvas.drawLine(
            cx + glowStart * cosA,
            cy + glowStart * sinA,
            cx + glowEnd * cosA,
            cy + glowEnd * sinA,
            needlePaint
        )
        needlePaint.alpha = 75
        needlePaint.strokeWidth = r * 0.052f
        canvas.drawLine(
            cx + glowStart * cosA,
            cy + glowStart * sinA,
            cx + glowEnd * cosA,
            cy + glowEnd * sinA,
            needlePaint
        )

        val baseRadius = r * 0.20f
        val tipRadius = r * 0.93f
        val baseHalf = r * if (style == Style.MINIMAL) 0.026f else 0.038f
        val tipHalf = r * 0.0075f

        needlePath.reset()
        needlePath.moveTo(
            cx + baseRadius * cosA + perpX * baseHalf,
            cy + baseRadius * sinA + perpY * baseHalf
        )
        needlePath.lineTo(
            cx + tipRadius * cosA + perpX * tipHalf,
            cy + tipRadius * sinA + perpY * tipHalf
        )
        needlePath.lineTo(
            cx + tipRadius * cosA - perpX * tipHalf,
            cy + tipRadius * sinA - perpY * tipHalf
        )
        needlePath.lineTo(
            cx + baseRadius * cosA - perpX * baseHalf,
            cy + baseRadius * sinA - perpY * baseHalf
        )
        needlePath.close()

        needlePaint.color = colorGaugeNeedleOutline
        needlePaint.alpha = 230
        needlePaint.strokeWidth = r * 0.022f
        canvas.drawPath(needlePath, needlePaint)

        fillPaint.color = colorGaugeNeedle
        fillPaint.alpha = 255
        canvas.drawPath(needlePath, fillPaint)
        needlePaint.color = colorWhite
        needlePaint.alpha = 255
        needlePaint.strokeWidth = r * if (style == Style.MINIMAL) 0.012f else 0.018f
        canvas.drawLine(
            cx + (baseRadius + r * 0.01f) * cosA,
            cy + (baseRadius + r * 0.01f) * sinA,
            cx + (tipRadius - r * 0.008f) * cosA,
            cy + (tipRadius - r * 0.008f) * sinA,
            needlePaint
        )
    }

    private fun ensureRingShader(cx: Float, cy: Float, radius: Float) {
        if (ringShader != null && ringShaderLimit == limitKmh && abs(shaderRadius - radius) < 0.5f) return
        val stops = ArrayList<Pair<Float, Int>>(RING_STOPS + 1)
        for (i in 0..RING_STOPS) {
            val fraction = i / RING_STOPS.toFloat()
            val angle = ((START_ANGLE + SWEEP_ANGLE * fraction) % 360f + 360f) % 360f
            stops.add((angle / 360f) to ringColorAt(fraction))
        }
        stops.sortBy { it.first }
        val colors = IntArray(stops.size) { stops[it].second }
        val positions = FloatArray(stops.size) { stops[it].first }
        ringShader = SweepGradient(cx, cy, colors, positions)
        ringShaderLimit = limitKmh
        shaderRadius = radius
    }

    private fun ringColorAt(fraction: Float): Int {
        val limit = limitKmh
        if (limit == null || limit <= 0) {
            return when {
                fraction <= 0.45f -> colorGaugeSafe
                fraction <= 0.56f -> ColorUtils.blendARGB(colorGaugeSafe, colorWarning, (fraction - 0.45f) / 0.11f)
                fraction <= 0.68f -> ColorUtils.blendARGB(colorWarning, colorOrange, (fraction - 0.56f) / 0.12f)
                fraction <= 0.80f -> ColorUtils.blendARGB(colorOrange, colorDanger, (fraction - 0.68f) / 0.12f)
                else -> colorDanger
            }
        }
        val limitFraction = (limit.toFloat() / MAX_SPEED_KMH).coerceIn(0.08f, 0.98f)
        val amberStart = (limitFraction - 0.12f).coerceAtLeast(0f)
        val orangeAt = (limitFraction + 0.10f).coerceAtMost(1f)
        val redAt = (limitFraction + 0.30f).coerceAtMost(1f)
        return when {
            fraction <= amberStart -> colorGaugeSafe
            fraction <= limitFraction ->
                ColorUtils.blendARGB(colorGaugeSafe, colorWarning, (fraction - amberStart) / (limitFraction - amberStart).coerceAtLeast(0.001f))
            fraction <= orangeAt ->
                ColorUtils.blendARGB(colorWarning, colorOrange, (fraction - limitFraction) / (orangeAt - limitFraction).coerceAtLeast(0.001f))
            fraction <= redAt ->
                ColorUtils.blendARGB(colorOrange, colorDanger, (fraction - orangeAt) / (redAt - orangeAt).coerceAtLeast(0.001f))
            else -> colorDanger
        }
    }

    private fun angleFor(speedKmh: Float): Float =
        START_ANGLE + SWEEP_ANGLE * (speedKmh / MAX_SPEED_KMH).coerceIn(0f, 1f)

    companion object {
        private const val MAX_SPEED_KMH = 240f
        private const val START_ANGLE = 150f
        private const val SWEEP_ANGLE = 240f
        private const val ANIM_FACTOR = 0.20f
        private const val COLOR_ANIM_FACTOR = 0.18f
        private const val COLOR_EPSILON = 2
        private const val SPEED_EPSILON_KMH = 0.05f
        private const val OUTER_RADIUS_FACTOR = 1.06f
        private const val RING_STOPS = 24
    }
}
