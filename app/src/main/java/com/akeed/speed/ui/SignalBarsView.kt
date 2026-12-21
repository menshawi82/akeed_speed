package com.akeed.speed.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import com.akeed.speed.R

class SignalBarsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val inactiveColor = ContextCompat.getColor(context, R.color.stroke)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rect = RectF()

    private var level = 0
    private var barColor = ContextCompat.getColor(context, R.color.good)

    fun setSignal(level: Int, color: Int) {
        val clamped = level.coerceIn(0, MAX_BARS)
        if (clamped == this.level && color == this.barColor) return
        this.level = clamped
        this.barColor = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val gap = w * 0.14f
        val barWidth = (w - gap * (MAX_BARS - 1)) / MAX_BARS
        if (barWidth <= 0f) return
        val radius = barWidth * 0.35f
        for (i in 0 until MAX_BARS) {
            val left = i * (barWidth + gap)
            val fraction = 0.38f + 0.62f * (i + 1) / MAX_BARS
            val barHeight = h * fraction
            rect.set(left, h - barHeight, left + barWidth, h)
            paint.color = if (i < level) barColor else inactiveColor
            paint.alpha = if (i < level) 255 else 130
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
        paint.alpha = 255
    }

    companion object {
        private const val MAX_BARS = 4
    }
}
