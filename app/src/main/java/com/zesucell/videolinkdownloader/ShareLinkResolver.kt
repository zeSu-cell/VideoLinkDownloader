package com.zesucell.videolinkdownloader

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.regex.Pattern

data class ResolvedVideo(val url: String, val title: String, val pageUrl: String, val mimeType: String = "video/mp4")

object ShareLinkResolver {
    private val urlPattern = Pattern.compile("https?://[^\\s\\u3000<>\\\"']+", Pattern.CASE_INSENSITIVE)

    fun extractUrl(text: String): String? {
        val matcher = urlPattern.matcher(text)
        while (matcher.find()) {
            val candidate = matcher.group().trim().trimEnd(')', ']', '}', '，', ',', '。', ';')
            val parsed = Uri.parse(candidate)
            if (parsed.scheme in listOf("http", "https") && !parsed.host.isNullOrBlank()) return candidate
        }
        return null
    }

    fun resolve(input: String): ResolvedVideo {
        val extracted = extractUrl(input) ?: input.trim()
        val first = URL(extracted)
        require(first.protocol == "http" || first.protocol == "https") { "没有找到有效的视频链接" }

        val pageConnection = (first.openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 15000
            readTimeout = 20000
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Referer", "https://www.douyin.com/")
        }
        val pageUrl: String
        val html: String
        try {
            val code = pageConnection.responseCode
            if (code !in 200..299) throw IllegalStateException("链接打开失败（HTTP $code）")
            pageUrl = pageConnection.url.toString()
            val type = pageConnection.contentType.orEmpty()
            if (type.startsWith("video/")) {
                pageConnection.disconnect()
                return validateMedia(pageUrl, "", pageUrl)
            }
            if (!type.contains("html", true) && !type.contains("text", true)) {
                throw IllegalStateException("链接返回的不是网页或视频文件，已阻止错误下载")
            }
            // Bound the response while reading; readText().take(...) still downloads the
            // entire page before truncating and can allocate excessive memory on large pages.
            html = pageConnection.inputStream.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var remaining = MAX_HTML_BYTES
                while (remaining > 0) {
                    val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                    if (count < 0) break
                    output.write(buffer, 0, count)
                    remaining -= count
                }
                output.toString(Charsets.UTF_8.name())
            }
        } finally {
            pageConnection.disconnect()
        }

        val title = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.replace(Regex("<[^>]+>"), "")?.trim()
            ?.replace("&amp;", "&") ?: "已识别分享视频"

        val candidates = LinkedHashSet<String>()
        // Douyin SSR commonly embeds the playable stream in its hydration JSON.
        val scriptBodies = Regex("""<script[^>]*>(.*?)</script>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .findAll(html).map { it.groupValues[1] }
        for (body in scriptBodies) {
            val jsonText = body.trim()
            // Some sites wrap hydration JSON in assignments such as
            // "window.__DATA__ = {...};" instead of a bare JSON script.
            val startObject = jsonText.indexOf('{')
            val startArray = jsonText.indexOf('[')
            val start = listOf(startObject, startArray).filter { it >= 0 }.minOrNull() ?: -1
            if (start >= 0) {
                val opener = jsonText[start]
                val closer = if (opener == '{') '}' else ']'
                val end = jsonText.lastIndexOf(closer)
                if (end > start) {
                    val payload = jsonText.substring(start, end + 1)
                    try {
                        if (opener == '{') collectMedia(JSONObject(payload), candidates)
                        else collectMedia(JSONArray(payload), candidates)
                    } catch (_: Exception) { }
                }
            }
            // Also scan escaped stream URLs from non-JSON bootstrap scripts.
            Regex("""https?:\\?/\\?/[^\\s"'<>]+""").findAll(jsonText).forEach {
                val candidate = cleanUrl(it.value)
                if (looksLikeVideo(candidate)) candidates.add(candidate)
            }
        }
        // Fallback for SSR escaped URL strings. Only accept URLs that look like video streams.
        Regex("""https?:\\?/\\?/[^\\s"'<>]+""").findAll(html).forEach {
            val candidate = cleanUrl(it.value)
            if (looksLikeVideo(candidate)) candidates.add(candidate)
        }

