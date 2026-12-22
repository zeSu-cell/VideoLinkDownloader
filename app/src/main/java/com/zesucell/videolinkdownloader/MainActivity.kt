package com.zesucell.videolinkdownloader

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.ClipData
import android.content.ClipboardManager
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
    private val pickLocalRequest = 2003
    private val storagePermissionRequest = 2002
    private var pendingDownloadUrl: String? = null
    private lateinit var linkInput: EditText
    private lateinit var statusText: TextView
    private val bg = Color.rgb(239, 244, 252)
    private val panel = Color.rgb(255, 255, 255)
    private val muted = Color.rgb(105, 117, 138)
    private val white = Color.rgb(35, 45, 63)
    private val accent = Color.rgb(103, 123, 190)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showHome()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int = 20): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.argb(190,255,255,255),Color.argb(142,246,249,255))).apply { cornerRadius=dp(radius).toFloat(); setStroke(dp(1),Color.argb(175,255,255,255)) }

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
        val scroll = ScrollView(this).apply { background = GlassUi.page(this@MainActivity); isFillViewport = true }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(28))
        }
        scroll.addView(root)

        root.addView(text("把视频，轻松保存下来", 27f, white, true).apply { setPadding(0, dp(8), 0, dp(4)) }, params())
        root.addView(text("下载 · 去水印 · 画质增强", 14f, muted), params())
        root.addView(space(18), params(height = dp(18)))

        val inputPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(panel, 22)
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        inputPanel.addView(text("粘贴视频链接", 18f, white, true), params())
        inputPanel.addView(text("支持整段分享文案和短链接；先识别作品，再验证真实视频流。", 12f, muted).apply {
            setPadding(0, dp(5), 0, dp(12))
        }, params())
        linkInput = EditText(this).apply {
            hint = "粘贴抖音分享内容或视频链接"
            textSize = 13f
            setSingleLine(false)
            minLines = 2
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(white)
            setHintTextColor(muted)
            setPadding(dp(13), dp(13), dp(13), dp(13))
            background = GlassUi.field(this@MainActivity)
        }
        inputPanel.addView(linkInput, params())
        inputPanel.addView(actionButton("从剪贴板粘贴").apply {
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                val clip = clipboard.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    linkInput.setText(clip.getItemAt(0).coerceToText(this@MainActivity).toString())
                } else {
                    Toast.makeText(this@MainActivity, "剪贴板没有可粘贴内容", Toast.LENGTH_SHORT).show()
                }
            }
        }, params().apply { topMargin = dp(8) })
        val download = actionButton("识别并下载视频  ↓")
        download.setOnClickListener { startDirectDownload() }
        inputPanel.addView(download, params().apply { topMargin = dp(12) })
        root.addView(inputPanel, params())
        root.addView(space(22), params(height = dp(22)))
        root.addView(text("核心功能", 19f, white, true), params())
        root.addView(text("选择你要使用的工具", 12f, muted).apply { setPadding(0, dp(4), 0, dp(12)) }, params())

        data class Feature(val icon: String, val title: String, val description: String, val action: () -> Unit)
        val cards = listOf(
            Feature("⬇", "视频下载", "下载可直接访问的视频文件") { startDirectDownload() },
            Feature("✦", "AI 视频画质修复", "去水印 · AI 修复 · 清晰度增强 · AI 超分") { openVideoPicker() },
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
            card.addView(text(item.icon, 24f, Color.rgb(112, 132, 195), true), params())
            card.addView(text(item.title, 16f, white, true).apply { setPadding(0, dp(5), 0, dp(3)) }, params())
            card.addView(text(item.description, 12f, muted), params())
            root.addView(card, params().apply { bottomMargin = dp(10) })
        }

        statusText = text("准备就绪。视频默认在本地处理；联网增强前会单独征求确认。", 12f, muted)
        statusText.setPadding(dp(2), dp(12), dp(2), dp(8))
        root.addView(statusText, params())
        setPage(scroll, "home")
    }

    private fun space(height: Int): View = View(this).apply { layoutParams = params(height = height) }

    private fun actionButton(label: String) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(Color.rgb(39, 49, 69))
        background = GlassUi.button(this@MainActivity)
        elevation = dp(4).toFloat()
    }

    private fun startDirectDownload() {
        val raw = linkInput.text.toString().trim()
        if (raw.isBlank()) {
            linkInput.error = "请粘贴视频链接或分享文案"
            return
        }
        if (android.os.Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownloadUrl = raw
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), storagePermissionRequest)
            return
        }

        statusText.text = "正在识别分享链接并验证视频资源……"
        Thread {
            try {
                val resolved = ShareLinkResolver.resolve(raw)
                runOnUiThread {
                    val displayTitle = resolved.title.ifBlank { "已验证的视频文件" }
                    AlertDialog.Builder(this)
                        .setTitle("已识别视频")
                        .setMessage("$displayTitle\n\n确认下载这个视频吗？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("确认下载") { _, _ ->
                            try {
                                val fileName = "VideoStudio/" + URLUtil.guessFileName(
                                    resolved.url, null, "video/mp4"
                                ).substringAfterLast('/')
                                val request = DownloadManager.Request(Uri.parse(resolved.url))
                                    .setTitle(displayTitle)
                                    .setDescription("全能视频助手 · 已验证视频资源")
                                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                    .setAllowedOverMetered(true)
                                    .setAllowedOverRoaming(false)
                                    .addRequestHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36")
                                    .addRequestHeader("Referer", resolved.pageUrl)
                                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, fileName)
                                val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                                manager.enqueue(request)
                                hideKeyboard()
                                statusText.text = "已确认：$displayTitle"
                                Toast.makeText(this, "视频下载任务已加入队列", Toast.LENGTH_LONG).show()
                            } catch (e: Exception) {
                                statusText.text = "创建下载任务失败：${e.message}"
                                Toast.makeText(this, "下载失败：${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    statusText.text = "网页静态解析未找到视频流，可尝试动态识别。"
                    AlertDialog.Builder(this)
                        .setTitle("自动识别未成功")
                        .setMessage("${e.message}\n\n可以在应用内打开作品页，让页面正常加载后再检测视频资源。若作品需要登录，请在页面内自行登录。")
                        .setNegativeButton("稍后", null)
                        .setPositiveButton("打开动态识别") { _, _ ->
                            startActivity(Intent(this, BrowserExtractActivity::class.java).putExtra("share_text", raw))
                        }
                        .show()
                }
            }
        }.start()
    }

    @Deprecated("Deprecated in Android API")
    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == storagePermissionRequest) {
            val pending = pendingDownloadUrl
            pendingDownloadUrl = null
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED && pending != null) {
                linkInput.setText(pending)
                startDirectDownload()
            } else {
                Toast.makeText(this, "需要存储权限才能在旧版 Android 保存到公共 Movies 目录。", Toast.LENGTH_LONG).show()
            }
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
        val root = pageRoot()
        root.addView(text("本地文件", 26f, white, true), params())
        root.addView(text("通过系统文件选择器安全访问手机文件，不需要授予整个存储空间权限。", 13f, muted)
            .apply { setPadding(0, dp(8), 0, dp(18)) }, params())
        root.addView(actionButton("浏览视频文件").apply { setOnClickListener { pickLocal("video/*") } },
            params().apply { bottomMargin = dp(10) })
        root.addView(actionButton("浏览音频文件").apply { setOnClickListener { pickLocal("audio/*") } },
            params().apply { bottomMargin = dp(10) })
        root.addView(actionButton("浏览所有文件").apply { setOnClickListener { pickLocal("*/*") } },
            params().apply { bottomMargin = dp(10) })
        root.addView(text("下载的视频默认保存在 Movies/VideoStudio；B站音频保存在 Music/BiliAudioExtractor。", 12f, muted)
            .apply { setPadding(0, dp(18), 0, dp(10)) }, params())
        setPage(root, "files")
    }

    private fun pickLocal(mime: String) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
        }
        startActivityForResult(intent, pickLocalRequest)
    }

    private fun pageRoot(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(22), dp(30), dp(22), dp(22))
        background = GlassUi.page(this@MainActivity)
    }

    /**
     * Shared page frame: scrollable content above a persistent bottom navigation.
     * The navigation uses translucent layered surfaces and fine highlights to evoke frosted glass.
     */
    private fun setPage(content: View, active: String) {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.page(this@MainActivity)
        }
        val scroll = if (content is ScrollView) content else ScrollView(this).apply {
            isFillViewport = true
            setClipToPadding(false)
            addView(content)
        }
        page.addView(scroll, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ))

        val glass = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            // Translucent layered glass: let the page show through instead of using an opaque navy fill.
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(208, 255, 255, 255), Color.argb(166, 246, 249, 255), Color.argb(190, 255, 255, 255))
            ).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.argb(220, 255, 255, 255))
            }
            elevation = dp(16).toFloat()
        }
        val entries = listOf("⌂" to ("首页" to "home"), "✦" to ("AI 修复" to "ai"), "⇩" to ("任务" to "tasks"), "▣" to ("文件" to "files"))
        entries.forEach { (symbol, pair) ->
            val (label, key) = pair
            val selected = active == key
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(5), dp(2), dp(5))
                background = if (selected) GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.argb(220, 157, 177, 229), Color.argb(205, 192, 205, 238))
                ).apply {
                    cornerRadius = dp(17).toFloat()
                    setStroke(dp(1), Color.argb(230, 255, 255, 255))
                } else GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.argb(24, 255, 255, 255), Color.argb(8, 255, 255, 255))
                ).apply { cornerRadius = dp(17).toFloat() }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    when (key) {
                        "home" -> showHome()
                        "ai" -> openVideoPicker()
                        "tasks" -> showTasks()
                        else -> openLocalFiles()
                    }
                }
            }
            item.addView(text(symbol, 25f, if (selected) Color.WHITE else Color.rgb(73, 88, 116), true).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(29)))
            item.addView(text(label, 14f, if (selected) Color.rgb(39, 49, 69) else Color.rgb(73, 88, 116), selected).apply {
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setTypeface(typeface, Typeface.BOLD)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(21)))
            glass.addView(item, LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
            })
        }
        page.addView(glass, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            setMargins(dp(16), dp(7), dp(16), dp(12))
        })
        setContentView(page)
    }

    private fun showTasks() {
        val root = pageRoot()
        root.addView(text("下载任务", 26f, white, true), params())
        root.addView(text("系统下载管理器中的任务状态", 13f, muted)
            .apply { setPadding(0, dp(6), 0, dp(16)) }, params())
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val query = DownloadManager.Query().setFilterByStatus(
            DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or
                DownloadManager.STATUS_PAUSED or DownloadManager.STATUS_SUCCESSFUL or
                DownloadManager.STATUS_FAILED
        )
        val cursor = manager.query(query)
        var count = 0
        cursor?.use {
            while (it.moveToNext()) {
                count++
                val idIndex = it.getColumnIndex(DownloadManager.COLUMN_ID)
                val titleIndex = it.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val statusIndex = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val doneIndex = it.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val totalIndex = it.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val id = if (idIndex >= 0) it.getLong(idIndex) else -1L
                val title = if (titleIndex >= 0) it.getString(titleIndex) ?: "下载文件" else "下载文件"
                val status = if (statusIndex >= 0) it.getInt(statusIndex) else -1
                val done = if (doneIndex >= 0) it.getLong(doneIndex) else 0L
                val total = if (totalIndex >= 0) it.getLong(totalIndex) else -1L
                val statusLabel = when (status) {
                    DownloadManager.STATUS_PENDING -> "等待中"
                    DownloadManager.STATUS_RUNNING -> "下载中"
                    DownloadManager.STATUS_PAUSED -> "已暂停"
                    DownloadManager.STATUS_SUCCESSFUL -> "已完成"
                    DownloadManager.STATUS_FAILED -> "失败"
                    else -> "状态未知"
                }
                fun sizeLabel(bytes: Long): String {
                    if (bytes < 0L) return "未知"
                    if (bytes < 1024L) return "$bytes B"
                    val kb = bytes / 1024.0
                    if (kb < 1024.0) return String.format(java.util.Locale.getDefault(), "%.1f KB", kb)
                    return String.format(java.util.Locale.getDefault(), "%.1f MB", kb / 1024.0)
                }
                val progress = if (total > 0) " · " + (done * 100 / total).coerceIn(0, 100) + "%" else ""
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = rounded(panel, 14)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
                card.addView(text(title, 14f, white, true), params())
                card.addView(text("$statusLabel$progress · ${sizeLabel(done)} / ${sizeLabel(total)}", 12f, muted)
                    .apply { setPadding(0, dp(5), 0, dp(8)) }, params())
                val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                if (status == DownloadManager.STATUS_SUCCESSFUL && id >= 0L) {
                    actions.addView(actionButton("打开文件").apply {
                        setOnClickListener {
                            val fileUri = manager.getUriForDownloadedFile(id)
                            if (fileUri == null) {
                                Toast.makeText(this@MainActivity, "找不到已下载文件", Toast.LENGTH_SHORT).show()
                            } else {
                                val mime = manager.getMimeTypeForDownloadedFile(id) ?: "*/*"
                                try {
                                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(fileUri, mime)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    })
                                } catch (_: Exception) {
                                    Toast.makeText(this@MainActivity, "手机没有可打开此文件的应用", Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginEnd = dp(6) })
                }
                if (status == DownloadManager.STATUS_PENDING || status == DownloadManager.STATUS_RUNNING ||
                    status == DownloadManager.STATUS_PAUSED || status == DownloadManager.STATUS_FAILED) {
                    actions.addView(actionButton(if (status == DownloadManager.STATUS_FAILED) "移除任务" else "取消下载").apply {
                        setOnClickListener {
                            if (id >= 0L) manager.remove(id)
                            showTasks()
                        }
                    }, LinearLayout.LayoutParams(0, dp(42), 1f))
                }
                if (actions.childCount > 0) card.addView(actions, params())
                root.addView(card, params().apply { bottomMargin = dp(8) })
            }
        }
        if (count == 0) root.addView(text("暂时没有下载任务。", 14f, muted)
            .apply { setPadding(0, dp(20), 0, dp(20)) }, params())
        root.addView(actionButton("刷新任务").apply { setOnClickListener { showTasks() } },
            params().apply { topMargin = dp(10) })
        setPage(root, "tasks")
    }


    private fun installAiEngine() {
        if (RealEsrganRuntime.isInstalled(this)) {
            AlertDialog.Builder(this)
                .setTitle("AI 超分引擎已就绪")
                .setMessage("本地 Real-ESRGAN 运行环境和模型已安装。当前版本提供单帧处理引擎，完整视频逐帧处理仍在整合中。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("安装本地 AI 超分引擎")
            .setMessage("首次需要从开源项目下载模型和运行文件（约 189 MB，实际大小以下载包为准）。安装后可在本机运行，不会把视频上传到服务器。是否使用 Wi-Fi 下载？")
            .setNegativeButton("稍后", null)
            .setPositiveButton("开始下载") { _, _ ->
                val progress = android.app.ProgressDialog(this).apply {
                    setTitle("正在安装 AI 引擎")
                    setMessage("正在下载模型文件…")
                    setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
                    isIndeterminate = true
                    setCancelable(false)
                    show()
                }
                RealEsrganRuntime.install(this, object : RealEsrganRuntime.InstallCallback {
                    override fun onProgress(percent: Int, downloadedBytes: Long, totalBytes: Long) {
                        runOnUiThread {
                            progress.isIndeterminate = percent < 0
                            if (percent >= 0) progress.progress = percent
                            val downloadedMb = downloadedBytes / (1024.0 * 1024.0)
                            val totalMb = if (totalBytes > 0) totalBytes / (1024.0 * 1024.0) else 0.0
                            progress.setMessage(
                                if (totalMb > 0) String.format(java.util.Locale.getDefault(),
                                    "下载中：%.1f / %.1f MB", downloadedMb, totalMb)
                                else String.format(java.util.Locale.getDefault(),
                                    "已下载：%.1f MB", downloadedMb)
                            )
                        }
                    }

                    override fun onComplete(result: RealEsrganRuntime.InstallResult) {
                        runOnUiThread {
                            progress.dismiss()
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("AI 引擎安装完成")
                                .setMessage("本地 Real-ESRGAN 运行文件和模型已安装。当前可用于单张图片/视频帧超分；完整视频逐帧导出功能尚未接入。")
                                .setPositiveButton("完成", null)
                                .show()
                        }
                    }

                    override fun onError(message: String) {
                        runOnUiThread {
                            progress.dismiss()
                            AlertDialog.Builder(this@MainActivity)
                                .setTitle("安装失败")
                                .setMessage(message)
                                .setPositiveButton("知道了", null)
                                .show()
                        }
                    }
                })
            }
            .show()
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickVideoRequest && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            startActivity(Intent(this, WatermarkEditorActivity::class.java).apply {
                setData(uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
        if (requestCode == pickLocalRequest && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            val mime = contentResolver.getType(uri) ?: "*/*"
            try {
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            } catch (_: Exception) {
                Toast.makeText(this, "手机没有可打开此文件的应用。", Toast.LENGTH_LONG).show()
            }
        }
    }
}
