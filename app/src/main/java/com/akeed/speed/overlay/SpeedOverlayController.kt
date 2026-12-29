package com.akeed.speed.overlay

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.akeed.speed.MainActivity
import com.akeed.speed.R
import com.akeed.speed.settings.AppTheme
import com.akeed.speed.ui.LimitSignView
import kotlin.math.abs
import kotlin.math.roundToInt

class SpeedOverlayController(private val context: Context) {

    private val windowManager =
        context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var uiContext: Context = context
    private var density = context.resources.displayMetrics.density

    private var colorSurface = 0
    private var colorStroke = 0
    private var colorDanger = 0
    private var colorTextPrimary = 0
    private var colorTextSecondary = 0
    private var appliedDark: Boolean? = null

    private var root: LinearLayout? = null
    private var speedText: TextView? = null
    private var limitSign: LimitSignView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var shown = false
    private var alertBackground = false
    private var hasPosition = false
    private var lastX = 0
    private var lastY = 0
    private var lastSpeedText: String? = null
    private var lastAlert = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false

    fun update(speedKmh: Float?, limitKmh: Int?, alert: Boolean) {
        ensureTheme()
        val view = ensureView()
        val speedLabel = speedKmh?.roundToInt()?.coerceAtLeast(0)?.toString()
            ?: context.getString(R.string.speed_placeholder)
        if (speedLabel != lastSpeedText) {
            lastSpeedText = speedLabel
            speedText?.text = speedLabel
        }
        if (alert != lastAlert) {
            lastAlert = alert
            speedText?.setTextColor(if (alert) colorDanger else colorTextPrimary)
        }
        limitSign?.setLimit(limitKmh, alert)
        if (alert != alertBackground) {
            alertBackground = alert
            view.background = buildBackground(alert)
        }
    }

    fun show() {
        ensureTheme()
        if (shown) return
        if (!Settings.canDrawOverlays(context)) return
        val view = ensureView()
        val params = buildParams()
        runCatching { windowManager.addView(view, params) }.onSuccess {
            layoutParams = params
            shown = true
        }
    }

    fun hide() {
        if (!shown) return
        root?.let { view -> runCatching { windowManager.removeView(view) } }
        shown = false
    }

    fun release() {
        hide()
        root = null
        speedText = null
        limitSign = null
        layoutParams = null
        lastSpeedText = null
        lastAlert = false
        alertBackground = false
    }

    private fun ensureTheme() {
        val dark = AppTheme.isDarkNow(context)
        if (dark == appliedDark) return
        appliedDark = dark
        val wasShown = shown
        hide()
        root = null
        speedText = null
        limitSign = null
        lastSpeedText = null
        lastAlert = false
        alertBackground = false
        uiContext = AppTheme.themedContext(context)
        density = uiContext.resources.displayMetrics.density
        colorSurface = ContextCompat.getColor(uiContext, R.color.surface)
        colorStroke = ContextCompat.getColor(uiContext, R.color.stroke)
        colorDanger = ContextCompat.getColor(uiContext, R.color.danger)
        colorTextPrimary = ContextCompat.getColor(uiContext, R.color.text_primary)
        colorTextSecondary = ContextCompat.getColor(uiContext, R.color.text_secondary)
        if (wasShown) show()
    }

    private fun ensureView(): LinearLayout {
        root?.let { return it }
        val container = LinearLayout(uiContext).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            val padH = (14f * density).roundToInt()
            val padV = (8f * density).roundToInt()
            setPadding(padH, padV, padH, padV)
            background = buildBackground(false)
        }

        val speed = TextView(uiContext).apply {
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            setTextColor(colorTextPrimary)
            includeFontPadding = false
            text = context.getString(R.string.speed_placeholder)
        }

        val unit = TextView(uiContext).apply {
            text = context.getString(R.string.speed_unit)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(colorTextSecondary)
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = (4f * density).roundToInt()
                marginEnd = (12f * density).roundToInt()
            }
        }

        val signSize = (36f * density).roundToInt()
        val sign = LimitSignView(uiContext).apply {
            layoutParams = LinearLayout.LayoutParams(signSize, signSize)
        }

        container.addView(speed)
        container.addView(unit)
        container.addView(sign)
        container.setOnTouchListener { v, event -> handleTouch(v, event) }

        root = container
        speedText = speed
        limitSign = sign
        return container
    }

    private fun handleTouch(v: View, event: MotionEvent): Boolean {
        val params = layoutParams ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = params.x
                startY = params.y
                dragging = false
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                    dragging = true
                }
                if (dragging) {
                    params.x = (startX + dx.roundToInt()).coerceAtLeast(0)
                    params.y = (startY + dy.roundToInt()).coerceAtLeast(0)
                    lastX = params.x
                    lastY = params.y
                    runCatching { windowManager.updateViewLayout(v, params) }
                }
            }

            MotionEvent.ACTION_UP -> {
                if (!dragging) openApp()
            }

            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    private fun openApp() {
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
                }
            )
        }
    }

    private fun buildBackground(alert: Boolean): GradientDrawable {
        val base = if (alert) {
            ColorUtils.blendARGB(colorSurface, colorDanger, 0.35f)
        } else {
            colorSurface
        }
        val fill = Color.argb(242, Color.red(base), Color.green(base), Color.blue(base))
        val strokeWidth = ((if (alert) 2f else 1.2f) * density).roundToInt().coerceAtLeast(1)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f * density
            setColor(fill)
            setStroke(strokeWidth, if (alert) colorDanger else colorStroke)
        }
    }

    private fun buildParams(): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        if (!hasPosition) {
            val widthPixels = uiContext.resources.displayMetrics.widthPixels
            lastX = widthPixels - (150f * density).roundToInt() - (16f * density).roundToInt()
            lastY = (140f * density).roundToInt()
            hasPosition = true
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = lastX
            y = lastY
        }
    }
}
