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
        var lastText: String = "",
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

                        // The Chinese and Latin recognizers can report the same glyph
                        // block. Merge near-identical boxes before temporal association so a
                        // duplicate from the second recognizer cannot become a second track.
                        val uniqueFrameBoxes = mutableListOf<Pair<RectF, String>>()
                        frameBoxes.forEach { candidate ->
                            val box = candidate.first
                            val duplicateIndex = uniqueFrameBoxes.indexOfFirst { existing ->
                                val other = existing.first
                                val left = max(box.left, other.left)
                                val top = max(box.top, other.top)
                                val right = min(box.right, other.right)
                                val bottom = min(box.bottom, other.bottom)
                                val intersection = (right - left).coerceAtLeast(0f) *
                                    (bottom - top).coerceAtLeast(0f)
                                val smallerArea = min(
                                    box.width() * box.height(),
                                    other.width() * other.height()
                                ).coerceAtLeast(0.000001f)
                                intersection / smallerArea >= 0.72f
                            }
                            if (duplicateIndex < 0) {
                                uniqueFrameBoxes.add(RectF(box) to candidate.second)
                            } else if (candidate.second.length > uniqueFrameBoxes[duplicateIndex].second.length) {
                                uniqueFrameBoxes[duplicateIndex] = RectF(box) to candidate.second
                            }
                        }

                        uniqueFrameBoxes.forEach { (bounds, text) ->
                            if (bounds.width() < 0.012f || bounds.height() < 0.008f ||
                                bounds.width() > 0.85f || bounds.height() > 0.45f
                            ) return@forEach
                            val centerX = (bounds.left + bounds.right) / 2f
                            val centerY = (bounds.top + bounds.bottom) / 2f
                            fun normalizedText(value: String): String =
                                value.lowercase().filter { it.isLetterOrDigit() }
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
                            fun textSimilarity(a: String, b: String): Float {
                                if (a.isEmpty() || b.isEmpty()) return 0f
                                if (a == b) return 1f
                                if (min(a.length, b.length) < 3) return 0f
                                val previous = IntArray(b.length + 1) { it }
                                val current = IntArray(b.length + 1)
                                for (i in a.indices) {
                                    current[0] = i + 1
                                    for (j in b.indices) {
                                        val cost = if (a[i] == b[j]) 0 else 1
                                        current[j + 1] = minOf(
                                            current[j] + 1,
                                            previous[j + 1] + 1,
                                            previous[j] + cost
                                        )
                                    }
                                    for (j in previous.indices) previous[j] = current[j]
                                }
                                val distance = previous[b.length]
                                return 1f - distance.toFloat() / max(a.length, b.length)
                            }
                            val currentText = normalizedText(text)
                            val match = candidates.mapNotNull { candidate ->
                                // A track may only receive one detection per sampled frame. This also
                                // prevents Chinese and Latin OCR passes from duplicating the same box.
                                if (candidate.lastSample == sample) return@mapNotNull null
                                // Do not reconnect an old detection after a long disappearance:
                                // otherwise an unrelated overlay at a similar position can be
                                // mistaken for the same moving watermark and interpolated across
                                // a large part of the video.
                                if (candidate.lastSample >= 0 && sample - candidate.lastSample > 2) {
                                    return@mapNotNull null
                                }
                                val previous = candidate.observations.lastOrNull()?.bounds ?: candidate.bounds
                                val previousX = (previous.left + previous.right) / 2f
                                val previousY = (previous.top + previous.bottom) / 2f
                                val distance = kotlin.math.hypot(
                                    (centerX - previousX).toDouble(),
                                    (centerY - previousY).toDouble()
                                ).toFloat()
                                // Match against the most recent OCR observation, not the
                                // accumulated display text. Accumulated text grows over time and
                                // makes edit-distance matching progressively less reliable.
                                val previousText = normalizedText(candidate.lastText.ifBlank { candidate.sampleText })
                                val similarity = textSimilarity(currentText, previousText)
                                val iou = overlap(previous, bounds)
                                val sizeRatio = (bounds.width() * bounds.height()) /
                                    (previous.width() * previous.height()).coerceAtLeast(0.00001f)
                                val similarGeometry = sizeRatio in 0.45f..2.2f
                                val score = when {
                                    similarity >= 0.60f && distance < 0.24f && similarGeometry ->
                                        1f - similarity + distance * 0.15f
                                    iou >= 0.30f && similarGeometry -> 1.5f - iou
                                    currentText.isEmpty() && previousText.isEmpty() &&
                                        distance < 0.025f && similarGeometry -> 2f + distance
                                    else -> null
                                }
                                score?.let { candidate to it }
                            }.minByOrNull { it.second }?.first
                            if (match == null) {
                                candidates.add(
                                    MutableCandidate(RectF(bounds), 1, sample, text, text).apply {
                                        observations.add(Observation(timeMs, RectF(bounds)))
                                    }
                                )
                            } else {
                                if (match.lastSample != sample) {
                                    match.hits++
                                    match.lastSample = sample
                                    match.observations.add(Observation(timeMs, RectF(bounds)))
                                }
                                if (text.isNotBlank()) {
                                    match.lastText = text
                                    if (!match.sampleText.contains(text)) {
                                        match.sampleText = (match.sampleText + " " + text).trim().take(60)
                                    }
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
