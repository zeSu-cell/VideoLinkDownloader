package com.zesucell.videolinkdownloader

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.HashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * MI-GAN ONNX pipeline for local image inpainting.
 * Model contract: uint8 RGB image [1,3,H,W], uint8 mask [1,1,H,W];
 * mask 0 means erase and 255 means keep. The model is downloaded on demand.
 * This is a single-frame engine; it does not claim temporal video repair.
 */
object MiGanInpaintRuntime {
    private const val MODEL_URL =
        "https://huggingface.co/clickup/migan-onnx/resolve/main/migan_pipeline_v2.onnx"
    private const val MODEL_NAME = "migan_pipeline_v2.onnx"
    private const val MODEL_BYTES = 28_079_181L
    private const val MODEL_SHA256 =
        "6f1f3530a1a2324b19752018ce756088b07973cda8d7d890034ace5c8a48c40b"
    private const val INPUT_SIZE = 512

    @Volatile private var session: OrtSession? = null
    @Volatile private var environment: OrtEnvironment? = null
    @Volatile private var activeDownloadConnection: HttpURLConnection? = null

    fun cancelDownload() {
        activeDownloadConnection?.disconnect()
    }

    interface DownloadCallback {
        fun onProgress(downloadedBytes: Long, totalBytes: Long)
    }

    @Synchronized
    fun ensureReady(
        context: Context,
        callback: DownloadCallback? = null,
        isCancelled: () -> Boolean = { false }
    ) {
        if (isCancelled()) throw InterruptedException("已取消 MI-GAN 模型准备。")
        if (session != null) return
        val model = File(context.applicationContext.filesDir, MODEL_NAME)
        if (!model.exists() || model.length() != MODEL_BYTES ||
            sha256(model) != MODEL_SHA256
        ) {
            downloadModel(model, callback, isCancelled)
        }
        if (isCancelled()) throw InterruptedException("已取消 MI-GAN 模型准备。")
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions()
        try {
            options.setIntraOpNumThreads(
                Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            )
            options.addXnnpack(HashMap<String, String>())
            val loaded = env.createSession(model.absolutePath, options)
            val inputs = loaded.inputInfo
            val imageInfo = inputs["image"]?.info as? TensorInfo
            val maskInfo = inputs["mask"]?.info as? TensorInfo
            val outputInfo = loaded.outputInfo.values.firstOrNull()?.info as? TensorInfo
            val imageShape = imageInfo?.shape
            val maskShape = maskInfo?.shape
            val outputShape = outputInfo?.shape
            val contractValid =
                imageInfo?.type == OnnxJavaType.UINT8 &&
                maskInfo?.type == OnnxJavaType.UINT8 &&
                outputInfo?.type == OnnxJavaType.UINT8 &&
                imageShape?.size == 4 && imageShape.getOrNull(0) == 1L && imageShape.getOrNull(1) == 3L &&
                maskShape?.size == 4 && maskShape.getOrNull(0) == 1L && maskShape.getOrNull(1) == 1L &&
                outputShape?.size == 4 && outputShape.getOrNull(0) == 1L && outputShape.getOrNull(1) == 3L
            if (!contractValid) {
                loaded.close()
                throw IllegalStateException(
                    "MI-GAN 模型输入/输出格式不兼容。需要 RGB UINT8 [1,3,H,W]、MASK UINT8 [1,1,H,W] 和 RGB UINT8 输出。"
                )
            }
            session = loaded
            environment = env
        } finally {
            options.close()
        }
    }

