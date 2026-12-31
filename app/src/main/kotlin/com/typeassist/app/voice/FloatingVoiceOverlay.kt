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
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.typeassist.app.R
import kotlin.math.abs

internal enum class FloatingPillMode {
    OnDevice,
    Server
}

internal enum class FloatingPillState {
    Idle,
    LiveLoading,
    LiveListening,
    LiveFinishing,
    RecordListening,
    RecordProcessing,
    Uploading,
    AiCleaning
}

internal class FloatingVoiceOverlay(
    private val context: Context,
    private val onLiveClick: () -> Unit,
    private val onRecordClick: () -> Unit,
    private val onRecordConfirmClick: () -> Unit,
    private val onCancelClick: () -> Unit,
    private val onLanguageClick: () -> Unit = {}
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private var rootView: DraggablePillLayout? = null
    private var primaryBtn: TextView? = null
    private var spacerView: View? = null
    private var secondaryBtn: TextView? = null
    private var langSpacerView: View? = null
    private var languageBtn: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var currentState = FloatingPillState.Idle
    private var currentMode = FloatingPillMode.OnDevice
    private var currentLanguageLabel: String? = null

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    fun show() {
        mainHandler.post {
            if (rootView != null) {
                renderState(currentState, currentMode, currentLanguageLabel)
                return@post
            }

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
                contentDescription = context.getString(R.string.voice_grip_description)
                setTextColor(0xAAFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPadding(dp(4), dp(4), dp(6), dp(4))
            }

            val btn1 = createPillButton()
            val spacer = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), 1)
            }
            val btn2 = createPillButton()
            val langSpacer = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), 1)
            }
            val btn3 = createPillButton(minWidthDp = 36, horizontalPadDp = 10)

            container.addView(grip)
            container.addView(btn1)
            container.addView(spacer)
            container.addView(btn2)
            container.addView(langSpacer)
            container.addView(btn3)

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
            spacerView = spacer
            secondaryBtn = btn2
            langSpacerView = langSpacer
            languageBtn = btn3
            layoutParams = params
            renderState(currentState, currentMode, currentLanguageLabel)

            try {
                windowManager.addView(container, params)
            } catch (_: Exception) {
                rootView = null
                primaryBtn = null
                spacerView = null
                secondaryBtn = null
                langSpacerView = null
                languageBtn = null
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
            spacerView = null
            secondaryBtn = null
            langSpacerView = null
            languageBtn = null
            layoutParams = null
        }
    }

    fun updateState(
        state: FloatingPillState,
        mode: FloatingPillMode = currentMode,
        languageLabel: String? = currentLanguageLabel
    ) {
        currentState = state
        currentMode = mode
        currentLanguageLabel = languageLabel
        mainHandler.post { renderState(state, mode, languageLabel) }
    }

    private fun renderState(
        state: FloatingPillState,
        mode: FloatingPillMode,
        languageLabel: String?
    ) {
        val btn1 = primaryBtn ?: return
        val spacer = spacerView ?: return
        val btn2 = secondaryBtn ?: return
        val langSpacer = langSpacerView ?: return
        val btn3 = languageBtn ?: return

        val showLang = state == FloatingPillState.Idle && !languageLabel.isNullOrBlank()
        if (showLang) {
            langSpacer.visibility = View.VISIBLE
            btn3.visibility = View.VISIBLE
            btn3.contentDescription = context.getString(R.string.voice_pill_switch_lang_desc, languageLabel)
            styleButton(btn3, languageLabel!!, 0xFF4F46E5.toInt(), true) { onLanguageClick() }
        } else {
            langSpacer.visibility = View.GONE
            btn3.visibility = View.GONE
            btn3.contentDescription = null
        }

        when (state) {
            FloatingPillState.Idle -> {
                if (mode == FloatingPillMode.Server) {
                    spacer.visibility = View.GONE
                    btn2.visibility = View.GONE
                    styleButton(btn1, context.getString(R.string.voice_pill_voice), 0xFF2563EB.toInt(), true) { onRecordClick() }
                } else {
                    spacer.visibility = View.VISIBLE
                    btn2.visibility = View.VISIBLE
                    styleButton(btn1, context.getString(R.string.voice_pill_live), 0xFF3B82F6.toInt(), true) { onLiveClick() }
                    styleButton(btn2, context.getString(R.string.voice_pill_rec), 0xFF475569.toInt(), true) { onRecordClick() }
                }
            }
            FloatingPillState.LiveLoading -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_loading), 0xFFD97706.toInt(), true) { onLiveClick() }
                styleButton(btn2, context.getString(R.string.voice_pill_cancel), 0xFFEF4444.toInt(), true) { onCancelClick() }
            }
            FloatingPillState.LiveListening -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_live_stop), 0xFFDC2626.toInt(), true) { onLiveClick() }
                styleButton(btn2, context.getString(R.string.voice_pill_cancel), 0xFF475569.toInt(), true) { onCancelClick() }
            }
            FloatingPillState.LiveFinishing -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_stopping), 0xFF64748B.toInt(), false) {}
                styleButton(btn2, context.getString(R.string.voice_pill_cancel), 0xFF334155.toInt(), false) {}
            }
            FloatingPillState.RecordListening -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_confirm), 0xFF16A34A.toInt(), true) { onRecordConfirmClick() }
                styleButton(btn2, context.getString(R.string.voice_pill_cancel), 0xFFDC2626.toInt(), true) { onCancelClick() }
            }
            FloatingPillState.RecordProcessing -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_processing), 0xFFD97706.toInt(), false) {}
                styleButton(btn2, context.getString(R.string.voice_pill_cancel), 0xFFDC2626.toInt(), true) { onCancelClick() }
            }
            FloatingPillState.Uploading -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_uploading), 0xFF0284C7.toInt(), false) {}
                styleButton(btn2, context.getString(R.string.voice_pill_cancel), 0xFFDC2626.toInt(), true) { onCancelClick() }
            }
            FloatingPillState.AiCleaning -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_polishing), 0xFF0284C7.toInt(), false) {}
                styleButton(btn2, context.getString(R.string.voice_pill_cancel), 0xFFDC2626.toInt(), true) { onCancelClick() }
            }
        }
    }

    private fun createPillButton(minWidthDp: Int = 42, horizontalPadDp: Int = 12): TextView {
        return TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            minWidth = dp(minWidthDp)
            setPadding(dp(horizontalPadDp), dp(7), dp(horizontalPadDp), dp(7))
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
        const val PREFS_NAME = "VoiceOverlayPrefs"
        private const val KEY_OVERLAY_X = "overlay_x"
        private const val KEY_OVERLAY_Y = "overlay_y"
    }
}
