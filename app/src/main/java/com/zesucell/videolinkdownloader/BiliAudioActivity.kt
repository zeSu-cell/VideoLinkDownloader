package com.zesucell.videolinkdownloader

import android.app.Activity
import android.content.Intent
import android.content.ContentValues
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.MediaStore
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer

class BiliAudioActivity : Activity() {
    private lateinit var linkInput: EditText
    private lateinit var status: TextView
    private lateinit var videoInfo: TextView
    private var resolvedVideoUrl: String? = null
    private val pickVideo = 1001
    private val storagePermissionRequest = 1002
    private var pendingLegacyAction: String? = null
    private var pendingLocalVideoUri: Uri? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 28)
            background = GlassUi.page(this@BiliAudioActivity)
        }
        scroll.addView(root)
        root.addView(TextView(this).apply {
            text = "B站音频提取器"
            textSize = 26f
            setTextColor(android.graphics.Color.rgb(39, 49, 69))
        })
        root.addView(TextView(this).apply {
            text = "粘贴 B 站视频链接"
            textSize = 16f
            setPadding(0, 24, 0, 10)
        })
        linkInput = EditText(this).apply {
            hint = "粘贴 b23.tv、BV 或 av 链接"
            textSize = 14f
            minLines = 2
            setPadding(18, 14, 18, 14)
            setTextColor(android.graphics.Color.rgb(39, 49, 69))
            setHintTextColor(0xFF75839B.toInt())
            background = GlassUi.field(this@BiliAudioActivity)
        }
        root.addView(linkInput, matchWidth())
        root.addView(Button(this).apply {
            GlassUi.styleButton(this, this@BiliAudioActivity)
            text = "粘贴剪贴板链接"
            setOnClickListener {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                val clip = clipboard.primaryClip
                if (clip != null && clip.itemCount > 0) {
                    linkInput.setText(clip.getItemAt(0).coerceToText(this@BiliAudioActivity).toString())
                } else Toast.makeText(this@BiliAudioActivity, "剪贴板没有链接", Toast.LENGTH_SHORT).show()
            }
        }, matchWidth())
        root.addView(Button(this).apply {
            GlassUi.styleButton(this, this@BiliAudioActivity)
            text = "识别视频信息"
            setOnClickListener { identifyVideo() }
        }, matchWidth())
        videoInfo = TextView(this).apply {
            text = "识别后将在这里显示公开的视频标题和作者。"
            textSize = 15f
            setPadding(0, 14, 0, 10)
        }
        root.addView(videoInfo)
        root.addView(Button(this).apply {
            GlassUi.styleButton(this, this@BiliAudioActivity)
            text = "在哔哩哔哩打开视频"
            setOnClickListener {
                val target = resolvedVideoUrl ?: linkInput.text.toString().trim()
                if (target.isNotBlank()) {
                    val normalized = if (target.startsWith("http")) target else "https://$target"
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(normalized)))
                } else linkInput.error = "请先粘贴视频链接"
            }
        }, matchWidth())
        root.addView(TextView(this).apply {
            text = "尝试获取公开可访问视频的完整音轨，保存为 M4A。仅处理你有权使用且平台允许访问的内容；不绕过登录、会员或访问限制。"
            textSize = 14f
            setPadding(0, 24, 0, 10)
        })
        root.addView(Button(this).apply {
            GlassUi.styleButton(this, this@BiliAudioActivity)
            text = "获取完整音频并保存为 M4A"
            setOnClickListener { downloadPublicAudio() }
        }, matchWidth())
        root.addView(Button(this).apply {
            GlassUi.styleButton(this, this@BiliAudioActivity)
            text = "从本地视频提取 AAC 音轨"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "video/*"
                }
                startActivityForResult(intent, pickVideo)
            }
        }, matchWidth())
        status = TextView(this).apply {
            text = "等待粘贴 B 站链接"
            textSize = 14f
            setPadding(0, 18, 0, 0)
        }
        root.addView(status)
        setContentView(scroll)
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
    )

    private fun identifyVideo() {
        val raw = linkInput.text.toString().trim()
        if (raw.isEmpty()) {
            linkInput.error = "请先粘贴 B 站视频链接"
            return
        }
        val normalized = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        val uri = try { Uri.parse(normalized) } catch (_: Exception) { null }
        val host = uri?.host?.lowercase()
        val validHost = host == "b23.tv" || host == "bilibili.com" || host?.endsWith(".bilibili.com") == true
        if (uri == null || !validHost || uri.scheme !in listOf("http", "https")) {
            linkInput.error = "请输入有效的 b23.tv 或 bilibili.com 链接"
            return
        }
        status.text = "正在识别公开视频信息…"
        videoInfo.text = ""
        Thread {
            try {
                val finalUrl = resolveUrl(normalized)
                val finalUri = Uri.parse(finalUrl)
                val bvid = Regex("(?i)/video/(BV[0-9A-Za-z]+)").find(finalUri.path ?: "")?.groupValues?.get(1)
                val aid = Regex("(?i)/video/av([0-9]+)").find(finalUri.path ?: "")?.groupValues?.get(1)
                if (bvid == null && aid == null) throw IllegalArgumentException("没有识别到 BV 或 av 视频编号")
                val api = if (bvid != null)
                    "https://api.bilibili.com/x/web-interface/view?bvid=$bvid"
                else "https://api.bilibili.com/x/web-interface/view?aid=$aid"
                val json = JSONObject(httpGet(api))
                if (json.optInt("code", -1) != 0) throw IllegalStateException(json.optString("message", "视频信息暂不可用"))
                val data = json.getJSONObject("data")
                val title = data.optString("title", "未命名视频")
                val owner = data.optJSONObject("owner")?.optString("name", "未知作者") ?: "未知作者"
                val requestedPage = finalUri.getQueryParameter("p")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val pages = data.optJSONArray("pages")
                val pageData = pages?.let { list ->
                    (0 until list.length()).map { list.optJSONObject(it) }.firstOrNull { it?.optInt("page", -1) == requestedPage }
                }
                val duration = pageData?.optInt("duration", 0) ?: data.optInt("duration", 0)
                val partTitle = pageData?.optString("part")?.takeIf { it.isNotBlank() }
                val info = "标题：$title\n分 P：${partTitle ?: requestedPage}\n作者：$owner\n时长：${duration / 60}分${duration % 60}秒\n编号：${bvid ?: "av$aid"}"
                runOnUiThread {
                    resolvedVideoUrl = finalUrl
                    videoInfo.text = info
                    status.text = "识别成功。当前只读取公开视频信息，不会从 B 站下载音轨。"
                }
            } catch (e: Exception) {
                runOnUiThread {
                    status.text = "识别失败：${e.message ?: "网络或视频信息不可用"}"
                    videoInfo.text = "请检查链接是否正确、网络是否可用，或视频是否公开。"
                }
            }
        }.start()
    }

    private fun downloadPublicAudio() {
        val raw = linkInput.text.toString().trim()
        if (raw.isEmpty()) { linkInput.error = "请先粘贴 B 站视频链接"; return }
        val normalized = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        val uri = Uri.parse(normalized)
        val host = uri.host?.lowercase()
        if (host != "b23.tv" && host != "bilibili.com" && host?.endsWith(".bilibili.com") != true) {
            linkInput.error = "请输入有效的 B 站链接"; return
        }
        if (Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            pendingLegacyAction = "download"
            requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), storagePermissionRequest)
            return
        }
        status.text = "正在尝试获取公开音频流…"
        Thread {
            try {
                val finalUrl = resolveUrl(normalized)
                val finalUri = Uri.parse(finalUrl)
                val bvid = Regex("(?i)/video/(BV[0-9A-Za-z]+)").find(finalUri.path ?: "")?.groupValues?.get(1)
                val aid = Regex("(?i)/video/av([0-9]+)").find(finalUri.path ?: "")?.groupValues?.get(1)
                if (bvid == null && aid == null) throw IllegalArgumentException("没有识别到 BV 或 av 视频编号")
                val viewApi = if (bvid != null) "https://api.bilibili.com/x/web-interface/view?bvid=$bvid" else "https://api.bilibili.com/x/web-interface/view?aid=$aid"
                val viewJson = JSONObject(httpGet(viewApi))
                if (viewJson.optInt("code", -1) != 0) throw IllegalStateException(viewJson.optString("message", "公开视频信息不可用"))
                val data = viewJson.getJSONObject("data")
                val requestedPage = finalUri.getQueryParameter("p")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
                val pages = data.optJSONArray("pages")
                val selectedPage = pages?.let { list ->
                    (0 until list.length()).map { list.optJSONObject(it) }.firstOrNull { it?.optInt("page", -1) == requestedPage }
                }
                if (requestedPage > 1 && selectedPage == null) throw IllegalArgumentException("视频没有第 $requestedPage P")
                val cid = selectedPage?.optLong("cid") ?: data.optLong("cid")
                if (cid <= 0) throw IllegalStateException("未能取得视频分 P 信息")
                val playApi = "https://api.bilibili.com/x/player/playurl?cid=$cid&qn=80&fnval=16&fourk=0" + if (bvid != null) "&bvid=$bvid" else "&avid=$aid"
                val playJson = JSONObject(httpGet(playApi))
                if (playJson.optInt("code", -1) != 0) throw IllegalStateException("平台未提供可直接访问的音频流：" + playJson.optString("message", "接口拒绝访问"))
                val audioArray = playJson.optJSONObject("data")?.optJSONObject("dash")?.optJSONArray("audio")
                    ?: throw IllegalStateException("该视频未返回可用音频流，可能需要平台授权或当前接口不支持")
                if (audioArray.length() == 0) throw IllegalStateException("没有可用音频流")
                val audio = (0 until audioArray.length())
                    .map { audioArray.getJSONObject(it) }
                    .maxByOrNull { it.optLong("bandwidth", 0L) }
                    ?: throw IllegalStateException("没有可用音频流")
                val audioUrl = audio.optString("baseUrl").ifBlank { audio.optString("base_url") }
                if (audioUrl.isBlank()) throw IllegalStateException("音频地址为空")
                val output = saveAudioStream(audioUrl)
                runOnUiThread {
                    status.text = "音频已保存为 M4A：Music/BiliAudioExtractor"
                    Toast.makeText(this, "音频保存成功", Toast.LENGTH_LONG).show()
                    showShareButton(output)
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "未能直接获取音频：${e.message ?: "接口或网络不可用"}。可尝试本地导入你有权处理的视频。" }
            }
        }.start()
    }

    private fun saveAudioStream(audioUrl: String): Uri {
        val fileName = "BiliAudio_" + System.currentTimeMillis() + ".m4a"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/BiliAudioExtractor")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY) else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val outputUri = contentResolver.insert(collection, values) ?: throw IllegalStateException("无法在音乐目录创建文件")
        var connection: HttpURLConnection? = null
        try {
            connection = URL(audioUrl).openConnection() as HttpURLConnection
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0")
            connection.setRequestProperty("Referer", "https://www.bilibili.com/")
            connection.connect()
            val responseCode = connection.responseCode
            if (responseCode !in 200..299) throw IllegalStateException("音频流请求失败（HTTP $responseCode）")
            val maxBytes = 512L * 1024L * 1024L
            val declaredLength = connection.contentLengthLong
            if (declaredLength > maxBytes) throw IllegalStateException("音频文件超过 512 MB 安全限制")
            val input = connection.inputStream
            val output = contentResolver.openOutputStream(outputUri, "w") ?: throw IllegalStateException("无法写入音频文件")
            var total = 0L
            input.use { source ->
                output.use { sink ->
                    val buffer = ByteArray(65536)
                    while (true) {
                        val count = source.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) throw IllegalStateException("音频文件超过 512 MB 安全限制")
                        sink.write(buffer, 0, count)
                    }
                    sink.flush()
                }
            }
            connection.disconnect()
            if (total == 0L) throw IllegalStateException("下载到的音频数据为空")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                contentResolver.update(outputUri, done, null, null)
            }
            return outputUri
        } catch (e: Exception) {
            connection?.disconnect()
            contentResolver.delete(outputUri, null, null)
            throw e
        }
    }

    private fun resolveUrl(value: String): String {
        var current = value
        repeat(5) {
            val connection = URL(current).openConnection() as HttpURLConnection
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10000
            connection.readTimeout = 10000
            connection.setRequestProperty("User-Agent", "Mozilla/5.0")
            connection.connect()
            val code = connection.responseCode
            val location = connection.getHeaderField("Location")
            connection.disconnect()
            if (code in 300..399 && !location.isNullOrBlank()) {
                current = URL(URL(current), location).toString()
            } else return current
        }
        return current
    }

    private fun httpGet(value: String): String {
        val connection = URL(value).openConnection() as HttpURLConnection
        connection.connectTimeout = 12000
        connection.readTimeout = 12000
        connection.setRequestProperty("User-Agent", "Mozilla/5.0")
        connection.setRequestProperty("Referer", "https://www.bilibili.com/")
        return try {
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    @Deprecated("Deprecated in Android API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == pickVideo && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            if (Build.VERSION.SDK_INT <= 28 &&
                checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                pendingLocalVideoUri = uri
                pendingLegacyAction = "extract"
                requestPermissions(arrayOf(android.Manifest.permission.WRITE_EXTERNAL_STORAGE), storagePermissionRequest)
            } else {
                extractLocalVideo(uri)
            }
        }
    }

    @Deprecated("Deprecated in Android API")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != storagePermissionRequest) return
        val action = pendingLegacyAction
        pendingLegacyAction = null
        if (grantResults.isEmpty() || grantResults[0] != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            pendingLocalVideoUri = null
            status.text = "未获得存储权限，无法保存到公共音乐目录。"
            return
        }
        when (action) {
            "download" -> downloadPublicAudio()
            "extract" -> pendingLocalVideoUri?.let { extractLocalVideo(it) }
        }
        pendingLocalVideoUri = null
    }

    private fun extractLocalVideo(uri: Uri) {
        status.text = "正在提取本地 AAC 音轨…"
        Thread {
            try {
                val output = extractAac(uri)
                runOnUiThread {
                    status.text = "提取完成，已保存到音乐目录：${output.lastPathSegment}"
                    Toast.makeText(this, "音频已保存到 Music/BiliAudioExtractor", Toast.LENGTH_LONG).show()
                    showShareButton(output)
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "提取失败：${e.message ?: "文件不支持或没有 AAC 音轨"}" }
            }
        }.start()
    }
    private fun showShareButton(audioUri: Uri) {
        val share = Button(this).apply {
            GlassUi.styleButton(this, this@BiliAudioActivity)
            text = "分享 / 发送提取的音频"
            setOnClickListener {
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "audio/mp4"
                    putExtra(Intent.EXTRA_STREAM, audioUri)
                    clipData = android.content.ClipData.newUri(contentResolver, "提取的音频", audioUri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "分享音频"))
            }
        }
        (status.parent as? LinearLayout)?.let { parent ->
            if (share.parent == null) parent.addView(share, matchWidth())
        }
    }

    private fun extractAac(uri: Uri): Uri {
        val extractor = MediaExtractor()
        var audioTrack = -1
        var audioFormat: MediaFormat? = null
        try {
            extractor.setDataSource(this, uri, null)
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                if (format.getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm") {
                    audioTrack = i
                    audioFormat = format
                    break
                }
            }
            if (audioTrack < 0 || audioFormat == null) {
                throw IllegalArgumentException("没有找到 AAC 音轨；当前版本仅支持 AAC")
            }
            extractor.selectTrack(audioTrack)
        } catch (error: Exception) {
            extractor.release()
            throw error
        }

        val fileName = "BiliAudio_" + System.currentTimeMillis() + ".m4a"
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/BiliAudioExtractor")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val outputUri = try {
            contentResolver.insert(collection, values)
                ?: throw IllegalStateException("无法在音乐目录创建文件")
        } catch (error: Exception) {
            extractor.release()
            throw error
        }
        var muxer: MediaMuxer? = null
        var started = false
        try {
            val descriptor = contentResolver.openFileDescriptor(outputUri, "w")
                ?: throw IllegalStateException("无法写入音频文件")
            descriptor.use { pfd ->
                muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                val outTrack = muxer!!.addTrack(audioFormat)
                muxer!!.start()
                started = true
                val buffer = ByteBuffer.allocate(1024 * 1024)
                val info = MediaCodec.BufferInfo()
                var samples = 0
                while (true) {
                    info.offset = 0
                    info.size = extractor.readSampleData(buffer, 0)
                    if (info.size < 0) break
                    info.presentationTimeUs = extractor.sampleTime
                    info.flags = extractor.sampleFlags
                    muxer!!.writeSampleData(outTrack, buffer, info)
                    samples++
                    extractor.advance()
                }
                if (samples == 0) throw IllegalArgumentException("音轨没有可提取的数据")
                muxer!!.stop()
                started = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val done = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                contentResolver.update(outputUri, done, null, null)
            }
            return outputUri
        } catch (e: Exception) {
            try { if (started) muxer?.stop() } catch (_: Exception) {}
            contentResolver.delete(outputUri, null, null)
            throw e
        } finally {
            muxer?.release()
            extractor.release()
        }
    }
}