    private fun downloadModel(
        destination: File,
        callback: DownloadCallback?,
        isCancelled: () -> Boolean
    ) {
        val partial = File(destination.parentFile, destination.name + ".part")
        partial.delete()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 90_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "VideoLinkDownloader-Android")
        }
        try {
            activeDownloadConnection = connection
            if (isCancelled()) throw InterruptedException("已取消 MI-GAN 模型下载。")
            connection.connect()
            if (connection.responseCode !in 200..299) {
                throw IllegalStateException("MI-GAN 模型下载失败（HTTP ${connection.responseCode}）")
            }
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var countTotal = 0L
                    while (true) {
                        if (isCancelled()) throw InterruptedException("已取消 MI-GAN 模型下载。")
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        countTotal += count
                        callback?.onProgress(countTotal, total)
                    }
                    output.fd.sync()
                }
            }
            if (isCancelled()) throw InterruptedException("已取消 MI-GAN 模型下载。")
            if (partial.length() != MODEL_BYTES || sha256(partial) != MODEL_SHA256) {
                throw IllegalStateException("MI-GAN 模型完整性校验失败，请重新下载。")
            }
            if (destination.exists()) destination.delete()
            if (!partial.renameTo(destination)) {
                partial.copyTo(destination, overwrite = true)
                partial.delete()
            }
        } catch (error: Exception) {
            partial.delete()
            throw error
        } finally {
            connection.disconnect()
            if (activeDownloadConnection === connection) activeDownloadConnection = null
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun inpaint(source: Bitmap, normalizedRegion: RectF): Bitmap {
        val env = environment ?: throw IllegalStateException("MI-GAN 尚未初始化")
        val engine = session ?: throw IllegalStateException("MI-GAN 模型尚未加载")
        require(!source.isRecycled) { "源画面已释放" }

        val region = Rect(
            (normalizedRegion.left.coerceIn(0f, 1f) * source.width).roundToInt()
                .coerceIn(0, source.width - 1),
            (normalizedRegion.top.coerceIn(0f, 1f) * source.height).roundToInt()
                .coerceIn(0, source.height - 1),
            (normalizedRegion.right.coerceIn(0f, 1f) * source.width).roundToInt()
                .coerceIn(1, source.width),
            (normalizedRegion.bottom.coerceIn(0f, 1f) * source.height).roundToInt()
                .coerceIn(1, source.height)
        )
        require(region.width() >= 2 && region.height() >= 2) { "修复区域太小" }

        val wantedSide = max(max(region.width(), region.height()) * 3, 128)
        val side = min(wantedSide, min(source.width, source.height))
        require(side >= 32) { "视频画面尺寸太小，无法进行 MI-GAN 修复" }
        require(region.width() <= side && region.height() <= side) {
            "选区过大，请缩小水印修复区域后重试。"
        }
        val centerX = (region.left + region.right) / 2
        val centerY = (region.top + region.bottom) / 2
        val cropLeft = (centerX - side / 2).coerceIn(0, source.width - side)
        val cropTop = (centerY - side / 2).coerceIn(0, source.height - side)
        val crop = Bitmap.createBitmap(source, cropLeft, cropTop, side, side)
        val scaled = Bitmap.createScaledBitmap(crop, INPUT_SIZE, INPUT_SIZE, true)
        if (crop !== source) crop.recycle()

        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        val imageBytes = ByteBuffer.allocateDirect(3 * INPUT_SIZE * INPUT_SIZE)
        val maskBytes = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE)
        val sx = INPUT_SIZE.toFloat() / side
        val maskLeft = (((region.left - cropLeft) * sx).roundToInt() - 3)
            .coerceIn(0, INPUT_SIZE - 1)
        val maskTop = (((region.top - cropTop) * sx).roundToInt() - 3)
            .coerceIn(0, INPUT_SIZE - 1)
        val maskRight = (((region.right - cropLeft) * sx).roundToInt() + 3)
            .coerceIn(maskLeft + 1, INPUT_SIZE)
        val maskBottom = (((region.bottom - cropTop) * sx).roundToInt() + 3)
            .coerceIn(maskTop + 1, INPUT_SIZE)

        for (channel in 0..2) {
            for (y in 0 until INPUT_SIZE) {
                for (x in 0 until INPUT_SIZE) {
                    val color = pixels[y * INPUT_SIZE + x]
                    val value = when (channel) {
                        0 -> (color shr 16) and 255
                        1 -> (color shr 8) and 255
                        else -> color and 255
                    }
                    imageBytes.put(value.toByte())
                }
            }
        }
        for (y in 0 until INPUT_SIZE) {
            for (x in 0 until INPUT_SIZE) {
                val isHole = x in maskLeft until maskRight && y in maskTop until maskBottom
                maskBytes.put(if (isHole) 0 else 255.toByte())
            }
        }
        imageBytes.rewind()
        maskBytes.rewind()

        val imageTensor = OnnxTensor.createTensor(
            env, imageBytes, longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()),
            OnnxJavaType.UINT8
        )
        val maskTensor = OnnxTensor.createTensor(
            env, maskBytes, longArrayOf(1, 1, INPUT_SIZE.toLong(), INPUT_SIZE.toLong()),
            OnnxJavaType.UINT8
        )
        val repaired = try {
            val inputs = HashMap<String, OnnxTensor>().apply {
                put("image", imageTensor)
                put("mask", maskTensor)
            }
            engine.run(inputs).use { results ->
                val outputName = engine.outputNames.firstOrNull()
                    ?: throw IllegalStateException("MI-GAN 没有输出节点")
                val tensor = results.get(outputName).orElseThrow {
                    IllegalStateException("MI-GAN 没有返回修复结果")
                } as? OnnxTensor ?: throw IllegalStateException("MI-GAN 输出不是图像张量")
                val shape = tensor.info.shape
                if (shape.size != 4 || shape[0] != 1L || shape[1] != 3L ||
                    shape[2] != INPUT_SIZE.toLong() || shape[3] != INPUT_SIZE.toLong()
                ) {
                    throw IllegalStateException("MI-GAN 输出尺寸不符合预期：${shape.contentToString()}")
                }
                if (tensor.info.type != OnnxJavaType.UINT8) {
                    throw IllegalStateException("MI-GAN 输出类型不是 UINT8：${tensor.info.type}")
                }
                val output = tensor.byteBuffer
                    ?: throw IllegalStateException("无法读取 MI-GAN 输出图像")
                output.rewind()
                val requiredBytes = INPUT_SIZE * INPUT_SIZE * 3
                if (output.remaining() < requiredBytes) {
                    throw IllegalStateException("MI-GAN 输出数据长度不足：${output.remaining()} / $requiredBytes")
                }
                val outPixels = IntArray(INPUT_SIZE * INPUT_SIZE)
                val plane = INPUT_SIZE * INPUT_SIZE
                for (i in outPixels.indices) {
                    val r = output.get(i).toInt() and 255
                    val g = output.get(plane + i).toInt() and 255
                    val b = output.get(plane * 2 + i).toInt() and 255
                    outPixels[i] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
                }
                Bitmap.createBitmap(outPixels, INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
            }
        } finally {
            imageTensor.close()
            maskTensor.close()
            scaled.recycle()
        }

        val repairedCrop = Bitmap.createScaledBitmap(repaired, side, side, true)
        repaired.recycle()
        val original = Bitmap.createBitmap(source, cropLeft, cropTop, side, side)
        val originalPixels = IntArray(side * side)
        val repairedPixels = IntArray(side * side)
        original.getPixels(originalPixels, 0, side, 0, 0, side, side)
        repairedCrop.getPixels(repairedPixels, 0, side, 0, 0, side, side)
        original.recycle()
        repairedCrop.recycle()

        val left = (region.left - cropLeft).coerceIn(0, side - 1)
        val top = (region.top - cropTop).coerceIn(0, side - 1)
        val right = (region.right - cropLeft).coerceIn(left + 1, side)
        val bottom = (region.bottom - cropTop).coerceIn(top + 1, side)
        val feather = 10
        for (y in top until bottom) {
            for (x in left until right) {
                val edge = min(min(x - left, right - 1 - x), min(y - top, bottom - 1 - y))
                val alpha = (edge.toFloat() / feather).coerceIn(0f, 1f)
                val index = y * side + x
                val a = originalPixels[index]
                val b = repairedPixels[index]
                val r = ((((a shr 16) and 255) * (1f - alpha)) +
                    (((b shr 16) and 255) * alpha)).roundToInt()
                val g = ((((a shr 8) and 255) * (1f - alpha)) +
                    (((b shr 8) and 255) * alpha)).roundToInt()
                val bl = (((a and 255) * (1f - alpha)) +
                    ((b and 255) * alpha)).roundToInt()
                repairedPixels[index] = (0xff shl 24) or (r shl 16) or (g shl 8) or bl
            }
        }
        val patch = Bitmap.createBitmap(repairedPixels, side, side, Bitmap.Config.ARGB_8888)
        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        android.graphics.Canvas(output).drawBitmap(patch, cropLeft.toFloat(), cropTop.toFloat(), null)
        patch.recycle()
        return output
    }
}

