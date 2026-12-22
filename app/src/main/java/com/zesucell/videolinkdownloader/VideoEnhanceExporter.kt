package com.zesucell.videolinkdownloader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Full-video local GPU enhancement using a conservative sharpening/contrast shader. */
@OptIn(UnstableApi::class)
object VideoEnhanceExporter {
    interface Callback {
        fun onCompleted(uri: Uri)
        fun onError(message: String)
    }
    private val busy = AtomicBoolean(false)

    fun export(context: Context, source: Uri, level: Int, outputHeight: Int = 0, callback: Callback) {
        if (!busy.compareAndSet(false, true)) { callback.onError("已有视频正在增强，请稍后再试。"); return }
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        val directory = File(app.cacheDir, "video-enhance")
        val output = File(directory, "enhanced_" + System.currentTimeMillis() + ".mp4")
        try {
            if (!directory.exists() && !directory.mkdirs()) throw IllegalStateException("无法创建视频增强临时目录。")
            val videoEffects = buildList {
                add(PixelateRegionEffect(emptyList(), 0, 18f, level.coerceIn(0, 2)))
                if (outputHeight in setOf(720, 1080, 1440)) {
                    add(Presentation.createForHeight(outputHeight))
                }
            }
            val effects = Effects(emptyList(), videoEffects)
            val item = EditedMediaItem.Builder(MediaItem.fromUri(source)).setEffects(effects).build()
            val transformer = Transformer.Builder(app).addListener(object : Transformer.Listener {
                override fun onCompleted(composition: androidx.media3.transformer.Composition, exportResult: ExportResult) {
                    try {
                        val saved = publish(app, output)
                        output.delete()
                        busy.set(false)
                        main.post { callback.onCompleted(saved) }
                    } catch (error: Exception) {
                        output.delete(); busy.set(false)
                        main.post { callback.onError(error.message ?: "保存增强视频失败。") }
                    }
                }
                override fun onError(composition: androidx.media3.transformer.Composition, exportResult: ExportResult, exportException: ExportException) {
                    output.delete(); busy.set(false)
                    main.post { callback.onError(exportException.message ?: "视频增强失败。") }
                }
            }).build()
            transformer.start(item, output.absolutePath)
        } catch (error: Exception) {
            output.delete(); busy.set(false)
            main.post { callback.onError(error.message ?: "无法启动视频增强。") }
        }
    }

    private fun publish(context: Context, source: File): Uri {
        val name = "VideoStudio_enhanced_" + System.currentTimeMillis() + ".mp4"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, name)
                put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/VideoStudio")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法在媒体库创建增强视频。")
            try {
                resolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } }
                    ?: throw IllegalStateException("无法写入增强视频。")
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                return uri
            } catch (error: Exception) { resolver.delete(uri, null, null); throw error }
        }
        val directory = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: throw IllegalStateException("无法访问应用视频目录。")
        if (!directory.exists() && !directory.mkdirs()) throw IllegalStateException("无法创建视频目录。")
        val destination = File(directory, name)
        source.copyTo(destination, overwrite = false)
        return Uri.fromFile(destination)
    }
}