package com.zesucell.videolinkdownloader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.HashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Local LaMa image inpainting engine.
 *
 * The MIT-licensed Android integration pattern is adapted from
 * https://github.com/Laurtiv27/ondevice-inpaint-app .
 * Model weights are fetched from the upstream Carve/LaMa-ONNX repository at runtime;
 * they are not bundled into this application's APK.
 *
 * This class repairs a single frame/image region. Full-video temporal inpainting
 * requires a separate frame pipeline and is not implied by this class.
 */
object LaMaInpaintRuntime {
    private const val MODEL_URL =
        "https://huggingface.co/Carve/LaMa-ONNX/resolve/main/lama_fp32.onnx"
    private const val MODEL_NAME = "lama_fp32.onnx"
    private const val INPUT_SIZE = 512

    @Volatile private var environment: OrtEnvironment? = null
    @Volatile private var session: OrtSession? = null

    interface DownloadCallback {
        fun onProgress(downloadedBytes: Long, totalBytes: Long)
    }

    @Synchronized
    fun ensureReady(context: Context, callback: DownloadCallback? = null) {
        if (session != null) return
        val model = File(context.applicationContext.filesDir, MODEL_NAME)
        if (!model.exists() || model.length() < 1_000_000L) {
            downloadModel(model, callback)
        }
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions()
        try {
            options.setIntraOpNumThreads(Runtime.getRuntime().availableProcessors().coerceAtLeast(2))
            options.addXnnpack(HashMap<String, String>())
            session = env.createSession(model.absolutePath, options)
            environment = env
        } finally {
            options.close()
        }
    }

