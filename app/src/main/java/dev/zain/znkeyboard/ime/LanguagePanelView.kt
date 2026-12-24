package dev.zain.znkeyboard.ime

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import dev.zain.znkeyboard.constants.ImeColors

/**
 * How a translation sounds and the languages it can go to, over the keys: the language beside 翻译
 * opens it. A language picks and closes; a style stays open, so both can be set at once.
 */
class LanguagePanelView(context: Context) : ViewGroup(context) {
    var onPick: ((Int) -> Unit)? = null
    var onStyle: ((Int) -> Unit)? = null

    private val styleTitle = TextView(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        textSize = 13f
        includeFontPadding = false
    }
    private var styleButtons: List<TextView> = emptyList()
    private var languageButtons: List<TextView> = emptyList()

    init {
        isClickable = true
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        addView(styleTitle)
    }

    /** Built each time it opens, which happens on a tap, not while typing. */
    fun show(languages: List<String>, selected: Int, styleTitle: String, styles: List<String>, selectedStyle: Int) {
        setBackgroundColor(ImeColors.BACKGROUND)
        removeAllViews()
        this.styleTitle.text = styleTitle
        this.styleTitle.setTextColor(ImeColors.SECONDARY_TEXT)
        addView(this.styleTitle)
        styleButtons = styles.mapIndexed { index, name ->
            button(name) {
                onStyle?.invoke(index)
                styleButtons.forEachIndexed { i, view -> mark(view, i == index) }
            }.also { mark(it, index == selectedStyle) }
        }
        languageButtons = languages.mapIndexed { index, name ->
            button(name) { onPick?.invoke(index) }.also { mark(it, index == selected) }
        }
        styleButtons.forEach(::addView)
        languageButtons.forEach(::addView)
        visibility = View.VISIBLE
    }

    fun hide() {
        visibility = View.GONE
    }

    private fun button(name: String, onClick: () -> Unit) = TextView(context).apply {
        text = name
        gravity = Gravity.CENTER
        includeFontPadding = false
        maxLines = 1
        setPadding(context.dp(4), 0, context.dp(4), 0)
        setAutoSizeTextTypeUniformWithConfiguration(10, 16, 1, TypedValue.COMPLEX_UNIT_SP)
        setOnClickListener { onClick() }
    }

    private fun mark(view: TextView, picked: Boolean) {
        val container = if (picked) ImeColors.ACTION else ImeColors.KEY
        val content = if (picked) ImeColors.ON_ACTION else ImeColors.TEXT
        view.background = ImePressFeedback.roundedBackground(context = context, containerColor = container, contentColor = content)
        view.setTextColor(content)
        view.typeface = Typeface.create(Typeface.DEFAULT, if (picked) 600 else 400, false)
        view.isSelected = picked
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val inset = context.dp(8)
        val gap = context.dp(6)
        val width = r - l
        // A phone on its side has the width for more, and little height for rows.
        val columns = if (width > context.dp(600)) 7 else 4
        val rows = (languageButtons.size + columns - 1) / columns
        val hasStyles = styleButtons.isNotEmpty()
        val sectionGap = if (hasStyles) context.dp(14) else 0
        val allRows = rows + if (hasStyles) 1 else 0
        if (allRows == 0) return
        val height = ((b - t - inset - context.dp(BOTTOM_DP) - sectionGap - (allRows - 1) * gap) / allRows).coerceIn(0, context.dp(48))
        var top = gap
        if (hasStyles) {
            val titleWidth = context.dp(STYLE_TITLE_DP)
            place(styleTitle, inset + context.dp(4), top, titleWidth - context.dp(4), height)
            val left = inset + titleWidth
            val cell = (width - inset - left - (styleButtons.size - 1) * gap) / styleButtons.size
            styleButtons.forEachIndexed { index, view -> place(view, left + index * (cell + gap), top, cell, height) }
            top += height + sectionGap
        } else {
            place(styleTitle, 0, 0, 0, 0)
        }
        val cell = (width - 2 * inset - (columns - 1) * gap) / columns
        languageButtons.forEachIndexed { index, view ->
            place(view, inset + index % columns * (cell + gap), top + index / columns * (height + gap), cell, height)
        }
    }

    private fun place(view: View, left: Int, top: Int, width: Int, height: Int) {
        view.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        view.layout(left, top, left + width, top + height)
    }

    companion object {
        private const val STYLE_TITLE_DP = 42
        /** Clear of the system's own buttons under the keyboard. */
        const val BOTTOM_DP = 28
    }
}
