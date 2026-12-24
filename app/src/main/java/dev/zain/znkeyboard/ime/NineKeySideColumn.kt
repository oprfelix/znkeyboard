package dev.zain.znkeyboard.ime

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.zain.znkeyboard.constants.ImeColors
import dev.zain.znkeyboard.constants.ImeDimensions

/**
 * The tall key left of the 9-key letters, as on iOS: every spelling the digits could be while
 * composing, marks otherwise. It scrolls, and half a row at the bottom shows that there is more.
 * Rows are pooled, so typing does not allocate.
 */
class NineKeySideColumn(context: Context) : ScrollView(context) {
    var onPick: ((Int) -> Unit)? = null
    var hapticsEnabled = true

    private val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val labels = ArrayList<TextView>()
    private var shown: List<String> = emptyList()
    private var rowHeight = 0

    init {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        clipToOutline = true
        importantForAutofill = IMPORTANT_FOR_AUTOFILL_NO
        background = GradientDrawable().apply {
            cornerRadius = context.dp(ImeDimensions.KEY_RADIUS_DP.toFloat())
            setColor(ImeColors.KEY)
        }
        addView(rows, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun show(items: List<String>) {
        if (items == shown) return
        shown = items
        while (labels.size < items.size) addLabel()
        labels.forEachIndexed { index, label ->
            if (index < items.size) {
                label.text = items[index]
                label.visibility = View.VISIBLE
            } else {
                label.visibility = View.GONE
            }
        }
        scrollTo(0, 0)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val height = (MeasureSpec.getSize(heightMeasureSpec) / ImeDimensions.NINE_KEY_SIDE_ROWS_SHOWN).toInt()
        if (height != rowHeight) {
            rowHeight = height
            for (label in labels) label.layoutParams = label.layoutParams.apply { this.height = rowHeight }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun addLabel() {
        val index = labels.size
        val label = TextView(context).apply {
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            setTextColor(ImeColors.TEXT)
            setAutoSizeTextTypeUniformWithConfiguration(11, ImeDimensions.NINE_KEY_SIDE_TEXT_SIZE_SP, 1, TypedValue.COMPLEX_UNIT_SP)
            background = ImePressFeedback.roundedBackground(
                context = context,
                containerColor = ImeColors.KEY,
                contentColor = ImeColors.TEXT,
            )
            setOnClickListener {
                if (hapticsEnabled) performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onPick?.invoke(index)
            }
        }
        labels += label
        rows.addView(label, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, rowHeight))
    }

    companion object {
        val MARKS = listOf("，", "。", "？", "！", "、", "：", "；", "…")
    }
}