        var resolvedVideo: ResolvedVideo? = null
        for (candidate in candidates) {
            // Keep the validated response instead of probing the same signed URL twice.
            // Short-lived CDN URLs may expire between validation and the second request.
            resolvedVideo = try { validateMedia(candidate, title, pageUrl) } catch (_: Exception) { null }
            if (resolvedVideo != null) break
        }
        return resolvedVideo ?: throw IllegalStateException("已打开作品页，但没有找到可验证的视频流。可能需要登录、作品不可公开访问，或平台暂未提供可用播放地址。")
    }

    private fun collectMedia(value: Any?, out: MutableSet<String>, key: String = "") {
        when (value) {
            is JSONObject -> {
                val keys = value.keys()
                while (keys.hasNext()) {
                    val childKey = keys.next()
                    collectMedia(value.opt(childKey), out, childKey.lowercase())
                }
            }
            is JSONArray -> for (i in 0 until value.length()) collectMedia(value.opt(i), out, key)
            is String -> {
                val candidate = cleanUrl(value)
                if (looksLikeVideo(candidate) &&
                    (key.contains("play") || key.contains("download") || key.contains("url") ||
                        key.contains("src") || key.contains("video") || key.isBlank())) out.add(candidate)
            }
        }
    }

    private fun cleanUrl(raw: String): String {
        var value = raw.trim()
            .replace("\\\\u002F", "/")
            .replace("\\u002F", "/")
            .replace("\\\\/", "/")
            .replace("\\/", "/")
            .replace("\\\\u0026", "&")
            .replace("\\u0026", "&")
            .replace("&amp;", "&")
            .replace("\\u003D", "=")
            .replace("\\u003d", "=")
        if (!value.startsWith("http", ignoreCase = true) && value.contains("%3A", ignoreCase = true)) {
            value = try { URLDecoder.decode(value, "UTF-8") } catch (_: Exception) { value }
        }
        if (value.startsWith("//")) value = "https:$value"
        return value.trim().trimEnd('\\', '"', '\'', ',', ')', ']', ';')
    }

    private fun looksLikeVideo(value: String): Boolean {
        val lower = value.lowercase()
        return lower.startsWith("http") && (lower.contains("video") ||
            lower.contains("mime_type=video") || lower.contains(".mp4") ||
            lower.contains("tos-cn-ve") || lower.contains("playwm"))
    }

    private fun validateMedia(candidate: String, title: String, pageUrl: String): ResolvedVideo {
        val connection = (URL(candidate).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 12000
            readTimeout = 15000
            requestMethod = "GET"
            setRequestProperty("Range", "bytes=0-31")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("Referer", pageUrl)
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299 && code != 206) throw IllegalStateException("视频资源不可访问（HTTP $code）")
            val mime = connection.contentType.orEmpty().substringBefore(';').trim().lowercase()
            val path = Uri.parse(connection.url.toString()).lastPathSegment.orEmpty().lowercase()
            if (path.endsWith(".m3u8") || path.endsWith(".mpd") ||
                path.endsWith(".ts") || path.endsWith(".m4s") ||
                path.endsWith(".mpegts") || mime.contains("mpegurl") ||
                mime.contains("dash+xml") || mime == "video/mp2t" ||
                mime == "video/iso.segment") {
                throw IllegalStateException("检测到的是播放列表或视频分片，不是完整视频文件；当前版本暂不支持 HLS/DASH 合并")
            }
            val header = ByteArray(12)
            val headerSize = connection.inputStream.use { input ->
                var total = 0
                while (total < header.size) {
                    val read = input.read(header, total, header.size - total)
                    if (read < 0) break
                    total += read
                }
                total
            }
            val isMp4 = headerSize >= 8 &&
                String(header, 4, 4, Charsets.US_ASCII) == "ftyp"
            if (!mime.startsWith("video/") && !isMp4) {
                throw IllegalStateException("服务器返回的不是可直接下载的视频文件，已取消下载")
            }
            return ResolvedVideo(connection.url.toString(), title, pageUrl, mime.ifBlank { "video/mp4" })
        } finally {
            connection.disconnect()
        }
    }

    private const val MAX_HTML_BYTES = 8 * 1024 * 1024
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36"
}
