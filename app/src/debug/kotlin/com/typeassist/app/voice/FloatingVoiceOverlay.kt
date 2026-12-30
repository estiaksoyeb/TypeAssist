package com.typeassist.app.voice

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

internal enum class FloatingPillState {
    Idle,
    LiveLoading,
    LiveListening,
    LiveFinishing,
    RecordListening,
    RecordProcessing,
    AiCleaning
}

internal class FloatingVoiceOverlay(
    private val context: Context,
    private val onLiveClick: () -> Unit,
    private val onRecordClick: () -> Unit,
    private val onRecordConfirmClick: () -> Unit,
    private val onCancelClick: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private var rootView: DraggablePillLayout? = null
    private var primaryBtn: TextView? = null
    private var secondaryBtn: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentState = FloatingPillState.Idle

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    fun show() {
        mainHandler.post {
            if (rootView != null) return@post

            val container = DraggablePillLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), dp(6), dp(8), dp(6))
                background = GradientDrawable().apply {
                    setColor(0xEE1F2430.toInt())
                    cornerRadius = dp(24).toFloat()
                    setStroke(dp(1), 0x66FFFFFF)
                }
                elevation = dp(8).toFloat()
            }

            val grip = TextView(context).apply {
                text = "⋮"
                setTextColor(0xAAFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(dp(4), dp(4), dp(6), dp(4))
            }

            val btn1 = createPillButton()
            val spacer = android.view.View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), 1)
            }
            val btn2 = createPillButton()

            container.addView(grip)
            container.addView(btn1)
            container.addView(spacer)
            container.addView(btn2)

            val metrics = context.resources.displayMetrics
            val defaultX = (metrics.widthPixels - dp(170)).coerceAtLeast(dp(12))
            val defaultY = (metrics.heightPixels * 0.65f).toInt()
            val savedX = prefs.getInt(KEY_OVERLAY_X, defaultX).coerceIn(0, (metrics.widthPixels - dp(48)).coerceAtLeast(0))
            val savedY = prefs.getInt(KEY_OVERLAY_Y, defaultY).coerceIn(0, (metrics.heightPixels - dp(48)).coerceAtLeast(0))

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = savedX
                y = savedY
            }

            container.onDragBy = { dx, dy ->
                val p = layoutParams
                val view = rootView
                if (p != null && view != null) {
                    val m = context.resources.displayMetrics
                    val maxX = (m.widthPixels - view.width).coerceAtLeast(0)
                    val maxY = (m.heightPixels - view.height).coerceAtLeast(0)
                    p.x = (p.x + dx).coerceIn(0, maxX)
                    p.y = (p.y + dy).coerceIn(0, maxY)
                    try {
                        windowManager.updateViewLayout(view, p)
                    } catch (_: Exception) {
                    }
                }
            }
            container.onDragFinished = {
                layoutParams?.let { p ->
                    prefs.edit()
                        .putInt(KEY_OVERLAY_X, p.x)
                        .putInt(KEY_OVERLAY_Y, p.y)
                        .apply()
                }
            }

            rootView = container
            primaryBtn = btn1
            secondaryBtn = btn2
            layoutParams = params
            renderState(currentState)

            try {
                windowManager.addView(container, params)
            } catch (_: Exception) {
                rootView = null
                primaryBtn = null
                secondaryBtn = null
                layoutParams = null
            }
        }
    }

    fun hide() {
        mainHandler.post {
            rootView?.let { view ->
                try {
                    windowManager.removeView(view)
                } catch (_: Exception) {
                }
            }
            rootView = null
            primaryBtn = null
            secondaryBtn = null
            layoutParams = null
        }
    }

    fun updateState(state: FloatingPillState) {
        currentState = state
        mainHandler.post { renderState(state) }
    }

    private fun renderState(state: FloatingPillState) {
        val btn1 = primaryBtn ?: return
        val btn2 = secondaryBtn ?: return

        when (state) {
            FloatingPillState.Idle -> {
                styleButton(btn1, "Live", 0xFF3B82F6.toInt(), true) { onLiveClick() }
                styleButton(btn2, "Rec", 0xFF475569.toInt(), true) { onRecordClick() }
            }
            FloatingPillState.LiveLoading -> {
                styleButton(btn1, "Loading…", 0xFFD97706.toInt(), true) { onLiveClick() }
                styleButton(btn2, "✕", 0xFFEF4444.toInt(), true) { onCancelClick() }
            }
            FloatingPillState.LiveListening -> {
                styleButton(btn1, "■ Live", 0xFFDC2626.toInt(), true) { onLiveClick() }
                styleButton(btn2, "✕", 0xFF475569.toInt(), true) { onCancelClick() }
            }
            FloatingPillState.LiveFinishing -> {
                styleButton(btn1, "Stopping…", 0xFF64748B.toInt(), false) {}
                styleButton(btn2, "✕", 0xFF334155.toInt(), false) {}
            }
            FloatingPillState.RecordListening -> {
                styleButton(btn1, "✓", 0xFF16A34A.toInt(), true) { onRecordConfirmClick() }
                styleButton(btn2, "✕", 0xFFDC2626.toInt(), true) { onCancelClick() }
            }
            FloatingPillState.RecordProcessing -> {
                styleButton(btn1, "Processing…", 0xFFD97706.toInt(), false) {}
                styleButton(btn2, "✕", 0xFFDC2626.toInt(), true) { onCancelClick() }
            }
            FloatingPillState.AiCleaning -> {
                styleButton(btn1, "Polishing…", 0xFF0284C7.toInt(), false) {}
                styleButton(btn2, "✕", 0xFFDC2626.toInt(), true) { onCancelClick() }
            }
        }
    }

    private fun createPillButton(): TextView {
        return TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            minWidth = dp(42)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            isClickable = true
        }
    }

    private fun styleButton(
        btn: TextView,
        label: String,
        bgColor: Int,
        enabled: Boolean,
        onClick: () -> Unit
    ) {
        btn.text = label
        btn.isEnabled = enabled
        btn.alpha = if (enabled) 1f else 0.65f
        btn.background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dp(18).toFloat()
        }
        btn.setOnClickListener {
            if (enabled) onClick()
        }
    }

    private class DraggablePillLayout(context: Context) : LinearLayout(context) {
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downRawX = 0f
        private var downRawY = 0f
        private var lastRawX = 0f
        private var lastRawY = 0f
        private var dragging = false

        var onDragBy: ((Int, Int) -> Unit)? = null
        var onDragFinished: (() -> Unit)? = null

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    lastRawX = ev.rawX
                    lastRawY = ev.rawY
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        onDragFinished?.invoke()
                        return true
                    }
                }
            }
            return false
        }

        override fun onTouchEvent(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    lastRawX = ev.rawX
                    lastRawY = ev.rawY
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - lastRawX).toInt()
                    val dy = (ev.rawY - lastRawY).toInt()
                    if (!dragging && (abs(ev.rawX - downRawX) > touchSlop || abs(ev.rawY - downRawY) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging && (dx != 0 || dy != 0)) {
                        onDragBy?.invoke(dx, dy)
                    }
                    lastRawX = ev.rawX
                    lastRawY = ev.rawY
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        onDragFinished?.invoke()
                    }
                    return true
                }
            }
            return super.onTouchEvent(ev)
        }
    }

    companion object {
        const val PREFS_NAME = "TinyAsrDebugPrefs"
        const val KEY_FLOATING_ENABLED = "floating_voice_enabled"
        private const val KEY_OVERLAY_X = "overlay_x"
        private const val KEY_OVERLAY_Y = "overlay_y"
    }
}
