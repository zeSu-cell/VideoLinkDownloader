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
import androidx.media3.transformer.ProgressHolder
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.Executors

/** Full-video local GPU enhancement using a conservative sharpening/contrast shader. */
@OptIn(UnstableApi::class)
object VideoEnhanceExporter {
    interface Callback {
        fun onCompleted(uri: Uri)
        fun onError(message: String)
        fun onProgress(percent: Int) { }

    }
    private val busy = AtomicBoolean(false)
    private val publishExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var activeTransformer: Transformer? = null
    @Volatile private var cancelRequested = false
    private val progressHandler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null

    fun cancel() {
        cancelRequested = true
        activeTransformer?.cancel()
    }

    private fun stopProgressPolling() {
        progressRunnable?.let(progressHandler::removeCallbacks)
        progressRunnable = null
        activeTransformer = null
    }

    fun export(context: Context, source: Uri, level: Int, outputHeight: Int = 0, callback: Callback) {
        if (!busy.compareAndSet(false, true)) { callback.onError("已有视频正在增强，请稍后再试。"); return }
        cancelRequested = false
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
                    stopProgressPolling()
                    main.post { callback.onProgress(-1) }
                    publishExecutor.execute {
                        try {
                            if (cancelRequested) throw ExportCancelledException()
                            val saved = publish(app, output) {
                                if (cancelRequested) throw ExportCancelledException()
                            }
                            if (cancelRequested) {
                                discardPublished(app, saved)
                                throw ExportCancelledException()
                            }
                            output.delete()
                            busy.set(false)
                            main.post { callback.onProgress(100); callback.onCompleted(saved) }
                        } catch (error: Exception) {
                            output.delete()
                            busy.set(false)
                            main.post {
                                callback.onError(if (error is ExportCancelledException) "已取消视频增强。" else error.message ?: "保存增强视频失败。")
                            }
                        }
                    }
                }
                override fun onError(composition: androidx.media3.transformer.Composition, exportResult: ExportResult, exportException: ExportException) {
                    stopProgressPolling()
                    output.delete(); busy.set(false)
                    main.post {
                        callback.onError(if (cancelRequested) "已取消视频增强。" else exportException.message ?: "视频增强失败。")
                    }
                }
            }).build()
            activeTransformer = transformer
            transformer.start(item, output.absolutePath)
            val holder = ProgressHolder()
            val poll = object : Runnable {
                override fun run() {
                    if (activeTransformer !== transformer || !busy.get()) return
                    val state = runCatching { transformer.getProgress(holder) }.getOrDefault(0)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        main.post { callback.onProgress(holder.progress.coerceIn(0, 99)) }
                    }
                    progressHandler.postDelayed(this, 500L)
                }
            }
            progressRunnable = poll
            progressHandler.post(poll)
        } catch (error: Exception) {
            stopProgressPolling()
            output.delete(); busy.set(false)
            main.post { callback.onError(error.message ?: "无法启动视频增强。") }
        }
    }

    private class ExportCancelledException : Exception()

    private fun discardPublished(context: Context, uri: Uri) {
        if (uri.scheme == "content") context.contentResolver.delete(uri, null, null)
        else uri.path?.let { File(it).delete() }
    }

    private fun publish(context: Context, source: File, checkCancelled: () -> Unit): Uri {
        if (!source.isFile || source.length() <= 0L) {
            throw IllegalStateException("增强视频文件为空或不存在，未保存到相册。")
        }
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
                resolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            checkCancelled()
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                        }
                    }
                } ?: throw IllegalStateException("无法写入增强视频。")
                checkCancelled()
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                return uri
            } catch (error: Exception) { resolver.delete(uri, null, null); throw error }
        }
        val directory = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?: throw IllegalStateException("无法访问应用视频目录。")
        if (!directory.exists() && !directory.mkdirs()) throw IllegalStateException("无法创建视频目录。")
        val destination = File(directory, name)
        try {
            source.inputStream().use { input ->
                destination.outputStream().use { out ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        checkCancelled()
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }
            checkCancelled()
            return Uri.fromFile(destination)
        } catch (error: Exception) {
            destination.delete()
            throw error
        }
    }
}