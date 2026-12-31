package com.harithkavish.store.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import com.harithkavish.store.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * An app's icon. While the app installs, the icon shrinks into a rippling ring that fills
 * with the download, then springs back to full size when it is done.
 */
class AppIconView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs), BitmapSlot {

    sealed interface Ring {
        data object None : Ring
        /** Under way, with no amount to show: a short arc going round. */
        data object Busy : Ring
        data class Amount(val fraction: Float) : Ring
    }

    private val density = resources.displayMetrics.density
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val slotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.lookColor(R.attr.storeSurfaceRaised) }
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = context.lookColor(R.attr.storeHairline)
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        color = context.lookColor(R.attr.storeSurfaceHigh)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = context.lookColor(R.attr.storeUpdate)
    }
    private val box = RectF()
    private val path = Path()
    private val matrix = Matrix()

    private var bitmap: Bitmap? = null
    private var iconAlpha = 1f
    private var ring: Ring = Ring.None
    /** The last ring there was, which is what fades out once the install ends. */
    private var drawnRing: Ring = Ring.None
    /** 0 = full-size icon, 1 = shrunk inside the ring. */
    private var ringIn = 0f
    private var shownFraction = 0f
    private var turn = 0f

    private var ringAnimator: ValueAnimator? = null
    private var fractionAnimator: ValueAnimator? = null
    private var fadeAnimator: ValueAnimator? = null
    private var turnAnimator: ValueAnimator? = null

    override fun setBitmap(next: Bitmap?, fadeIn: Boolean) {
        if (next === bitmap) return
        bitmap = next
        iconPaint.shader = next?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        fadeAnimator?.cancel()
        iconAlpha = 1f
        if (next != null && fadeIn) {
            fadeAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = Motion.STANDARD
                addUpdateListener { iconAlpha = it.animatedValue as Float; invalidate() }
                start()
            }
        }
        invalidate()
    }

    fun setRing(next: Ring, animate: Boolean) {
        val was = ring
        if (was == next) return
        ring = next
        if (next != Ring.None) drawnRing = next

        if (next is Ring.Amount) {
            fractionAnimator?.cancel()
            if (animate && was is Ring.Amount) {
                fractionAnimator = ValueAnimator.ofFloat(shownFraction, next.fraction).apply {
                    duration = 260
                    interpolator = LinearInterpolator()
                    addUpdateListener { shownFraction = it.animatedValue as Float; invalidate() }
                    start()
                }
            } else {
                shownFraction = next.fraction
            }
        }

        val target = if (next == Ring.None) 0f else 1f
        if ((was == Ring.None) != (next == Ring.None)) {
            ringAnimator?.cancel()
            if (animate) {
                ringAnimator = ValueAnimator.ofFloat(ringIn, target).apply {
                    duration = Motion.EXPRESSIVE
                    interpolator = Motion.bouncy
                    addUpdateListener { ringIn = it.animatedValue as Float; invalidate() }
                    start()
                }
            } else {
                ringIn = target
            }
        }
        updateTurning()
        invalidate()
    }

    /** The ring only turns while there is one to see. */
    private fun updateTurning() {
        val wanted = ring != Ring.None && isAttachedToWindow && Motion.enabled
        if (wanted && turnAnimator == null) {
            turnAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1600
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener { turn = it.animatedValue as Float; invalidate() }
                start()
            }
        } else if (!wanted) {
            turnAnimator?.cancel()
            turnAnimator = null
        }
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f

        val side = size * (1f - 0.38f * ringIn)
        box.set(cx - side / 2, cy - side / 2, cx + side / 2, cy + side / 2)
        val corner = side * 0.26f
        canvas.drawRoundRect(box, corner, corner, slotPaint)
        bitmap?.let {
            val scale = side / min(it.width, it.height)
            matrix.setScale(scale, scale)
            matrix.postTranslate(cx - it.width * scale / 2, cy - it.height * scale / 2)
            iconPaint.shader?.setLocalMatrix(matrix)
            iconPaint.alpha = (iconAlpha * 255).toInt()
            canvas.drawRoundRect(box, corner, corner, iconPaint)
        }
        // Several of the icons are black: this edge keeps their shape on the dark card.
        canvas.drawRoundRect(box, corner, corner, edgePaint)

        val visible = ringIn.coerceIn(0f, 1f)
        if (visible > 0.01f) {
            val radius = size / 2 - WAVE_HEIGHT * density - ringPaint.strokeWidth / 2
            trackPaint.alpha = (visible * 255).toInt()
            ringPaint.alpha = (visible * 255).toInt()
            canvas.drawCircle(cx, cy, radius, trackPaint)
            when (drawnRing) {
                is Ring.Amount -> if (shownFraction > 0f) drawWave(canvas, cx, cy, radius, 0f, shownFraction)
                else -> drawWave(canvas, cx, cy, radius, turn, 0.28f)
            }
        }
    }

    /** An arc of [fraction] of the circle from [start], rippling as [turn] moves. */
    private fun drawWave(canvas: Canvas, cx: Float, cy: Float, radius: Float, start: Float, fraction: Float) {
        // The ripple flattens out as the ring closes, so the finished ring is a clean circle.
        val height = WAVE_HEIGHT * density * (1f - ((fraction - 0.9f) / 0.1f).coerceIn(0f, 1f))
        val steps = (180 * fraction).toInt().coerceAtLeast(2)
        path.rewind()
        for (i in 0..steps) {
            val angle = (start + fraction * i / steps) * 2 * PI - PI / 2
            val r = radius + height * sin(angle * WAVES - turn * 2 * PI).toFloat()
            val x = cx + r * cos(angle).toFloat()
            val y = cy + r * sin(angle).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        canvas.drawPath(path, ringPaint)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateTurning()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        updateTurning()
        ringAnimator?.end()
        fractionAnimator?.end()
        fadeAnimator?.end()
    }

    private companion object {
        const val WAVES = 11
        const val WAVE_HEIGHT = 1.3f
    }
}
