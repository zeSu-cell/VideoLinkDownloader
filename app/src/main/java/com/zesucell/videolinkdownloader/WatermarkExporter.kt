package com.zesucell.videolinkdownloader

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.Effects
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.CanvasOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File

@OptIn(UnstableApi::class)
object WatermarkExporter {
    @Volatile private var activeTransformer: Transformer? = null
    interface Callback {
        fun onCompleted(output: Uri)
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
            callback.onError("请先添加至少一个遮挡区域。")
            return
        }

        if (activeTransformer != null) {
            callback.onError("已有视频正在导出，请稍后再试。")
            return
        }
        val tempDir = File(context.cacheDir, "video-studio-export")
        if (!tempDir.exists() && !tempDir.mkdirs()) {
            callback.onError("无法创建临时导出目录。")
            return
        }
        val tempOutput = File(tempDir, "mask_${System.currentTimeMillis()}.mp4")
        val immutableRegions = regions.map { RectF(it) }

        val overlay = object : CanvasOverlay(true) {
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                alpha = opacity.coerceIn(0, 255)
                style = Paint.Style.FILL
            }

            override fun onDraw(canvas: Canvas, presentationTimeUs: Long) {
                immutableRegions.forEach { normalized ->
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

        val mainHandler = Handler(Looper.getMainLooper())
        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: ExportResult
                ) {
                    try {
                        activeTransformer = null
                        val savedUri = publishOutput(context, tempOutput)
                        tempOutput.delete()
                        mainHandler.post { callback.onCompleted(savedUri) }
                    } catch (error: Exception) {
                        tempOutput.delete()
                        mainHandler.post {
                            callback.onError(error.message ?: "保存处理后的视频失败。")
                        }
                    }
                }

                override fun onError(
                    composition: androidx.media3.transformer.Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    activeTransformer = null
                    tempOutput.delete()
                    mainHandler.post {
                        callback.onError(exportException.message ?: "视频处理失败。")
                    }
                }
            })
            .build()

        activeTransformer = transformer
        try {
            transformer.start(editedItem, tempOutput.absolutePath)
        } catch (error: Exception) {
            activeTransformer = null
            tempOutput.delete()
            callback.onError(error.message ?: "无法启动视频导出。")
        }
    }

    private fun publishOutput(context: Context, sourceFile: File): Uri {
        val name = "VideoStudio_mask_${System.currentTimeMillis()}.mp4"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VideoStudio")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法在媒体库创建导出文件。")
            try {
                resolver.openOutputStream(uri)?.use { output ->
                    sourceFile.inputStream().use { input -> input.copyTo(output) }
                } ?: throw IllegalStateException("无法写入导出视频。")
                val ready = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(uri, ready, null, null)
                return uri
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                throw error
            }
        }

        val directory = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: throw IllegalStateException("无法访问应用视频目录。")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("无法创建视频目录。")
        }
        val destination = File(directory, name)
        sourceFile.copyTo(destination, overwrite = false)
        return Uri.fromFile(destination)
    }
}
