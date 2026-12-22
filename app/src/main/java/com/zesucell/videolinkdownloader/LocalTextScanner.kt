package com.zesucell.videolinkdownloader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

object LocalTextScanner {
    data class Observation(val timeMs: Long, val bounds: RectF)
    data class Candidate(
        val bounds: RectF,
        val hits: Int,
        val sampleText: String,
        val observations: List<Observation> = emptyList()
    )

    interface Callback {
        fun onProgress(current: Int, total: Int)
        fun onCompleted(candidates: List<Candidate>)
        fun onError(message: String)
    }

    class ScanHandle internal constructor(private val cancelled: AtomicBoolean) {
        fun cancel() { cancelled.set(true) }
    }

    private data class MutableCandidate(
        var bounds: RectF,
        var hits: Int = 0,
        var lastSample: Int = -1,
        var sampleText: String = "",
        val observations: MutableList<Observation> = mutableListOf()
    )

    fun scan(context: Context, uri: Uri, callback: Callback): ScanHandle {
        val cancelled = AtomicBoolean(false)
        val handle = ScanHandle(cancelled)
        val worker = Executors.newSingleThreadExecutor()
        val main = Handler(Looper.getMainLooper())
        worker.execute {
            val retriever = MediaMetadataRetriever()
            val chinese = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            val latin = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            try {
                retriever.setDataSource(context.applicationContext, uri)
                val durationMs = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_DURATION
                )?.toLongOrNull()?.coerceAtLeast(1L) ?: 1L
                val total = min(24, max(1, ceil(durationMs / 4000.0).toInt()))
                val candidates = mutableListOf<MutableCandidate>()

                for (sample in 0 until total) {
                    if (cancelled.get()) break
                    val timeMs = if (total == 1) 0L else
                        (durationMs * sample / total).coerceAtMost(durationMs - 1)
                    var frame = retriever.getFrameAtTime(
                        timeMs * 1000L,
                        MediaMetadataRetriever.OPTION_CLOSEST
                    ) ?: continue
                    try {
                        val maxDimension = max(frame.width, frame.height)
                        if (maxDimension > 1280) {
                            val scale = 1280f / maxDimension
                            val resized = Bitmap.createScaledBitmap(
                                frame,
                                (frame.width * scale).toInt().coerceAtLeast(1),
                                (frame.height * scale).toInt().coerceAtLeast(1),
                                true
                            )
                            if (resized !== frame) frame.recycle()
                            frame = resized
                        }

                        val image = InputImage.fromBitmap(frame, 0)
                        val frameBoxes = mutableListOf<Pair<RectF, String>>()
                        try {
                            val result = Tasks.await(chinese.process(image))
                            result.textBlocks.forEach { block ->
                                block.boundingBox?.let { box ->
                                    frameBoxes.add(
                                        RectF(
                                            box.left.toFloat() / frame.width,
                                            box.top.toFloat() / frame.height,
                                            box.right.toFloat() / frame.width,
                                            box.bottom.toFloat() / frame.height
                                        ) to block.text.take(32)
                                    )
                                }
                            }
                        } catch (_: Exception) { }

                        try {
                            val result = Tasks.await(latin.process(image))
                            result.textBlocks.forEach { block ->
                                block.boundingBox?.let { box ->
                                    frameBoxes.add(
                                        RectF(
                                            box.left.toFloat() / frame.width,
                                            box.top.toFloat() / frame.height,
                                            box.right.toFloat() / frame.width,
                                            box.bottom.toFloat() / frame.height
                                        ) to block.text.take(32)
                                    )
                                }
                            }
                        } catch (_: Exception) { }

                        frameBoxes.forEach { (bounds, text) ->
                            if (bounds.width() < 0.012f || bounds.height() < 0.008f ||
                                bounds.width() > 0.85f || bounds.height() > 0.45f
                            ) return@forEach
                            val centerX = (bounds.left + bounds.right) / 2f
                            val centerY = (bounds.top + bounds.bottom) / 2f
                            fun normalizedText(value: String): String =
                                value.lowercase().filterNot { it.isWhitespace() || it.isPunctuation() }
                            fun overlap(a: RectF, b: RectF): Float {
                                val left = max(a.left, b.left)
                                val top = max(a.top, b.top)
                                val right = min(a.right, b.right)
                                val bottom = min(a.bottom, b.bottom)
                                val intersection = (right - left).coerceAtLeast(0f) *
                                    (bottom - top).coerceAtLeast(0f)
                                val union = a.width() * a.height() + b.width() * b.height() - intersection
                                return if (union > 0f) intersection / union else 0f
                            }
                            val currentText = normalizedText(text)
                            val match = candidates.mapNotNull { candidate ->
                                val previous = candidate.observations.lastOrNull()?.bounds ?: candidate.bounds
                                val previousX = (previous.left + previous.right) / 2f
                                val previousY = (previous.top + previous.bottom) / 2f
                                val distance = kotlin.math.hypot(
                                    (centerX - previousX).toDouble(),
                                    (centerY - previousY).toDouble()
                                ).toFloat()
                                val previousText = normalizedText(candidate.sampleText)
                                val sameText = currentText.isNotEmpty() &&
                                    previousText.contains(currentText.take(24))
                                val iou = overlap(previous, bounds)
                                val score = when {
                                    sameText && distance < 0.20f -> distance
                                    iou >= 0.08f -> 0.25f - iou
                                    distance < 0.025f -> 0.5f + distance
                                    else -> null
                                }
                                score?.let { candidate to it }
                            }.minByOrNull { it.second }?.first
                            if (match == null) {
                                candidates.add(
                                    MutableCandidate(RectF(bounds), 1, sample, text).apply {
                                        observations.add(Observation(timeMs, RectF(bounds)))
                                    }
                                )
                            } else {
                                if (match.lastSample != sample) {
                                    match.hits++
                                    match.lastSample = sample
                                    match.observations.add(Observation(timeMs, RectF(bounds)))
                                }
                                if (text.isNotBlank() && !match.sampleText.contains(text)) {
                                    match.sampleText = (match.sampleText + " " + text).take(60)
                                }
                                match.bounds.union(bounds)
                            }
                        }
                    } finally {
                        if (!frame.isRecycled) frame.recycle()
                    }
                    if (!cancelled.get()) main.post { callback.onProgress(sample + 1, total) }
                }

                if (!cancelled.get()) {
                    val filtered = candidates
                        .filter { it.hits >= if (total >= 4) 2 else 1 }
                        .sortedByDescending { it.hits }
                        .take(12)
                        .map {
                            Candidate(
                                RectF(it.bounds),
                                it.hits,
                                it.sampleText,
                                it.observations.sortedBy { observation -> observation.timeMs }
                                    .map { observation -> Observation(observation.timeMs, RectF(observation.bounds)) }
                            )
                        }
                    main.post { if (!cancelled.get()) callback.onCompleted(filtered) }
                }
            } catch (error: Exception) {
                if (!cancelled.get()) {
                    main.post { if (!cancelled.get()) callback.onError(error.message ?: "本地文字扫描失败。") }
                }
            } finally {
                try { retriever.release() } catch (_: Exception) { }
                try { chinese.close() } catch (_: Exception) { }
                try { latin.close() } catch (_: Exception) { }
                worker.shutdown()
            }
        }
        return handle
    }
}
