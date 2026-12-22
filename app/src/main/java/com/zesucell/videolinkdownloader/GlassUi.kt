package com.zesucell.videolinkdownloader
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.Button
object GlassUi {
 fun surface(context: Context, radius: Int = 22, stronger: Boolean = false): GradientDrawable {
  val d=context.resources.displayMetrics.density
  return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
   if(stronger) intArrayOf(Color.argb(224,43,53,78),Color.argb(205,24,31,52))
   else intArrayOf(Color.argb(174,57,68,96),Color.argb(148,27,35,60))).apply {
   cornerRadius=radius*d
   setStroke((0.8f*d).toInt().coerceAtLeast(1),Color.argb(100,224,233,255))
  }
 }
 fun page(context: Context)=GradientDrawable(GradientDrawable.Orientation.TL_BR,
  intArrayOf(Color.rgb(13,19,38),Color.rgb(24,29,54),Color.rgb(12,18,35)))
 fun button(context: Context): GradientDrawable {
  val d=context.resources.displayMetrics.density
  return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
   intArrayOf(Color.argb(190,92,112,164),Color.argb(166,51,65,112))).apply {
   cornerRadius=15*d
   setStroke((0.8f*d).toInt().coerceAtLeast(1),Color.argb(125,220,230,255))
  }
 }
 fun field(context: Context): GradientDrawable {
  val d=context.resources.displayMetrics.density
  return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
   intArrayOf(Color.argb(150,17,25,46),Color.argb(180,12,19,37))).apply {
   cornerRadius=14*d
   setStroke((0.8f*d).toInt().coerceAtLeast(1),Color.argb(95,202,216,255))
  }
 }
 fun styleButton(button: Button, context: Context) {
  button.isAllCaps=false; button.setTextColor(Color.WHITE); button.background=this.button(context)
  button.elevation=3f*context.resources.displayMetrics.density
 }
}
