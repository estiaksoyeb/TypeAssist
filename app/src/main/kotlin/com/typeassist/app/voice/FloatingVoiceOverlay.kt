package com.typeassist.app.voice

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.typeassist.app.R
import com.typeassist.app.ui.theme.OverlayColors
import kotlin.math.abs
import kotlin.math.hypot

internal enum class FloatingPillMode {
    OnDevice,
    OnDeviceRecordOnly,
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
    private var gripView: TextView? = null
    private var dismissTargetView: TextView? = null
    private var dismissTargetHighlighted = false
    private var primaryBtn: PillButtonView? = null
    private var spacerView: View? = null
    private var secondaryBtn: PillButtonView? = null
    private var langSpacerView: View? = null
    private var languageBtn: PillButtonView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var edgeSnapAnimator: ValueAnimator? = null
    private var glowAnimator: ValueAnimator? = null
    private var currentGlowLevel = 0f
    private var anchoredRight = true
    private var currentState = FloatingPillState.Idle
    private var currentMode = FloatingPillMode.OnDevice
    private var currentLanguageLabel: String? = null
    private var lockedPillWidthPx = 0
    private var lockedPillHeightPx = 0
    private var measuredMode: FloatingPillMode? = null
    private var measuredLanguageLabel: String? = null

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    private fun dpFloat(v: Float): Int = (v * context.resources.displayMetrics.density).toInt()

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val alpha = (alphaFraction.coerceIn(0f, 1f) * 255).toInt()
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun lerpColor(start: Int, end: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        val a = (Color.alpha(start) + (Color.alpha(end) - Color.alpha(start)) * t).toInt()
        val r = (Color.red(start) + (Color.red(end) - Color.red(start)) * t).toInt()
        val g = (Color.green(start) + (Color.green(end) - Color.green(start)) * t).toInt()
        val b = (Color.blue(start) + (Color.blue(end) - Color.blue(start)) * t).toInt()
        return Color.argb(a, r, g, b)
    }

    private fun neonAccentColor(basePrimary: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(basePrimary, hsv)
        hsv[1] = (hsv[1] * 1.45f).coerceIn(0.65f, 1f)
        hsv[2] = 1f
        return Color.HSVToColor(hsv)
    }

