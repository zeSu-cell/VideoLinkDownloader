package com.zesucell.videolinkdownloader

import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.WebResourceRequest
import android.webkit.URLUtil
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.os.Environment
import org.json.JSONArray
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Interactive fallback for platforms whose playable URL is injected after page load.
 * The user remains in control of login and playback; only observed media URLs are offered.
 */
class BrowserExtractActivity : Activity() {
    private lateinit var webView: WebView
    private lateinit var status: TextView
    private lateinit var downloadButton: Button
    private var selectedMediaUrl: String? = null
    private var selectedHlsUrl: String? = null
    private var selectedHlsHeaders: Map<String, String> = emptyMap()
    private var selectedDashUrl: String? = null
    private var selectedDashHeaders: Map<String, String> = emptyMap()
    private var selectedMediaMime: String = "video/mp4"
    private var selectedRequestHeaders: Map<String, String> = emptyMap()
    private val validatingUrls = ConcurrentHashMap.newKeySet<String>()
    // Cache successful candidates to avoid repeated probing during page polling.
    private val validatedUrls = ConcurrentHashMap.newKeySet<String>()
    private var activeDownloadId: Long? = null
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            if (::webView.isInitialized) scanPage()
            checkDownloadStatus()
            handler.postDelayed(this, 1800)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieManager.getInstance().setAcceptCookie(true)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 16, 18, 12)
            setBackgroundColor(Color.rgb(239, 244, 252))
        }
        status = TextView(this).apply {
            text = "正在打开作品页。页面加载或播放视频后，会自动检测媒体资源。"
            textSize = 14f
            setTextColor(Color.rgb(55, 67, 88))
            setPadding(4, 6, 4, 10)
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.loadsImagesAutomatically = true
            settings.javaScriptCanOpenWindowsAutomatically = false
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(MediaBridge(), "VideoCapture")
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val target = request?.url ?: return false
                    val scheme = target.scheme?.lowercase().orEmpty()
                    if (scheme in listOf("http", "https", "about", "blob", "data")) return false
                    Diagnostics.record(this@BrowserExtractActivity, "网页跳转", "拦截不支持的 URL scheme", scheme)
                    status.text = if (scheme == "snssdk1128") "已拦截抖音 App 内部跳转，继续留在网页识别页面。" else "已拦截不支持的网页跳转协议：$scheme"
                    return true
                }

                @Suppress("DEPRECATION")
                override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                    if (url.isNullOrBlank()) return false
                    val scheme = Uri.parse(url).scheme?.lowercase().orEmpty()
                    if (scheme in listOf("http", "https", "about", "blob", "data")) return false
                    status.text = if (scheme == "snssdk1128") "已拦截抖音 App 内部跳转，继续留在网页识别页面。" else "已拦截不支持的网页跳转协议：$scheme"
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    Diagnostics.record(this@BrowserExtractActivity, "动态识别", "作品网页加载完成")
                    status.text = "页面已加载。请点击播放视频，应用会同时检测播放器和网络媒体请求。"
                    scanPage()
                }

                override fun onLoadResource(view: WebView?, url: String?) {
                    if (!url.isNullOrBlank()) observeCandidate(url)
                }

                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                    request?.let { req -> req.url?.toString()?.let { observeCandidate(it, req.requestHeaders) } }
                    return super.shouldInterceptRequest(view, request)
                }
            }
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val scanButton = Button(this).apply {
            text = "重新检测"
            isAllCaps = false
            setOnClickListener { scanPage() }
        }
        downloadButton = Button(this).apply {
            text = "等待识别视频…"
            isAllCaps = false
            isEnabled = false
            visibility = View.VISIBLE
            textSize = 16f
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(35, 132, 235)))
            minHeight = (56 * resources.displayMetrics.density).toInt()
            setOnClickListener { if (selectedMediaUrl != null) downloadSelected() else downloadHlsSelected() }
        }
        // Dedicated, full-width download action is anchored below the WebView so it
        // cannot be pushed off-screen by a tall page or browser content.
        root.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(scanButton, LinearLayout.LayoutParams(-1, 48))
        root.addView(downloadButton, LinearLayout.LayoutParams(-1, (56 * resources.displayMetrics.density).toInt()))
        setContentView(root)

        val raw = intent.getStringExtra("share_text").orEmpty()
        val target = ShareLinkResolver.extractUrl(raw) ?: raw.trim()
        if (target.startsWith("https://") || target.startsWith("http://")) {
            webView.loadUrl(target, mapOf("User-Agent" to USER_AGENT))
        } else {
            status.text = "没有找到可打开的网页链接。"
        }
    }

    private fun scanPage() {
        if (!::webView.isInitialized) return
        val script = """
            (function() {
              var urls = [];
              var hls = [];
              document.querySelectorAll('video').forEach(function(v) {
                if (v.currentSrc) {
                  urls.push(v.currentSrc);
                  if (/\.m3u8(?:[?#]|$)/i.test(v.currentSrc)) hls.push(v.currentSrc);
                }
                if (v.src) {
                  urls.push(v.src);
                  if (/\.m3u8(?:[?#]|$)/i.test(v.src)) hls.push(v.src);
                }
                v.querySelectorAll('source').forEach(function(s) {
                  if (s.src) {
                    urls.push(s.src);
                    if (/\.m3u8(?:[?#]|$)/i.test(s.src)) hls.push(s.src);
                  }
                });
              });
              performance.getEntriesByType('resource').forEach(function(e) {
                if (!e.name) return;
                var videoHost = /douyinvod|bytecdn|byteimg|bytedance|snssdk/i.test(e.name);
                var mediaPath = /video|\\.mp4|\\.m3u8|\\.mpd|mime_type=video|play_addr|tos-cn-ve/i.test(e.name);
                if (videoHost || mediaPath || e.initiatorType === 'video') {
                  urls.push(e.name);
                  if (/\\.m3u8(?:[?#]|$)/i.test(e.name)) hls.push(e.name);
                }
              });
              function inspectVideo(v) {
                if (!v || v.__videoStudioObserved) return;
                v.__videoStudioObserved = true;
                ['loadstart','loadedmetadata','canplay','playing'].forEach(function(ev) {
                  v.addEventListener(ev, function() {
                    if (v.currentSrc) urls.push(v.currentSrc);
                    if (v.src) urls.push(v.src);
                    window.VideoCapture.onCandidates(JSON.stringify(Array.from(new Set(urls))));
                  }, {passive:true});
                });
                if (v.currentSrc) urls.push(v.currentSrc);
                if (v.src) urls.push(v.src);
              }
              document.querySelectorAll('video').forEach(inspectVideo);
              if (!window.__videoStudioObserver && document.documentElement) {
                window.__videoStudioObserver = new MutationObserver(function() {
                  document.querySelectorAll('video').forEach(inspectVideo);
                });
                window.__videoStudioObserver.observe(document.documentElement, {
                  childList:true, subtree:true, attributes:true, attributeFilter:['src']
                });
              }
              window.VideoCapture.onHlsCandidates(JSON.stringify(Array.from(new Set(hls))));
              window.VideoCapture.onCandidates(JSON.stringify(Array.from(new Set(urls))));
            })();
        """.trimIndent()
        webView.evaluateJavascript(script, null)
    }

    private inner class MediaBridge {
        @JavascriptInterface
        fun onHlsCandidates(json: String) {
            try {
                val array = JSONArray(json)
                // Route every manifest through observeCandidate so the selected URL
                // and its player request headers are captured together on the UI thread.
                for (i in 0 until array.length()) {
                    val candidate = array.optString(i)
                    if ((candidate.startsWith("https://") || candidate.startsWith("http://")) &&
                        Uri.parse(candidate).path.orEmpty().endsWith(".m3u8", true)) {
                        observeCandidate(candidate)
                    }
                }
            } catch (_: Exception) { }
        }

        @JavascriptInterface
        fun onCandidates(json: String) {
            try {
                val array = JSONArray(json)
                for (i in 0 until array.length()) {
                    val candidate = array.optString(i)
                    if (candidate.startsWith("https://") || candidate.startsWith("http://")) {
                        observeCandidate(candidate)
                    }
                }
            } catch (_: Exception) { }
        }
    }

    private fun downloadHlsSelected() {
        val manifest = selectedHlsUrl ?: return
        downloadButton.isEnabled = false
        status.text = "正在解析 HLS 播放列表……"
        val headers = buildMap<String, String> {
            putAll(selectedHlsHeaders)
            if (entries.none { it.key.equals("User-Agent", true) }) {
                put("User-Agent", webView.settings.userAgentString.ifBlank { USER_AGENT })
            }
            if (entries.none { it.key.equals("Referer", true) }) {
                webView.url?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
            }
            if (entries.none { it.key.equals("Cookie", true) }) {
                CookieManager.getInstance().getCookie(manifest)?.takeIf { it.isNotBlank() }?.let { put("Cookie", it) }
            }
        }
        Thread {
            try {
                val result = HlsStreamDownloader.download(this, manifest, headers) { done, total ->
                    runOnUiThread { if (!isFinishing && !isDestroyed) status.text = "正在下载视频分段：$done / $total" }
                }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.text = "HLS 下载完成：${result.displayName}"
                        Toast.makeText(this, "已保存到 Movies/VideoStudio", Toast.LENGTH_LONG).show()
                        downloadButton.isEnabled = true
                    }
                }
            } catch (e: Exception) {
                Diagnostics.record(this, "HLS 下载", "下载或合并失败", "${e.javaClass.simpleName}: ${e.message}")
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        status.text = "HLS 下载失败：${e.message ?: "未知错误"}"
                        downloadButton.isEnabled = true
                    }
                }
            }
        }.start()
    }
    /** Validate WebView player requests before offering them as downloadable files. */
    private fun observeCandidate(raw: String, observedHeaders: Map<String, String> = emptyMap()) {
        val value = raw.trim()
        val candidateUri = runCatching { Uri.parse(value) }.getOrNull() ?: return
        val candidatePath = candidateUri.path.orEmpty().lowercase()
        if (candidateUri.scheme !in listOf("http", "https")) return
        if (candidatePath.endsWith(".m3u8")) {
            handler.post {
                if (!isFinishing && !isDestroyed && selectedMediaUrl == null) {
                    val userAgent = observedHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
                        ?: webView.settings.userAgentString.ifBlank { USER_AGENT }
                    val referer = observedHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
                        ?: webView.url.orEmpty()
                    val cookie = observedHeaders.entries.firstOrNull { it.key.equals("Cookie", true) }?.value
                        ?: CookieManager.getInstance().getCookie(value)
                    selectedHlsUrl = value
                    selectedHlsHeaders = buildMap {
                        put("User-Agent", userAgent)
                        if (referer.isNotBlank()) put("Referer", referer)
                        if (!cookie.isNullOrBlank()) put("Cookie", cookie)
                        observedHeaders.forEach { (key, headerValue) ->
                            if (key.equals("Accept", true) || key.equals("Accept-Language", true) || key.equals("Origin", true)) put(key, headerValue)
                        }
                    }
                    downloadButton.visibility = View.VISIBLE
                    downloadButton.isEnabled = true
                    downloadButton.text = "↓ 下载已识别视频（HLS）"
                    status.text = "检测到 HLS（M3U8）播放列表，可点击下方按钮尝试下载。"
                    Diagnostics.record(this, "动态识别", "已捕获 HLS 播放列表", "已保存 User-Agent、Referer 及可用 Cookie")
                }
            }
            return
        }
        if (candidatePath.endsWith(".mpd")) {
            handler.post {
                if (!isFinishing && !isDestroyed && ::webView.isInitialized) {
                    val userAgent = observedHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
                        ?: webView.settings.userAgentString.ifBlank { USER_AGENT }
                    val referer = observedHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
                        ?: webView.url.orEmpty()
                    val cookie = observedHeaders.entries.firstOrNull { it.key.equals("Cookie", true) }?.value
                        ?: CookieManager.getInstance().getCookie(value)
                    selectedDashUrl = value
                    selectedDashHeaders = buildMap {
                        put("User-Agent", userAgent)
                        if (referer.isNotBlank()) put("Referer", referer)
                        if (!cookie.isNullOrBlank()) put("Cookie", cookie)
                        observedHeaders.forEach { (key, headerValue) ->
                            if (key.equals("Accept", true) || key.equals("Accept-Language", true) || key.equals("Origin", true)) put(key, headerValue)
                        }
                    }
                    status.text = "已识别 DASH（MPD）视频流并保存网页请求信息；当前版本尚未支持 DASH 音视频轨合并下载。"
                    Diagnostics.record(this, "动态识别", "已捕获 DASH 播放列表", "已保存请求头字段；暂不提供下载，避免生成缺少音轨的文件")
                }
            }
            return
        }
        if (!isPotentialVideoRequest(value) || validatedUrls.contains(value) || !validatingUrls.add(value)) return

        // JavaScriptInterface callbacks may arrive on a WebView bridge thread. Capture
        // WebView state only on the main thread, then perform all network I/O off-thread.
        handler.post {
            if (isFinishing || isDestroyed || !::webView.isInitialized) {
                validatingUrls.remove(value)
                return@post
            }
            val userAgent = observedHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value
                ?: webView.settings.userAgentString.ifBlank { USER_AGENT }
            val pageReferer = observedHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
                ?: webView.url.orEmpty()
            val cookieHeader = observedHeaders.entries.firstOrNull { it.key.equals("Cookie", true) }?.value
                ?: CookieManager.getInstance().getCookie(value)
            Thread {
                try {
                    val connection = (URL(value).openConnection() as java.net.HttpURLConnection).apply {
                        instanceFollowRedirects = true
                        connectTimeout = 7000
                        readTimeout = 9000
                        requestMethod = "GET"
                        setRequestProperty("Range", "bytes=0-15")
                        setRequestProperty("User-Agent", userAgent)
                        if (pageReferer.isNotBlank()) setRequestProperty("Referer", pageReferer)
                        if (!cookieHeader.isNullOrBlank()) setRequestProperty("Cookie", cookieHeader)
                        observedHeaders.forEach { (key, headerValue) ->
                            if (key.equals("Accept", true) || key.equals("Accept-Language", true) || key.equals("Origin", true)) {
                                setRequestProperty(key, headerValue)
                            }
                        }
                    }
                    try {
                        val code = connection.responseCode
                        if (code !in 200..299 && code != 206) {
                            Diagnostics.record(this@BrowserExtractActivity, "动态识别-验证视频源", "候选源返回非成功 HTTP 状态", "HTTP=$code; MIME=${connection.contentType.orEmpty()}; URL=$value")
                            return@Thread
                        }
                        val mime = connection.contentType.orEmpty().substringBefore(';').trim().lowercase()
                        val contentLength = connection.getHeaderFieldLong("Content-Length", -1L)
                        val path = Uri.parse(connection.url.toString()).lastPathSegment.orEmpty().lowercase()
                        if (path.endsWith(".m3u8") || path.endsWith(".mpd") ||
                            path.endsWith(".ts") || path.endsWith(".m4s") ||
                            mime.contains("mpegurl") || mime.contains("dash+xml") ||
                            mime == "video/mp2t" || mime == "video/iso.segment") {
                            runOnUiThread {
                                if (selectedMediaUrl == null) {
                                    status.text = "检测到分段视频流，当前版本暂不支持合并；继续尝试查找完整视频文件。"
                                }
                            }
                            return@Thread
                        }
                        val bytes = connection.inputStream.use { input ->
                            val buffer = ByteArray(16)
                            val count = input.read(buffer)
                            if (count > 0) buffer.copyOf(count) else byteArrayOf()
                        }
                        val isMp4 = bytes.size >= 8 &&
                            String(bytes, 4, 4, Charsets.US_ASCII) == "ftyp"
                        if (mime == "video/mp4" || mime.startsWith("video/") || isMp4) {
                            val finalUrl = connection.url.toString()
                            validatedUrls.add(value)
                            validatedUrls.add(finalUrl)
                            runOnUiThread {
                                if (!isFinishing && !isDestroyed && selectedMediaUrl == null) {
                                    selectedMediaUrl = finalUrl
                                    selectedMediaMime = if (mime.startsWith("video/")) mime else "video/mp4"
                                    selectedRequestHeaders = buildMap {
                                        put("User-Agent", userAgent)
                                        if (pageReferer.isNotBlank()) put("Referer", pageReferer)
                                        if (!cookieHeader.isNullOrBlank()) put("Cookie", cookieHeader)
                                        observedHeaders.forEach { (key, value) ->
                                            if (key.equals("Accept", true) || key.equals("Accept-Language", true) || key.equals("Origin", true)) put(key, value)
                                        }
                                    }
                                    downloadButton.visibility = View.VISIBLE
                                    downloadButton.isEnabled = true
                                    downloadButton.text = "↓ 下载已识别视频"
                                    Diagnostics.record(this@BrowserExtractActivity, "动态识别", "下载按钮已显示", "MIME=$selectedMediaMime")
                                    status.text = "已验证视频文件（$selectedMediaMime），点击下方蓝色按钮下载。"
                                }
                            }
                        } else {
                            Diagnostics.record(
                                this@BrowserExtractActivity,
                                "动态识别-验证视频源",
                                "候选资源不是可识别的视频文件",
                                "HTTP=$code; MIME=$mime; ContentLength=$contentLength; URL=$value"
                            )
                        }
                    } finally {
                        connection.disconnect()
                    }
                } catch (e: Exception) {
                    Diagnostics.record(this@BrowserExtractActivity, "动态识别-验证视频源", "候选视频源验证失败", "${e.javaClass.simpleName}: ${e.message}; URL=$value")
                    // Candidate may be expired, login-protected, or blocked by the platform.
                } finally {
                    validatingUrls.remove(value)
                }
            }.start()
        }
    }

    private fun isPotentialVideoRequest(value: String): Boolean {
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return false
        if (uri.scheme !in listOf("http", "https")) return false
        val path = uri.path.orEmpty().lowercase()
        val query = uri.encodedQuery.orEmpty().lowercase()
        val host = uri.host.orEmpty().lowercase()
        if (path.endsWith(".js") || path.endsWith(".css") || path.endsWith(".png") ||
            path.endsWith(".jpg") || path.endsWith(".webp") || path.endsWith(".svg") ||
            path.endsWith(".ts") || path.endsWith(".m4s")) return false
        return path.endsWith(".m3u8") || path.endsWith(".mpd") || path.endsWith(".mp4") || query.contains("mime_type=video") ||
            query.contains("video_id=") || query.contains("play_addr") ||
            path.contains("/video/") || host.contains("tos-cn-ve") ||
            host.contains("douyinvod") || host.contains("bytecdn")
    }

    /**
     * Only offer progressive video files to DownloadManager. HLS manifests and their
     * individual transport-stream/fMP4 segments must not be mislabeled as complete MP4s.
     */
    private fun isProgressiveVideoUrl(value: String): Boolean {
        val uri = runCatching { Uri.parse(value) }.getOrNull() ?: return false
        val path = uri.lastPathSegment.orEmpty().lowercase()
        if (path.endsWith(".m3u8") || path.endsWith(".mpd") ||
            path.endsWith(".ts") || path.endsWith(".m4s") ||
            path.endsWith(".m4a") || path.endsWith(".aac")) return false
        return path.endsWith(".mp4") ||
            value.contains("mime_type=video", true) ||
            value.contains("playwm", true) ||
            value.contains("tos-cn-ve", true)
    }

    private fun downloadSelected() {
        val media = selectedMediaUrl ?: return
        try {
            val page = webView.url.orEmpty()
            val fileName = URLUtil.guessFileName(
                media, null, selectedMediaMime
            ).substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
            val request = DownloadManager.Request(Uri.parse(media))
                .setTitle("已识别的视频")
                .setDescription("视频工作站 · 动态网页识别")
                .setMimeType(selectedMediaMime)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(true)
                .setAllowedOverRoaming(false)
                .addRequestHeader("User-Agent", selectedRequestHeaders.entries.firstOrNull { it.key.equals("User-Agent", true) }?.value?.takeIf { it.isNotBlank() } ?: webView.settings.userAgentString.ifBlank { USER_AGENT })
                .setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_MOVIES,
                    "VideoStudio/${System.currentTimeMillis()}_$fileName"
                )
            selectedRequestHeaders.forEach { (key, value) ->
                if (!key.equals("User-Agent", true) && !key.equals("Referer", true) && !key.equals("Cookie", true)) request.addRequestHeader(key, value)
            }
            selectedRequestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value?.let { request.addRequestHeader("Referer", it) }
                ?: run { if (page.isNotBlank()) request.addRequestHeader("Referer", page) }
            selectedRequestHeaders.entries.firstOrNull { it.key.equals("Cookie", true) }?.value?.let { request.addRequestHeader("Cookie", it) }
                ?: CookieManager.getInstance().getCookie(media)?.let {
                if (it.isNotBlank()) request.addRequestHeader("Cookie", it)
            }
            Diagnostics.record(this, "动态识别-下载", "正在提交系统下载任务", "MIME=$selectedMediaMime; Referer=${selectedRequestHeaders.containsKey("Referer")}; Cookie=${selectedRequestHeaders.containsKey("Cookie")}; UA=${selectedRequestHeaders.containsKey("User-Agent")}")
            downloadButton.isEnabled = false
            downloadButton.text = "正在创建下载任务…"
            val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val downloadId = manager.enqueue(request)
            Diagnostics.record(this, "动态识别-下载", "系统下载任务已创建", "DownloadManager ID=$downloadId; MIME=$selectedMediaMime")
            activeDownloadId = downloadId
            downloadButton.isEnabled = false
            downloadButton.text = "已加入下载队列"
            status.text = "下载任务已加入系统队列，正在等待下载…可在通知栏或「任务」页查看进度。"
            Toast.makeText(this, "已加入下载队列", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Diagnostics.record(this, "动态识别-下载", "创建下载任务失败", "${e.javaClass.simpleName}: ${e.message}")
            status.text = "创建下载任务失败：${e.message}"
        }
    }

    /** Reflect the actual DownloadManager state instead of treating enqueue as completion. */
    private fun checkDownloadStatus() {
        val id = activeDownloadId ?: return
        if (isFinishing || isDestroyed) return
        val manager = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val cursor = manager.query(DownloadManager.Query().setFilterById(id)) ?: return
        cursor.use {
            if (!it.moveToFirst()) return
            val statusIndex = it.getColumnIndex(DownloadManager.COLUMN_STATUS)
            val reasonIndex = it.getColumnIndex(DownloadManager.COLUMN_REASON)
            val downloadedIndex = it.getColumnIndex(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val totalIndex = it.getColumnIndex(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
            if (statusIndex < 0) return
            when (it.getInt(statusIndex)) {
                DownloadManager.STATUS_PENDING -> status.text = "下载任务已排队，等待系统开始…"
                DownloadManager.STATUS_RUNNING -> {
                    val done = if (downloadedIndex >= 0) it.getLong(downloadedIndex) else -1L
                    val total = if (totalIndex >= 0) it.getLong(totalIndex) else -1L
                    status.text = if (done >= 0 && total > 0) "正在下载：${(done * 100 / total).coerceIn(0, 100)}%（${done / 1024 / 1024} / ${total / 1024 / 1024} MB）" else "系统正在下载视频…"
                }
                DownloadManager.STATUS_PAUSED -> {
                    val reason = if (reasonIndex >= 0) it.getInt(reasonIndex) else 0
                    status.text = "下载已暂停（原因代码：$reason），网络恢复后系统可能自动继续。"
                }
                DownloadManager.STATUS_SUCCESSFUL -> {
                    status.text = "下载完成！视频已保存到手机 Movies/VideoStudio 文件夹。"
                    downloadButton.text = "下载已完成"
                    Diagnostics.record(this, "动态识别-下载", "系统下载完成", "DownloadManager ID=$id")
                    activeDownloadId = null
                }
                DownloadManager.STATUS_FAILED -> {
                    val reason = if (reasonIndex >= 0) it.getInt(reasonIndex) else 0
                    status.text = "下载失败（系统错误代码：$reason）。请重新识别视频源后再试。"
                    downloadButton.isEnabled = true
                    downloadButton.text = "重新下载"
                    Diagnostics.record(this, "动态识别-下载", "系统下载失败", "DownloadManager ID=$id; reason=$reason")
                    activeDownloadId = null
                }
            }
        }
    }
    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::webView.isInitialized) {
            webView.removeJavascriptInterface("VideoCapture")
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36"
    }
}
