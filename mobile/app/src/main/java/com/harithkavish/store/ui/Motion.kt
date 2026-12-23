package com.harithkavish.store.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.view.MotionEvent
import android.view.View
import android.view.animation.Interpolator
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The app's motion. Everything runs on platform animators, so "Remove animations" in the
 * phone's accessibility settings turns it all off without any code here.
 */
object Motion {
    const val QUICK = 200L
    const val STANDARD = 420L
    const val EXPRESSIVE = 560L

    /** Sizes and positions of large things: settles with almost no overshoot. */
    val settle: Interpolator = Spring(damping = 0.92f)
    /** Small things that should feel alive: overshoots a little, once. */
    val bouncy: Interpolator = Spring(damping = 0.6f)

    /** False when the user has turned animations off; endless ones must not run then. */
    val enabled: Boolean get() = ValueAnimator.areAnimatorsEnabled()

    /** A damped spring's path from 0 to 1, scaled so it has settled at the end. */
    class Spring(private val damping: Float, private val frequency: Float = 8f) : Interpolator {
        override fun getInterpolation(t: Float): Float {
            if (t <= 0f) return 0f
            if (t >= 1f) return 1f
            val decay = damping * frequency
            val wave = frequency * sqrt(1f - damping * damping)
            return 1f - exp(-decay * t) * (cos(wave * t) + decay / wave * sin(wave * t))
        }
    }
}

/** Makes a view sink slightly under the finger and spring back. [target] is what moves. */
@SuppressLint("ClickableViewAccessibility") // Only watches touches; clicks still go through performClick.
fun View.sinkOnPress(target: View = this, depth: Float = 0.95f) {
    setOnTouchListener { _, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (isEnabled) {
                target.animate().scaleX(depth).scaleY(depth).setDuration(120).setInterpolator(Motion.settle).start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                target.animate().scaleX(1f).scaleY(1f).setDuration(Motion.STANDARD).setInterpolator(Motion.bouncy).start()
        }
        false
    }
}
