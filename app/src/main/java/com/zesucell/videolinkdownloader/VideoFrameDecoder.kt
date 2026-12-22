package com.zesucell.videolinkdownloader

import android.content.Context
import android.graphics.Bitmap
import android.media.Image
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.Closeable

/**
 * Synchronous compressed-video decoder that exposes decoded YUV frames.
 *
 * A returned Frame owns its MediaCodec output slot. The caller MUST close the
 * frame before requesting another one, otherwise the decoder can run out of
 * output buffers. No RGB conversion or AI processing is performed here.
 */
class VideoFrameDecoder(
    context: Context,
    uri: Uri,
    private val inputTimeoutUs: Long = DEFAULT_TIMEOUT_US,
    private val outputTimeoutUs: Long = DEFAULT_TIMEOUT_US
) : Closeable {

    class Frame internal constructor(
        val image: Image,
        val presentationTimeUs: Long,
        val width: Int,
        val height: Int,
        private val release: () -> Unit
    ) : Closeable {
        private var closed = false

        /** Copies this decoded frame into an independent bitmap for AI inference. */
        fun toBitmap(): Bitmap {
            check(!closed) { "视频帧已释放" }
            return Yuv420ImageConverter.toBitmap(image)
        }

        @Synchronized
        override fun close() {
            if (!closed) {
                closed = true
                try {
                    image.close()
                } finally {
                    release()
                }
            }
        }
    }

    private val extractor = MediaExtractor()
    private var codec: MediaCodec? = null
    private val bufferInfo = MediaCodec.BufferInfo()
    private var inputEos = false
    private var outputEos = false
    private var closed = false
    private var outstandingFrame = false
    private var outputWidth = 0
    private var outputHeight = 0

    init {
        require(inputTimeoutUs >= 0L && outputTimeoutUs >= 0L) {
            "解码等待时间不能为负数"
        }
        var createdCodec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var selectedFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                if (candidate.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    selectedFormat = candidate
                    extractor.selectTrack(index)
                    break
                }
            }
            val sourceFormat = selectedFormat
                ?: throw IllegalArgumentException("文件中没有可解码的视频轨道")
            val mime = sourceFormat.getString(MediaFormat.KEY_MIME)
                ?: throw IllegalArgumentException("视频编码格式缺失")

            // Request flexible YUV output so getOutputImage() can expose planes.
            outputWidth = sourceFormat.getInteger(MediaFormat.KEY_WIDTH)
            outputHeight = sourceFormat.getInteger(MediaFormat.KEY_HEIGHT)
            require(outputWidth > 0 && outputHeight > 0) { "视频分辨率无效" }
            sourceFormat.setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfoCompat.COLOR_FORMAT_YUV420_FLEXIBLE
            )

            createdCodec = MediaCodec.createDecoderByType(mime)
            createdCodec.configure(sourceFormat, null, null, 0)
            createdCodec.start()
            codec = createdCodec
        } catch (error: Throwable) {
            runCatching { createdCodec?.release() }
            runCatching { extractor.release() }
            throw error
        }
    }

    /**
     * Returns the next decoded frame, or null after end-of-stream.
     * The caller must close each returned frame before calling this again.
     */
    @Synchronized
    fun readFrame(): Frame? {
        check(!closed) { "视频解码器已关闭" }
        check(!outstandingFrame) { "请先关闭上一帧，再读取下一帧" }
        if (outputEos) return null
        val activeCodec = codec ?: throw IllegalStateException("解码器未初始化")

        while (true) {
            if (!inputEos) queueInputSample(activeCodec)

            val outputIndex = activeCodec.dequeueOutputBuffer(bufferInfo, outputTimeoutUs)
            when {
                outputIndex >= 0 -> {
                    if (bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        outputEos = true
                    }
                    if (bufferInfo.size > 0) {
                        val image = try {
                            activeCodec.getOutputImage(outputIndex)
                        } catch (error: Throwable) {
                            activeCodec.releaseOutputBuffer(outputIndex, false)
                            throw IllegalStateException("当前解码器无法输出可访问的YUV图像", error)
                        } ?: run {
                            activeCodec.releaseOutputBuffer(outputIndex, false)
                            throw IllegalStateException("解码器没有提供图像帧")
                        }

                        val crop = image.cropRect
                        val frameWidth = crop.width().coerceAtLeast(1)
                        val frameHeight = crop.height().coerceAtLeast(1)
                        outstandingFrame = true
                        return Frame(
                            image = image,
                            presentationTimeUs = bufferInfo.presentationTimeUs.coerceAtLeast(0L),
                            width = frameWidth,
                            height = frameHeight
                        ) {
                            synchronized(this) {
                                runCatching { activeCodec.releaseOutputBuffer(outputIndex, false) }
                                outstandingFrame = false
                            }
                        }
                    }
                    activeCodec.releaseOutputBuffer(outputIndex, false)
                    if (outputEos) return null
                }
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val format = activeCodec.outputFormat
                    outputWidth = format.getIntegerOrNull(MediaFormat.KEY_WIDTH) ?: outputWidth
                    outputHeight = format.getIntegerOrNull(MediaFormat.KEY_HEIGHT) ?: outputHeight
                }
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (inputEos && outputEos) return null
                }
            }
        }
    }

    private fun queueInputSample(activeCodec: MediaCodec) {
        val inputIndex = activeCodec.dequeueInputBuffer(inputTimeoutUs)
        if (inputIndex < 0) return

        val inputBuffer = activeCodec.getInputBuffer(inputIndex)
            ?: throw IllegalStateException("解码器输入缓冲区不可用")
        inputBuffer.clear()
        val sampleSize = extractor.readSampleData(inputBuffer, 0)
        if (sampleSize < 0) {
            activeCodec.queueInputBuffer(
                inputIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
            )
            inputEos = true
            return
        }
        val pts = extractor.sampleTime.coerceAtLeast(0L)
        activeCodec.queueInputBuffer(inputIndex, 0, sampleSize, pts, 0)
        extractor.advance()
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        outstandingFrame = false
        codec?.let { activeCodec ->
            runCatching { activeCodec.stop() }
            runCatching { activeCodec.release() }
        }
        codec = null
        runCatching { extractor.release() }
    }

    private fun MediaFormat.getIntegerOrNull(key: String): Int? =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrNull() else null

    private object MediaCodecInfoCompat {
        const val COLOR_FORMAT_YUV420_FLEXIBLE = 0x7F420888
    }

    companion object {
        private const val DEFAULT_TIMEOUT_US = 10_000L
    }
}
