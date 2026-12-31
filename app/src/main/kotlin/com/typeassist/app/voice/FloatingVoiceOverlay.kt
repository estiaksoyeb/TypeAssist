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
import kotlin.math.hypot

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
    private val onLanguageClick: () -> Unit = {},
    private val onSwipeDismiss: () -> Unit = {}
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private var rootView: DraggablePillLayout? = null
    private var dismissTargetView: TextView? = null
    private var dismissTargetHighlighted = false
    private var primaryBtn: TextView? = null
    private var spacerView: View? = null
    private var secondaryBtn: TextView? = null
    private var langSpacerView: View? = null
    private var languageBtn: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var anchoredRight = true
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
            container.addView(btn3)
            container.addView(langSpacer)
            container.addView(btn1)
            container.addView(spacer)
            container.addView(btn2)

            rootView = container
            primaryBtn = btn1
            spacerView = spacer
            secondaryBtn = btn2
            langSpacerView = langSpacer
            languageBtn = btn3
            renderState(currentState, currentMode, currentLanguageLabel)

            // Measure before attaching so we know exact width for right-edge anchoring
            // and migrating any legacy left-based coordinate cleanly.
            val measureSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            container.measure(measureSpec, measureSpec)
            val initialWidth = container.measuredWidth.coerceAtLeast(dp(48))
            val initialHeight = container.measuredHeight.coerceAtLeast(dp(48))

            val metrics = context.resources.displayMetrics
            val maxX = (metrics.widthPixels - initialWidth).coerceAtLeast(0)
            val maxY = (metrics.heightPixels - initialHeight).coerceAtLeast(0)
            val anchorRight: Boolean
            val initialX: Int
            if (prefs.contains(KEY_OVERLAY_ANCHOR_RIGHT)) {
                anchorRight = prefs.getBoolean(KEY_OVERLAY_ANCHOR_RIGHT, true)
                initialX = prefs.getInt(KEY_OVERLAY_EDGE_X, dp(12)).coerceIn(0, maxX)
            } else if (prefs.contains(KEY_OVERLAY_X)) {
                val legacyLeftX = prefs.getInt(KEY_OVERLAY_X, 0).coerceIn(0, maxX)
                anchorRight = VoiceOverlayAnchor.shouldAnchorRight(
                    pillCenterX = legacyLeftX + initialWidth / 2,
                    screenWidthPx = metrics.widthPixels
                )
                initialX = VoiceOverlayAnchor.edgeOffsetForSide(
                    anchoredRight = anchorRight,
                    leftEdgePx = legacyLeftX,
                    viewWidthPx = initialWidth,
                    screenWidthPx = metrics.widthPixels
                )
            } else {
                anchorRight = true
                initialX = dp(12).coerceIn(0, maxX)
            }
            anchoredRight = anchorRight
            val defaultY = (metrics.heightPixels * 0.65f).toInt()
            val savedY = prefs.getInt(KEY_OVERLAY_Y, defaultY).coerceIn(0, maxY)

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or if (anchorRight) Gravity.RIGHT else Gravity.LEFT
                x = initialX
                y = savedY
            }

            container.onDragStarted = {
                showDismissTarget()
            }
            container.onDragBy = { dx, dy ->
                val p = layoutParams
                val view = rootView
                if (p != null && view != null) {
                    val m = context.resources.displayMetrics
                    val dragMaxY = (m.heightPixels - view.height).coerceAtLeast(0)
                    p.x = VoiceOverlayAnchor.applyDragDeltaX(
                        anchoredRight = anchoredRight,
                        paramX = p.x,
                        dx = dx,
                        viewWidthPx = view.width,
                        screenWidthPx = m.widthPixels
                    )
                    p.y = (p.y + dy).coerceIn(0, dragMaxY)
                    try {
                        windowManager.updateViewLayout(view, p)
                    } catch (_: Exception) {
                    }
                    updateDismissTargetHighlight(view, p)
                }
            }
            container.onDragFinished = {
                val view = rootView
                val p = layoutParams
                val droppedToDismiss = view != null && p != null && isViewInDismissTarget(view, p)
                hideDismissTarget()
                if (droppedToDismiss) {
                    hide()
                    onSwipeDismiss()
                } else if (view != null && p != null) {
                    val m = context.resources.displayMetrics
                    val leftX = VoiceOverlayAnchor.leftEdgeFromParams(
                        anchoredRight = anchoredRight,
                        paramX = p.x,
                        viewWidthPx = view.width,
                        screenWidthPx = m.widthPixels
                    )
                    val newAnchorRight = VoiceOverlayAnchor.shouldAnchorRight(
                        pillCenterX = leftX + view.width / 2,
                        screenWidthPx = m.widthPixels
                    )
                    val newEdgeX = VoiceOverlayAnchor.edgeOffsetForSide(
                        anchoredRight = newAnchorRight,
                        leftEdgePx = leftX,
                        viewWidthPx = view.width,
                        screenWidthPx = m.widthPixels
                    )
                    if (newAnchorRight != anchoredRight || newEdgeX != p.x) {
                        anchoredRight = newAnchorRight
                        p.gravity = Gravity.TOP or if (newAnchorRight) Gravity.RIGHT else Gravity.LEFT
                        p.x = newEdgeX
                        try {
                            windowManager.updateViewLayout(view, p)
                        } catch (_: Exception) {
                        }
                    }
                    prefs.edit()
                        .putBoolean(KEY_OVERLAY_ANCHOR_RIGHT, newAnchorRight)
                        .putInt(KEY_OVERLAY_EDGE_X, newEdgeX)
                        .putInt(KEY_OVERLAY_X, leftX)
                        .putInt(KEY_OVERLAY_Y, p.y)
                        .apply()
                }
            }

            layoutParams = params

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
            hideDismissTarget()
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

    private fun showDismissTarget() {
        if (dismissTargetView != null) return
        val sizePx = dp(DISMISS_TARGET_SIZE_DP)
        val target = TextView(context).apply {
            text = context.getString(R.string.voice_pill_cancel)
            contentDescription = context.getString(R.string.voice_dismiss_target_desc)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            width = sizePx
            height = sizePx
            elevation = dp(10).toFloat()
        }
        dismissTargetHighlighted = false
        styleDismissTarget(target, highlighted = false)

        val params = WindowManager.LayoutParams(
            sizePx,
            sizePx,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(DISMISS_TARGET_BOTTOM_MARGIN_DP)
        }

        try {
            windowManager.addView(target, params)
            dismissTargetView = target
        } catch (_: Exception) {
            dismissTargetView = null
        }
    }

    private fun hideDismissTarget() {
        dismissTargetView?.let { target ->
            try {
                windowManager.removeView(target)
            } catch (_: Exception) {
            }
        }
        dismissTargetView = null
        dismissTargetHighlighted = false
    }

    private fun styleDismissTarget(target: TextView, highlighted: Boolean) {
        target.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (highlighted) 0xEEEF4444.toInt() else 0xDD1F2430.toInt())
            setStroke(dp(2), if (highlighted) 0xFFFFFFFF.toInt() else 0x99FFFFFF.toInt())
        }
        val scale = if (highlighted) 1.18f else 1.0f
        target.scaleX = scale
        target.scaleY = scale
    }

    private fun updateDismissTargetHighlight(pillView: View, params: WindowManager.LayoutParams) {
        val target = dismissTargetView ?: return
        val hit = isViewInDismissTarget(pillView, params)
        if (hit != dismissTargetHighlighted) {
            dismissTargetHighlighted = hit
            styleDismissTarget(target, hit)
        }
    }

    private fun isViewInDismissTarget(pillView: View, params: WindowManager.LayoutParams): Boolean {
        val m = context.resources.displayMetrics
        val targetSizePx = dp(DISMISS_TARGET_SIZE_DP)
        val bottomMarginPx = dp(DISMISS_TARGET_BOTTOM_MARGIN_DP)
        val leftX = VoiceOverlayAnchor.leftEdgeFromParams(
            anchoredRight = anchoredRight,
            paramX = params.x,
            viewWidthPx = pillView.width,
            screenWidthPx = m.widthPixels
        )
        return VoiceOverlaySnooze.isInsideDismissTarget(
            pillCenterX = leftX + pillView.width / 2,
            pillCenterY = params.y + pillView.height / 2,
            targetCenterX = m.widthPixels / 2,
            targetCenterY = m.heightPixels - bottomMarginPx - targetSizePx / 2,
            radiusPx = dp(DISMISS_HIT_RADIUS_DP)
        )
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
                styleButton(btn1, context.getString(R.string.voice_pill_cancel), 0xFFEF4444.toInt(), true) { onCancelClick() }
                styleButton(btn2, context.getString(R.string.voice_pill_loading), 0xFFD97706.toInt(), true) { onLiveClick() }
            }
            FloatingPillState.LiveListening -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_cancel), 0xFF475569.toInt(), true) { onCancelClick() }
                styleButton(btn2, context.getString(R.string.voice_pill_live_stop), 0xFFDC2626.toInt(), true) { onLiveClick() }
            }
            FloatingPillState.LiveFinishing -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_cancel), 0xFF334155.toInt(), false) {}
                styleButton(btn2, context.getString(R.string.voice_pill_stopping), 0xFF64748B.toInt(), false) {}
            }
            FloatingPillState.RecordListening -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_cancel), 0xFFDC2626.toInt(), true) { onCancelClick() }
                styleButton(btn2, context.getString(R.string.voice_pill_confirm), 0xFF16A34A.toInt(), true) { onRecordConfirmClick() }
            }
            FloatingPillState.RecordProcessing -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_cancel), 0xFFDC2626.toInt(), true) { onCancelClick() }
                styleButton(btn2, context.getString(R.string.voice_pill_processing), 0xFFD97706.toInt(), false) {}
            }
            FloatingPillState.Uploading -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_cancel), 0xFFDC2626.toInt(), true) { onCancelClick() }
                styleButton(btn2, context.getString(R.string.voice_pill_uploading), 0xFF0284C7.toInt(), false) {}
            }
            FloatingPillState.AiCleaning -> {
                spacer.visibility = View.VISIBLE
                btn2.visibility = View.VISIBLE
                styleButton(btn1, context.getString(R.string.voice_pill_cancel), 0xFFDC2626.toInt(), true) { onCancelClick() }
                styleButton(btn2, context.getString(R.string.voice_pill_polishing), 0xFF0284C7.toInt(), false) {}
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

        var onDragStarted: (() -> Unit)? = null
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
                        onDragStarted?.invoke()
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
                        onDragStarted?.invoke()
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
        private const val KEY_OVERLAY_ANCHOR_RIGHT = "overlay_anchor_right"
        private const val KEY_OVERLAY_EDGE_X = "overlay_edge_x"
        private const val DISMISS_TARGET_SIZE_DP = 56
        private const val DISMISS_TARGET_BOTTOM_MARGIN_DP = 64
        private const val DISMISS_HIT_RADIUS_DP = 76
    }
}

