package com.zesucell.videolinkdownloader

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.Closeable
import java.nio.ByteBuffer

/**
 * Bounded, timestamp-preserving access to compressed video samples.
 *
 * This is the extractor/input stage for the future frame pipeline. It does not
 * decode, transform, encode, or mux samples by itself.
 */
class VideoTrackSampleReader(
    context: Context,
    uri: Uri,
    private val maxSampleBytes: Int = DEFAULT_MAX_SAMPLE_BYTES
) : Closeable {
    data class Sample(
        val data: ByteArray,
        val presentationTimeUs: Long,
        val flags: Int
    ) {
        val isKeyFrame: Boolean
            get() = flags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
    }

    val format: MediaFormat
    val trackIndex: Int
    val mimeType: String
    private val extractor = MediaExtractor()
    private val sampleBuffer: ByteBuffer
    private var closed = false
    private var samplesRead = 0L

    init {
        require(maxSampleBytes in MIN_SAMPLE_BYTES..HARD_MAX_SAMPLE_BYTES) {
            "样本缓冲区上限必须在 1MB 到 64MB 之间"
        }
        try {
            extractor.setDataSource(context, uri, null)
            var selectedIndex = -1
            var selectedFormat: MediaFormat? = null
            for (index in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(index)
                val candidateMime = candidate.getString(MediaFormat.KEY_MIME).orEmpty()
                if (candidateMime.startsWith("video/")) {
                    selectedIndex = index
                    selectedFormat = candidate
                    break
                }
            }
            val foundFormat = selectedFormat
                ?: throw IllegalArgumentException("文件中没有可读取的视频轨道")
            val foundMime = foundFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            val declaredMax = if (foundFormat.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                foundFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
            } else {
                DEFAULT_SAMPLE_BYTES
            }
            val capacity = declaredMax.coerceAtLeast(MIN_SAMPLE_BYTES)
            require(capacity <= maxSampleBytes) {
                "视频压缩帧声明大小超过安全上限（${capacity / 1024 / 1024}MB）"
            }
            trackIndex = selectedIndex
            format = foundFormat
            mimeType = foundMime
            sampleBuffer = ByteBuffer.allocateDirect(capacity)
            extractor.selectTrack(trackIndex)
        } catch (error: Throwable) {
            extractor.release()
            throw error
        }
    }

    /**
     * Reads the next compressed access unit. Returns null at end of stream.
     * The returned byte array is detached from the reusable native buffer.
     */
    @Synchronized
    fun readNext(): Sample? {
        checkOpen()
        sampleBuffer.clear()
        val size = extractor.readSampleData(sampleBuffer, 0)
        if (size < 0) return null
        require(size > 0) { "读取到空的视频压缩帧" }
        require(size < sampleBuffer.capacity()) {
            "视频压缩帧达到缓冲区上限，已停止读取以避免截断数据"
        }
        val data = ByteArray(size)
        sampleBuffer.position(0)
        sampleBuffer.limit(size)
        sampleBuffer.get(data)
        val sample = Sample(
            data = data,
            presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L),
            flags = extractor.sampleFlags
        )
        samplesRead++
        extractor.advance()
        return sample
    }

    /** Positions the reader at a sync sample at or before the requested time. */
    @Synchronized
    fun seekToPreviousSync(timeUs: Long) {
        checkOpen()
        extractor.seekTo(timeUs.coerceAtLeast(0L), MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
    }

    @Synchronized
    fun samplesReadCount(): Long = samplesRead

    @Synchronized
    override fun close() {
        if (!closed) {
            closed = true
            extractor.release()
        }
    }

    private fun checkOpen() {
        check(!closed) { "视频样本读取器已关闭" }
    }

    companion object {
        private const val MIN_SAMPLE_BYTES = 1 * 1024 * 1024
        private const val DEFAULT_SAMPLE_BYTES = 8 * 1024 * 1024
        private const val DEFAULT_MAX_SAMPLE_BYTES = 32 * 1024 * 1024
        private const val HARD_MAX_SAMPLE_BYTES = 64 * 1024 * 1024
    }
}
