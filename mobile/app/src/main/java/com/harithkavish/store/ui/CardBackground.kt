package com.harithkavish.store.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.harithkavish.store.R

/** A card: dark, hairline-edged, with the app's own colour glowing in its corner as it opens. */
class CardBackground(context: Context) : Drawable() {

    private val density = context.resources.displayMetrics.density
    private val radius = 26 * density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.surface) }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
        color = context.getColor(R.color.hairline)
    }
    private val rect = RectF()

    var accent: Int = 0
        set(value) {
            if (field == value) return
            field = value
            // Fixed size, so the glow does not stretch while the card grows.
            glowPaint.shader = RadialGradient(
                44 * density, 44 * density, 300 * density,
                intArrayOf((value and 0xFFFFFF) or (0x5C shl 24), (value and 0xFFFFFF) or (0x1C shl 24), value and 0xFFFFFF),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
            )
            invalidateSelf()
        }

    /** 0 = closed, 1 = open. */
    var glow: Float = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidateSelf()
        }

    override fun draw(canvas: Canvas) {
        rect.set(bounds)
        canvas.drawRoundRect(rect, radius, radius, fill)
        if (glowPaint.shader != null) {
            glowPaint.alpha = ((0.25f + 0.75f * glow) * 255).toInt()
            canvas.drawRoundRect(rect, radius, radius, glowPaint)
        }
        rect.inset(density / 2, density / 2)
        canvas.drawRoundRect(rect, radius, radius, edge)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
