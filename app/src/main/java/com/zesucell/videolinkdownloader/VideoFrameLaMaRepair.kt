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
import java.util.concurrent.Executors

object VideoFrameLaMaRepair {
    interface Callback {
        fun onProgress(message: String)
        fun onCompleted(uri: Uri)
        fun onError(message: String)
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    fun repair(
        context: Context,
        videoUri: Uri,
        timeMs: Long,
        normalizedRegion: android.graphics.RectF,
        callback: Callback
    ) {
        val app = context.applicationContext
        worker.execute {
            var frame: Bitmap? = null
            var repaired: Bitmap? = null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(app, videoUri)
                frame = retriever.getFrameAtTime(
                    timeMs.coerceAtLeast(0L) * 1000L,
                    MediaMetadataRetriever.OPTION_CLOSEST
                ) ?: throw IllegalStateException("无法提取当前视频画面")
                retriever.release()

                main.post { callback.onProgress("首次使用需要下载约 200MB 的本地 AI 修复模型…") }
                LaMaInpaintRuntime.ensureReady(app, object : LaMaInpaintRuntime.DownloadCallback {
                    override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
                        val totalText = if (totalBytes > 0) "%.0f%%".format(
                            downloadedBytes * 100.0 / totalBytes
                        ) else "%.1fMB".format(downloadedBytes / 1048576.0)
                        main.post { callback.onProgress("正在下载 AI 模型：$totalText") }
                    }
                })
                main.post { callback.onProgress("AI 正在重建水印覆盖区域…") }
                repaired = LaMaInpaintRuntime.inpaint(frame, normalizedRegion)
                val saved = saveImage(app, repaired)
                main.post { callback.onCompleted(saved) }
            } catch (error: Exception) {
                main.post { callback.onError(error.message ?: "AI 单帧修复失败") }
            } finally {
                try { retriever.release() } catch (_: Exception) { }
                frame?.recycle()
                repaired?.recycle()
            }
        }
    }

    private fun saveImage(context: Context, bitmap: Bitmap): Uri {
        val name = "VideoStudio_AI_repair_${System.currentTimeMillis()}.jpg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/VideoStudio")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("无法创建图片文件")
            try {
                resolver.openOutputStream(uri)?.use { output ->
                    if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)) {
                        throw IllegalStateException("图片编码失败")
                    }
                } ?: throw IllegalStateException("无法写入图片")
                resolver.update(uri, ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }, null, null)
                return uri
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                throw error
            }
        }
        val dir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: throw IllegalStateException("无法访问图片目录")
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("无法创建图片目录")
        val file = File(dir, name)
        FileOutputStream(file).use {
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) {
                throw IllegalStateException("图片编码失败")
            }
        }
        return Uri.fromFile(file)
    }
}
