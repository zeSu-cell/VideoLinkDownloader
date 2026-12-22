package com.zesucell.videolinkdownloader

import android.graphics.Bitmap
import android.media.Image
import java.nio.ByteBuffer

/**
 * Converts Android YUV_420_888 decoder output to an ARGB_8888 Bitmap.
 *
 * Handles independent row/pixel strides (including interleaved chroma layouts)
 * and the decoder crop rectangle. Uses limited-range BT.601 conversion, which
 * is a practical fallback when the container does not expose color metadata.
 */
object Yuv420ImageConverter {
    private const val MAX_OUTPUT_PIXELS = 16_000_000L

    fun toBitmap(image: Image): Bitmap {
        require(image.format == android.graphics.ImageFormat.YUV_420_888) {
            "只支持 YUV_420_888 图像，实际格式：${image.format}"
        }
        val crop = image.cropRect
        val width = crop.width()
        val height = crop.height()
        require(width > 0 && height > 0) { "解码帧裁剪区域无效" }
        require(width.toLong() * height.toLong() <= MAX_OUTPUT_PIXELS) {
            "单帧分辨率过大，超过 1600 万像素安全上限"
        }

        val planes = image.planes
        require(planes.size == 3) { "YUV 图像缺少颜色平面" }
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]
        val yBuffer = yPlane.buffer.duplicate()
        val uBuffer = uPlane.buffer.duplicate()
        val vBuffer = vPlane.buffer.duplicate()

        val yBase = yBuffer.position()
        val uBase = uBuffer.position()
        val vBase = vBuffer.position()
        val yRowStride = yPlane.rowStride
        val uRowStride = uPlane.rowStride
        val vRowStride = vPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val uPixelStride = uPlane.pixelStride
        val vPixelStride = vPlane.pixelStride

        require(yRowStride > 0 && uRowStride > 0 && vRowStride > 0 &&
            yPixelStride > 0 && uPixelStride > 0 && vPixelStride > 0
        ) { "YUV 图像步长无效" }

        val output = IntArray(width * height)
        for (row in 0 until height) {
            val sourceY = crop.top + row
            val chromaY = sourceY / 2
            for (column in 0 until width) {
                val sourceX = crop.left + column
                val chromaX = sourceX / 2

                val yIndex = yBase + sourceY * yRowStride + sourceX * yPixelStride
                val uIndex = uBase + chromaY * uRowStride + chromaX * uPixelStride
                val vIndex = vBase + chromaY * vRowStride + chromaX * vPixelStride
                require(yIndex in 0 until yBuffer.limit() &&
                    uIndex in 0 until uBuffer.limit() &&
                    vIndex in 0 until vBuffer.limit()
                ) { "YUV 图像平面数据长度与步长不匹配" }

                val y = (yBuffer.get(yIndex).toInt() and 0xff) - 16
                val u = (uBuffer.get(uIndex).toInt() and 0xff) - 128
                val v = (vBuffer.get(vIndex).toInt() and 0xff) - 128
                val c = y.coerceAtLeast(0)

                val red = ((298 * c + 409 * v + 128) shr 8).coerceIn(0, 255)
                val green = ((298 * c - 100 * u - 208 * v + 128) shr 8).coerceIn(0, 255)
                val blue = ((298 * c + 516 * u + 128) shr 8).coerceIn(0, 255)
                output[row * width + column] =
                    (0xff shl 24) or (red shl 16) or (green shl 8) or blue
            }
        }

        return Bitmap.createBitmap(output, width, height, Bitmap.Config.ARGB_8888)
    }
}
