package com.zesucell.videolinkdownloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.CookieManager
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Downloads ordinary, non-DRM HLS VOD playlists. It deliberately refuses live,
 * SAMPLE-AES/AES encrypted and DRM-protected playlists instead of bypassing protection.
 * MPEG-TS segments are concatenated as .ts; fragmented MP4 playlists include EXT-X-MAP.
 */
object HlsStreamDownloader {
    data class Result(val uri: Uri, val displayName: String, val mimeType: String)

    fun download(
        context: Context,
        manifestUrl: String,
        headers: Map<String, String>,
        onProgress: (Int, Int) -> Unit
    ): Result {
        val credentialHost = URL(manifestUrl).host
        var currentUrl = manifestUrl
        var playlist = fetchText(currentUrl, headers, credentialHost)
        // Resolve a master playlist by choosing the highest advertised bandwidth.
        if (playlist.contains("#EXT-X-STREAM-INF")) {
            val lines = playlist.lines()
            val audioGroupsWithExternalUri = lines.mapNotNull { line ->
                val trimmed = line.trim()
                if (!trimmed.startsWith("#EXT-X-MEDIA:") ||
                    !trimmed.contains("TYPE=AUDIO", true)) return@mapNotNull null
                val group = Regex("""GROUP-ID="([^"]+)"""").find(trimmed)?.groupValues?.get(1)
                val uri = Regex("""URI="([^"]+)"""").find(trimmed)?.groupValues?.get(1)
                if (!group.isNullOrBlank() && !uri.isNullOrBlank()) group else null
            }.toSet()
            val variants = mutableListOf<Triple<Long, String, String?>>()
            var bandwidth = 0L
            var audioGroup: String? = null
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.startsWith("#EXT-X-STREAM-INF")) {
                    bandwidth = Regex("BANDWIDTH=(\\d+)").find(trimmed)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                    audioGroup = Regex("""AUDIO="([^"]+)"""").find(trimmed)?.groupValues?.get(1)
                } else if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                    variants += Triple(bandwidth, URL(URL(currentUrl), trimmed).toString(), audioGroup)
                    bandwidth = 0L
                    audioGroup = null
                }
            }
            require(variants.isNotEmpty()) { "主播放列表中没有可用的视频清晰度" }
            // Prefer the highest-bandwidth variant whose audio is muxed in-band.
            // Selecting an external-audio variant would otherwise create a silent video.
            val compatibleVariants = variants.filter { it.third !in audioGroupsWithExternalUri }
            val selected = compatibleVariants.maxByOrNull { it.first }
                ?: error("该 HLS 播放列表的所有清晰度都使用独立音频轨；当前版本尚不能合并独立音视频轨，请尝试普通 MP4 源。")
            currentUrl = selected.second
            playlist = fetchText(currentUrl, headers, credentialHost)
        }

        require(playlist.startsWith("#EXTM3U")) { "返回内容不是有效的 HLS 播放列表" }
        require(playlist.contains("#EXT-X-ENDLIST")) { "检测到直播流；当前版本先支持已结束的点播视频" }
        require(!playlist.contains("#EXT-X-BYTERANGE")) { "该播放列表使用字节范围分段，当前版本暂不支持" }
        // Inspect every key declaration: checking only the first one can miss a
        // later encrypted period in playlists that rotate keys.
        val keyLines = playlist.lines().map { it.trim() }.filter {
            it.startsWith("#EXT-X-KEY:") || it.startsWith("#EXT-X-SESSION-KEY:")
        }
        val protectedKey = keyLines.firstOrNull { line ->
            !Regex("METHOD=NONE(?:,|$)").containsMatchIn(line)
        }
        if (protectedKey != null) {
            error("该视频流包含加密密钥声明（" + protectedKey.substringBefore(',') + "），当前版本不会尝试绕过加密或 DRM 保护")
        }

        val initLine = playlist.lines().firstOrNull { it.trim().startsWith("#EXT-X-MAP:") }
        val initUri = initLine?.let {
            Regex("URI=\"([^\"]+)\"").find(it)?.groupValues?.get(1)
                ?: error("无法解析 fMP4 初始化分段")
        }?.let { URL(URL(currentUrl), it).toString() }
        val segments = playlist.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { URL(URL(currentUrl), it).toString() }
        require(segments.isNotEmpty()) { "播放列表中没有媒体分段" }
        require(segments.size <= 12000) { "分段数量过多，已停止以避免占用过多空间" }

        val isFmp4 = initUri != null || segments.any { it.substringBefore('?').endsWith(".m4s", true) }
        val extension = if (isFmp4) "mp4" else "ts"
        val mime = if (isFmp4) "video/mp4" else "video/mp2t"
        val name = "VideoStudio_HLS_${System.currentTimeMillis()}.$extension"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, mime)
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VideoStudio")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val resolver = context.contentResolver
        val collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val outputUri = resolver.insert(collection, values) ?: error("无法在 Movies/VideoStudio 创建文件")
        try {
            resolver.openOutputStream(outputUri, "w")!!.use { raw ->
                BufferedOutputStream(raw).use { output ->
                    if (initUri != null) copyUrl(initUri, headers, credentialHost, output)
                    segments.forEachIndexed { index, segment ->
                        try {
                            copyUrl(segment, headers, credentialHost, output)
                        } catch (e: Exception) {
                            throw IllegalStateException(
                                "第 ${index + 1}/${segments.size} 个视频分段下载失败：${e.message ?: "网络错误"}",
                                e
                            )
                        }
                        onProgress(index + 1, segments.size)
                    }
                    output.flush()
                }
            }
            if (Build.VERSION.SDK_INT >= 29) {
                resolver.update(outputUri, ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }, null, null)
            }
            return Result(outputUri, name, mime)
        } catch (e: Exception) {
            resolver.delete(outputUri, null, null)
            throw e
        }
    }

    private fun fetchText(url: String, headers: Map<String, String>, credentialHost: String): String {
        val connection = open(url, headersForUrl(url, headers, credentialHost))
        try {
            require(connection.responseCode in 200..299) { "读取播放列表失败：HTTP ${connection.responseCode}" }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun copyUrl(url: String, headers: Map<String, String>, credentialHost: String, output: BufferedOutputStream) {
        val connection = open(url, headersForUrl(url, headers, credentialHost))
        try {
            val code = connection.responseCode
            require(code in 200..299) { "媒体分段下载失败：HTTP $code" }
            val contentType = connection.contentType.orEmpty().substringBefore(';').trim().lowercase()
            require(contentType !in setOf("text/html", "application/xhtml+xml", "application/json")) {
                "媒体分段返回了网页或 JSON，而不是视频数据（HTTP $code，类型 ${contentType.ifBlank { "未知" }}）；可能需要登录或播放链接已过期"
            }
            BufferedInputStream(connection.inputStream).use { input ->
                val buffer = ByteArray(64 * 1024)
                var firstChunk = true
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (firstChunk) {
                        firstChunk = false
                        val prefix = String(buffer, 0, minOf(count, 256), Charsets.UTF_8)
                            .trimStart('\uFEFF', ' ', '\n', '\r', '\t').lowercase()
                        require(!prefix.startsWith("<!doctype html") && !prefix.startsWith("<html") && !prefix.startsWith("{")) {
                            "媒体分段内容疑似登录页或错误响应，已停止保存损坏文件"
                        }
                    }
                    output.write(buffer, 0, count)
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun headersForUrl(url: String, headers: Map<String, String>, credentialHost: String): Map<String, String> {
        val sameHost = URL(url).host.equals(credentialHost, true)
        val result = headers.filterKeys { sameHost || !it.equals("Cookie", true) }.toMutableMap()
        // Do not forward captured cookies to a different CDN host. Use only cookies
        // that Android's cookie store says are valid for this exact request URL.
        if (result.keys.none { it.equals("Cookie", true) }) {
            CookieManager.getInstance().getCookie(url)?.takeIf { it.isNotBlank() }?.let {
                result["Cookie"] = it
            }
        }
        return result
    }

    private fun open(url: String, headers: Map<String, String>): HttpURLConnection {
        return (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 30000
            requestMethod = "GET"
            headers.forEach { (key, value) -> setRequestProperty(key, value) }
        }
    }
}
