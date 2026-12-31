package com.harithkavish.store.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import com.harithkavish.store.R
import kotlin.math.min

/** Whoever is signed in, as a circle: their picture, else their initial, else nothing in it. */
class AvatarView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs), BitmapSlot {

    private val density = resources.displayMetrics.density
    private val slotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.lookColor(R.attr.storeIsland) }
    private val picturePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = context.lookColor(R.attr.storeHairlineStrong)
    }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        color = context.lookColor(R.attr.storeText)
    }
    private val matrix = Matrix()
    private var picture: Bitmap? = null

    /** The first letter of their name; empty when nobody is signed in. */
    var initial: String = ""
        set(value) {
            field = value
            invalidate()
        }

    override fun setBitmap(next: Bitmap?, fadeIn: Boolean) {
        picture = next
        picturePaint.shader = next?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val radius = size / 2 - edgePaint.strokeWidth / 2
        canvas.drawCircle(cx, cy, radius, slotPaint)
        val shown = picture
        if (shown != null) {
            val scale = size / min(shown.width, shown.height)
            matrix.setScale(scale, scale)
            matrix.postTranslate(cx - shown.width * scale / 2, cy - shown.height * scale / 2)
            picturePaint.shader?.setLocalMatrix(matrix)
            canvas.drawCircle(cx, cy, radius, picturePaint)
        } else if (initial.isNotEmpty()) {
            letterPaint.textSize = size * 0.42f
            canvas.drawText(initial, cx, cy - (letterPaint.ascent() + letterPaint.descent()) / 2, letterPaint)
        }
        canvas.drawCircle(cx, cy, radius, edgePaint)
    }
}
