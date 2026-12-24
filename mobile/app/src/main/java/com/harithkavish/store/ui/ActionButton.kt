package com.harithkavish.store.ui

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.LinearInterpolator
import android.widget.Button
import com.harithkavish.store.R
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The one button of an app or of "Update all". It is a single view that changes in place: the
 * colours blend, the words slide, and a download fills it from the left. It never changes
 * width and is never swapped for another view, so nothing blinks while a percentage climbs.
 */
class ActionButton @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    /** What the button shows. [progress] (0..1) fills it; null means no fill. */
    data class Look(
        val text: String,
        val tone: Tone,
        val enabled: Boolean,
        val progress: Float? = null
    )

    enum class Tone(val fill: Int, val text: Int) {
        /** Install: the light pill. */
        GET(R.attr.storeAccent, R.attr.storeOnAccent),
        /** Update or confirm: the one thing on the screen asking to be pressed. */
        UPDATE(R.attr.storeUpdate, R.attr.storeOnUpdate),
        /** Open: quiet, since the app is already there. */
        OPEN(R.attr.storeSurfaceHigh, R.attr.storeText),
        /** Something is under way. */
        BUSY(R.attr.storeUpdateContainer, R.attr.storeOnUpdateContainer),
        /** Nothing to press. */
        NONE(R.attr.storeSurfaceRaised, R.attr.storeTextFaint)
    }

    private val density = resources.displayMetrics.density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 14f, resources.displayMetrics)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        // Digits of equal width, so "41%" to "42%" does not shiver.
        fontFeatureSettings = "tnum"
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val progressPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private val clip = Path()
    private val colors = ArgbEvaluator()

    var look: Look? = null
        private set
    private var previousText = ""
    private var fillColor = 0
    private var textColor = 0
    /** 1 once the current words are fully in place. */
    private var textIn = 1f
    private var shownProgress = 0f
    private var lookAnimator: ValueAnimator? = null
    private var progressAnimator: ValueAnimator? = null

    /** Wide enough for every word it can show, so it keeps one width. */
    private val reservedWidth: Float = listOf(
        R.string.action_get, R.string.action_update, R.string.action_open, R.string.action_soon,
        R.string.action_waiting, R.string.action_installing, R.string.action_confirm, R.string.action_stop, R.string.action_current, R.string.update_all
    ).maxOf { textPaint.measureText(context.getString(it)) }

    init {
        isFocusable = true
        val mask = GradientDrawable().apply { cornerRadius = 999 * density; setColor(-1) }
        foreground = RippleDrawable(ColorStateList.valueOf(context.lookColor(R.attr.storeRipple)), null, mask)
        sinkOnPress(depth = 0.93f)
    }

    fun show(next: Look, animate: Boolean) {
        val was = look
        if (was == next) return
        look = next
        isEnabled = next.enabled
        contentDescription = next.text
        val toFill = context.lookColor(next.tone.fill)
        val toText = context.lookColor(next.tone.text)

        if (was == null || !animate) {
            lookAnimator?.cancel()
            progressAnimator?.cancel()
            fillColor = toFill
            textColor = toText
            textIn = 1f
            shownProgress = next.progress ?: 0f
            invalidate()
            return
        }

        showProgress(was.progress, next.progress)

        // A percentage counting up only changes its digits; new words slide in.
        val counting = was.text.endsWith('%') && next.text.endsWith('%')
        if (was.tone != next.tone || (was.text != next.text && !counting)) {
            lookAnimator?.cancel()
            val fromFill = fillColor
            val fromText = textColor
            val slide = was.text != next.text
            if (slide) previousText = was.text
            lookAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Motion.STANDARD
                interpolator = Motion.settle
                addUpdateListener {
                    val f = (it.animatedValue as Float).coerceIn(0f, 1f)
                    fillColor = colors.evaluate(f, fromFill, toFill) as Int
                    textColor = colors.evaluate(f, fromText, toText) as Int
                    textIn = if (slide) f else 1f
                    if (f == 1f && look?.progress == null) shownProgress = 0f
                    invalidate()
                }
                start()
            }
        }
        invalidate()
    }

    /** Glides to each new value, so the fill moves steadily between network reports. */
    private fun showProgress(was: Float?, next: Float?) {
        if (was == next) return
        progressAnimator?.cancel()
        if (next == null) return // The fill fades out with the old words; see onDraw.
        if (was == null) shownProgress = 0f
        progressAnimator = ValueAnimator.ofFloat(shownProgress, next).apply {
            duration = 260
            interpolator = LinearInterpolator()
            addUpdateListener { shownProgress = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = max(96 * density, reservedWidth + 32 * density).roundToInt()
        val height = max(40 * density, textPaint.fontSpacing + 18 * density).roundToInt()
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val look = look ?: return
        bounds.set(0f, 0f, width.toFloat(), height.toFloat())
        val radius = height / 2f
        fillPaint.color = fillColor
        canvas.drawRoundRect(bounds, radius, radius, fillPaint)

        if (shownProgress > 0f && (look.progress != null || textIn < 1f)) {
            progressPaint.color = context.lookColor(R.attr.storeUpdateProgress)
            if (look.progress == null) progressPaint.alpha = (progressPaint.alpha * (1f - textIn)).roundToInt()
            canvas.save()
            clip.rewind()
            clip.addRoundRect(bounds, radius, radius, Path.Direction.CW)
            canvas.clipPath(clip)
            // Rounded leading edge; starts off the left side so it slides in rather than pops.
            val edge = width * shownProgress
            canvas.drawRoundRect(edge - width - radius, 0f, edge, height.toFloat(), radius, radius, progressPaint)
            canvas.restore()
        }

        val baseline = height / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
        val travel = height * 0.35f
        if (textIn < 1f) drawText(canvas, previousText, baseline - travel * textIn, 1f - textIn * 2f)
        drawText(canvas, look.text, baseline + travel * (1f - textIn), if (textIn < 1f) textIn * 2f - 1f else 1f)
    }

    private fun drawText(canvas: Canvas, text: String, y: Float, alpha: Float) {
        if (alpha <= 0f) return
        textPaint.color = textColor
        textPaint.alpha = (alpha.coerceAtMost(1f) * 255).roundToInt()
        canvas.drawText(text, width / 2f, y, textPaint)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        // Land on the final look: a cancelled animation would leave it half blended.
        lookAnimator?.end()
        progressAnimator?.end()
    }
}
