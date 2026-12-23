package com.harithkavish.store.ui

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.FrameLayout
import kotlin.math.roundToInt

/**
 * Opens and closes its one child in place. The child is always laid out at its full height
 * and only the visible part of it changes, so text never re-wraps while it moves.
 */
class ExpandLayout @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : FrameLayout(context, attrs) {

    var isExpanded = false
        private set
    private var fraction = 0f
    private var animator: ValueAnimator? = null
    /** Called with 0..1 as it opens, for anything that moves along with it. */
    var onFraction: ((Float) -> Unit)? = null

    init {
        clipChildren = true
        clipToPadding = true
        visibility = View.GONE
    }

    fun setExpanded(expanded: Boolean, animate: Boolean) {
        if (animate && expanded == isExpanded) return
        isExpanded = expanded
        val target = if (expanded) 1f else 0f
        animator?.cancel()
        if (!animate) {
            apply(target)
            return
        }
        animator = ValueAnimator.ofFloat(fraction, target).apply {
            duration = Motion.STANDARD
            interpolator = Motion.settle
            addUpdateListener { apply((it.animatedValue as Float).coerceIn(0f, 1f)) }
            start()
        }
    }

    private fun apply(value: Float) {
        fraction = value
        // GONE when closed, so TalkBack and the keyboard skip what cannot be seen.
        visibility = if (value > 0f) View.VISIBLE else View.GONE
        getChildAt(0)?.let {
            it.alpha = ((value - 0.25f) / 0.75f).coerceIn(0f, 1f)
            it.translationY = (1f - value) * -12 * resources.displayMetrics.density
        }
        onFraction?.invoke(value)
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(measuredWidth, (measuredHeight * fraction).roundToInt())
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        animator?.end()
    }
}
