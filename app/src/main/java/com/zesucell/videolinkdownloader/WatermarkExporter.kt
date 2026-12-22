package com.zesucell.videolinkdownloader

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Environment
import androidx.media3.common.MediaItem
import androidx.media3.common.Effects
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File

@UnstableApi
object WatermarkExporter {
    interface Callback {
        fun onCompleted(output: File)
        fun onError(message: String)
    }

    fun export(
        context: Context,
        source: Uri,
        regions: List<RectF>,
        opacity: Int,
        callback: Callback
    ) {
        if (regions.isEmpty()) {
            callback.onError("请至少添加一个遮挡区域。")
            return
        }
        val directory = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: run {
                callback.onError("无法访问应用视频目录。")
                return
            }
        if (!directory.exists() && !directory.mkdirs()) {
            callback.onError("无法创建导出目录。")
            return
        }
        val output = File(directory, "VideoStudio_mask_${System.currentTimeMillis()}.mp4")
        val overlay = object : CanvasOverlay(true) {
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                alpha = opacity.coerceIn(0, 255)
                style = Paint.Style.FILL
            }

            override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
                regions.forEach { normalized ->
                    val rect = RectF(
                        normalized.left * canvas.width,
                        normalized.top * canvas.height,
                        normalized.right * canvas.width,
                        normalized.bottom * canvas.height
                    )
                    canvas.drawRect(rect, fill)
                }
            }
        }
        val editedItem = EditedMediaItem.Builder(MediaItem.fromUri(source))
            .setEffects(Effects(emptyList(), listOf(OverlayEffect(listOf(overlay)))))
            .build()
        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: ExportResult
                ) {
                    callback.onCompleted(output)
                }

                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    if (output.exists()) output.delete()
                    callback.onError(exportException.message ?: "视频处理失败。")
                }
            })
            .build()
        try {
            transformer.start(editedItem, output.absolutePath)
        } catch (error: Exception) {
            if (output.exists()) output.delete()
            callback.onError(error.message ?: "无法启动视频导出。")
        }
    }
}
