package com.zesucell.videolinkdownloader

import android.content.Context
import android.graphics.RectF
import android.net.Uri

/**
 * Automatic local-first watermark pass.
 *
 * ML Kit OCR records per-sample positions. The GL renderer interpolates each
 * candidate's position over the export timeline, allowing basic tracking of text
 * overlays that move between OCR samples. Non-text logos and complex motion still
 * require manual regions; this remains local blur cleanup, not semantic AI inpainting.
 */
object AutomaticWatermarkRemover {
    fun cancel() = WatermarkExporter.cancel()

    interface Callback {
        fun onProgress(message: String)
        fun onCompleted(output: Uri, detectedCount: Int)
        fun onError(message: String)
    }

    fun remove(
        context: Context,
        source: Uri,
        enhanceLevel: Int,
        outputHeight: Int,
        blockSizePx: Float,
        callback: Callback
    ): LocalTextScanner.ScanHandle {
        callback.onProgress("正在本地分析视频中的固定文字和标识…")
        return LocalTextScanner.scan(context, source, object : LocalTextScanner.Callback {
            override fun onProgress(current: Int, total: Int) {
                callback.onProgress("自动识别水印：分析第 $current/$total 组画面…")
            }

            override fun onCompleted(candidates: List<LocalTextScanner.Candidate>) {
                // Prefer repeated overlays. Exclude the lower-center subtitle band
                // to reduce accidental removal of ordinary dialogue captions.
                fun padded(bounds: RectF): RectF = RectF(bounds).apply {
                    val padX = (width() * 0.12f).coerceAtLeast(0.004f)
                    val padY = (height() * 0.18f).coerceAtLeast(0.004f)
                    left = (left - padX).coerceAtLeast(0f)
                    top = (top - padY).coerceAtLeast(0f)
                    right = (right + padX).coerceAtMost(1f)
                    bottom = (bottom + padY).coerceAtMost(1f)
                }
                val targets = candidates
                    .filter { candidate ->
                        val b = candidate.bounds
                        val centerY = (b.top + b.bottom) / 2f
                        val centerX = (b.left + b.right) / 2f
                        val isLowerCenterSubtitle = centerY > 0.76f &&
                            centerX in 0.12f..0.88f && b.width() < 0.78f
                        candidate.hits >= 2 && !isLowerCenterSubtitle
                    }
                    .take(8)
                    .map { candidate ->
                        candidate.copy(
                            bounds = padded(candidate.bounds),
                            observations = candidate.observations.map { observation ->
                                LocalTextScanner.Observation(observation.timeMs, padded(observation.bounds))
                            }
                        )
                    }

                if (targets.isEmpty()) {
                    callback.onError("没有识别到足够稳定的文字水印。可尝试换一段水印更清晰的视频。")
                    return
                }

                callback.onProgress("识别到 ${targets.size} 个疑似固定水印，正在自动处理…")
                WatermarkExporter.export(
                    context = context,
                    source = source,
                    regions = targets.map { RectF(it.bounds) },
                    mode = 1,
                    blockSizePx = blockSizePx.coerceIn(4f, 48f),
                    enhanceLevel = enhanceLevel.coerceIn(0, 2),
                    outputHeight = outputHeight.takeIf { it in setOf(720, 1080, 1440) } ?: 0,
                    callback = object : WatermarkExporter.Callback {
                        override fun onCompleted(output: Uri) {
                            callback.onCompleted(output, targets.size)
                        }

                        override fun onProgress(percent: Int) {
                            callback.onProgress("正在导出处理视频：$percent%")
                        }

                        override fun onError(message: String) {
                            callback.onError(message)
                        }
                    },
                    dynamicTracks = targets
                )
            }

            override fun onError(message: String) {
                callback.onError("自动识别失败：$message")
            }
        })
    }
}