internal object VoiceOverlaySnooze {
    const val DEFAULT_SNOOZE_MINUTES = 10
    const val SNOOZE_DURATION_MS = DEFAULT_SNOOZE_MINUTES * 60_000L

    fun effectiveMinutes(minutes: Int): Int =
        if (minutes > 0) minutes else DEFAULT_SNOOZE_MINUTES

    fun durationMsForMinutes(minutes: Int): Long =
        effectiveMinutes(minutes).toLong() * 60_000L

    fun remainingSnoozeMs(nowMs: Long, snoozedUntilMs: Long): Long =
        (snoozedUntilMs - nowMs).coerceAtLeast(0L)

    fun isSnoozed(nowMs: Long, snoozedUntilMs: Long): Boolean =
        remainingSnoozeMs(nowMs, snoozedUntilMs) > 0L

    fun isInsideDismissTarget(
        pillCenterX: Int,
        pillCenterY: Int,
        targetCenterX: Int,
        targetCenterY: Int,
        radiusPx: Int
    ): Boolean {
        return hypot(
            (pillCenterX - targetCenterX).toDouble(),
            (pillCenterY - targetCenterY).toDouble()
        ) <= radiusPx
    }
}

internal object VoiceOverlayAnchor {
    /** Anchors the right edge whenever the pill sits on the right half of the screen so width changes shrink/expand inward from the left. */
    fun shouldAnchorRight(pillCenterX: Int, screenWidthPx: Int): Boolean =
        pillCenterX >= screenWidthPx / 2

