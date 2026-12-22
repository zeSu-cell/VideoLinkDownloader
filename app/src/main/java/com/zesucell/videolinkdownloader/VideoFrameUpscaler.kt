package com.zesucell.videolinkdownloader

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import kotlin.concurrent.thread

/** Extracts the frame at the editor playhead and upscales that still image locally. */
object VideoFrameUpscaler {
    private val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val taskLock = Any()

    fun cancel() {
        synchronized(taskLock) {
            cancelled.set(true)
            RealEsrganRuntime.cancelUpscale()
        }
    }

    interface Callback {
        fun onStarted()
        fun onCompleted(uri: Uri, backend: String)
        fun onError(message: String)
    }

    fun upscaleCurrentFrame(context: Context, source: Uri, timeMs: Long, callback: Callback) {
        val main = Handler(Looper.getMainLooper())
        val started = synchronized(taskLock) {
            if (!busy.compareAndSet(false, true)) {
                false
            } else {
                cancelled.set(false)
                RealEsrganRuntime.beginUpscale()
                true
            }
        }
        if (!started) {
            main.post { callback.onError("已有当前画面 AI 超分任务正在运行，请稍后再试。") }
            return
        }
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        fun finishTask() {
            if (finished.compareAndSet(false, true)) busy.set(false)
        }
        val app = context.applicationContext
        thread(name = "video-frame-extract") {
            val workDir = File(app.cacheDir, "ai-frame-work").apply { mkdirs() }
            val input = File(workDir, "frame_input.jpg")
            val output = File(workDir, "frame_upscaled.jpg")
            val retriever = MediaMetadataRetriever()
            try {
                if (!RealEsrganRuntime.isInstalled(app)) throw IllegalStateException("请先在 AI 修复中心安装本地 AI 超分引擎。")
                retriever.setDataSource(app, source)
                val frame = retriever.getFrameAtTime(timeMs.coerceAtLeast(0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: throw IllegalStateException("无法读取当前时间点的视频画面。")
                try {
                    FileOutputStream(input).use { stream ->
                        if (!frame.compress(Bitmap.CompressFormat.JPEG, 96, stream)) throw IllegalStateException("无法保存待处理画面。")
                    }
                } finally { frame.recycle() }
                if (cancelled.get()) throw InterruptedException("已取消当前画面 AI 超分。")
                main.post { callback.onStarted() }
                RealEsrganRuntime.upscaleFrame(app, input, output, 4, object : RealEsrganRuntime.ProcessCallback {
                    override fun onComplete(outputFile: File, backend: String) {
                        try {
                            check(!cancelled.get()) { "已取消当前画面 AI 超分。" }
                            val saved = publishImage(app, outputFile) {
                                check(!cancelled.get()) { "已取消当前画面 AI 超分。" }
                            }
                            if (cancelled.get()) {
                                discardPublished(app, saved)
                                throw InterruptedException("已取消当前画面 AI 超分。")
                            }
                            input.delete(); output.delete()
                            finishTask()
                            main.post { callback.onCompleted(saved, backend) }
                        } catch (error: Exception) {
                            input.delete(); output.delete()
                            finishTask()
                            main.post { callback.onError(error.message ?: "保存 AI 增强图片失败。") }
                        }
                    }
                    override fun onError(message: String) {
                        input.delete(); output.delete()
                        finishTask()
                        main.post { callback.onError(message) }
                    }
                })
            } catch (error: Exception) {
                input.delete(); output.delete()
                finishTask()
                main.post {
                    callback.onError(if (cancelled.get()) "已取消当前画面 AI 超分。" else error.message ?: "提取视频画面失败。")
                }
            } finally { try { retriever.release() } catch (_: Exception) { } }
        }
    }

    private fun discardPublished(context: Context, uri: Uri) {
        if (uri.scheme == "content") context.contentResolver.delete(uri, null, null)
        else uri.path?.let { File(it).delete() }
    }

    private fun publishImage(context: Context, source: File, checkCancelled: () -> Unit): Uri {
        val name = "VideoStudio_AI_" + System.currentTimeMillis() + ".jpg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/VideoStudio")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法在相册创建图片。")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    source.inputStream().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            checkCancelled()
                            val count = input.read(buffer)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                        }
                    }
                } ?: throw IllegalStateException("无法写入增强图片。")
                checkCancelled()
                resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                return uri
            } catch (error: Exception) { resolver.delete(uri, null, null); throw error }
        }
        val directory = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: throw IllegalStateException("无法访问应用图片目录。")
        if (!directory.exists() && !directory.mkdirs()) throw IllegalStateException("无法创建图片目录。")
        val destination = File(directory, name)
        try {
            source.inputStream().use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        checkCancelled()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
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