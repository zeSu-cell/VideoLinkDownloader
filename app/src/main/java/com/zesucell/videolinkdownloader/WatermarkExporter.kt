package com.zesucell.videolinkdownloader

import android.content.ContentValues
import android.content.Context
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.transformer.Effects
import androidx.media3.effect.Presentation
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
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

    @Synchronized
    fun export(
        context: Context,
        source: Uri,
        regions: List<RectF>,
        mode: Int,
        blockSizePx: Float,
        enhanceLevel: Int,
        outputHeight: Int,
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

        val appContext = context.applicationContext
        val tempDir = File(appContext.cacheDir, "video-studio-export")
        if (!tempDir.exists() && !tempDir.mkdirs()) {
            callback.onError("无法创建临时导出目录。")
            return
        }
        val tempOutput = File(tempDir, "retouch_${System.currentTimeMillis()}.mp4")
        try {
            val immutableRegions = regions.take(12).map { RectF(it) }
            val editedItem = EditedMediaItem.Builder(MediaItem.fromUri(source))
                .setEffects(Effects(emptyList(), buildList {
                    add(PixelateRegionEffect(immutableRegions, mode, blockSizePx, enhanceLevel))
                    if (outputHeight > 0) add(Presentation.createForHeight(outputHeight))
                }))
                .build()
            val mainHandler = Handler(Looper.getMainLooper())
            val transformer = Transformer.Builder(appContext)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(
                        composition: androidx.media3.transformer.Composition,
                        exportResult: ExportResult
                    ) {
                        try {
                            val savedUri = publishOutput(appContext, tempOutput)
                            tempOutput.delete()
                            activeTransformer = null
                            mainHandler.post { callback.onCompleted(savedUri) }
                        } catch (error: Exception) {
                            activeTransformer = null
                            tempOutput.delete()
                            mainHandler.post { callback.onError(error.message ?: "保存处理后的视频失败。") }
                        }
                    }

                    override fun onError(
                        composition: androidx.media3.transformer.Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        activeTransformer = null
                        tempOutput.delete()
                        mainHandler.post { callback.onError(exportException.message ?: "视频处理失败。") }
                    }
                })
                .build()

            activeTransformer = transformer
            transformer.start(editedItem, tempOutput.absolutePath)
        } catch (error: Exception) {
            activeTransformer = null
            tempOutput.delete()
            callback.onError(error.message ?: "无法启动视频导出。")
        }
    }
    private fun publishOutput(context: Context, sourceFile: File): Uri {
        val name = "VideoStudio_retouch_${System.currentTimeMillis()}.mp4"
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
