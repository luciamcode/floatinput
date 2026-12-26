package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.R
import com.example.data.local.SentHistoryEntity
import com.example.domain.FloatingPadSize

/**
 * Manages the cross-app WindowManager overlay (TYPE_APPLICATION_OVERLAY).
 * Built with lightweight native Android Views so it runs reliably inside an AccessibilityService
 * without Compose LifecycleOwner / Recomposer overhead.
 */
class FloatingOverlayController(
    private val context: Context,
    private val onSendClicked: (String) -> Unit,
    private val onPasteClicked: () -> String?,
    private val onCycleSizeClicked: () -> Unit,
    private val onUserDismissed: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val inputMethodManager =
        context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager

    private var rootView: View? = null
    private var padView: View? = null
    private var bubbleView: TextView? = null
    private var isExpanded: Boolean = false
    private var layoutParams: WindowManager.LayoutParams? = null
    private var statusBadgeView: TextView? = null
    private var draftEditText: EditText? = null
    private var charCountView: TextView? = null
    private var sendButton: Button? = null
    private var historyChipContainer: LinearLayout? = null
    private var historyScrollView: HorizontalScrollView? = null

    private var isFocusableMode = false
    private var currentTargetLabel: String? = null
    private var currentPadSize: FloatingPadSize = FloatingPadSize.STANDARD
    private var currentHistory: List<SentHistoryEntity> = emptyList()
    private var manualOffsetY: Int = 0
    private val overlayPrefs =
        context.getSharedPreferences("float_input_overlay", Context.MODE_PRIVATE)
    private var bubbleOffsetX: Int = overlayPrefs.getInt("bubble_offset_x", 0)
    private var bubbleOffsetY: Int = overlayPrefs.getInt("bubble_offset_y", 0)
    private var lastImeHeightPx: Int = 0

    val isShowing: Boolean
        get() = rootView != null

    val isEditingInOverlay: Boolean
        get() = isShowing && isExpanded && isFocusableMode

    val isPadExpanded: Boolean
        get() = isShowing && isExpanded

    fun show(
        targetLabel: String?,
        padSize: FloatingPadSize,
        history: List<SentHistoryEntity>,
        imeHeightPx: Int = 0,
        focusImmediately: Boolean = false,
        startExpanded: Boolean = false
    ) {
        currentTargetLabel = targetLabel
        currentPadSize = padSize
        currentHistory = history
        if (imeHeightPx > 0) {
            lastImeHeightPx = imeHeightPx
        }

        if (rootView == null) {
            isExpanded = startExpanded
            val view = buildOverlayView()
            val params = createLayoutParams(
                imeHeightPx = lastImeHeightPx,
                focusable = focusImmediately && startExpanded,
                expanded = startExpanded
            )
            val added = runCatching {
                windowManager.addView(view, params)
                true
            }.getOrDefault(false)

            if (!added) return

            rootView = view
            layoutParams = params
            isFocusableMode = focusImmediately && startExpanded
            OverlayServiceState.setOverlayVisible(true)
            applyExpandedState()
        } else {
            if (startExpanded && !isExpanded) {
                expand(focusDraft = focusImmediately)
            } else {
                updatePositionAboveIme(lastImeHeightPx)
                if (focusImmediately && isExpanded && !isFocusableMode) {
                    setWindowFocusable(true)
                }
            }
        }

        applyTargetState(targetLabel)
        applyPadSize(padSize)
        renderHistoryChips(history)

        if (focusImmediately && isExpanded) {
            focusDraftInput()
        }
    }

    /** Expand the small bubble into the full input pad. */
    fun expand(focusDraft: Boolean = true) {
        if (!isShowing || isExpanded) return
        isExpanded = true
        applyExpandedState()
        if (focusDraft) {
            setWindowFocusable(true)
            focusDraftInput()
        }
    }

    /** Collapse the pad back to the small bubble. The draft text is kept. */
    fun collapse() {
        if (!isShowing || !isExpanded) return
        draftEditText?.clearFocus()
        isExpanded = false
        applyExpandedState()
        if (isFocusableMode) {
            setWindowFocusable(false)
        }
    }

    private fun applyExpandedState() {
        padView?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        bubbleView?.visibility = if (isExpanded) View.GONE else View.VISIBLE
        val view = rootView ?: return
        val params = layoutParams ?: return
        if (isExpanded) {
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.x = 0
        } else {
            params.width = WindowManager.LayoutParams.WRAP_CONTENT
            params.gravity = Gravity.BOTTOM or Gravity.END
            params.x = dp(12) + bubbleOffsetX
        }
        params.y = positionYAboveIme(lastImeHeightPx) +
            if (isExpanded) 0 else bubbleOffsetY
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun positionYAboveIme(imeHeightPx: Int): Int {
        val baseY = if (imeHeightPx > 0) imeHeightPx + dp(4) else dp(72)
        return (baseY + manualOffsetY).coerceAtLeast(dp(8))
    }

    fun updateTarget(targetLabel: String?) {
        currentTargetLabel = targetLabel
        if (isShowing) {
            applyTargetState(targetLabel)
        }
    }

    fun updatePadSize(padSize: FloatingPadSize) {
        currentPadSize = padSize
        if (isShowing) {
            applyPadSize(padSize)
        }
    }

    fun updateHistory(history: List<SentHistoryEntity>) {
        currentHistory = history
        if (isShowing) {
            renderHistoryChips(history)
        }
    }

    fun updateImeHeight(imeHeightPx: Int) {
        if (imeHeightPx > 0) {
            lastImeHeightPx = imeHeightPx
        }
        if (isShowing) {
            updatePositionAboveIme(lastImeHeightPx)
        }
    }

    fun clearDraft() {
        draftEditText?.setText("")
    }

    fun releaseFocusForTargetInjection() {
        if (isShowing && isFocusableMode) {
            draftEditText?.clearFocus()
            setWindowFocusable(false)
        }
    }

    fun hide() {
        val view = rootView ?: return
        runCatching { windowManager.removeViewImmediate(view) }
        rootView = null
        padView = null
        bubbleView = null
        isExpanded = false
        layoutParams = null
        statusBadgeView = null
        draftEditText = null
        charCountView = null
        sendButton = null
        historyChipContainer = null
        historyScrollView = null
        isFocusableMode = false
        manualOffsetY = 0
        OverlayServiceState.setOverlayVisible(false)
    }

    private fun buildOverlayView(): View {
        val pad = buildPadView()
        padView = pad

        val bubble = TextView(context).apply {
            text = "✎"
            contentDescription = "フロート入力を開く（長押しでこのキーボード表示中は出さない）"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTextColor(Color.WHITE)
            layoutParams = FrameLayout.LayoutParams(dp(52), dp(52))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2346D9"))
                setStroke(dp(1.5f), Color.parseColor("#FFFFFF"))
            }
            elevation = dp(8).toFloat()
            setOnClickListener { expand(focusDraft = true) }
            setOnLongClickListener {
                onUserDismissed()
                true
            }
            var downRawX = 0f
            var downRawY = 0f
            var startOffsetX = 0
            var startOffsetY = 0
            var dragging = false
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startOffsetX = bubbleOffsetX
                        startOffsetY = bubbleOffsetY
                        dragging = false
                        false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (!dragging &&
                            (kotlin.math.abs(dx) > dp(8) || kotlin.math.abs(dy) > dp(8))
                        ) {
                            dragging = true
                            view.cancelLongPress()
                        }
                        if (dragging) {
                            val screenWidth = context.resources.displayMetrics.widthPixels
                            // Gravity.END: x grows leftwards, y grows upwards.
                            bubbleOffsetX = (startOffsetX - dx.toInt())
                                .coerceIn(-dp(12), screenWidth - dp(64))
                            bubbleOffsetY = (startOffsetY - dy.toInt())
                                .coerceIn(-dp(240), dp(640))
                            updatePositionAboveIme(lastImeHeightPx)
                            true
                        } else {
                            false
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (dragging) {
                            overlayPrefs.edit()
                                .putInt("bubble_offset_x", bubbleOffsetX)
                                .putInt("bubble_offset_y", bubbleOffsetY)
                                .apply()
                            dragging = false
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
        }
        bubbleView = bubble

        return FrameLayout(context).apply {
            addView(pad)
            addView(bubble)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildPadView(): View {
        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val surfaceColor = if (isDark) Color.parseColor("#1A1F2C") else Color.parseColor("#FFFFFF")
        val inputBgColor = if (isDark) Color.parseColor("#252B3B") else Color.parseColor("#F1F3F9")
        val textColor = if (isDark) Color.parseColor("#EEF1F8") else Color.parseColor("#161925")
        val mutedTextColor = if (isDark) Color.parseColor("#A1ABC2") else Color.parseColor("#535B70")
        val borderColor = if (isDark) Color.parseColor("#4B5B8C") else Color.parseColor("#C5D0F6")
        val handleColor = if (isDark) Color.parseColor("#535D78") else Color.parseColor("#C9CFE0")
        val actionBgColor = if (isDark) Color.parseColor("#293042") else Color.parseColor("#EBEEF7")

        val outerWrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(6), dp(12), dp(8))
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(22).toFloat()
                setColor(surfaceColor)
                setStroke(dp(1.5f), borderColor)
            }
            elevation = dp(10).toFloat()
        }

        // 1. Drag handle bar (touch target >= 48dp wide)
        val dragZone = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(4), 0, dp(6))
            contentDescription = context.getString(R.string.overlay_drag_handle_cd)
        }
        val dragPill = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(4))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4).toFloat()
                setColor(handleColor)
            }
        }
        dragZone.addView(dragPill)

        var dragStartRawY = 0f
        var dragStartOffsetY = 0
        dragZone.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragStartRawY = event.rawY
                    dragStartOffsetY = manualOffsetY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaY = (dragStartRawY - event.rawY).toInt()
                    manualOffsetY = (dragStartOffsetY + deltaY).coerceIn(-dp(120), dp(360))
                    updatePositionAboveIme(lastImeHeightPx)
                    true
                }
                else -> false
            }
        }
        card.addView(dragZone)

        // 2. Header row: Target badge + Size button + Close button
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val badge = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        statusBadgeView = badge
        headerRow.addView(badge)

        val sizeBtn = createToolbarChipButton(
            label = "↕",
            contentDesc = context.getString(R.string.floating_expand_toggle),
            bgColor = actionBgColor,
            fgColor = mutedTextColor
        ) {
            onCycleSizeClicked()
        }
        headerRow.addView(sizeBtn)

        val closeBtn = createToolbarChipButton(
            label = "✕",
            contentDesc = context.getString(R.string.hide_floating_pad),
            bgColor = actionBgColor,
            fgColor = mutedTextColor
        ) {
            collapse()
        }
        headerRow.addView(closeBtn)
        card.addView(headerRow)

        // 3. Quick-reuse local history strip
        val scroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
            visibility = View.GONE
        }
        val chipsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        scroll.addView(chipsRow)
        historyScrollView = scroll
        historyChipContainer = chipsRow
        card.addView(scroll)

        // 4. Plain-text multiline EditText
        val editText = EditText(context).apply {
            hint = context.getString(R.string.overlay_tap_to_type_hint)
            setTextColor(textColor)
            setHintTextColor(mutedTextColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(inputBgColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                heightForPadSize(currentPadSize)
            ).apply {
                topMargin = dp(8)
            }
            setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_DOWN && !isFocusableMode) {
                    setWindowFocusable(true)
                    focusDraftInput()
                }
                false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    updateCharCount(s?.toString().orEmpty())
                }
            })
        }
        draftEditText = editText
        card.addView(editText)

        // 5. Footer row: Paste, Clear, Char count, Send CTA
        val footerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        }

        val pasteBtn = createToolbarChipButton(
            label = context.getString(R.string.floating_paste_action),
            contentDesc = context.getString(R.string.floating_paste_action),
            bgColor = actionBgColor,
            fgColor = textColor,
            startMargin = 0
        ) {
            val pasted = onPasteClicked()
            if (!pasted.isNullOrEmpty()) {
                val target = draftEditText ?: return@createToolbarChipButton
                val start = target.selectionStart.coerceAtLeast(0)
                val end = target.selectionEnd.coerceAtLeast(0)
                target.text.replace(minOf(start, end), maxOf(start, end), pasted)
            }
        }
        footerRow.addView(pasteBtn)

        val clearBtn = createToolbarChipButton(
            label = context.getString(R.string.floating_clear_action),
            contentDesc = context.getString(R.string.floating_clear_action),
            bgColor = actionBgColor,
            fgColor = mutedTextColor
        ) {
            draftEditText?.setText("")
        }
        footerRow.addView(clearBtn)

        val counter = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setTextColor(mutedTextColor)
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        charCountView = counter
        footerRow.addView(counter)

        val sendBtn = Button(context).apply {
            isAllCaps = false
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            minHeight = dp(48)
            minimumHeight = dp(48)
            setPadding(dp(18), dp(10), dp(18), dp(10))
            setOnClickListener {
                val text = draftEditText?.text?.toString().orEmpty()
                if (text.isNotBlank()) {
                    onSendClicked(text)
                }
            }
        }
        sendButton = sendBtn
        footerRow.addView(sendBtn)

        card.addView(footerRow)
        outerWrapper.addView(card)

        updateCharCount("")
        return outerWrapper
    }

    private fun createToolbarChipButton(
        label: String,
        contentDesc: String,
        bgColor: Int,
        fgColor: Int,
        startMargin: Int = dp(6),
        onClick: () -> Unit
    ): TextView {
        return TextView(context).apply {
            text = label
            contentDescription = contentDesc
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fgColor)
            minWidth = dp(48)
            minHeight = dp(48)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(bgColor)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = startMargin
            }
            setOnClickListener { onClick() }
        }
    }

    private fun applyTargetState(targetLabel: String?) {
        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val hasTarget = !targetLabel.isNullOrBlank()

        val badgeBg = when {
            hasTarget && isDark -> Color.parseColor("#1D338C")
            hasTarget -> Color.parseColor("#DFE6FF")
            isDark -> Color.parseColor("#7D2A15")
            else -> Color.parseColor("#FFE2DA")
        }
        val badgeFg = when {
            hasTarget && isDark -> Color.parseColor("#E0E7FF")
            hasTarget -> Color.parseColor("#0E206B")
            isDark -> Color.parseColor("#FFE2DA")
            else -> Color.parseColor("#5C1909")
        }
        val btnBg = if (hasTarget) Color.parseColor("#2346D9") else Color.parseColor("#E05336")

        statusBadgeView?.apply {
            text = if (hasTarget) {
                context.getString(R.string.overlay_detected_format, targetLabel)
            } else {
                context.getString(R.string.overlay_clipboard_mode)
            }
            setTextColor(badgeFg)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(50).toFloat()
                setColor(badgeBg)
            }
        }

        sendButton?.apply {
            text = if (hasTarget) {
                context.getString(R.string.overlay_send_button)
            } else {
                context.getString(R.string.overlay_copy_button)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(btnBg)
            }
        }
    }

    private fun applyPadSize(padSize: FloatingPadSize) {
        draftEditText?.let { edit ->
            val lp = edit.layoutParams
            lp.height = heightForPadSize(padSize)
            edit.layoutParams = lp
        }
    }

    private fun renderHistoryChips(history: List<SentHistoryEntity>) {
        val container = historyChipContainer ?: return
        val scroll = historyScrollView ?: return
        container.removeAllViews()

        if (history.isEmpty()) {
            scroll.visibility = View.GONE
            return
        }

        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val chipBg = if (isDark) Color.parseColor("#272E40") else Color.parseColor("#ECEFF7")
        val chipFg = if (isDark) Color.parseColor("#E8ECF6") else Color.parseColor("#1D2233")

        scroll.visibility = View.VISIBLE
        history.take(8).forEach { item ->
            val preview = item.content.replace("\n", " ").let {
                if (it.length > 22) "${it.take(22)}…" else it
            }
            val label = if (item.isPinned) "★ $preview" else preview
            val chip = TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(chipFg)
                maxLines = 1
                gravity = Gravity.CENTER_VERTICAL
                minHeight = dp(48)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(12).toFloat()
                    setColor(chipBg)
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginEnd = dp(8)
                }
                setOnClickListener {
                    if (!isFocusableMode) {
                        setWindowFocusable(true)
                    }
                    draftEditText?.apply {
                        setText(item.content)
                        setSelection(item.content.length)
                        requestFocus()
                    }
                }
            }
            container.addView(chip)
        }
    }

    private fun updateCharCount(text: String) {
        val count = text.length
        charCountView?.text = context.getString(R.string.floating_char_count, count)
        sendButton?.alpha = if (text.isBlank()) 0.5f else 1.0f
        bubbleView?.text = if (text.isBlank()) "✎" else "✎•"
    }

    private fun focusDraftInput() {
        val edit = draftEditText ?: return
        edit.post {
            edit.requestFocus()
            inputMethodManager.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun setWindowFocusable(focusable: Boolean) {
        val view = rootView ?: return
        val params = layoutParams ?: return
        isFocusableMode = focusable
        params.flags = buildWindowFlags(focusable)
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun updatePositionAboveIme(imeHeightPx: Int) {
        val view = rootView ?: return
        val params = layoutParams ?: return
        params.y = positionYAboveIme(imeHeightPx) +
            if (isExpanded) 0 else bubbleOffsetY
        if (!isExpanded) {
            params.x = dp(12) + bubbleOffsetX
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun createLayoutParams(
        imeHeightPx: Int,
        focusable: Boolean,
        expanded: Boolean
    ): WindowManager.LayoutParams {
        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        return WindowManager.LayoutParams(
            if (expanded) {
                WindowManager.LayoutParams.MATCH_PARENT
            } else {
                WindowManager.LayoutParams.WRAP_CONTENT
            },
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            buildWindowFlags(focusable),
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = if (expanded) {
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            } else {
                Gravity.BOTTOM or Gravity.END
            }
            x = if (expanded) 0 else dp(12) + bubbleOffsetX
            y = positionYAboveIme(imeHeightPx) + if (expanded) 0 else bubbleOffsetY
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        }
    }

    private fun buildWindowFlags(focusable: Boolean): Int {
        var flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        if (!focusable) {
            flags = flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        return flags
    }

    private fun heightForPadSize(size: FloatingPadSize): Int = when (size) {
        FloatingPadSize.COMPACT -> dp(68)
        FloatingPadSize.STANDARD -> dp(104)
        FloatingPadSize.TALL -> dp(156)
    }

    private fun dp(value: Int): Int = dp(value.toFloat())

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value,
        context.resources.displayMetrics
    ).toInt()
}