    private fun animationsEnabled(): Boolean {
        val sysEnabled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            true
        }
        val scale = runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            )
        }.getOrDefault(1f)
        return sysEnabled && scale > 0f
    }

    private fun overlayColors(): OverlayColors = OverlayColors.resolve(context, dark = true)

    private fun applyContainerColors(colors: OverlayColors) {
        val glow = currentGlowLevel.coerceIn(0f, 1f)
        val cornerPx = dp(22).toFloat()
        if (glow <= 0.01f) {
            rootView?.background = GradientDrawable().apply {
                setColor(withAlpha(colors.surfaceContainerHigh, 0.88f))
                cornerRadius = cornerPx
                setStroke(dp(1), withAlpha(colors.outlineVariant, 0.55f))
            }
            gripView?.setTextColor(colors.onSurfaceVariant)
            return
        }

        val neon = neonAccentColor(colors.primary)
        val baseLayer = GradientDrawable().apply {
            val tintedSurface = lerpColor(colors.surfaceContainerHigh, neon, 0.16f * glow)
            setColor(withAlpha(tintedSurface, 0.88f + 0.06f * glow))
            cornerRadius = cornerPx
        }
        val bloomLayer = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = cornerPx
            setStroke(dp(4), withAlpha(neon, 0.36f * glow))
        }
        val coreStrokeWidth = dp(1) + dpFloat(1.5f * glow)
        val coreStrokeColor = lerpColor(
            withAlpha(colors.outlineVariant, 0.55f),
            withAlpha(neon, 1f),
            glow
        )
        val coreLayer = GradientDrawable().apply {
            setColor(Color.TRANSPARENT)
            cornerRadius = cornerPx
            setStroke(coreStrokeWidth, coreStrokeColor)
        }
        rootView?.background = LayerDrawable(arrayOf(baseLayer, bloomLayer, coreLayer))
        gripView?.setTextColor(lerpColor(colors.onSurfaceVariant, neon, glow * 0.85f))
    }

    fun updateAudioLevel(level: Float) {
        mainHandler.post {
            val isListening = currentState == FloatingPillState.LiveListening ||
                currentState == FloatingPillState.RecordListening
            val target = if (isListening) level.coerceIn(0f, 1f) else 0f
            animateGlowTo(target)
        }
    }

    private fun animateGlowTo(target: Float) {
        val clamped = target.coerceIn(0f, 1f)
        if (abs(clamped - currentGlowLevel) < 0.01f) {
            if (clamped == 0f && currentGlowLevel != 0f) {
                glowAnimator?.cancel()
                currentGlowLevel = 0f
                applyContainerColors(overlayColors())
            }
            return
        }
        glowAnimator?.cancel()
        if (!animationsEnabled()) {
            currentGlowLevel = clamped
            applyContainerColors(overlayColors())
            return
        }
        glowAnimator = ValueAnimator.ofFloat(currentGlowLevel, clamped).apply {
            duration = if (clamped > currentGlowLevel) 90L else 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                currentGlowLevel = anim.animatedValue as Float
                applyContainerColors(overlayColors())
            }
            start()
        }
    }

    fun show() {
        mainHandler.post {
            if (rootView != null) {
                renderState(currentState, currentMode, currentLanguageLabel)
                return@post
            }

            val colors = overlayColors()
            val container = DraggablePillLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(dp(6), dp(5), dp(6), dp(5))
                elevation = dp(8).toFloat()
            }

            val grip = TextView(context).apply {
                text = "⋮"
                contentDescription = context.getString(R.string.voice_grip_description)
                setTextColor(colors.onSurfaceVariant)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setPaddingRelative(dp(4), dp(4), dp(6), dp(4))
            }

            val btn1 = createPillButton()
            val spacer = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), 1)
            }
            val btn2 = createPillButton()
            val langSpacer = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), 1)
            }
            val btn3 = createPillButton(minWidthDp = 34, horizontalPadDp = 10)

            container.addView(grip)
            container.addView(btn3.container)
            container.addView(langSpacer)
            container.addView(btn1.container)
            container.addView(spacer)
            container.addView(btn2.container)

            rootView = container
            gripView = grip
            primaryBtn = btn1
            spacerView = spacer
            secondaryBtn = btn2
            langSpacerView = langSpacer
            languageBtn = btn3
            applyContainerColors(colors)
            renderState(currentState, currentMode, currentLanguageLabel)

            // Use the locked capsule size so WindowManager keeps width and height constant
            // across idle, active, and busy spinner transitions.
            val initialWidth = lockedPillWidthPx.coerceAtLeast(dp(48))
            val initialHeight = lockedPillHeightPx.coerceAtLeast(dp(24))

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
                initialWidth,
                initialHeight,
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
                edgeSnapAnimator?.cancel()
                container.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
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
                    container.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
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
                    val snappedEdgeX = dp(12).coerceIn(0, (m.widthPixels - view.width).coerceAtLeast(0))
                    val targetEdgeX = if (newEdgeX < dp(48)) snappedEdgeX else newEdgeX
                    if (newAnchorRight != anchoredRight) {
                        anchoredRight = newAnchorRight
                        p.gravity = Gravity.TOP or if (newAnchorRight) Gravity.RIGHT else Gravity.LEFT
                        p.x = newEdgeX
                        try {
                            windowManager.updateViewLayout(view, p)
                        } catch (_: Exception) {
                        }
                    }
                    if (targetEdgeX != p.x && animationsEnabled()) {
                        edgeSnapAnimator?.cancel()
                        edgeSnapAnimator = ValueAnimator.ofInt(p.x, targetEdgeX).apply {
                            duration = 180L
                            interpolator = DecelerateInterpolator()
                            addUpdateListener { anim ->
                                val v = rootView ?: return@addUpdateListener
                                val lp = layoutParams ?: return@addUpdateListener
                                lp.x = anim.animatedValue as Int
                                try {
                                    windowManager.updateViewLayout(v, lp)
                                } catch (_: Exception) {
                                }
                            }
                            start()
                        }
                    } else if (targetEdgeX != p.x) {
                        p.x = targetEdgeX
                        try {
                            windowManager.updateViewLayout(view, p)
                        } catch (_: Exception) {
                        }
                    }
                    val savedLeftX = VoiceOverlayAnchor.leftEdgeFromParams(
                        anchoredRight = newAnchorRight,
                        paramX = targetEdgeX,
                        viewWidthPx = view.width,
                        screenWidthPx = m.widthPixels
                    )
                    prefs.edit()
                        .putBoolean(KEY_OVERLAY_ANCHOR_RIGHT, newAnchorRight)
                        .putInt(KEY_OVERLAY_EDGE_X, targetEdgeX)
                        .putInt(KEY_OVERLAY_X, savedLeftX)
                        .putInt(KEY_OVERLAY_Y, p.y)
                        .apply()
                }
            }

            layoutParams = params

            try {
                windowManager.addView(container, params)
            } catch (_: Exception) {
                rootView = null
                gripView = null
                primaryBtn = null
                spacerView = null
                secondaryBtn = null
                langSpacerView = null
                languageBtn = null
                layoutParams = null
                lockedPillWidthPx = 0
                lockedPillHeightPx = 0
                measuredMode = null
                measuredLanguageLabel = null
            }
        }
    }

    fun hide() {
        mainHandler.post {
            edgeSnapAnimator?.cancel()
            edgeSnapAnimator = null
            glowAnimator?.cancel()
            glowAnimator = null
            currentGlowLevel = 0f
            hideDismissTarget()
            rootView?.let { view ->
                try {
                    windowManager.removeView(view)
                } catch (_: Exception) {
                }
            }
            rootView = null
            gripView = null
            primaryBtn = null
            spacerView = null
            secondaryBtn = null
            langSpacerView = null
            languageBtn = null
            layoutParams = null
            lockedPillWidthPx = 0
            lockedPillHeightPx = 0
            measuredMode = null
            measuredLanguageLabel = null
        }
    }

    private fun showDismissTarget() {
        if (dismissTargetView != null) return
        val sizePx = dp(DISMISS_TARGET_SIZE_DP)
        val target = TextView(context).apply {
            text = context.getString(R.string.voice_pill_cancel)
            contentDescription = context.getString(R.string.voice_dismiss_target_desc)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            width = sizePx
            height = sizePx
            elevation = dp(12).toFloat()
        }
        dismissTargetHighlighted = false
        styleDismissTarget(target, highlighted = false, animate = false)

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
            target.animate().cancel()
            try {
                windowManager.removeView(target)
            } catch (_: Exception) {
            }
        }
        dismissTargetView = null
        dismissTargetHighlighted = false
    }

    private fun styleDismissTarget(target: TextView, highlighted: Boolean, animate: Boolean = true) {
        val colors = overlayColors()
        target.setTextColor(if (highlighted) colors.onError else colors.onSurface)
        target.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (highlighted) colors.error else colors.surfaceContainerHighest)
            setStroke(
                dp(if (highlighted) 2 else 1),
                if (highlighted) colors.onError else withAlpha(colors.outlineVariant, 0.8f)
            )
        }
        val targetScale = if (highlighted) 1.15f else 1.0f
        if (animate && animationsEnabled()) {
            target.animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .setDuration(140L)
                .start()
        } else {
            target.scaleX = targetScale
            target.scaleY = targetScale
        }
    }

    private fun updateDismissTargetHighlight(pillView: View, params: WindowManager.LayoutParams) {
        val target = dismissTargetView ?: return
        val hit = isViewInDismissTarget(pillView, params)
        if (hit != dismissTargetHighlighted) {
            dismissTargetHighlighted = hit
            if (hit) {
                pillView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            styleDismissTarget(target, hit, animate = true)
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
        val container = rootView ?: return
        if (state != FloatingPillState.LiveListening && state != FloatingPillState.RecordListening) {
            animateGlowTo(0f)
        }
        ensureLockedBounds(container, mode, languageLabel)
        applyStateVisuals(state, mode, languageLabel, forMeasurement = false)
    }

    private fun ensureLockedBounds(
        container: DraggablePillLayout,
        mode: FloatingPillMode,
        languageLabel: String?
    ) {
        if (lockedPillWidthPx > 0 && mode == measuredMode && languageLabel == measuredLanguageLabel) {
            return
        }

        val measureSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        val candidates = if (mode == FloatingPillMode.OnDevice) {
            listOf(FloatingPillState.Idle, FloatingPillState.LiveListening)
        } else {
            listOf(FloatingPillState.Idle, FloatingPillState.RecordListening)
        }

        var maxW = 0
        var maxH = 0
        for (candidate in candidates) {
            applyStateVisuals(candidate, mode, languageLabel, forMeasurement = true)
            container.measure(measureSpec, measureSpec)
            if (container.measuredWidth > maxW) maxW = container.measuredWidth
            if (container.measuredHeight > maxH) maxH = container.measuredHeight
        }

        lockedPillWidthPx = maxW.coerceAtLeast(dp(48))
        lockedPillHeightPx = maxH.coerceAtLeast(dp(24))
        measuredMode = mode
        measuredLanguageLabel = languageLabel

        layoutParams?.let { params ->
            if (params.width != lockedPillWidthPx || params.height != lockedPillHeightPx) {
                val metrics = context.resources.displayMetrics
                val maxX = (metrics.widthPixels - lockedPillWidthPx).coerceAtLeast(0)
                params.x = params.x.coerceIn(0, maxX)
                params.width = lockedPillWidthPx
                params.height = lockedPillHeightPx
                try {
                    windowManager.updateViewLayout(container, params)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun setSlotLayout(
        btn: PillButtonView,
        fillExtraSpace: Boolean,
        fixedHeightMatchParent: Boolean
    ) {
        val lp = (btn.container.layoutParams as? LinearLayout.LayoutParams)
            ?: LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        lp.width = LinearLayout.LayoutParams.WRAP_CONTENT
        lp.weight = if (fillExtraSpace) 1f else 0f
        lp.height = if (fixedHeightMatchParent) {
            LinearLayout.LayoutParams.MATCH_PARENT
        } else {
            LinearLayout.LayoutParams.WRAP_CONTENT
        }
        btn.container.layoutParams = lp
    }

    private fun applyStateVisuals(
        state: FloatingPillState,
        mode: FloatingPillMode,
        languageLabel: String?,
        forMeasurement: Boolean
    ) {
        val btn1 = primaryBtn ?: return
        val spacer = spacerView ?: return
        val btn2 = secondaryBtn ?: return
        val langSpacer = langSpacerView ?: return
        val btn3 = languageBtn ?: return

        val colors = overlayColors()
        applyContainerColors(colors)

        val matchParentHeight = !forMeasurement
        val fillSlots = !forMeasurement

        if (state == FloatingPillState.Idle && !languageLabel.isNullOrBlank()) {
            langSpacer.visibility = View.VISIBLE
            btn3.visibility = View.VISIBLE
            setSlotLayout(btn3, fillExtraSpace = false, fixedHeightMatchParent = matchParentHeight)
            btn3.contentDescription = context.getString(R.string.voice_pill_switch_lang_desc, languageLabel)
            styleButton(
                btn = btn3,
                label = languageLabel,
                bgColor = colors.tertiaryContainer,
                textColor = colors.onTertiaryContainer,
                enabled = true,
                showSpinner = false
            ) { onLanguageClick() }
        } else {
            langSpacer.visibility = View.GONE
            btn3.visibility = View.GONE
            btn3.contentDescription = null
        }

        when (state) {
            FloatingPillState.Idle -> {
                if (mode == FloatingPillMode.Server || mode == FloatingPillMode.OnDeviceRecordOnly) {
                    spacer.visibility = View.GONE
                    btn2.visibility = View.GONE
                    setSlotLayout(btn1, fillExtraSpace = fillSlots, fixedHeightMatchParent = matchParentHeight)
                    val recordLabel = context.getString(
                        if (mode == FloatingPillMode.Server) R.string.voice_pill_voice else R.string.voice_pill_rec
                    )
                    btn1.contentDescription = recordLabel
                    styleButton(
                        btn = btn1,
                        label = recordLabel,
                        bgColor = colors.primary,
                        textColor = colors.onPrimary,
                        enabled = true,
                        showSpinner = false
                    ) { onRecordClick() }
                } else {
                    spacer.visibility = View.VISIBLE
                    btn2.visibility = View.VISIBLE
                    setSlotLayout(btn1, fillExtraSpace = fillSlots, fixedHeightMatchParent = matchParentHeight)
                    setSlotLayout(btn2, fillExtraSpace = fillSlots, fixedHeightMatchParent = matchParentHeight)
                    val liveLabel = context.getString(R.string.voice_pill_live)
                    val recLabel = context.getString(R.string.voice_pill_rec)
                    btn1.contentDescription = liveLabel
                    btn2.contentDescription = recLabel
                    styleButton(
                        btn = btn1,
                        label = liveLabel,
                        bgColor = colors.secondaryContainer,
                        textColor = colors.onSecondaryContainer,
                        enabled = true,
                        showSpinner = false
                    ) { onLiveClick() }
                    styleButton(
                        btn = btn2,
                        label = recLabel,
                        bgColor = colors.primary,
                        textColor = colors.onPrimary,
                        enabled = true,
                        showSpinner = false
                    ) { onRecordClick() }
                }
            }
            FloatingPillState.LiveLoading -> {
                renderActivePair(
                    btn1 = btn1,
                    spacer = spacer,
                    btn2 = btn2,
                    colors = colors,
                    fillActionSlot = fillSlots,
                    matchParentHeight = matchParentHeight,
                    secondaryLabel = "",
                    secondaryDesc = context.getString(R.string.voice_pill_loading),
                    secondaryBg = colors.secondaryContainer,
                    secondaryTextColor = colors.onSecondaryContainer,
                    secondaryEnabled = true,
                    secondarySpinner = true,
                    onSecondaryClick = onLiveClick
                )
            }
            FloatingPillState.LiveListening -> {
                val stopLabel = context.getString(R.string.voice_pill_live_stop)
                renderActivePair(
                    btn1 = btn1,
                    spacer = spacer,
                    btn2 = btn2,
                    colors = colors,
                    fillActionSlot = fillSlots,
                    matchParentHeight = matchParentHeight,
                    secondaryLabel = stopLabel,
                    secondaryDesc = stopLabel,
                    secondaryBg = colors.primary,
                    secondaryTextColor = colors.onPrimary,
                    secondaryEnabled = true,
                    secondarySpinner = false,
                    onSecondaryClick = onLiveClick
                )
            }
            FloatingPillState.LiveFinishing -> {
                renderActivePair(
                    btn1 = btn1,
                    spacer = spacer,
                    btn2 = btn2,
                    colors = colors,
                    fillActionSlot = fillSlots,
                    matchParentHeight = matchParentHeight,
                    secondaryLabel = "",
                    secondaryDesc = context.getString(R.string.voice_pill_stopping),
                    secondaryBg = colors.secondaryContainer,
                    secondaryTextColor = colors.onSecondaryContainer,
                    secondaryEnabled = false,
                    secondarySpinner = true,
                    cancelEnabled = false,
                    onSecondaryClick = {}
                )
            }
            FloatingPillState.RecordListening -> {
                val confirmLabel = context.getString(R.string.voice_pill_confirm)
                renderActivePair(
                    btn1 = btn1,
                    spacer = spacer,
                    btn2 = btn2,
                    colors = colors,
                    fillActionSlot = fillSlots,
                    matchParentHeight = matchParentHeight,
                    secondaryLabel = confirmLabel,
                    secondaryDesc = confirmLabel,
                    secondaryBg = colors.primary,
                    secondaryTextColor = colors.onPrimary,
                    secondaryEnabled = true,
                    secondarySpinner = false,
                    onSecondaryClick = onRecordConfirmClick
                )
            }
            FloatingPillState.RecordProcessing -> {
                renderActivePair(
                    btn1 = btn1,
                    spacer = spacer,
                    btn2 = btn2,
                    colors = colors,
                    fillActionSlot = fillSlots,
                    matchParentHeight = matchParentHeight,
                    secondaryLabel = "",
                    secondaryDesc = context.getString(R.string.voice_pill_processing),
                    secondaryBg = colors.secondaryContainer,
                    secondaryTextColor = colors.onSecondaryContainer,
                    secondaryEnabled = false,
                    secondarySpinner = true,
                    onSecondaryClick = {}
                )
            }
            FloatingPillState.Uploading -> {
                renderActivePair(
                    btn1 = btn1,
                    spacer = spacer,
                    btn2 = btn2,
                    colors = colors,
                    fillActionSlot = fillSlots,
                    matchParentHeight = matchParentHeight,
                    secondaryLabel = "",
                    secondaryDesc = context.getString(R.string.voice_pill_uploading),
                    secondaryBg = colors.secondaryContainer,
                    secondaryTextColor = colors.onSecondaryContainer,
                    secondaryEnabled = false,
                    secondarySpinner = true,
                    onSecondaryClick = {}
                )
            }
            FloatingPillState.AiCleaning -> {
                renderActivePair(
                    btn1 = btn1,
                    spacer = spacer,
                    btn2 = btn2,
                    colors = colors,
                    fillActionSlot = fillSlots,
                    matchParentHeight = matchParentHeight,
                    secondaryLabel = "",
                    secondaryDesc = context.getString(R.string.voice_pill_polishing),
                    secondaryBg = colors.secondaryContainer,
                    secondaryTextColor = colors.onSecondaryContainer,
                    secondaryEnabled = false,
                    secondarySpinner = true,
                    onSecondaryClick = {}
                )
            }
        }
    }

    private fun renderActivePair(
        btn1: PillButtonView,
        spacer: View,
        btn2: PillButtonView,
        colors: OverlayColors,
        fillActionSlot: Boolean,
        matchParentHeight: Boolean,
        secondaryLabel: String,
        secondaryDesc: String,
        secondaryBg: Int,
        secondaryTextColor: Int,
        secondaryEnabled: Boolean,
        secondarySpinner: Boolean,
        cancelEnabled: Boolean = true,
        onSecondaryClick: () -> Unit
    ) {
        spacer.visibility = View.VISIBLE
        btn2.visibility = View.VISIBLE
        setSlotLayout(btn1, fillExtraSpace = false, fixedHeightMatchParent = matchParentHeight)
        setSlotLayout(btn2, fillExtraSpace = fillActionSlot, fixedHeightMatchParent = matchParentHeight)

        val cancelLabel = context.getString(R.string.voice_pill_cancel)
        btn1.contentDescription = cancelLabel
        styleButton(
            btn = btn1,
            label = cancelLabel,
            bgColor = colors.errorContainer,
            textColor = colors.onErrorContainer,
            enabled = cancelEnabled,
            showSpinner = false
        ) { if (cancelEnabled) onCancelClick() }

        btn2.contentDescription = secondaryDesc
        styleButton(
            btn = btn2,
            label = secondaryLabel,
            bgColor = secondaryBg,
            textColor = secondaryTextColor,
            enabled = secondaryEnabled,
            showSpinner = secondarySpinner,
            onClick = onSecondaryClick
        )
    }

    private fun createPillButton(minWidthDp: Int = 40, horizontalPadDp: Int = 11): PillButtonView {
        val spinner = ProgressBar(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply {
                marginEnd = dp(5)
            }
            visibility = View.GONE
        }
        val label = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            maxLines = 1
        }
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumWidth = dp(minWidthDp)
            minimumHeight = 0
            setPaddingRelative(dp(horizontalPadDp), dp(6), dp(horizontalPadDp), dp(6))
            isClickable = true
            addView(spinner)
            addView(label)
        }
        return PillButtonView(container, spinner, label)
    }

    private fun styleButton(
        btn: PillButtonView,
        label: String,
        bgColor: Int,
        textColor: Int,
        enabled: Boolean,
        showSpinner: Boolean,
        onClick: () -> Unit
    ) {
        val spinnerLp = btn.spinnerView.layoutParams as LinearLayout.LayoutParams
        spinnerLp.marginEnd = if (label.isEmpty()) 0 else dp(5)
        btn.spinnerView.layoutParams = spinnerLp

        btn.labelView.text = label
        btn.labelView.visibility = if (label.isEmpty()) View.GONE else View.VISIBLE
        btn.labelView.setTextColor(textColor)
        btn.spinnerView.indeterminateTintList = ColorStateList.valueOf(textColor)
        btn.spinnerView.visibility = if (showSpinner) View.VISIBLE else View.GONE

        btn.container.isEnabled = enabled
        btn.container.alpha = if (enabled) 1f else 0.72f
        val shape = GradientDrawable().apply {
            setColor(withAlpha(bgColor, 0.92f))
            cornerRadius = dp(16).toFloat()
        }
        btn.container.background = RippleDrawable(
            ColorStateList.valueOf(withAlpha(textColor, 0.16f)),
            shape,
            shape
        )
        btn.container.setOnClickListener {
            if (enabled) {
                btn.container.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onClick()
            }
        }
    }

    private class PillButtonView(
        val container: LinearLayout,
        val spinnerView: ProgressBar,
        val labelView: TextView
    ) {
        var visibility: Int
            get() = container.visibility
            set(value) {
                container.visibility = value
            }

        var contentDescription: CharSequence?
            get() = container.contentDescription
            set(value) {
                container.contentDescription = value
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
