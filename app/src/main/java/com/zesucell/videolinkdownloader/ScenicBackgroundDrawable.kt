package com.zesucell.videolinkdownloader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Calm mountain-and-water backdrop for the glass UI.
 * Drawn locally so the home screen has no network dependency or large bitmap asset.
 */
class ScenicBackgroundDrawable(context: Context) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sky = Path()
    private val farRidge = Path()
    private val midRidge = Path()
    private val nearRidge = Path()
    private val shore = Path()

    private val scenic = android.graphics.BitmapFactory.decodeResource(context.resources, R.drawable.home_scenic)
    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return
        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val heroBottom = h * 0.285f
        paint.isFilterBitmap = true
        paint.shader = null
        paint.color = Color.WHITE
        canvas.drawRect(b, paint)
        if (!scenic.isRecycled) {
            val srcRatio = scenic.width.toFloat() / scenic.height.toFloat()
            val dstRatio = w / heroBottom
            val src = if (srcRatio > dstRatio) {
                val cropW = (scenic.height * dstRatio).toInt().coerceAtMost(scenic.width)
                android.graphics.Rect((scenic.width - cropW) / 2, 0, (scenic.width + cropW) / 2, scenic.height)
            } else {
                val cropH = (scenic.width / dstRatio).toInt().coerceAtMost(scenic.height)
                android.graphics.Rect(0, (scenic.height - cropH) / 2, scenic.width, (scenic.height + cropH) / 2)
            }
            canvas.drawBitmap(scenic, src, android.graphics.RectF(0f, 0f, w, heroBottom), paint)
        }
        paint.shader = LinearGradient(0f, heroBottom - 12f, 0f, heroBottom + h * 0.18f,
            intArrayOf(Color.argb(0, 222, 237, 250), Color.rgb(224, 236, 251), Color.rgb(231, 239, 252)),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, heroBottom - 12f, w, heroBottom + h * 0.18f, paint)
        paint.shader = LinearGradient(0f, heroBottom, 0f, h,
            intArrayOf(Color.rgb(225, 237, 251), Color.rgb(237, 242, 253), Color.rgb(229, 239, 252)),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, heroBottom, w, h, paint)
        paint.shader = null
        // Soft white veil under the content keeps glass panels legible like the reference.
        paint.color = Color.argb(22, 255, 255, 255)
        canvas.drawRect(0f, heroBottom, w, h, paint)
    }

    private fun fill(canvas: Canvas, path: Path, colors: IntArray) {
        paint.shader = LinearGradient(0f, 400f, 0f, 1450f, colors, null, Shader.TileMode.CLAMP)
        canvas.drawPath(path, paint)
        paint.shader = null
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Android API")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
