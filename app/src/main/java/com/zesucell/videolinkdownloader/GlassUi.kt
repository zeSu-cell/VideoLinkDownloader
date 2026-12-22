package com.zesucell.videolinkdownloader

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.Button

/**
 * Light iOS-inspired translucent glass surfaces.
 * Uses alpha-composited white layers and subtle cool borders; Android view backgrounds
 * do not provide true live backdrop blur by themselves.
 */
object GlassUi {
    fun surface(context: Context, radius: Int = 22, stronger: Boolean = false): GradientDrawable {
        val d = context.resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (stronger) intArrayOf(Color.argb(222, 255, 255, 255), Color.argb(194, 246, 249, 255))
            else intArrayOf(Color.argb(176, 255, 255, 255), Color.argb(132, 248, 250, 255))
        ).apply {
            cornerRadius = radius * d
            setStroke((0.8f * d).toInt().coerceAtLeast(1), Color.argb(170, 255, 255, 255))
        }
    }

    fun page(context: Context) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR,
        intArrayOf(Color.rgb(239, 244, 252), Color.rgb(229, 237, 249), Color.rgb(246, 248, 253))
    )

    fun button(context: Context): GradientDrawable {
        val d = context.resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(224, 255, 255, 255), Color.argb(188, 235, 242, 255))
        ).apply {
            cornerRadius = 16 * d
            setStroke((0.8f * d).toInt().coerceAtLeast(1), Color.argb(190, 255, 255, 255))
        }
    }

    fun field(context: Context): GradientDrawable {
        val d = context.resources.displayMetrics.density
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(204, 255, 255, 255), Color.argb(160, 248, 250, 255))
        ).apply {
            cornerRadius = 15 * d
            setStroke((0.8f * d).toInt().coerceAtLeast(1), Color.argb(150, 185, 198, 220))
        }
    }

    fun styleButton(button: Button, context: Context) {
        button.isAllCaps = false
        button.setTextColor(Color.rgb(39, 49, 69))
        button.background = this.button(context)
        button.elevation = 3f * context.resources.displayMetrics.density
    }
}