object VideoFrameMiGanRepair {
    interface Callback {
        fun onProgress(message: String)
        fun onCompleted(uri: Uri)
        fun onError(message: String)
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
        MiGanInpaintRuntime.cancelDownload()
    }

    fun repair(
        context: Context,
        videoUri: Uri,
        timeMs: Long,
        normalizedRegions: List<RectF>,
        callback: Callback
    ) {
        val app = context.applicationContext
        val regions = normalizedRegions.take(12).map { RectF(it) }
        if (regions.isEmpty()) {
            callback.onError("请至少选择一个需要修复的区域。")
            return
        }
        if (!busy.compareAndSet(false, true)) {
            callback.onError("已有 MI-GAN 修复任务正在运行。")
            return
        }
        cancelled.set(false)
        worker.execute {
            var frame: Bitmap? = null
            var repaired: Bitmap? = null
            var workingFrame: Bitmap? = null
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(app, videoUri)
                frame = retriever.getFrameAtTime(
                    timeMs.coerceAtLeast(0L) * 1000L,
                    android.media.MediaMetadataRetriever.OPTION_CLOSEST
                ) ?: throw IllegalStateException("无法提取当前视频画面")
                retriever.release()
                check(!cancelled.get()) { "已取消 MI-GAN 修复。" }
                main.post { callback.onProgress("首次使用正在准备 MI-GAN 模型…") }
                MiGanInpaintRuntime.ensureReady(app, object : MiGanInpaintRuntime.DownloadCallback {
                    override fun onProgress(downloadedBytes: Long, totalBytes: Long) {
                        val percent = if (totalBytes > 0) {
                            "${(downloadedBytes * 100 / totalBytes).coerceIn(0, 100)}%"
                        } else {
                            "${downloadedBytes / 1048576}MB"
                        }
                        main.post { callback.onProgress("正在下载 MI-GAN 模型：$percent") }
                    }
                }) { cancelled.get() }
                check(!cancelled.get()) { "已取消 MI-GAN 修复。" }
                workingFrame = frame
                regions.forEachIndexed { index, region ->
                    check(!cancelled.get()) { "已取消 MI-GAN 修复。" }
                    main.post { callback.onProgress("MI-GAN 正在修复第 ${index + 1}/${regions.size} 个区域…") }
                    val current = workingFrame ?: throw IllegalStateException("当前修复帧已释放")
                    val next = MiGanInpaintRuntime.inpaint(current, region)
                    if (current !== frame) current.recycle()
                    workingFrame = next
                }
                check(!cancelled.get()) { "已取消 MI-GAN 修复。" }
                val finalFrame = workingFrame ?: throw IllegalStateException("MI-GAN 修复没有生成有效画面")
                repaired = finalFrame
                workingFrame = null
                val saved = saveImage(app, finalFrame) { cancelled.get() }
                if (cancelled.get()) {
                    discardSavedImage(app, saved)
                    throw InterruptedException("已取消 MI-GAN 修复。")
                }
                main.post { callback.onCompleted(saved) }
            } catch (error: Exception) {
                main.post {
                    callback.onError(if (cancelled.get()) "已取消 MI-GAN 修复。" else error.message ?: "MI-GAN 修复失败")
                }
            } finally {
                try { retriever.release() } catch (_: Exception) { }
                frame?.recycle()
                workingFrame?.takeIf { it !== frame }?.recycle()
                if (repaired !== frame) repaired?.recycle()
                busy.set(false)
            }
        }
    }

    private fun discardSavedImage(context: Context, uri: Uri) {
        if (uri.scheme == "content") context.contentResolver.delete(uri, null, null)
        else uri.path?.let { File(it).delete() }
    }

    private fun saveImage(
        context: Context,
        bitmap: Bitmap,
        isCancelled: () -> Boolean
    ): Uri {
        if (isCancelled()) throw InterruptedException("已取消 MI-GAN 修复。")
        val name = "VideoStudio_MIGAN_repair_${System.currentTimeMillis()}.jpg"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH,
                    Environment.DIRECTORY_PICTURES + "/VideoStudio")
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
                if (isCancelled()) throw InterruptedException("已取消 MI-GAN 修复。")
                resolver.update(uri, ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }, null, null)
                return uri
            } catch (error: Exception) {
                resolver.delete(uri, null, null)
                throw error
            }
        }
        val directory = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
            ?: throw IllegalStateException("无法访问图片目录")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("无法创建图片目录")
        }
        val file = File(directory, name)
        try {
            FileOutputStream(file).use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 95, output)) {
                    throw IllegalStateException("图片编码失败")
                }
            }
            if (isCancelled()) throw InterruptedException("已取消 MI-GAN 修复。")
            return Uri.fromFile(file)
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }
}
