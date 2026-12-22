package com.zesucell.videolinkdownloader

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaFormat
import android.net.Uri
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Sequential, bounded-memory orchestration for decoded video frames.
 *
 * The processor and sink run on the calling thread. They must not retain the
 * supplied bitmaps after returning. This class deliberately does not encode or
 * mux output; it provides ordered (PTS, bitmap) frames to a later encoder stage.
 */
class VideoFrameProcessingLoop(
    context: Context,
    private val source: Uri,
    private val processor: FrameProcessor,
    private val sink: FrameSink,
    private val listener: Listener? = null,
    private val cancellation: AtomicBoolean = AtomicBoolean(false),
    private val maxFrames: Int = DEFAULT_MAX_FRAMES
) {

    fun interface FrameProcessor {
        /** Return a processed bitmap. The caller retains ownership of the result. */
        fun process(input: Bitmap, presentationTimeUs: Long): Bitmap
    }

    fun interface FrameSink {
        /** Consume this output synchronously; do not retain the bitmap after return. */
        fun onFrame(bitmap: Bitmap, presentationTimeUs: Long)
    }

    interface Listener {
        fun onProgress(processedFrames: Int, presentationTimeUs: Long, durationUs: Long)
        fun onCompleted(processedFrames: Int)
        fun onCancelled(processedFrames: Int)
        fun onError(error: Throwable)
    }

    private val appContext = context.applicationContext

    init {
        require(maxFrames in 1..MAX_ALLOWED_FRAMES) {
            "单次处理帧数上限必须在 1 到 $MAX_ALLOWED_FRAMES 之间"
        }
    }

    fun cancel() {
        cancellation.set(true)
    }

    /**
     * Runs one frame at a time. Only one decoded Image and at most two Bitmaps
     * are live at once, keeping peak memory bounded independently of duration.
     */
    fun run() {
        var processed = 0
        try {
            checkNotCancelled()
            VideoFrameDecoder(appContext, source).use { decoder ->
                val durationUs = readDurationUs()
                while (processed < maxFrames) {
                    checkNotCancelled()
                    val decoded = decoder.readFrame() ?: break
                    var input: Bitmap? = null
                    var output: Bitmap? = null
                    try {
                        input = decoded.toBitmap()
                        checkNotCancelled()
                        output = processor.process(input, decoded.presentationTimeUs)
                        checkNotCancelled()
                        require(!output.isRecycled) { "AI 处理器返回了已释放的图像" }
                        require(output.width > 0 && output.height > 0) { "AI 处理结果尺寸无效" }
                        sink.onFrame(output, decoded.presentationTimeUs)
                        processed++
                        listener?.onProgress(
                            processed,
                            decoded.presentationTimeUs,
                            durationUs
                        )
                    } finally {
                        if (output !== input) output?.recycle()
                        input?.recycle()
                        decoded.close()
                    }
                }

                // Distinguish a video that ends exactly at the configured limit
                // from one that contains more frames. The old post-loop check
                // rejected both cases merely because processed == maxFrames.
                if (processed == maxFrames) {
                    checkNotCancelled()
                    val extraFrame = decoder.readFrame()
                    if (extraFrame != null) {
                        extraFrame.close()
                        throw IllegalStateException(
                            "处理帧数达到安全上限 $maxFrames，已停止，避免超长任务无边界运行。"
                        )
                    }
                }
            }
            checkNotCancelled()
            if (processed == 0) {
                throw IllegalStateException("视频没有解码出可处理的画面帧")
            }
            listener?.onCompleted(processed)
        } catch (error: InterruptedException) {
            listener?.onCancelled(processed)
        } catch (error: Throwable) {
            listener?.onError(error)
        }
    }

    private fun readDurationUs(): Long {
        val extractor = android.media.MediaExtractor()
        return try {
            extractor.setDataSource(appContext, source, null)
            for (index in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(index)
                if (format.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")) {
                    return if (format.containsKey(MediaFormat.KEY_DURATION)) {
                        format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L)
                    } else 0L
                }
            }
            0L
        } finally {
            extractor.release()
        }
    }

    private fun checkNotCancelled() {
        if (cancellation.get() || Thread.currentThread().isInterrupted) {
            throw InterruptedException("视频逐帧处理已取消")
        }
    }

    companion object {
        private const val DEFAULT_MAX_FRAMES = 100_000
        private const val MAX_ALLOWED_FRAMES = 100_000
    }
}
