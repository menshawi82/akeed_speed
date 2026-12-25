package com.akeed.speed.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.akeed.speed.R
import kotlin.math.min

class LimitSignView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val colorSignRed = ContextCompat.getColor(context, R.color.sign_red)
    private val colorSignRedAlert = ContextCompat.getColor(context, R.color.sign_red_alert)
    private val colorSignInk = ContextCompat.getColor(context, R.color.sign_ink)
    private val colorUnknownRing = ContextCompat.getColor(context, R.color.sign_unknown_ring)
    private val colorUnknownFill = ContextCompat.getColor(context, R.color.sign_unknown_fill)
    private val colorTextSecondary = ContextCompat.getColor(context, R.color.text_secondary)

    private val colorWhite = ContextCompat.getColor(context, R.color.white)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        letterSpacing = -0.04f
    }
    private val missingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val unavailableText = context.getString(R.string.limit_sign_unavailable)

    private var limitKmh: Int? = null
    private var alert = false
    private var pulse = 0f
    private val pulseAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = PULSE_DURATION_MS
        repeatCount = ValueAnimator.INFINITE
        repeatMode = ValueAnimator.REVERSE
        interpolator = AccelerateDecelerateInterpolator()
        addUpdateListener {
            pulse = it.animatedValue as Float
            invalidate()
        }
    }

    fun setLimit(limitKmh: Int?, alert: Boolean) {
        if (limitKmh == this.limitKmh && alert == this.alert) return
        this.limitKmh = limitKmh
        this.alert = alert
        updatePulse()
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updatePulse()
    }

    override fun onDetachedFromWindow() {
        pulseAnimator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        updatePulse()
    }

    private fun updatePulse() {
        val shouldPulse = alert && (limitKmh ?: 0) > 0 && isAttachedToWindow && isShown
        if (shouldPulse) {
            if (!pulseAnimator.isStarted) pulseAnimator.start()
        } else {
            pulseAnimator.cancel()
            pulse = 0f
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cx = w / 2f
        val cy = h / 2f
        val pad = min(w, h) * 0.01f
        val radius = min(w, h) / 2f - pad
        if (radius <= 0f) return

        val limit = limitKmh
        val hasLimit = limit != null && limit > 0
        val pulsing = hasLimit && alert
        val ringColor = when {
            pulsing -> colorSignRedAlert
            hasLimit -> colorSignRed
            else -> colorUnknownRing
        }
        val outlineWidth = radius * 0.030f
        val ringWidth = radius * if (pulsing) 0.155f + 0.06f * pulse else 0.155f
        val ringRadius = radius - outlineWidth - ringWidth / 2f

        fillPaint.color = when {
            pulsing -> ColorUtils.blendARGB(colorWhite, colorSignRedAlert, PULSE_FILL_TINT * pulse)
            hasLimit -> colorWhite
            else -> colorUnknownFill
        }
        canvas.drawCircle(cx, cy, ringRadius + ringWidth / 2f, fillPaint)

        ringPaint.color = ringColor
        ringPaint.strokeWidth = ringWidth
        canvas.drawCircle(cx, cy, ringRadius, ringPaint)

        ringPaint.color = if (hasLimit) colorWhite else colorUnknownRing
        ringPaint.strokeWidth = outlineWidth
        canvas.drawCircle(cx, cy, radius - outlineWidth / 2f, ringPaint)

        if (hasLimit) {
            drawLimit(canvas, cx, cy, radius, limit!!)
        } else {
            drawUnavailable(canvas, cx, cy, radius)
        }
    }

    private fun drawLimit(canvas: Canvas, cx: Float, cy: Float, radius: Float, limit: Int) {
        val text = limit.toString()
        numberPaint.color = colorSignInk
        numberPaint.textSize = radius * if (text.length >= 3) 0.56f else 0.72f
        val metrics = numberPaint.fontMetrics
        val baseline = cy - (metrics.ascent + metrics.descent) / 2f
        canvas.drawText(text, cx, baseline, numberPaint)
    }

    private fun drawUnavailable(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        missingPaint.color = colorTextSecondary
        missingPaint.textSize = radius * 0.46f
        val metrics = missingPaint.fontMetrics
        val baseline = cy - (metrics.ascent + metrics.descent) / 2f - radius * 0.10f
        canvas.drawText("--", cx, baseline, missingPaint)

        missingPaint.textSize = radius * 0.17f
        val smallMetrics = missingPaint.fontMetrics
        val smallBaseline = cy + radius * 0.30f - (smallMetrics.ascent + smallMetrics.descent) / 2f
        canvas.drawText(unavailableText, cx, smallBaseline, missingPaint)
    }

    companion object {
        private const val PULSE_DURATION_MS = 700L
        private const val PULSE_FILL_TINT = 0.28f
    }
}
