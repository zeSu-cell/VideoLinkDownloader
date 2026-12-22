package com.zesucell.videolinkdownloader

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val pickVideoRequest = 2001
    private var selectedVideo: Uri? = null
    private lateinit var root: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
    }

    private fun baseLayout(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(28, 36, 28, 28)
        setBackgroundColor(0xFFF7F8FC.toInt())
    }

    private fun addText(parent: LinearLayout, value: String, size: Float = 15f) {
        parent.addView(TextView(this).apply {
            text = value
            textSize = size
            setTextColor(0xFF172033.toInt())
            setPadding(0, 10, 0, 10)
        }, matchWidth())
    }

    private fun addButton(parent: LinearLayout, value: String, action: () -> Unit) {
        parent.addView(Button(this).apply {
            text = value
            setOnClickListener { action() }
        }, matchWidth())
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun showHome() {
        root = baseLayout()
        addText(root, "全能视频助手", 28f)
        addText(root, "音频处理 · 视频工具 · 本地优先 AI 模糊", 15f)
        addText(root, "功能入口", 19f)
        addButton(root, "B站音频提取（原功能迁移中）") {
            Toast.makeText(this, "正在迁移原 B站音频提取功能，当前版本尚未开放。", Toast.LENGTH_LONG).show()
        }
        addButton(root, "视频链接下载（开发中）") {
            Toast.makeText(this, "下载模块尚在开发；只支持平台允许访问的内容。", Toast.LENGTH_LONG).show()
        }
        addButton(root, "AI 视频去水印 / 模糊") { openVideoPicker() }
        addButton(root, "本地文件管理（开发中）") {
            Toast.makeText(this, "本地文件管理将在后续版本加入。", Toast.LENGTH_SHORT).show()
        }
        addText(root, "隐私说明：视频默认在手机本地处理。联网增强将采用单独确认流程；未经确认不会上传视频。", 13f)
        setContentView(root)
    }

    private fun openVideoPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "video/*"
        }
        startActivityForResult(intent, pickVideoRequest)
    }

    private fun showEditorIntro(uri: Uri) {
        root = baseLayout()
        addText(root, "AI 视频去水印", 25f)
        addText(root, "已选择视频：\n$uri", 13f)
        addText(root, "处理流程规划", 18f)
        addText(root, "1. 本地扫描视频帧，检测疑似文字或图形水印。\n2. 显示识别框，允许手动添加、移动、缩放或删除遮罩。\n3. 对选定区域应用高斯模糊或马赛克。\n4. 检查预览后导出到相册。", 15f)
        addText(root, "当前工程阶段：视频选择入口已建立；AI 模型、遮罩编辑器和视频渲染导出尚未实现，不能把此版本当作已完成的去水印工具。", 14f)
        addButton(root, "重新选择视频") { openVideoPicker() }
        addButton(root, "返回首页") { showHome() }
        setContentView(root)
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickVideoRequest && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            selectedVideo = uri
            showEditorIntro(uri)
        }
    }
}
