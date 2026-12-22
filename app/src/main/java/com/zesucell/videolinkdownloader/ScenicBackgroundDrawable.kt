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

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) {
            canvas.restoreToCount(save)
            return
        }
        canvas.scale(b.width() / 1000f, b.height() / 1800f)
        canvas.translate(-b.left.toFloat() * 1000f / b.width(), -b.top.toFloat() * 1800f / b.height())

        paint.shader = LinearGradient(0f, 0f, 0f, 1800f,
            intArrayOf(Color.rgb(185, 216, 239), Color.rgb(220, 232, 241), Color.rgb(232, 239, 244)),
            floatArrayOf(0f, .46f, 1f), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 1000f, 1800f, paint)
        paint.shader = RadialGradient(760f, 270f, 360f,
            intArrayOf(Color.argb(150, 255, 250, 222), Color.argb(0, 255, 250, 222)),
            null, Shader.TileMode.CLAMP)
        canvas.drawCircle(760f, 270f, 360f, paint)
        paint.shader = null
        paint.color = Color.argb(170, 255, 250, 225)
        canvas.drawCircle(760f, 270f, 68f, paint)

        farRidge.reset()
        farRidge.moveTo(0f, 720f); farRidge.lineTo(120f, 520f); farRidge.lineTo(235f, 670f)
        farRidge.lineTo(405f, 440f); farRidge.lineTo(610f, 690f); farRidge.lineTo(790f, 500f)
        farRidge.lineTo(1000f, 690f); farRidge.lineTo(1000f, 1080f); farRidge.lineTo(0f, 1080f); farRidge.close()
        fill(canvas, farRidge, intArrayOf(Color.rgb(143, 177, 194), Color.rgb(183, 204, 210)))

        midRidge.reset()
        midRidge.moveTo(0f, 850f); midRidge.lineTo(160f, 670f); midRidge.lineTo(300f, 820f)
        midRidge.lineTo(500f, 610f); midRidge.lineTo(690f, 850f); midRidge.lineTo(850f, 650f)
        midRidge.lineTo(1000f, 810f); midRidge.lineTo(1000f, 1180f); midRidge.lineTo(0f, 1180f); midRidge.close()
        fill(canvas, midRidge, intArrayOf(Color.rgb(105, 151, 157), Color.rgb(151, 183, 177)))

        nearRidge.reset()
        nearRidge.moveTo(0f, 1010f); nearRidge.lineTo(170f, 850f); nearRidge.lineTo(350f, 1030f)
        nearRidge.lineTo(560f, 820f); nearRidge.lineTo(760f, 1030f); nearRidge.lineTo(920f, 860f)
        nearRidge.lineTo(1000f, 940f); nearRidge.lineTo(1000f, 1800f); nearRidge.lineTo(0f, 1800f); nearRidge.close()
        fill(canvas, nearRidge, intArrayOf(Color.rgb(75, 125, 128), Color.rgb(131, 168, 158)))

        paint.shader = LinearGradient(0f, 1020f, 0f, 1800f,
            intArrayOf(Color.rgb(151, 193, 197), Color.rgb(192, 218, 218), Color.rgb(224, 234, 231)),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 1020f, 1000f, 1800f, paint)
        paint.shader = null

        // Soft horizontal reflections on the lake.
        for (i in 0..13) {
            val y = 1110f + i * 43f
            val alpha = (48 - i * 2).coerceAtLeast(10)
            paint.color = Color.argb(alpha, 255, 255, 255)
            paint.strokeWidth = if (i % 3 == 0) 4f else 2f
            val inset = (i * 17).toFloat()
            canvas.drawLine(inset, y, 1000f - inset * .6f, y, paint)
        }

        shore.reset()
        shore.moveTo(0f, 1330f); shore.cubicTo(180f, 1260f, 310f, 1390f, 500f, 1325f)
        shore.cubicTo(690f, 1250f, 830f, 1390f, 1000f, 1300f)
        shore.lineTo(1000f, 1800f); shore.lineTo(0f, 1800f); shore.close()
        fill(canvas, shore, intArrayOf(Color.argb(105, 63, 112, 105), Color.argb(24, 58, 100, 105)))

        // Atmospheric valley mist softens the illustrated ridgelines and adds depth.
        paint.shader = RadialGradient(300f, 790f, 330f,
            intArrayOf(Color.argb(72, 245, 250, 250), Color.argb(0, 245, 250, 250)),
            null, Shader.TileMode.CLAMP)
        canvas.drawOval(20f, 650f, 620f, 930f, paint)
        paint.shader = RadialGradient(760f, 900f, 380f,
            intArrayOf(Color.argb(58, 246, 251, 249), Color.argb(0, 246, 251, 249)),
            null, Shader.TileMode.CLAMP)
        canvas.drawOval(430f, 760f, 1080f, 1060f, paint)
        paint.shader = LinearGradient(0f, 960f, 0f, 1220f,
            intArrayOf(Color.argb(0, 248, 252, 250), Color.argb(42, 248, 252, 250), Color.argb(0, 248, 252, 250)),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 960f, 1000f, 1220f, paint)
        paint.shader = null

        // A soft reflected glow gives the lake a little more depth without competing with cards.
        paint.shader = RadialGradient(510f, 1430f, 620f,
            intArrayOf(Color.argb(38, 255, 255, 255), Color.argb(0, 255, 255, 255)),
            null, Shader.TileMode.CLAMP)
        canvas.drawOval(80f, 1190f, 940f, 1760f, paint)
        paint.shader = null

        // A very light veil keeps white glass cards and text readable.
        paint.shader = LinearGradient(0f, 0f, 0f, 1800f,
            intArrayOf(Color.argb(12, 255, 255, 255), Color.argb(38, 255, 255, 255), Color.argb(72, 255, 255, 255)),
            null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, 1000f, 1800f, paint)
        paint.shader = null
        canvas.restoreToCount(save)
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