    private fun downloadModel(destination: File, callback: DownloadCallback?) {
        val partial = File(destination.parentFile, destination.name + ".part")
        partial.delete()
        val connection = (URL(MODEL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 30_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "VideoLinkDownloader-Android")
        }
        try {
            connection.connect()
            val code = connection.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("AI 模型下载失败（HTTP $code）")
            }
            val total = connection.contentLengthLong
            connection.inputStream.use { input ->
                FileOutputStream(partial).use { output ->
                    val buffer = ByteArray(256 * 1024)
                    var downloaded = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        callback?.onProgress(downloaded, total)
                    }
                    output.fd.sync()
                }
            }
            if (partial.length() < 50_000_000L) {
                throw IllegalStateException("AI 模型文件不完整，请检查网络后重试")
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
        }
    }

    fun inpaint(source: Bitmap, normalizedRegion: RectF): Bitmap {
        val ort = environment ?: throw IllegalStateException("AI 修复引擎尚未初始化")
        val engine = session ?: throw IllegalStateException("AI 修复模型尚未加载")
        require(!source.isRecycled) { "源画面已释放" }

        val region = Rect(
            (normalizedRegion.left * source.width).roundToInt().coerceIn(0, source.width - 1),
            (normalizedRegion.top * source.height).roundToInt().coerceIn(0, source.height - 1),
            (normalizedRegion.right * source.width).roundToInt().coerceIn(1, source.width),
            (normalizedRegion.bottom * source.height).roundToInt().coerceIn(1, source.height)
        )
        require(region.width() >= 2 && region.height() >= 2) { "修复区域太小" }

        val pad = max(max(region.width(), region.height()) / 2, 96)
        val side = min(max(region.width(), region.height()) + pad * 2,
            min(source.width, source.height))
        val cx = (region.left + region.right) / 2
        val cy = (region.top + region.bottom) / 2
        val left = (cx - side / 2).coerceIn(0, source.width - side)
        val top = (cy - side / 2).coerceIn(0, source.height - side)
        val crop = Bitmap.createBitmap(source, left, top, side, side)
        val scaled = Bitmap.createScaledBitmap(crop, INPUT_SIZE, INPUT_SIZE, true)
        if (crop !== source) crop.recycle()

        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        scaled.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        val imageFloats = FloatArray(3 * INPUT_SIZE * INPUT_SIZE)
        val maskFloats = FloatArray(INPUT_SIZE * INPUT_SIZE)
        val sx = INPUT_SIZE.toFloat() / side
        val maskLeft = ((region.left - left) * sx).roundToInt().coerceIn(0, INPUT_SIZE - 1)
        val maskTop = ((region.top - top) * sx).roundToInt().coerceIn(0, INPUT_SIZE - 1)
        val maskRight = ((region.right - left) * sx).roundToInt().coerceIn(maskLeft + 1, INPUT_SIZE)
        val maskBottom = ((region.bottom - top) * sx).roundToInt().coerceIn(maskTop + 1, INPUT_SIZE)

        for (y in 0 until INPUT_SIZE) {
            for (x in 0 until INPUT_SIZE) {
                val index = y * INPUT_SIZE + x
                val pixel = pixels[index]
                imageFloats[index] = ((pixel shr 16) and 0xff) / 255f
                imageFloats[INPUT_SIZE * INPUT_SIZE + index] = ((pixel shr 8) and 0xff) / 255f
                imageFloats[2 * INPUT_SIZE * INPUT_SIZE + index] = (pixel and 0xff) / 255f
                if (x in maskLeft until maskRight && y in maskTop until maskBottom) {
                    maskFloats[index] = 1f
                }
            }
        }

        val imageBuffer = ByteBuffer.allocateDirect(imageFloats.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(imageFloats); rewind() }
        val maskBuffer = ByteBuffer.allocateDirect(maskFloats.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(maskFloats); rewind() }

        val imageTensor = OnnxTensor.createTensor(
            ort, imageBuffer, longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        )
        val maskTensor = OnnxTensor.createTensor(
            ort, maskBuffer, longArrayOf(1, 1, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        )

        val outputFloats = try {
            val inputs = HashMap<String, OnnxTensor>().apply {
                put("image", imageTensor)
                put("mask", maskTensor)
            }
            engine.run(inputs).use { result ->
                val value = result[0].value
                val output = FloatArray(3 * INPUT_SIZE * INPUT_SIZE)
                when (value) {
                    is Array<*> -> {
                        val batch = value[0] as Array<*>
                        for (channel in 0..2) {
                            val rows = batch[channel] as Array<*>
                            for (y in 0 until INPUT_SIZE) {
                                val row = rows[y] as FloatArray
                                for (x in 0 until INPUT_SIZE) {
                                    output[channel * INPUT_SIZE * INPUT_SIZE + y * INPUT_SIZE + x] = row[x]
                                }
                            }
                        }
                    }
                    is FloatBuffer -> {
                        value.rewind()
                        value.get(output)
                    }
                    else -> throw IllegalStateException("AI 模型输出格式不受支持")
                }
                output
            }
        } finally {
            imageTensor.close()
            maskTensor.close()
            scaled.recycle()
        }

        val repairedPixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        for (i in repairedPixels.indices) {
            fun channel(value: Float): Int {
                val scaledValue = if (value in 0f..1.5f) value * 255f else value
                return scaledValue.roundToInt().coerceIn(0, 255)
            }
            val r = channel(outputFloats[i])
            val g = channel(outputFloats[INPUT_SIZE * INPUT_SIZE + i])
            val b = channel(outputFloats[2 * INPUT_SIZE * INPUT_SIZE + i])
            repairedPixels[i] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
        }

        val repairedSmall = Bitmap.createBitmap(INPUT_SIZE, INPUT_SIZE, Bitmap.Config.ARGB_8888)
        repairedSmall.setPixels(repairedPixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        val repairedCrop = Bitmap.createScaledBitmap(repairedSmall, side, side, true)
        repairedSmall.recycle()

        val output = source.copy(Bitmap.Config.ARGB_8888, true)
        val canvasPixels = IntArray(side * side)
        val originalCrop = Bitmap.createBitmap(source, left, top, side, side)
        val originalPixels = IntArray(side * side)
        originalCrop.getPixels(originalPixels, 0, side, 0, 0, side, side)
        repairedCrop.getPixels(canvasPixels, 0, side, 0, 0, side, side)
        originalCrop.recycle()
        repairedCrop.recycle()

        val localLeft = region.left - left
        val localTop = region.top - top
        val localRight = region.right - left
        val localBottom = region.bottom - top
        val feather = 8
        for (y in localTop until localBottom) {
            for (x in localLeft until localRight) {
                val dx = min(x - localLeft, localRight - 1 - x)
                val dy = min(y - localTop, localBottom - 1 - y)
                val alpha = min(1f, min(dx, dy).toFloat() / feather).coerceAtLeast(0f)
                val index = y * side + x
                val a = originalPixels[index]
                val b = canvasPixels[index]
                val r = (((a shr 16) and 255) * (1f - alpha) + ((b shr 16) and 255) * alpha).roundToInt()
                val g = (((a shr 8) and 255) * (1f - alpha) + ((b shr 8) and 255) * alpha).roundToInt()
                val bl = ((a and 255) * (1f - alpha) + (b and 255) * alpha).roundToInt()
                canvasPixels[index] = (0xff shl 24) or (r shl 16) or (g shl 8) or bl
            }
        }
        val finalCrop = Bitmap.createBitmap(canvasPixels, side, side, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(output).drawBitmap(finalCrop, left.toFloat(), top.toFloat(), null)
        finalCrop.recycle()
        return output
    }
}
