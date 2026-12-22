package com.zesucell.videolinkdownloader

import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.util.Locale

/**
 * Reads container/track metadata without decoding the video.
 * This is a preflight aid for the future frame-by-frame processing pipeline,
 * not a guarantee that every codec/profile can be decoded on the device.
 */
object VideoInputInspector {
    data class Summary(
        val mime: String,
        val width: Int,
        val height: Int,
        val durationMs: Long,
        val frameRate: Int?,
        val rotationDegrees: Int,
        val hasAudio: Boolean,
        val audioMimeTypes: List<String>,
        val decoderName: String?,
        val encoderName: String?,
        val supportsSurfaceEncoder: Boolean
    ) {
        fun displayText(): String {
            val durationSeconds = durationMs / 1000L
            val duration = String.format(
                Locale.getDefault(), "%d:%02d", durationSeconds / 60L, durationSeconds % 60L
            )
            val fps = frameRate?.let { " · ${it}fps" } ?: ""
            val rotation = if (rotationDegrees != 0) " · 旋转 ${rotationDegrees}°" else ""
            val audio = if (hasAudio) "含音轨(${audioMimeTypes.joinToString()})" else "无音轨"
            val decoder = decoderName?.let { "解码器：${it}" } ?: "无匹配解码器"
            val encoder = when {
                supportsSurfaceEncoder -> "Surface编码器：${encoderName}"
                encoderName != null -> "编码器不支持Surface输入：${encoderName}"
                else -> "未找到H.264编码器"
            }
            return "输入检查：${width}×${height}${fps} · ${duration} · ${audio}${rotation} · ${mime} · ${decoder} · ${encoder}"
        }
    }

    fun inspect(context: Context, uri: Uri): Summary {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            var video: MediaFormat? = null
            val audioMimes = linkedSetOf<String>()
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
                when {
                    mime.startsWith("video/") && video == null -> video = format
                    mime.startsWith("audio/") -> audioMimes.add(mime)
                }
            }
            val format = video ?: throw IllegalArgumentException("文件中没有找到可识别的视频轨道")
            val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val width = format.getInteger(MediaFormat.KEY_WIDTH)
            val height = format.getInteger(MediaFormat.KEY_HEIGHT)
            require(width > 0 && height > 0) { "视频分辨率信息无效" }
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            val fps = if (format.containsKey(MediaFormat.KEY_FRAME_RATE)) {
                format.getInteger(MediaFormat.KEY_FRAME_RATE).takeIf { it in 1..240 }
            } else null
            val rotation = if (format.containsKey(MediaFormat.KEY_ROTATION)) {
                format.getInteger(MediaFormat.KEY_ROTATION).let { ((it % 360) + 360) % 360 }
            } else 0
            val codecList = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            val decoder = runCatching { codecList.findDecoderForFormat(format) }.getOrNull()
            val outputFormat = MediaFormat.createVideoFormat("video/avc", width, height).apply {
                if (fps != null) setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_BIT_RATE, (width.toLong() * height * 5L).coerceIn(1_000_000L, 40_000_000L).toInt())
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            }
            val encoder = runCatching { codecList.findEncoderForFormat(outputFormat) }.getOrNull()
            val surfaceEncoder = encoder?.let { name ->
                runCatching {
                    val info = codecList.codecInfos.first { it.name == name }
                    info.getCapabilitiesForType("video/avc").colorFormats
                        .contains(MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                }.getOrDefault(false)
            } ?: false
            return Summary(
                mime = mime,
                width = width,
                height = height,
                durationMs = (durationUs / 1000L).coerceAtLeast(0L),
                frameRate = fps,
                rotationDegrees = rotation,
                hasAudio = audioMimes.isNotEmpty(),
                audioMimeTypes = audioMimes.toList(),
                decoderName = decoder,
                encoderName = encoder,
                supportsSurfaceEncoder = surfaceEncoder
            )
        } finally {
            extractor.release()
        }
    }
}
