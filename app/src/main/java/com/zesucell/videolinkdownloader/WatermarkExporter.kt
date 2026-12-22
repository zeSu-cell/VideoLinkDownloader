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
import androidx.media3.transformer.ProgressHolder
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

@OptIn(UnstableApi::class)
object WatermarkExporter {
    @Volatile private var activeTransformer: Transformer? = null
    private val busy = AtomicBoolean(false)
    private val publishExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var cancelRequested = false
    private val progressHandler = Handler(Looper.getMainLooper())
    private var progressRunnable: Runnable? = null
    interface Callback {
        fun onCompleted(output: Uri)
        fun onError(message: String)
        fun onProgress(percent: Int) { }
    }

    fun cancel() {
        cancelRequested = true
        activeTransformer?.cancel()
    }

    private fun stopProgress() {
        progressRunnable?.let(progressHandler::removeCallbacks)
        progressRunnable = null
        activeTransformer = null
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
        callback: Callback,
        dynamicTracks: List<LocalTextScanner.Candidate> = emptyList()
    ) {
        if (regions.isEmpty()) {
            callback.onError("请先添加至少一个遮挡区域。")
            return
        }
        if (!busy.compareAndSet(false, true)) {
            callback.onError("已有视频正在导出或保存，请稍后再试。")
            return
        }

        cancelRequested = false
        val appContext = context.applicationContext
        val tempDir = File(appContext.cacheDir, "video-studio-export")
        if (!tempDir.exists() && !tempDir.mkdirs()) {
            busy.set(false)
            callback.onError("无法创建临时导出目录。")
            return
        }
        val tempOutput = File(tempDir, "retouch_${System.currentTimeMillis()}.mp4")
        try {
            val immutableRegions = regions.take(12).map { RectF(it) }
            val immutableTracks = dynamicTracks.take(12).map { track ->
                track.copy(
                    bounds = RectF(track.bounds),
                    observations = track.observations.map { observation ->
                        LocalTextScanner.Observation(observation.timeMs, RectF(observation.bounds))
                    }
                )
            }
            val editedItem = EditedMediaItem.Builder(MediaItem.fromUri(source))
                .setEffects(Effects(emptyList(), buildList {
                    add(PixelateRegionEffect(immutableRegions, mode, blockSizePx, enhanceLevel, immutableTracks))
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
                        stopProgress()
                        mainHandler.post { callback.onProgress(-1) }
                        publishExecutor.execute {
                            try {
                                if (cancelRequested) throw ExportCancelledException()
                                val savedUri = publishOutput(appContext, tempOutput) {
                                    if (cancelRequested) throw ExportCancelledException()
                                }
                                if (cancelRequested) {
                                    discardPublished(appContext, savedUri)
                                    throw ExportCancelledException()
                                }
                                tempOutput.delete()
                                busy.set(false)
                                mainHandler.post { callback.onProgress(100); callback.onCompleted(savedUri) }
                            } catch (error: Exception) {
                                tempOutput.delete()
                                busy.set(false)
                                mainHandler.post {
                                    callback.onError(if (error is ExportCancelledException) "已取消视频处理。" else error.message ?: "保存处理后的视频失败。")
                                }
                            }
                        }
                    }

                    override fun onError(
                        composition: androidx.media3.transformer.Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        stopProgress()
                        tempOutput.delete()
                        busy.set(false)
                        mainHandler.post {
                            callback.onError(if (cancelRequested) "已取消视频处理。" else exportException.message ?: "视频处理失败。")
                        }
                    }
                })
                .build()

            activeTransformer = transformer
            transformer.start(editedItem, tempOutput.absolutePath)
            val holder = ProgressHolder()
            val poll = object : Runnable {
                override fun run() {
                    if (activeTransformer !== transformer) return
                    val state = runCatching { transformer.getProgress(holder) }.getOrDefault(0)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        mainHandler.post { callback.onProgress(holder.progress.coerceIn(0, 99)) }
                    }
                    progressHandler.postDelayed(this, 500L)
                }
            }
            progressRunnable = poll
            progressHandler.post(poll)
        } catch (error: Exception) {
            stopProgress()
            tempOutput.delete()
            busy.set(false)
            callback.onError(error.message ?: "无法启动视频导出。")
        }
    }
    private class ExportCancelledException : Exception()

    private fun discardPublished(context: Context, uri: Uri) {
        if (uri.scheme == "content") context.contentResolver.delete(uri, null, null)
        else uri.path?.let { File(it).delete() }
    }

    private fun publishOutput(context: Context, sourceFile: File, checkCancelled: () -> Unit): Uri {
        if (!sourceFile.isFile || sourceFile.length() <= 0L) {
            throw IllegalStateException("处理后的视频文件为空或不存在，未保存到相册。")
        }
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
                    sourceFile.inputStream().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            checkCancelled()
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                        }
                    }
                } ?: throw IllegalStateException("无法写入导出视频。")
                checkCancelled()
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
        try {
            sourceFile.inputStream().use { input ->
                destination.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        checkCancelled()
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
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
