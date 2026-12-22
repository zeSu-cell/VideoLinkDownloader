package com.zesucell.videolinkdownloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
        var currentUrl = manifestUrl
        var playlist = fetchText(currentUrl, headers)
        // Resolve a master playlist by choosing the highest advertised bandwidth.
        if (playlist.contains("#EXT-X-STREAM-INF")) {
            val lines = playlist.lines()
            val variants = mutableListOf<Pair<Long, String>>()
            var bandwidth = 0L
            for (line in lines) {
                val trimmed = line.trim()
                if (trimmed.startsWith("#EXT-X-STREAM-INF")) {
                    bandwidth = Regex("BANDWIDTH=(\\d+)").find(trimmed)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                } else if (trimmed.isNotEmpty() && !trimmed.startsWith("#")) {
                    variants += bandwidth to URL(URL(currentUrl), trimmed).toString()
                    bandwidth = 0L
                }
            }
            currentUrl = variants.maxByOrNull { it.first }?.second
                ?: error("主播放列表中没有可用的视频清晰度")
            playlist = fetchText(currentUrl, headers)
        }

        require(playlist.startsWith("#EXTM3U")) { "返回内容不是有效的 HLS 播放列表" }
        require(playlist.contains("#EXT-X-ENDLIST")) { "检测到直播流；当前版本先支持已结束的点播视频" }
        require(!playlist.contains("#EXT-X-BYTERANGE")) { "该播放列表使用字节范围分段，当前版本暂不支持" }
        val keyLine = playlist.lines().firstOrNull { it.trim().startsWith("#EXT-X-KEY") }
        if (keyLine != null && !keyLine.contains("METHOD=NONE")) {
            error("该视频流带有加密或 DRM 保护，当前版本不会尝试绕过")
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
                    if (initUri != null) copyUrl(initUri, headers, URL(manifestUrl).host, output)
                    segments.forEachIndexed { index, segment ->
                        copyUrl(segment, headers, URL(manifestUrl).host, output)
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

    private fun fetchText(url: String, headers: Map<String, String>): String {
        val connection = open(url, headers)
        try {
            require(connection.responseCode in 200..299) { "读取播放列表失败：HTTP ${connection.responseCode}" }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    private fun copyUrl(url: String, headers: Map<String, String>, cookieHost: String, output: BufferedOutputStream) {
        val safeHeaders = if (URL(url).host.equals(cookieHost, true)) headers else headers.filterKeys { !it.equals("Cookie", true) }
        val connection = open(url, safeHeaders)
        try {
            require(connection.responseCode in 200..299) { "媒体分段下载失败：HTTP ${connection.responseCode}" }
            BufferedInputStream(connection.inputStream).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
            }
        } finally {
            connection.disconnect()
        }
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
