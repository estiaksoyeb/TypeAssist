package com.typeassist.app.service

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.typeassist.app.R
import com.typeassist.app.data.AppConfig
import com.typeassist.app.ui.theme.OverlayColors
import kotlin.math.min

class OverlayManager(private val context: Context) {

    private var windowManager: WindowManager? = null

    private var loadingView: FrameLayout? = null
    private var undoView: FrameLayout? = null
    private var previewView: FrameLayout? = null
    private var snippetSelectionView: FrameLayout? = null
    private var currentSnippetTrigger: String? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hideUndoRunnable = Runnable { hideUndoButton() }
    private val hidePreviewRunnable = Runnable { hidePreviewDialog() }

    // Callbacks
    var onUndoAction: (() -> Unit)? = null
    var onOverlayShown: (() -> Unit)? = null
    var onOverlayHidden: (() -> Unit)? = null

    init {
        windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()

    private fun withAlpha(color: Int, alphaFraction: Float): Int {
        val alpha = (alphaFraction.coerceIn(0f, 1f) * 255).toInt()
        return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun pillRippleDrawable(
        fillColor: Int,
        rippleBaseColor: Int,
        cornerRadiusPx: Float,
        strokeColor: Int? = null,
        strokeWidthPx: Int = 0
    ): Drawable {
        val shape = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = cornerRadiusPx
            if (strokeColor != null && strokeWidthPx > 0) {
                setStroke(strokeWidthPx, strokeColor)
            }
        }
        return RippleDrawable(
            ColorStateList.valueOf(withAlpha(rippleBaseColor, 0.16f)),
            shape,
            shape
        )
    }

    private fun maxBoundedScrollView(maxHeightPx: Int): ScrollView {
        return object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val boundedSpec = MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, boundedSpec)
            }
        }
    }

    fun showLoading(config: AppConfig) {
        if (!config.enableLoadingOverlay) return
        mainHandler.post {
            if (loadingView != null) return@post
            val colors = OverlayColors.resolve(context, dark = true)
            loadingView = FrameLayout(context).apply {
                setPadding(dp(14), dp(14), dp(14), dp(14))
                background = GradientDrawable().apply {
                    setColor(withAlpha(colors.surfaceContainerHigh, 0.85f))
                    cornerRadius = dp(20).toFloat()
                    setStroke(dp(1), withAlpha(colors.outlineVariant, 0.55f))
                }
                elevation = dp(6).toFloat()
            }
            val progressBar = ProgressBar(context).apply {
                indeterminateTintList = ColorStateList.valueOf(colors.primary)
                layoutParams = FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER)
            }
            loadingView?.addView(progressBar)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }
            try {
                windowManager?.addView(loadingView, params)
            } catch (_: Exception) {
            }
        }
    }

    fun hideLoading() {
        mainHandler.post {
            if (loadingView != null) {
                try {
                    windowManager?.removeView(loadingView)
                } catch (_: Exception) {
                } finally {
                    loadingView = null
                }
            }
        }
    }

    fun showUndoButton(config: AppConfig) {
        if (!config.enableUndoOverlay) return
        mainHandler.post {
            if (undoView != null) return@post
            val colors = OverlayColors.resolve(context, dark = true)
            undoView = FrameLayout(context)
            val btn = TextView(context).apply {
                text = context.getString(R.string.overlay_undo_button)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(colors.onSecondaryContainer)
                minHeight = dp(34)
                minimumHeight = dp(34)
                setPadding(dp(16), dp(6), dp(16), dp(6))
                isClickable = true
                isFocusable = true
                background = pillRippleDrawable(
                    fillColor = withAlpha(colors.secondaryContainer, 0.88f),
                    rippleBaseColor = colors.onSecondaryContainer,
                    cornerRadiusPx = dp(17).toFloat(),
                    strokeColor = withAlpha(colors.outlineVariant, 0.55f),
                    strokeWidthPx = dp(1)
                )
                elevation = dp(6).toFloat()
                setOnClickListener {
                    onUndoAction?.invoke()
                    hideUndoButton()
                }
            }
            undoView?.addView(btn)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }
            try {
                windowManager?.addView(undoView, params)
                mainHandler.postDelayed(hideUndoRunnable, 5000)
            } catch (_: Exception) {
            }
        }
    }

    fun hideUndoButton() {
        mainHandler.removeCallbacks(hideUndoRunnable)
        mainHandler.post {
            if (undoView != null) {
                try {
                    windowManager?.removeView(undoView)
                } catch (_: Exception) {
                } finally {
                    undoView = null
                }
            }
        }
    }

    fun hidePreviewDialog() {
        mainHandler.post { removePreviewInternal() }
    }

    private fun removePreviewInternal() {
        mainHandler.removeCallbacks(hidePreviewRunnable)
        if (previewView != null) {
            try {
                windowManager?.removeView(previewView)
            } catch (_: Exception) {
            } finally {
                previewView = null
            }
        }
    }

    fun showPreviewDialog(text: String, isDarkMode: Boolean, onInsert: () -> Unit) {
        mainHandler.post {
            removePreviewInternal()

            val colors = OverlayColors.resolve(context, dark = isDarkMode)
            val metrics = context.resources.displayMetrics
            val dialogWidth = min((metrics.widthPixels * 0.90f).toInt(), dp(520))
            val maxScrollHeight = min((metrics.heightPixels * 0.38f).toInt(), dp(320))

            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(22), dp(22), dp(18))
                background = GradientDrawable().apply {
                    setColor(colors.surfaceContainerHigh)
                    cornerRadius = dp(28).toFloat()
                    setStroke(dp(1), withAlpha(colors.outlineVariant, 0.55f))
                }
                isClickable = true
                elevation = dp(12).toFloat()
            }

            val title = TextView(context).apply {
                this.text = context.getString(R.string.overlay_preview_title)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTextColor(colors.onSurface)
                setTypeface(null, Typeface.BOLD)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }
            card.addView(title)

            val hint = TextView(context).apply {
                this.text = context.getString(R.string.overlay_preview_hint)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(colors.onSurfaceVariant)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setPadding(0, dp(4), 0, dp(14))
            }
            card.addView(hint)

            val outputSurface = FrameLayout(context).apply {
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = GradientDrawable().apply {
                    setColor(colors.surfaceContainerLow)
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), withAlpha(colors.outlineVariant, 0.4f))
                }
            }

            val scrollView = maxBoundedScrollView(maxScrollHeight).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val contentText = TextView(context).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setLineSpacing(0f, 1.25f)
                setTextColor(colors.onSurface)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setTextIsSelectable(true)
            }
            scrollView.addView(contentText)
            outputSurface.addView(scrollView)
            card.addView(outputSurface)

            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
            }

            fun createActionButton(
                label: String,
                textColor: Int,
                fillColor: Int,
                rippleBase: Int,
                onClick: () -> Unit
            ): TextView {
                return TextView(context).apply {
                    this.text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    setTextColor(textColor)
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    minHeight = dp(34)
                    minimumHeight = dp(34)
                    setPadding(dp(14), dp(6), dp(14), dp(6))
                    isClickable = true
                    isFocusable = true
                    background = pillRippleDrawable(
                        fillColor = fillColor,
                        rippleBaseColor = rippleBase,
                        cornerRadiusPx = dp(17).toFloat()
                    )
                    setOnClickListener { onClick() }
                }
            }

            val discardBtn = createActionButton(
                label = context.getString(R.string.overlay_preview_discard),
                textColor = colors.onSurfaceVariant,
                fillColor = Color.TRANSPARENT,
                rippleBase = colors.onSurfaceVariant
            ) { hidePreviewDialog() }

            val spacer = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            }

            val copyBtn = createActionButton(
                label = context.getString(R.string.action_copy),
                textColor = colors.onSecondaryContainer,
                fillColor = colors.secondaryContainer,
                rippleBase = colors.onSecondaryContainer
            ) {
                val start = contentText.selectionStart
                val end = contentText.selectionEnd
                val selStart = kotlin.math.min(start, end)
                val selEnd = kotlin.math.max(start, end)

                val textToCopy = if (selStart >= 0 && selEnd > selStart) {
                    contentText.text.subSequence(selStart, selEnd).toString()
                } else {
                    text
                }

                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText(
                    context.getString(R.string.overlay_preview_clipboard_label),
                    textToCopy
                )
                clipboard.setPrimaryClip(clip)

                if (selStart >= 0 && selEnd > selStart) {
                    showToast(context.getString(R.string.overlay_toast_copied_selection))
                } else {
                    showToast(context.getString(R.string.overlay_toast_copied_full))
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(8)
                }
            }

            val insertBtn = createActionButton(
                label = context.getString(R.string.overlay_preview_insert),
                textColor = colors.onPrimary,
                fillColor = colors.primary,
                rippleBase = colors.onPrimary
            ) {
                onInsert()
                hidePreviewDialog()
            }

            btnRow.addView(discardBtn)
            btnRow.addView(spacer)
            btnRow.addView(copyBtn)
            btnRow.addView(insertBtn)
            card.addView(btnRow)

            previewView = FrameLayout(context).apply {
                addView(card)
            }

            val rootParams = WindowManager.LayoutParams(
                dialogWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
                dimAmount = 0.36f
            }

            try {
                windowManager?.addView(previewView, rootParams)
            } catch (_: Exception) {
            }
        }
    }

    fun showToast(message: String) {
        mainHandler.post { Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }

    fun showSnippetSelection(
        trigger: String,
        variations: List<String>,
        isDarkMode: Boolean,
        onSelected: (String) -> Unit
    ) {
        if (currentSnippetTrigger == trigger) return

        currentSnippetTrigger = trigger
        onOverlayShown?.invoke()

        mainHandler.post {
            removeSnippetSelectionInternal()

            val colors = OverlayColors.resolve(context, dark = isDarkMode)
            val metrics = context.resources.displayMetrics
            val dialogWidth = min((metrics.widthPixels * 0.90f).toInt(), dp(520))
            val maxScrollHeight = min((metrics.heightPixels * 0.38f).toInt(), dp(320))

            val container = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22), dp(22), dp(22), dp(18))
                background = GradientDrawable().apply {
                    setColor(colors.surfaceContainerHigh)
                    cornerRadius = dp(28).toFloat()
                    setStroke(dp(1), withAlpha(colors.outlineVariant, 0.55f))
                }
                isClickable = true
                elevation = dp(12).toFloat()
            }

            val title = TextView(context).apply {
                text = context.getString(R.string.overlay_select_variation_title, trigger)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setTextColor(colors.onSurface)
                setTypeface(null, Typeface.BOLD)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setPadding(0, 0, 0, dp(14))
            }
            container.addView(title)

            val listSurface = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    setColor(colors.surfaceContainerLow)
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), withAlpha(colors.outlineVariant, 0.4f))
                }
            }

            val scrollView = maxBoundedScrollView(maxScrollHeight).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.WRAP_CONTENT
                )
            }

            val list = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }

            variations.forEachIndexed { index, variation ->
                val item = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    minimumHeight = dp(48)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    isClickable = true
                    background = pillRippleDrawable(
                        fillColor = Color.TRANSPARENT,
                        rippleBaseColor = colors.onSurface,
                        cornerRadiusPx = dp(12).toFloat()
                    )
                    setOnClickListener {
                        onSelected(variation)
                        hideSnippetSelection()
                    }
                }

                val content = TextView(context).apply {
                    text = variation
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setLineSpacing(0f, 1.2f)
                    setTextColor(colors.onSurface)
                    textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                    maxLines = 4
                    ellipsize = TextUtils.TruncateAt.END
                }
                item.addView(content)
                list.addView(item)

                if (index < variations.lastIndex) {
                    val divider = View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(1)
                        ).apply {
                            marginStart = dp(12)
                            marginEnd = dp(12)
                        }
                        setBackgroundColor(withAlpha(colors.outlineVariant, 0.5f))
                    }
                    list.addView(divider)
                }
            }
            scrollView.addView(list)
            listSurface.addView(scrollView)
            container.addView(listSurface)

            val btnRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, dp(12), 0, 0)
            }

            val closeBtn = TextView(context).apply {
                text = context.getString(R.string.action_cancel)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTextColor(colors.onSecondaryContainer)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                maxLines = 1
                minHeight = dp(34)
                minimumHeight = dp(34)
                setPadding(dp(14), dp(6), dp(14), dp(6))
                isClickable = true
                isFocusable = true
                background = pillRippleDrawable(
                    fillColor = colors.secondaryContainer,
                    rippleBaseColor = colors.onSecondaryContainer,
                    cornerRadiusPx = dp(17).toFloat()
                )
                setOnClickListener { hideSnippetSelection() }
            }
            btnRow.addView(closeBtn)
            container.addView(btnRow)

            snippetSelectionView = FrameLayout(context).apply {
                addView(container)
            }

            val params = WindowManager.LayoutParams(
                dialogWidth,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_DIM_BEHIND,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
                dimAmount = 0.36f
            }

            try {
                windowManager?.addView(snippetSelectionView, params)
            } catch (_: Exception) {
            }
        }
    }

    fun hideSnippetSelection() {
        currentSnippetTrigger = null
        onOverlayHidden?.invoke()
        mainHandler.post {
            removeSnippetSelectionInternal()
        }
    }

    private fun removeSnippetSelectionInternal() {
        if (snippetSelectionView != null) {
            try {
                windowManager?.removeView(snippetSelectionView)
            } catch (_: Exception) {
            } finally {
                snippetSelectionView = null
            }
        }
    }

    fun hideAll() {
        hideLoading()
        hideUndoButton()
        hidePreviewDialog()
        hideSnippetSelection()
    }
}
