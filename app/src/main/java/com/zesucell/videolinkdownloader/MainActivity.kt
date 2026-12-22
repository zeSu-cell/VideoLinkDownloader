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
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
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
import android.webkit.CookieManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.ProgressBar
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
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.rgb(224, 236, 251)
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        showHome()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radius: Int = 20): GradientDrawable =
        GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.argb(198, 255, 255, 255), Color.argb(158, 239, 247, 255), Color.argb(180, 255, 255, 255))
        ).apply {
            cornerRadius = dp(radius).toFloat()
            setStroke(dp(1), Color.argb(220, 255, 255, 255))
        }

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
        val scroll = ScrollView(this).apply {
            background = GlassUi.page(this@MainActivity)
            isFillViewport = true
            clipToPadding = false
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(18), dp(10), dp(28))
        }
        scroll.addView(root)

        // Keep the scenic breathing space, scaled to the device so the input card remains reachable.
        val scenicTopSpace = (resources.displayMetrics.heightPixels /
            resources.displayMetrics.density * 0.215f).toInt().coerceIn(174, 206)
        root.addView(space(scenicTopSpace), params(height = dp(scenicTopSpace)))

        val inputPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.surface(this@MainActivity, 24, true)
            setPadding(dp(15), dp(15), dp(15), dp(14))
            elevation = dp(10).toFloat()
        }
        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassUi.field(this@MainActivity)
            setPadding(dp(12), dp(5), dp(5), dp(5))
            elevation = dp(2).toFloat()
        }
        inputRow.addView(ReferenceIconView("link", Color.rgb(39, 132, 244)), LinearLayout.LayoutParams(dp(40), dp(50)))
        linkInput = EditText(this).apply {
            hint = "请输入视频链接…"
            textSize = 15f
            setSingleLine(true)
            maxLines = 1
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setTextColor(white)
            setHintTextColor(Color.rgb(125, 139, 164))
            setPadding(dp(5), 0, dp(4), 0)
            background = null
        }
        inputRow.addView(linkInput, LinearLayout.LayoutParams(0, dp(50), 1f))
        val parseButton = actionButton("↓ 解析").apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.rgb(67, 157, 255), Color.rgb(43, 124, 239))).apply {
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.argb(115, 255, 255, 255))
            }
            setTextColor(Color.WHITE)
            minHeight = dp(50)
            minimumHeight = dp(50)
            setPadding(dp(12), 0, dp(12), 0)
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                val clip = clipboard.primaryClip
                if (linkInput.text.isNullOrBlank() && clip != null && clip.itemCount > 0) {
                    linkInput.setText(clip.getItemAt(0).coerceToText(this@MainActivity).toString())
                }
                startDirectDownload()
            }
        }
        inputRow.addView(parseButton, LinearLayout.LayoutParams(dp(100), dp(50)))
        inputPanel.addView(inputRow, params())
        inputPanel.addView(text("♧  支持抖音、快手、B站等平台链接", 12f, muted).apply {
            setPadding(dp(5), dp(10), dp(4), 0)
        }, params())
        root.addView(inputPanel, params())
        root.addView(space(13), params(height = dp(13)))

        data class Feature(val icon: String, val title: String, val description: String, val tint: Int, val action: () -> Unit)
        val features = listOf(
            Feature("play", "视频去水印", "一键去除水印", Color.rgb(38, 135, 245)) { openVideoPicker() },
            Feature("hd", "视频画质增强", "提升视频清晰度", Color.rgb(151, 92, 229)) { openVideoPicker() },
            Feature("crop", "视频裁剪", "自由裁剪视频", Color.rgb(235, 80, 128)) { openVideoPicker() },
            Feature("image", "视频转音频", "提取视频音频", Color.rgb(31, 190, 155)) { startActivity(Intent(this, BiliAudioActivity::class.java)) },
            Feature("download", "批量下载", "支持多链接下载", Color.rgb(244, 123, 45)) { linkInput.requestFocus(); showKeyboardAndPasteHint() },
            Feature("settings", "更多功能", "更多实用工具", Color.rgb(33, 181, 190)) { openLocalFiles() }
        )
        features.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            pair.forEachIndexed { index, item ->
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    background = GlassUi.surface(this@MainActivity, 18, true)
                    setPadding(dp(12), dp(9), dp(10), dp(9)); elevation = dp(5).toFloat(); minimumHeight = dp(78)
                    isClickable = true; isFocusable = true
                    foreground = RippleDrawable(ColorStateList.valueOf(Color.argb(34, 67, 132, 210)), null, GradientDrawable().apply { cornerRadius = dp(18).toFloat() })
                    setOnClickListener { item.action() }
                }
                card.addView(ReferenceIconView(item.icon, item.tint), LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(10) })
                val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
                labels.addView(text(item.title, 13.5f, white, true).apply { maxLines = 1 }, params())
                labels.addView(text(item.description, 10.5f, muted).apply { maxLines = 1; setPadding(0, dp(3), 0, 0) }, params())
                card.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                card.addView(text("›", 22f, Color.rgb(129, 145, 170), true), LinearLayout.LayoutParams(dp(12), -2))
                row.addView(card, LinearLayout.LayoutParams(0, dp(78), 1f).apply { if (index == 0) marginEnd = dp(7) else marginStart = dp(7) })
            }
            root.addView(row, params().apply { bottomMargin = dp(9) })
        }
        val note = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GlassUi.surface(this@MainActivity, 18, true)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            elevation = dp(3).toFloat()
        }
        note.addView(ReferenceIconView("folder", Color.rgb(42, 132, 238)), LinearLayout.LayoutParams(dp(34), dp(30)))
        note.addView(text("支持常见视频格式，下载后保存到本地", 12f, muted), params())
        root.addView(note, params().apply { topMargin = dp(3) })

        val taskHeading = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(18), 0, dp(8)) }
        taskHeading.addView(View(this).apply { background = GradientDrawable().apply { setColor(Color.rgb(34, 133, 244)); cornerRadius = dp(3).toFloat() } }, LinearLayout.LayoutParams(dp(4), dp(19)).apply { marginEnd = dp(8) })
        taskHeading.addView(text("下载任务", 18f, white, true), LinearLayout.LayoutParams(0, -2, 1f))
        taskHeading.addView(text("查看全部  ›", 12f, muted, true).apply { setOnClickListener { showTasks() } }, params())
        root.addView(taskHeading, params())
        addHomeTaskPreview(root)
        statusText = text("准备就绪 · 本地处理优先", 11f, muted)
        statusText.setPadding(dp(2), dp(10), dp(2), dp(8))
        root.addView(statusText, params())
        setPage(scroll, "home")
    }

    /** Vector icons drawn locally to match the supplied UI reference. */
    private inner class ReferenceIconView(private val kind: String, private val tint: Int) : View(this) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val d = resources.displayMetrics.density; val cx = width / 2f; val cy = height / 2f; val r = minOf(width,height) * .47f
            // Saturated, crisp reference-style icon discs with high-contrast white glyphs.
            p.style = Paint.Style.FILL
            val base = tint
            val lighter = Color.rgb(
                (Color.red(base) + (255 - Color.red(base)) * 0.18f).toInt(),
                (Color.green(base) + (255 - Color.green(base)) * 0.18f).toInt(),
                (Color.blue(base) + (255 - Color.blue(base)) * 0.18f).toInt()
            )
            val darker = Color.rgb(
                (Color.red(base) * 0.82f).toInt(),
                (Color.green(base) * 0.82f).toInt(),
                (Color.blue(base) * 0.82f).toInt()
            )
            p.shader = android.graphics.LinearGradient(cx-r, cy-r, cx+r, cy+r,
                intArrayOf(lighter, base, darker), null, android.graphics.Shader.TileMode.CLAMP)
            canvas.drawCircle(cx,cy,r*.98f,p)
            p.shader = null
            p.color = Color.argb(95,255,255,255)
            p.style = Paint.Style.STROKE
            p.strokeWidth = 1.15f*d
            canvas.drawCircle(cx,cy,r*.98f,p)
            p.style = Paint.Style.FILL
            p.color = Color.WHITE
            val s = r*.92f
            when(kind){
                "hd" -> { p.textAlign=Paint.Align.CENTER; p.textSize=15f*d; p.typeface=Typeface.DEFAULT_BOLD; canvas.drawText("HD",cx,cy+5*d,p) }
                "play" -> canvas.drawPath(Path().apply{moveTo(cx-s*.28f,cy-s*.42f);lineTo(cx+s*.48f,cy);lineTo(cx-s*.28f,cy+s*.42f);close()},p)
                "crop" -> { p.style=Paint.Style.STROKE;p.strokeWidth=3*d;canvas.drawPath(Path().apply{moveTo(cx-s*.4f,cy-s*.05f);lineTo(cx-s*.4f,cy-s*.42f);lineTo(cx-s*.03f,cy-s*.42f);moveTo(cx+s*.4f,cy+s*.05f);lineTo(cx+s*.4f,cy+s*.42f);lineTo(cx+s*.03f,cy+s*.42f)},p) }
                "image" -> { canvas.drawPath(Path().apply{moveTo(cx-s*.48f,cy+s*.34f);lineTo(cx-s*.12f,cy-s*.12f);lineTo(cx+s*.10f,cy+s*.12f);lineTo(cx+s*.28f,cy-s*.20f);lineTo(cx+s*.49f,cy+s*.34f);close()},p);canvas.drawCircle(cx+s*.28f,cy-s*.34f,s*.09f,p) }
                "download" -> { p.style=Paint.Style.STROKE;p.strokeWidth=3*d;p.strokeCap=Paint.Cap.ROUND;canvas.drawPath(Path().apply{moveTo(cx,cy-s*.48f);lineTo(cx,cy+s*.18f);moveTo(cx-s*.24f,cy-s*.02f);lineTo(cx,cy+s*.22f);lineTo(cx+s*.24f,cy-s*.02f);moveTo(cx-s*.38f,cy+s*.38f);lineTo(cx+s*.38f,cy+s*.38f)},p) }
                "settings" -> { p.strokeWidth=4*d;p.strokeCap=Paint.Cap.ROUND;for(i in 0..7){val a=i*Math.PI/4;canvas.drawLine(cx+Math.cos(a).toFloat()*s*.25f,cy+Math.sin(a).toFloat()*s*.25f,cx+Math.cos(a).toFloat()*s*.48f,cy+Math.sin(a).toFloat()*s*.48f,p)};canvas.drawCircle(cx,cy,s*.25f,p);p.color=tint;canvas.drawCircle(cx,cy,s*.10f,p) }
                "folder" -> { p.style=Paint.Style.STROKE;p.strokeWidth=2.5f*d;val q=Path().apply{moveTo(cx-s*.45f,cy-s*.27f);lineTo(cx-s*.12f,cy-s*.27f);lineTo(cx+s*.02f,cy-s*.12f);lineTo(cx+s*.43f,cy-s*.12f);lineTo(cx+s*.43f,cy+s*.34f);lineTo(cx-s*.45f,cy+s*.34f);close()};canvas.drawPath(q,p) }
                "home" -> { p.style=Paint.Style.STROKE;p.strokeWidth=2.8f*d;p.strokeJoin=Paint.Join.ROUND;canvas.drawPath(Path().apply{moveTo(cx-s*.43f,cy-s*.02f);lineTo(cx,cy-s*.42f);lineTo(cx+s*.43f,cy-s*.02f);lineTo(cx+s*.34f,cy-s*.02f);lineTo(cx+s*.34f,cy+s*.40f);lineTo(cx-s*.34f,cy+s*.40f);lineTo(cx-s*.34f,cy-s*.02f)},p) }
                "tasks" -> { p.style=Paint.Style.STROKE;p.strokeWidth=2.5f*d;val q=Path().apply{addRoundRect(cx-s*.35f,cy-s*.43f,cx+s*.35f,cy+s*.43f,s*.07f,s*.07f,Path.Direction.CW);moveTo(cx-s*.17f,cy-s*.17f);lineTo(cx+s*.18f,cy-s*.17f);moveTo(cx-s*.17f,cy);lineTo(cx+s*.18f,cy);moveTo(cx-s*.17f,cy+s*.17f);lineTo(cx+s*.10f,cy+s*.17f)};canvas.drawPath(q,p) }
                "link" -> { p.style=Paint.Style.STROKE;p.strokeWidth=2.7f*d;p.strokeCap=Paint.Cap.ROUND;canvas.drawPath(Path().apply{moveTo(cx-s*.05f,cy-s*.18f);lineTo(cx+s*.15f,cy-s*.38f);quadTo(cx+s*.48f,cy-s*.55f,cx+s*.49f,cy-s*.25f);quadTo(cx+s*.48f,cy-s*.12f,cx+s*.31f,cy+s*.04f);moveTo(cx+s*.05f,cy+s*.18f);lineTo(cx-s*.15f,cy+s*.38f);quadTo(cx-s*.48f,cy+s*.55f,cx-s*.49f,cy+s*.25f);quadTo(cx-s*.48f,cy+s*.12f,cx-s*.31f,cy-s*.04f)},p) }
            }
            p.style=Paint.Style.FILL
        }
    }

    private fun showKeyboardAndPasteHint() {
        linkInput.requestFocus()
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        if (linkInput.text.isNullOrBlank() && clip != null && clip.itemCount > 0) {
            linkInput.setText(clip.getItemAt(0).coerceToText(this).toString())
        }
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .showSoftInput(linkInput, InputMethodManager.SHOW_IMPLICIT)
    }

    private fun addHomeTaskPreview(root: LinearLayout) {
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val query = DownloadManager.Query().setFilterByStatus(
            DownloadManager.STATUS_PENDING or DownloadManager.STATUS_RUNNING or
                DownloadManager.STATUS_PAUSED or DownloadManager.STATUS_SUCCESSFUL or DownloadManager.STATUS_FAILED
        )
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.surface(this@MainActivity, 19, true)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            elevation = dp(4).toFloat()
        }
        var shown = 0
        manager.query(query)?.use { cursor ->
            val titleIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
            val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val doneIndex = cursor.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            while (cursor.moveToNext() && shown < 2) {
                val title = if (titleIndex >= 0) cursor.getString(titleIndex) ?: "下载文件" else "下载文件"
                val status = if (statusIndex >= 0) cursor.getInt(statusIndex) else -1
                val done = if (doneIndex >= 0) cursor.getLong(doneIndex) else 0L
                val total = if (totalIndex >= 0) cursor.getLong(totalIndex) else -1L
                val label = when (status) {
                    DownloadManager.STATUS_RUNNING -> "下载中"
                    DownloadManager.STATUS_PENDING -> "等待中"
                    DownloadManager.STATUS_PAUSED -> "已暂停"
                    DownloadManager.STATUS_SUCCESSFUL -> "下载完成"
                    DownloadManager.STATUS_FAILED -> "下载失败"
                    else -> "状态未知"
                }
                val tint = when (status) {
                    DownloadManager.STATUS_RUNNING -> Color.rgb(45, 139, 211)
                    DownloadManager.STATUS_SUCCESSFUL -> Color.rgb(37, 157, 112)
                    DownloadManager.STATUS_FAILED -> Color.rgb(195, 70, 70)
                    DownloadManager.STATUS_PAUSED -> Color.rgb(207, 139, 45)
                    else -> muted
                }
                val line = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, if (shown == 0) 0 else dp(11), 0, if (shown == 0) dp(8) else 0)
                }
                val thumbnail = ImageView(this).apply {
                    setImageResource(R.drawable.home_scenic)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = GradientDrawable().apply { cornerRadius = dp(9).toFloat() }
                    clipToOutline = true
                }
                line.addView(thumbnail, LinearLayout.LayoutParams(dp(76), dp(52)).apply { marginEnd = dp(11) })
                val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                details.addView(text(title, 13f, white, true).apply { maxLines = 1 }, params())
                val sizeText = if (total > 0L) "${(done.toDouble() / total.toDouble() * 100).toInt().coerceIn(0, 100)}% · ${done / 1024 / 1024} / ${total / 1024 / 1024} MB" else label
                details.addView(text("$label  ·  $sizeText", 11f, tint).apply { setPadding(0, dp(4), 0, 0) }, params())
                line.addView(details, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                if (total > 0L && status != DownloadManager.STATUS_FAILED) {
                    val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = (done.toDouble() / total.toDouble() * 100).toInt().coerceIn(0, 100)
                        progressTintList = ColorStateList.valueOf(tint)
                    }
                    card.addView(line, params())
                    card.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(4)).apply { topMargin = dp(7) })
                } else card.addView(line, params())
                shown++
            }
        }
        if (shown == 0) {
            card.addView(text("暂无下载记录", 13f, muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)) }, params())
        }
        card.isClickable = true
        card.setOnClickListener { showTasks() }
        root.addView(card, params())
        root.addView(text("查看全部任务  ›", 12f, Color.rgb(47, 125, 220), true).apply {
            gravity = Gravity.END
            setPadding(0, dp(9), dp(4), 0)
            setOnClickListener { showTasks() }
        }, params())
    }
    private fun space(height: Int): View = View(this).apply { layoutParams = params(height = height) }

    private fun actionButton(label: String) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        minHeight = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        letterSpacing = 0.015f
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
        Diagnostics.record(this, "链接解析", "开始识别分享链接")
        Thread {
            try {
                val resolved = ShareLinkResolver.resolve(raw)
                Diagnostics.record(this, "链接解析", "视频资源验证成功", "MIME=${resolved.mimeType}; 标题=${resolved.title}")
                runOnUiThread {
                    val displayTitle = resolved.title.ifBlank { "已验证的视频文件" }
                    AlertDialog.Builder(this)
                        .setTitle("已识别视频")
                        .setMessage("$displayTitle\n\n确认下载这个视频吗？")
                        .setNegativeButton("取消", null)
                        .setPositiveButton("确认下载") { _, _ ->
                            try {
                                val suggestedName = URLUtil.guessFileName(
                                    resolved.url, null, resolved.mimeType
                                ).substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
                                    .ifBlank { "video_${System.currentTimeMillis()}.mp4" }
                                // A timestamp prevents DownloadManager from rejecting a second
                                // download with the same platform-generated filename.
                                val fileName = "VideoStudio/${System.currentTimeMillis()}_$suggestedName"
                                val request = DownloadManager.Request(Uri.parse(resolved.url))
                                    .setTitle(displayTitle)
                                    .setDescription("视频工作站 · 已验证视频资源")
                                    .setMimeType(resolved.mimeType)
                                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                    .setAllowedOverMetered(true)
                                    .setAllowedOverRoaming(false)
                                    .addRequestHeader("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36")
                                    .addRequestHeader("Referer", resolved.pageUrl)
                                CookieManager.getInstance().getCookie(resolved.url)?.let { cookie ->
                                    if (cookie.isNotBlank()) request.addRequestHeader("Cookie", cookie)
                                }
                                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_MOVIES, fileName)
                                val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                                val downloadId = manager.enqueue(request)
                                Diagnostics.record(this, "下载任务", "系统下载任务已创建", "DownloadManager ID=$downloadId; MIME=${resolved.mimeType}")
                                hideKeyboard()
                                statusText.text = "已确认：$displayTitle"
                                Toast.makeText(this, "视频下载任务已加入队列", Toast.LENGTH_LONG).show()
                            } catch (e: Exception) {
                                Diagnostics.record(this, "下载任务", "创建系统下载任务失败", "${e.javaClass.simpleName}: ${e.message}")
                                statusText.text = "创建下载任务失败：${e.message}"
                                Toast.makeText(this, "下载失败：${e.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                        .show()
                }
            } catch (e: Exception) {
                Diagnostics.record(this, "链接解析", "静态解析失败", "${e.javaClass.simpleName}: ${e.message}")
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
        root.addView(text("快速浏览和打开手机中已保存的媒体文件。", 13f, muted)
            .apply { setPadding(0, dp(8), 0, dp(18)) }, params())
        val browseHeading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, 0, dp(12))
        }
        browseHeading.addView(text("▦", 20f, Color.rgb(48, 132, 239), true),
            LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT))
        browseHeading.addView(text("按类型浏览", 16f, white, true), params())
        root.addView(browseHeading, params())

        data class FileEntry(val icon: String, val title: String, val detail: String, val tint: Int, val mime: String)
        val entries = listOf(
            FileEntry("▶", "视频文件", "浏览手机中的 MP4、MOV 等视频", Color.rgb(71, 139, 224), "video/*"),
            FileEntry("♫", "音频文件", "浏览 MP3、M4A 等音频", Color.rgb(38, 166, 151), "audio/*"),
            FileEntry("▤", "所有文件", "按文件类型查看其他本地内容", Color.rgb(139, 116, 205), "*/*")
        )
        entries.forEach { entry ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GlassUi.surface(this@MainActivity, 22, true)
                setPadding(dp(16), dp(15), dp(16), dp(15))
                elevation = dp(6).toFloat()
                minimumHeight = dp(84)
                isClickable = true
                isFocusable = true
                foreground = RippleDrawable(
                    ColorStateList.valueOf(Color.argb(34, 67, 132, 210)),
                    null,
                    GradientDrawable().apply { cornerRadius = dp(20).toFloat() }
                )
                setOnClickListener { pickLocal(entry.mime) }
            }
            val icon = text(entry.icon, 25f, entry.tint, true).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(38, Color.red(entry.tint), Color.green(entry.tint), Color.blue(entry.tint)))
                    setStroke(dp(1), Color.argb(58, Color.red(entry.tint), Color.green(entry.tint), Color.blue(entry.tint)))
                }
            }
            card.addView(icon, LinearLayout.LayoutParams(dp(50), dp(50)).apply { marginEnd = dp(15) })
            val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            labels.addView(text(entry.title, 16f, white, true), params())
            labels.addView(text(entry.detail, 12f, muted).apply {
                setPadding(0, dp(4), 0, 0)
            }, params())
            card.addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(text("›", 28f, Color.rgb(126, 145, 171)), LinearLayout.LayoutParams(dp(22), -2))
            root.addView(card, params().apply { bottomMargin = dp(13) })
        }

        val locationCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GlassUi.surface(this@MainActivity, 20, true)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            elevation = dp(4).toFloat()
        }
        locationCard.addView(text("⌖  默认保存位置", 14f, white, true), params())
        locationCard.addView(text("视频：Movies/VideoStudio\nB站音频：Music/BiliAudioExtractor", 12f, muted)
            .apply { setPadding(0, dp(8), 0, 0) }, params())
        root.addView(locationCard, params().apply { topMargin = dp(4) })
        root.addView(text("文件访问由 Android 系统选择器完成，应用不会扫描整个手机存储空间。", 11f, muted)
            .apply { setPadding(dp(2), dp(12), dp(2), dp(8)) }, params())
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
                intArrayOf(Color.argb(194, 255, 255, 255), Color.argb(148, 240, 247, 255), Color.argb(176, 255, 255, 255))
            ).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.argb(220, 255, 255, 255))
            }
            elevation = dp(16).toFloat()
        }
        val entries = listOf("home" to ("首页" to "home"), "tasks" to ("任务" to "tasks"), "folder" to ("文件" to "files"))
        entries.forEach { (symbol, pair) ->
            val (label, key) = pair
            val selected = active == key
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(5), dp(2), dp(5))
                background = if (selected) GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT,
                    intArrayOf(Color.argb(220, 220, 235, 253), Color.argb(205, 193, 218, 247))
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
                        "tasks" -> showTasks()
                        else -> openLocalFiles()
                    }
                }
            }
            item.addView(ReferenceIconView(symbol, if (selected) Color.rgb(35, 125, 235) else Color.rgb(105, 120, 145)), LinearLayout.LayoutParams(dp(27), dp(29)))
            item.addView(text(label, 14f, if (selected) Color.rgb(39, 65, 99) else Color.rgb(73, 88, 116), selected).apply {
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
        val taskCards = mutableListOf<View>()
        var count = 0
        var activeCount = 0
        var completedCount = 0
        var failedCount = 0
        cursor?.use {
            while (it.moveToNext()) {
                count++
                val idIndex = it.getColumnIndex(DownloadManager.COLUMN_ID)
                val titleIndex = it.getColumnIndex(DownloadManager.COLUMN_TITLE)
                val statusIndex = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
                val reasonIndex = it.getColumnIndex(DownloadManager.COLUMN_REASON)
                val doneIndex = it.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val totalIndex = it.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val id = if (idIndex >= 0) it.getLong(idIndex) else -1L
                val title = if (titleIndex >= 0) it.getString(titleIndex) ?: "下载文件" else "下载文件"
                val status = if (statusIndex >= 0) it.getInt(statusIndex) else -1
                when (status) {
                    DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED -> activeCount++
                    DownloadManager.STATUS_SUCCESSFUL -> completedCount++
                    DownloadManager.STATUS_FAILED -> failedCount++
                }
                val reason = if (reasonIndex >= 0) it.getInt(reasonIndex) else 0
                val done = if (doneIndex >= 0) it.getLong(doneIndex) else 0L
                val reasonLabel = when {
                    status == DownloadManager.STATUS_FAILED -> when (reason) {
                        DownloadManager.ERROR_UNKNOWN -> "未知错误（1000）"
                        DownloadManager.ERROR_FILE_ERROR -> "文件读写错误（1001）"
                        DownloadManager.ERROR_UNHANDLED_HTTP_CODE -> "服务器返回不支持的 HTTP 状态码（1002）"
                        DownloadManager.ERROR_HTTP_DATA_ERROR -> "网络传输数据错误（1004）"
                        DownloadManager.ERROR_TOO_MANY_REDIRECTS -> "重定向次数过多（1005）"
                        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "存储空间不足（1006）"
                        DownloadManager.ERROR_DEVICE_NOT_FOUND -> "存储设备不可用（1007）"
                        DownloadManager.ERROR_CANNOT_RESUME -> "下载无法续传（1008）"
                        DownloadManager.ERROR_FILE_ALREADY_EXISTS -> "目标文件已存在（1009）"
                        in 400..599 -> "服务器拒绝下载，HTTP 状态码：$reason"
                        else -> "下载失败，系统原因码：$reason"
                    }
                    status == DownloadManager.STATUS_PAUSED -> when (reason) {
                        DownloadManager.PAUSED_WAITING_TO_RETRY -> "网络异常，等待重试"
                        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "等待网络连接"
                        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "等待 Wi-Fi 网络"
                        DownloadManager.PAUSED_UNKNOWN -> "系统暂停，原因未知（$reason）"
                        else -> "暂停原因码：$reason"
                    }
                    else -> ""
                }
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
                    val mb = kb / 1024.0
                    if (mb < 1024.0) return String.format(java.util.Locale.getDefault(), "%.1f MB", mb)
                    return String.format(java.util.Locale.getDefault(), "%.2f GB", mb / 1024.0)
                }
                // Convert before multiplying so very large downloads cannot overflow Long.
                val progressPercent = if (total > 0L) {
                    ((done.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                } else -1
                val progress = if (progressPercent >= 0) " · $progressPercent%" else ""
                val stateColor = when (status) {
                    DownloadManager.STATUS_RUNNING -> Color.rgb(45, 139, 211)
                    DownloadManager.STATUS_SUCCESSFUL -> Color.rgb(37, 157, 112)
                    DownloadManager.STATUS_FAILED -> Color.rgb(195, 70, 70)
                    DownloadManager.STATUS_PAUSED -> Color.rgb(207, 139, 45)
                    else -> Color.rgb(104, 119, 143)
                }
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = GlassUi.surface(this@MainActivity, 20, true)
                    setPadding(dp(16), dp(15), dp(16), dp(15))
                    elevation = dp(5).toFloat()
                    minimumHeight = dp(76)
                }
                card.addView(text(title, 14f, white, true), params())
                card.addView(text("$statusLabel$progress · ${sizeLabel(done)} / ${sizeLabel(total)}", 12f, stateColor, true)
                    .apply { setPadding(0, dp(5), 0, dp(8)) }, params())
                if (progressPercent >= 0 && status != DownloadManager.STATUS_FAILED) {
                    val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        this.progress = progressPercent
                        progressTintList = ColorStateList.valueOf(stateColor)
                        progressBackgroundTintList = ColorStateList.valueOf(Color.argb(48, 104, 130, 165))
                    }
                    card.addView(progressBar, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(5)
                    ).apply { bottomMargin = dp(10) })
                }
                if (reasonLabel.isNotBlank()) {
                    card.addView(text(reasonLabel, 12f, if (status == DownloadManager.STATUS_FAILED) Color.rgb(190, 65, 65) else muted)
                        .apply { setPadding(0, 0, 0, dp(8)) }, params())
                    Diagnostics.recordDownloadManagerStateOnce(
                        this,
                        id,
                        status,
                        reason,
                        if (status == DownloadManager.STATUS_FAILED) "下载失败：$reasonLabel" else "下载暂停：$reasonLabel"
                    )
                }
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
                taskCards.add(card)
            }
        }
        val summary = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = GlassUi.surface(this@MainActivity, 20, true)
            setPadding(dp(12), dp(14), dp(12), dp(14))
            elevation = dp(3).toFloat()
        }
        fun addTaskMetric(value: Int, label: String, tint: Int) {
            val metric = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            metric.addView(text(value.toString(), 21f, tint, true).apply {
                gravity = Gravity.CENTER
            }, params())
            metric.addView(text(label, 11f, muted).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
            }, params())
            summary.addView(metric, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        addTaskMetric(activeCount, "进行中", Color.rgb(45, 139, 211))
        addTaskMetric(completedCount, "已完成", Color.rgb(37, 157, 112))
        addTaskMetric(failedCount, "失败", Color.rgb(195, 70, 70))
        root.addView(summary, params().apply { bottomMargin = dp(14) })
        taskCards.forEach { taskCard ->
            root.addView(taskCard, params().apply { bottomMargin = dp(10) })
        }

        if (count == 0) {
            val emptyState = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = GlassUi.surface(this@MainActivity, 20)
                setPadding(dp(20), dp(26), dp(20), dp(26))
                elevation = dp(4).toFloat()
            }
            emptyState.addView(text("↓", 34f, Color.rgb(92, 145, 207), true).apply {
                gravity = Gravity.CENTER
            }, params())
            emptyState.addView(text("暂时没有下载任务", 16f, white, true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(8), 0, dp(4))
            }, params())
            emptyState.addView(text("粘贴视频链接并解析后，下载记录会显示在这里。", 12f, muted).apply {
                gravity = Gravity.CENTER
            }, params())
            root.addView(emptyState, params().apply { topMargin = dp(8); bottomMargin = dp(8) })
        }
        root.addView(actionButton("诊断与反馈 · 查看错误 / 导出报告").apply {
            setOnClickListener { startActivity(Intent(this@MainActivity, DiagnosticActivity::class.java)) }
        }, params().apply { topMargin = dp(12); bottomMargin = dp(8) })
        root.addView(actionButton("刷新任务").apply { setOnClickListener { showTasks() } },
            params().apply { topMargin = dp(10) })
        setPage(root, "tasks")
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
