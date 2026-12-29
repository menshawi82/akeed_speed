package com.akeed.speed.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.akeed.speed.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

class ClockView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class Style {
        CLASSIC,
        NEON,
        ANALOG;

        companion object {
            fun fromIndex(index: Int): Style = values().getOrElse(index) { CLASSIC }
        }
    }

    private val density = resources.displayMetrics.density
    private val colorAccent = ContextCompat.getColor(context, R.color.accent)
    private val colorTextPrimary = ContextCompat.getColor(context, R.color.text_primary)
    private val colorTextSecondary = ContextCompat.getColor(context, R.color.text_secondary)
    private val colorSurface = ContextCompat.getColor(context, R.color.surface)
    private val nightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    private val neonFill = if (nightMode) {
        ColorUtils.blendARGB(colorAccent, Color.WHITE, 0.55f)
    } else {
        colorAccent
    }
    private val arabicTypeface = ResourcesCompat.getFont(context, R.font.tajawal_bold)
        ?: Typeface.DEFAULT_BOLD

    private val timePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        color = colorTextPrimary
    }
    private val datePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = arabicTypeface
        textAlign = Paint.Align.CENTER
        color = colorTextSecondary
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val numeralPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        color = colorTextSecondary
    }

    private var style = Style.CLASSIC
    private var timeText = "00:00"
    private var dateText = ""
    private var hour24 = 0
    private var minute = 0
    private var second = 0

    fun setStyle(newStyle: Style) {
        if (style == newStyle) return
        style = newStyle
        invalidate()
    }

    fun setTime(hour24: Int, minute: Int, second: Int, timeText: String, dateText: String) {
        if (this.hour24 == hour24 && this.minute == minute && this.second == second &&
            this.timeText == timeText && this.dateText == dateText
        ) {
            return
        }
        this.hour24 = hour24
        this.minute = minute
        this.second = second
        this.timeText = timeText
        this.dateText = dateText
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        when (style) {
            Style.CLASSIC -> drawClassic(canvas, w, h)
            Style.NEON -> drawNeon(canvas, w, h)
            Style.ANALOG -> drawAnalog(canvas, w, h, compact = min(w, h) < COMPACT_THRESHOLD_DP * density)
        }
    }

    private fun drawClassic(canvas: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f

        timePaint.color = colorTextPrimary
        timePaint.textSize = fitTextSize(timePaint, timeText, w * 0.78f, min(h * 0.44f, w * 0.30f))
        val timeSize = timePaint.textSize
        val timeMetrics = timePaint.fontMetrics
        val timeHeight = timeMetrics.descent - timeMetrics.ascent

        datePaint.color = colorTextSecondary
        val dateMax = maxOf(22f * density, min(w, h) * 0.07f)
        val dateSize = (timeSize * 0.2f).coerceIn(11f * density, dateMax)
        datePaint.textSize = fitTextSize(datePaint, dateText, w * 0.86f, dateSize)
        val dateMetrics = datePaint.fontMetrics
        val dateHeight = dateMetrics.descent - dateMetrics.ascent

        val gap = timeSize * 0.16f
        val blockHeight = timeHeight + gap + dateHeight
        val timeTop = cy - blockHeight / 2f
        val timeBaseline = timeTop - timeMetrics.ascent
        val dateBaseline = timeTop + timeHeight + gap - dateMetrics.ascent

        canvas.drawText(timeText, cx, timeBaseline, timePaint)

        val barWidth = min(w * 0.16f, timeSize * 1.4f)
        val barHeight = 3.5f * density
        val barTop = timeTop + timeHeight + (gap - barHeight) / 2f
        fillPaint.color = colorAccent
        canvas.drawRoundRect(
            cx - barWidth / 2f,
            barTop,
            cx + barWidth / 2f,
            barTop + barHeight,
            barHeight / 2f,
            barHeight / 2f,
            fillPaint
        )

        if (dateText.isNotEmpty()) {
            canvas.drawText(dateText, cx, dateBaseline, datePaint)
        }
    }

    private fun drawNeon(canvas: Canvas, w: Float, h: Float) {
        val cx = w / 2f
        val cy = h / 2f

        timePaint.color = colorTextPrimary
        timePaint.textSize = fitTextSize(timePaint, timeText, w * 0.78f, min(h * 0.48f, w * 0.30f))
        val timeSize = timePaint.textSize
        glowPaint.textSize = timeSize
        val timeMetrics = timePaint.fontMetrics
        val timeHeight = timeMetrics.descent - timeMetrics.ascent

        datePaint.color = colorAccent
        val dateMax = maxOf(22f * density, min(w, h) * 0.07f)
        val dateSize = (timeSize * 0.2f).coerceIn(11f * density, dateMax)
        datePaint.textSize = fitTextSize(datePaint, dateText, w * 0.86f, dateSize)
        val dateMetrics = datePaint.fontMetrics
        val dateHeight = dateMetrics.descent - dateMetrics.ascent

        val gap = timeSize * 0.18f
        val blockHeight = timeHeight + gap + dateHeight
        val timeTop = cy - blockHeight / 2f
        val timeBaseline = timeTop - timeMetrics.ascent
        val dateBaseline = timeTop + timeHeight + gap - dateMetrics.ascent

        glowPaint.color = colorAccent
        glowPaint.alpha = 34
        glowPaint.strokeWidth = timeSize * 0.10f
        canvas.drawText(timeText, cx, timeBaseline, glowPaint)
        glowPaint.alpha = 52
        glowPaint.strokeWidth = timeSize * 0.055f
        canvas.drawText(timeText, cx, timeBaseline, glowPaint)
        glowPaint.alpha = 90
        glowPaint.strokeWidth = timeSize * 0.025f
        canvas.drawText(timeText, cx, timeBaseline, glowPaint)
        glowPaint.alpha = 255

        timePaint.color = neonFill
        canvas.drawText(timeText, cx, timeBaseline, timePaint)

        if (dateText.isNotEmpty()) {
            val lineY = timeTop + timeHeight + gap + dateHeight / 2f
            val lineHalf = datePaint.measureText(dateText) / 2f
            val lineGap = 10f * density
            val available = w / 2f - lineHalf - lineGap - 12f * density
            if (available > 8f * density) {
                val len = min(available, w * 0.12f)
                linePaint.color = colorAccent
                linePaint.strokeWidth = 2f * density
                canvas.drawLine(cx - lineHalf - lineGap - len, lineY, cx - lineHalf - lineGap, lineY, linePaint)
                canvas.drawLine(cx + lineHalf + lineGap, lineY, cx + lineHalf + lineGap + len, lineY, linePaint)
            }
            canvas.drawText(dateText, cx, dateBaseline, datePaint)
        }
    }

    private fun drawAnalog(canvas: Canvas, w: Float, h: Float, compact: Boolean) {
        val cx = w / 2f
        val showDate = !compact && dateText.isNotEmpty()
        val dateSize = (min(w, h) * 0.05f).coerceIn(17f * density, 40f * density)
        val dateSpace = if (showDate) dateSize + 12f * density else 0f
        val cy = (h - dateSpace) / 2f
        val r = min(w * 0.42f, cy - 6f * density)
        if (r <= 0f) return

        fillPaint.color = colorSurface
        canvas.drawCircle(cx, cy, r, fillPaint)

        linePaint.color = colorAccent
        linePaint.strokeWidth = (r * 0.025f).coerceAtLeast(2f * density)
        canvas.drawCircle(cx, cy, r, linePaint)

        var i = 0
        while (i < 60) {
            val angleRad = Math.toRadians((i * 6).toDouble())
            val isHour = i % 5 == 0
            val outer = r * 0.88f
            val inner = if (isHour) r * 0.76f else r * 0.83f
            tickPaint.color = if (isHour) colorTextPrimary else colorTextSecondary
            tickPaint.strokeWidth = if (isHour) r * 0.035f else r * 0.012f
            val cosA = cos(angleRad).toFloat()
            val sinA = sin(angleRad).toFloat()
            canvas.drawLine(
                cx + inner * cosA,
                cy + inner * sinA,
                cx + outer * cosA,
                cy + outer * sinA,
                tickPaint
            )
            i++
        }

        numeralPaint.textSize = r * 0.17f
        val numeralMetrics = numeralPaint.fontMetrics
        val numeralBaseline = -(numeralMetrics.ascent + numeralMetrics.descent) / 2f
        for ((label, degrees) in NUMERALS) {
            val rad = Math.toRadians(degrees.toDouble())
            val radius = r * 0.60f
            canvas.drawText(
                label,
                cx + radius * cos(rad).toFloat(),
                cy + radius * sin(rad).toFloat() + numeralBaseline,
                numeralPaint
            )
        }

        val hourAngle = ((hour24 % 12) + minute / 60f) * 30f - 90f
        val minuteAngle = (minute + second / 60f) * 6f - 90f
        val secondAngle = second * 6f - 90f
        drawHand(canvas, cx, cy, hourAngle, r * 0.42f, r * 0.07f, colorTextPrimary)
        drawHand(canvas, cx, cy, minuteAngle, r * 0.62f, r * 0.045f, colorTextPrimary)
        drawHand(canvas, cx, cy, secondAngle, r * 0.72f, r * 0.018f, colorAccent)

        fillPaint.color = colorAccent
        canvas.drawCircle(cx, cy, r * 0.055f, fillPaint)
        fillPaint.color = colorSurface
        canvas.drawCircle(cx, cy, r * 0.022f, fillPaint)

        if (showDate) {
            datePaint.color = colorTextSecondary
            datePaint.textSize = fitTextSize(datePaint, dateText, w * 0.86f, dateSize)
            val baseline = h - 6f * density - datePaint.fontMetrics.descent
            canvas.drawText(dateText, cx, baseline, datePaint)
        }
    }

    private fun drawHand(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        angleDeg: Float,
        length: Float,
        width: Float,
        color: Int
    ) {
        val rad = Math.toRadians(angleDeg.toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        val tail = length * 0.16f
        linePaint.color = color
        linePaint.strokeWidth = width
        linePaint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(
            cx - cosA * tail,
            cy - sinA * tail,
            cx + cosA * length,
            cy + sinA * length,
            linePaint
        )
    }

    private fun fitTextSize(paint: Paint, text: String, maxWidth: Float, maxSize: Float): Float {
        paint.textSize = maxSize
        val measured = paint.measureText(text)
        if (measured <= maxWidth || measured <= 0f) return maxSize
        return (maxSize * maxWidth / measured).coerceAtLeast(10f * density)
    }

    companion object {
        private const val COMPACT_THRESHOLD_DP = 150f
        private val NUMERALS = arrayOf("12" to 270f, "3" to 0f, "6" to 90f, "9" to 180f)
    }
}
