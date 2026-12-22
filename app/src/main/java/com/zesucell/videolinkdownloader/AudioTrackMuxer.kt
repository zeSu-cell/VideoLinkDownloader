package com.zesucell.videolinkdownloader

import android.content.ContentResolver
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Combines a separately encoded, video-only MP4 with the original source audio.
 *
 * Samples from both inputs are interleaved by presentation timestamp so long
 * audio tracks are not appended after the complete video stream. This class
 * does not encode video or perform time stretching; the encoded video must
 * retain the source timeline for audio/video synchronization.
 */
class AudioTrackMuxer(
    private val resolver: ContentResolver,
    private val encodedVideoUri: Uri,
    private val originalSourceUri: Uri,
    private val outputUri: Uri,
    private val cancellation: AtomicBoolean = AtomicBoolean(false),
    private val maxSampleBytes: Int = DEFAULT_MAX_SAMPLE_BYTES
) {

    data class Result(
        val videoSamples: Long,
        val audioSamples: Long,
        val audioCopied: Boolean
    )

    init {
        require(maxSampleBytes in 1_048_576..MAX_SAMPLE_BYTES) {
            "单个媒体样本缓冲区必须在 1MB 到 64MB 之间"
        }
    }

    fun cancel() {
        cancellation.set(true)
    }

    fun mux(): Result {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var outputDescriptor: ParcelFileDescriptor? = null
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        try {
            checkNotCancelled()
            resolver.openFileDescriptor(encodedVideoUri, "r").use { descriptor ->
                val source = descriptor ?: throw IllegalArgumentException("无法打开编码后的视频文件")
                videoExtractor.setDataSource(source.fileDescriptor)
            }
            resolver.openFileDescriptor(originalSourceUri, "r").use { descriptor ->
                val source = descriptor ?: throw IllegalArgumentException("无法打开原始视频文件")
                audioExtractor.setDataSource(source.fileDescriptor)
            }

            val videoTrack = findTrack(videoExtractor, "video/")
                ?: throw IllegalArgumentException("编码文件中没有视频轨道")
            val audioTrack = findTrack(audioExtractor, "audio/")
            videoExtractor.selectTrack(videoTrack)
            if (audioTrack != null) audioExtractor.selectTrack(audioTrack)

            outputDescriptor = resolver.openFileDescriptor(outputUri, "rwt")
                ?: throw IllegalArgumentException("无法创建合成视频文件")
            muxer = MediaMuxer(
                outputDescriptor.fileDescriptor,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
            val outputVideoTrack = muxer.addTrack(videoExtractor.getTrackFormat(videoTrack))
            val outputAudioTrack = audioTrack?.let {
                muxer.addTrack(audioExtractor.getTrackFormat(it))
            }
            muxer.start()
            muxerStarted = true

            val videoBuffer = ByteBuffer.allocateDirect(maxSampleBytes)
            val audioBuffer = ByteBuffer.allocateDirect(maxSampleBytes)
            val videoInfo = MediaCodec.BufferInfo()
            val audioInfo = MediaCodec.BufferInfo()
            var videoSamples = 0L
            var audioSamples = 0L
            var videoPts = readSample(videoExtractor, videoBuffer, videoInfo)
            var audioPts = if (audioTrack != null) {
                readSample(audioExtractor, audioBuffer, audioInfo)
            } else Long.MAX_VALUE

            while (videoPts != Long.MAX_VALUE || audioPts != Long.MAX_VALUE) {
                checkNotCancelled()
                if (videoPts <= audioPts) {
                    if (videoPts != Long.MAX_VALUE) {
                        videoBuffer.position(videoInfo.offset)
                        videoBuffer.limit(videoInfo.offset + videoInfo.size)
                        muxer.writeSampleData(outputVideoTrack, videoBuffer, videoInfo)
                        videoSamples++
                        videoPts = readSample(videoExtractor, videoBuffer, videoInfo)
                    }
                } else {
                    audioBuffer.position(audioInfo.offset)
                    audioBuffer.limit(audioInfo.offset + audioInfo.size)
                    muxer.writeSampleData(outputAudioTrack!!, audioBuffer, audioInfo)
                    audioSamples++
                    audioPts = readSample(audioExtractor, audioBuffer, audioInfo)
                }
            }
            checkNotCancelled()
            require(videoSamples > 0L) { "编码后的视频没有可封装的样本" }
            return Result(videoSamples, audioSamples, audioTrack != null && audioSamples > 0L)
        } catch (error: Throwable) {
            // The caller owns outputUri and should delete it when this operation fails.
            throw error
        } finally {
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
            runCatching { outputDescriptor?.close() }
        }
    }

    private fun findTrack(extractor: MediaExtractor, prefix: String): Int? {
        for (index in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(index)
                .getString(MediaFormat.KEY_MIME).orEmpty()
            if (mime.startsWith(prefix)) return index
        }
        return null
    }

    /** Returns Long.MAX_VALUE at EOS; BufferInfo is populated for a real sample. */
    private fun readSample(
        extractor: MediaExtractor,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo
    ): Long {
        checkNotCancelled()
        buffer.clear()
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) return Long.MAX_VALUE
        require(size <= maxSampleBytes) {
            "媒体样本过大（$size bytes），超过安全缓冲区限制"
        }
        info.set(
            0,
            size,
            extractor.sampleTime.coerceAtLeast(0L),
            extractor.sampleFlags
        )
        val presentationTimeUs = info.presentationTimeUs
        // readSampleData() does not move the extractor; advance only after the
        // current sample has been copied into our private buffer.
        extractor.advance()
        return presentationTimeUs
    }

    private fun checkNotCancelled() {
        if (cancellation.get() || Thread.currentThread().isInterrupted) {
            throw InterruptedException("音视频封装已取消")
        }
    }

    companion object {
        private const val DEFAULT_MAX_SAMPLE_BYTES = 16 * 1024 * 1024
        private const val MAX_SAMPLE_BYTES = 64 * 1024 * 1024
    }
}