    fun leftEdgeFromParams(
        anchoredRight: Boolean,
        paramX: Int,
        viewWidthPx: Int,
        screenWidthPx: Int
    ): Int {
        val maxX = (screenWidthPx - viewWidthPx).coerceAtLeast(0)
        return if (anchoredRight) {
            (screenWidthPx - viewWidthPx - paramX).coerceIn(0, maxX)
        } else {
            paramX.coerceIn(0, maxX)
        }
    }

    fun edgeOffsetForSide(
        anchoredRight: Boolean,
        leftEdgePx: Int,
        viewWidthPx: Int,
        screenWidthPx: Int
    ): Int {
        val maxX = (screenWidthPx - viewWidthPx).coerceAtLeast(0)
        val clampedLeft = leftEdgePx.coerceIn(0, maxX)
        return if (anchoredRight) {
            (screenWidthPx - viewWidthPx - clampedLeft).coerceIn(0, maxX)
        } else {
            clampedLeft
        }
    }

    fun applyDragDeltaX(
        anchoredRight: Boolean,
        paramX: Int,
        dx: Int,
        viewWidthPx: Int,
        screenWidthPx: Int
    ): Int {
        val maxX = (screenWidthPx - viewWidthPx).coerceAtLeast(0)
        return if (anchoredRight) {
            (paramX - dx).coerceIn(0, maxX)
        } else {
            (paramX + dx).coerceIn(0, maxX)
        }
    }
}
