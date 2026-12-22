package com.zesucell.videolinkdownloader

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class DiagnosticActivity : Activity() {
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun label(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun button(value: String, action: () -> Unit) = Button(this).apply {
        text = value
        isAllCaps = false
        setOnClickListener { action() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val muted = Color.rgb(91, 105, 128)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.page(this@DiagnosticActivity)
            setPadding(dp(20), dp(26), dp(20), dp(22))
        }
        root.addView(label("诊断与反馈", 25f, Color.rgb(35, 45, 63), true))
        root.addView(label("自动记录识别、下载和处理过程中的错误，帮助定位问题。", 13f, muted).apply {
            setPadding(0, dp(8), 0, dp(14))
        })
        val info = label("", 13f, Color.rgb(45, 57, 78)).apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.argb(155, 255, 255, 255))
                setStroke(dp(1), Color.argb(180, 255, 255, 255))
            }
        }
        fun refresh() {
            info.text = "当前已记录 ${Diagnostics.eventCount(this)} 条事件。\n\n报告包含：错误阶段、时间、错误代码/简要原因、Android 版本和设备型号。\n\n不会自动上传，也不会主动收集 Cookie、密码或完整链接参数。"
        }
        refresh()
        root.addView(info, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
        root.addView(button("导出 / 分享诊断报告") { Diagnostics.share(this) }, LinearLayout.LayoutParams(-1, dp(50)).apply { bottomMargin = dp(9) })
        root.addView(button("清空诊断记录") {
            android.app.AlertDialog.Builder(this)
                .setTitle("清空诊断记录？")
                .setMessage("清空后无法恢复。")
                .setNegativeButton("取消", null)
                .setPositiveButton("清空") { _, _ -> Diagnostics.clear(this); refresh(); Toast.makeText(this, "诊断记录已清空", Toast.LENGTH_SHORT).show() }
                .show()
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(9) })
        root.addView(button("返回") { finish() }, LinearLayout.LayoutParams(-1, dp(48)))
        root.addView(label("建议：遇到下载失败时，先返回此页面导出报告，再通过聊天发送给开发人员。分享前可以先检查报告内容。", 12f, muted).apply {
            setPadding(dp(2), dp(16), dp(2), 0)
        })
        val scroll = ScrollView(this).apply { isFillViewport = true; addView(root) }
        setContentView(scroll)
    }
}
