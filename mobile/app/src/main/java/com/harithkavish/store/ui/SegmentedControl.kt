package com.harithkavish.store.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.Gravity
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.harithkavish.store.R

/** Equal-width choices with a highlight that slides to the chosen one. It always fits: no side scrolling. */
class SegmentedControl @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : LinearLayout(context, attrs) {

    private val density = resources.displayMetrics.density
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.lookColor(R.attr.storeIsland) }
    private val thumb = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.lookColor(R.attr.storeChosen) }
    private var position = 0f
    private var animator: ValueAnimator? = null
    var selected = 0
        private set
    var onSelect: ((Int) -> Unit)? = null

    init {
        orientation = HORIZONTAL
        setWillNotDraw(false)
        val pad = (4 * density).toInt()
        setPadding(pad, pad, pad, pad)
    }

    fun setLabels(labels: List<String>) {
        if (childCount != labels.size) {
            removeAllViews()
            labels.indices.forEach { i ->
                addView(Segment(context).apply { setOnClickListener { onSelect?.invoke(i) } },
                    LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
            }
        }
        labels.forEachIndexed { i, label -> (getChildAt(i) as TextView).let { if (it.text.toString() != label) it.text = label } }
        paintLabels()
    }

    fun select(index: Int, animate: Boolean) {
        if (index == selected && animate) return
        selected = index
        paintLabels()
        animator?.cancel()
        if (!animate) {
            position = index.toFloat()
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(position, index.toFloat()).apply {
            duration = Motion.STANDARD
            interpolator = Motion.Spring(damping = 0.75f)
            addUpdateListener { position = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun paintLabels() {
        for (i in 0 until childCount) {
            val view = getChildAt(i) as TextView
            view.isSelected = i == selected
            view.setTextColor(context.lookColor(if (i == selected) R.attr.storeOnChosen else R.attr.storeTextMuted))
        }
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, track)
        if (childCount == 0) return
        val segment = (width - paddingLeft - paddingRight) / childCount.toFloat()
        val slot = if (layoutDirection == LAYOUT_DIRECTION_RTL) childCount - 1 - position else position
        val left = (paddingLeft + segment * slot).coerceIn(paddingLeft.toFloat(), width - paddingRight - segment)
        val inner = h - paddingTop - paddingBottom
        canvas.drawRoundRect(left, paddingTop.toFloat(), left + segment, h - paddingBottom, inner / 2, inner / 2, thumb)
    }

    private class Segment(context: Context) : androidx.appcompat.widget.AppCompatTextView(context) {
        init {
            gravity = Gravity.CENTER
            textSize = 14f
            maxLines = 1
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            isClickable = true
            isFocusable = true
        }

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = android.widget.RadioButton::class.java.name
            info.isCheckable = true
            info.isChecked = isSelected
        }
    }
}
