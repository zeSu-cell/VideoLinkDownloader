package com.zesucell.videolinkdownloader

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.URLUtil
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val pickVideoRequest = 2001
    private lateinit var linkInput: EditText
    private lateinit var statusText: TextView
    private val bg = Color.rgb(10, 13, 28)
    private val panel = Color.rgb(23, 28, 52)
    private val muted = Color.rgb(160, 170, 198)
    private val white = Color.rgb(245, 247, 255)
    private val accent = Color.rgb(130, 105, 255)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int = 20): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun text(value: String, size: Float, color: Int = white, bold: Boolean = false): TextView =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
            includeFontPadding = true
        }

    private fun params(width: Int = ViewGroup.LayoutParams.MATCH_PARENT, height: Int = ViewGroup.LayoutParams.WRAP_CONTENT) =
        LinearLayout.LayoutParams(width, height)

    private fun showHome() {
        val scroll = ScrollView(this).apply { setBackgroundColor(bg); isFillViewport = true }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(28), dp(22), dp(28))
        }
        scroll.addView(root)

        root.addView(text("VIDEO STUDIO  ✦", 12f, Color.rgb(164, 151, 255), true), params())
        root.addView(text("全能视频助手", 30f, white, true).apply { setPadding(0, dp(8), 0, dp(4)) }, params())
        root.addView(text("下载 · 音频 · AI 视频处理", 14f, muted), params())
        root.addView(space(22), params(height = dp(22)))

        val inputPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(panel, 22)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        inputPanel.addView(text("粘贴视频直链", 17f, white, true), params())
        inputPanel.addView(text("支持可直接访问的视频文件链接；平台分享页不保证通用解析。", 12f, muted).apply {
            setPadding(0, dp(5), 0, dp(12))
        }, params())
        linkInput = EditText(this).apply {
            hint = "https://example.com/video.mp4"
            textSize = 13f
            setSingleLine(true)
            setTextColor(white)
            setHintTextColor(muted)
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = rounded(Color.rgb(34, 40, 69), 14)
        }
        inputPanel.addView(linkInput, params())
        val download = actionButton("开始下载  ↓")
        download.setOnClickListener { startDirectDownload() }
        inputPanel.addView(download, params().apply { topMargin = dp(12) })
        root.addView(inputPanel, params())
        root.addView(space(22), params(height = dp(22)))
        root.addView(text("核心功能", 19f, white, true), params())
        root.addView(text("选择你要使用的工具", 12f, muted).apply { setPadding(0, dp(4), 0, dp(12)) }, params())

        data class Feature(val icon: String, val title: String, val description: String, val action: () -> Unit)
        val cards = listOf(
            Feature("⬇", "视频下载", "下载可直接访问的视频文件") { startDirectDownload() },
            Feature("✧", "AI 去水印", "本地优先 · 自动识别与手动选区") { openVideoPicker() },
            Feature("♫", "B站音频提取", "识别公开视频 · 提取可用音轨") {
                startActivity(Intent(this, BiliAudioActivity::class.java))
            },
            Feature("▣", "本地文件", "打开手机中的视频和音频") { openLocalFiles() }
        )
        cards.forEach { item ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = rounded(panel, 18)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true
                isFocusable = true
                setOnClickListener { item.action() }
            }
            card.addView(text(item.icon, 24f, Color.rgb(169, 151, 255), true), params())
            card.addView(text(item.title, 16f, white, true).apply { setPadding(0, dp(5), 0, dp(3)) }, params())
            card.addView(text(item.description, 12f, muted), params())
            root.addView(card, params().apply { bottomMargin = dp(10) })
        }

        statusText = text("准备就绪。视频默认在本地处理；联网增强前会单独征求确认。", 12f, muted)
        statusText.setPadding(dp(2), dp(12), dp(2), dp(8))
        root.addView(statusText, params())
        root.addView(text("首页        任务        我的", 13f, muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(18), 0, dp(8))
        }, params())
        setContentView(scroll)
    }

    private fun space(height: Int): View = View(this).apply { layoutParams = params(height = height) }

    private fun actionButton(label: String) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(Color.WHITE)
        background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.rgb(91, 89, 235), Color.rgb(153, 89, 235))
        ).apply { cornerRadius = dp(14).toFloat() }
    }

    private fun startDirectDownload() {
        val raw = linkInput.text.toString().trim()
        val uri = try { Uri.parse(raw) } catch (_: Exception) { null }
        if (uri == null || uri.scheme !in listOf("http", "https") || uri.host.isNullOrBlank()) {
            linkInput.error = "请输入有效的 http/https 视频直链"
            return
        }
        try {
            val request = DownloadManager.Request(uri)
                .setTitle(URLUtil.guessFileName(raw, null, "video/mp4"))
                .setDescription("全能视频助手下载任务")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, "VideoStudio/" + URLUtil.guessFileName(raw, null, "video.mp4"))
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            manager.enqueue(request)
            hideKeyboard()
            Toast.makeText(this, "下载任务已加入系统下载队列", Toast.LENGTH_LONG).show()
            statusText.text = "已提交下载。若链接返回的是网页而非视频文件，下载结果可能无法播放。"
        } catch (e: Exception) {
            Toast.makeText(this, "无法创建下载任务：${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(linkInput.windowToken, 0)
    }

    private fun openVideoPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
        }
        startActivityForResult(intent, pickVideoRequest)
    }

    private fun openLocalFiles() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivity(intent)
    }

    private fun showEditorIntro(uri: Uri) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(30), dp(22), dp(22))
            setBackgroundColor(bg)
        }
        root.addView(text("AI 视频去水印", 26f, white, true), params())
        root.addView(text("已选择本地视频", 14f, muted).apply { setPadding(0, dp(8), 0, dp(16)) }, params())
        root.addView(text(uri.toString(), 12f, muted), params())
        root.addView(text(
            "目标流程：本地扫描疑似水印 → 自动标记 → 手动移动/缩放/增删遮罩 → 调整高斯模糊或马赛克 → 预览并导出。",
            14f, white
        ).apply { setPadding(0, dp(20), 0, dp(12)) }, params())
        root.addView(text(
            "说明：当前工程尚未集成真正的 AI 检测模型和视频逐帧渲染引擎。现在不会伪称已完成去水印，也不会在未经确认时上传视频。",
            13f, Color.rgb(255, 190, 120)
        ), params())
        root.addView(actionButton("重新选择视频").apply { setOnClickListener { openVideoPicker() } },
            params().apply { topMargin = dp(20) })
        root.addView(actionButton("返回首页").apply { setOnClickListener { showHome() } },
            params().apply { topMargin = dp(10) })
        setContentView(root)
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickVideoRequest && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            showEditorIntro(uri)
        }
    }
}
