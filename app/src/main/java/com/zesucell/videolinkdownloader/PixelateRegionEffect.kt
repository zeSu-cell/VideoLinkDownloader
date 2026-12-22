package com.zesucell.videolinkdownloader

import android.content.Context
import android.opengl.GLES20
import android.graphics.RectF
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.io.IOException

/**
 * Applies pixelation (mode 0) or a small Gaussian-like blur (mode 1) only inside
 * normalized top-left-origin regions. This effect runs locally in Media3's GL pipeline.
 */
@OptIn(UnstableApi::class)
class PixelateRegionEffect(
    regions: List<RectF>,
    private val mode: Int,
    private val blockSizePx: Float,
    private val enhanceLevel: Int = 0
) : GlEffect {
    private val normalizedRegions = regions.take(MAX_REGIONS).map { RectF(it) }

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return RegionShaderProgram(context, useHdr, normalizedRegions, mode, blockSizePx, enhanceLevel)
    }

    private class RegionShaderProgram(
        context: Context,
        useHdr: Boolean,
        regions: List<RectF>,
        mode: Int,
        blockSizePx: Float,
        enhanceLevel: Int
    ) : BaseGlShaderProgram(useHdr, 1) {
        private val program: GlProgram

        init {
            try {
                program = GlProgram(
                    context,
                    VERTEX_SHADER_PATH,
                    FRAGMENT_SHADER_PATH
                )
            } catch (error: IOException) {
                throw VideoFrameProcessingException(error)
            } catch (error: GlUtil.GlException) {
                throw VideoFrameProcessingException(error)
            }
            program.setBufferAttribute(
                "aFramePosition",
                GlUtil.getNormalizedCoordinateBounds(),
                GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE
            )
            val identity = GlUtil.create4x4IdentityMatrix()
            program.setFloatsUniform("uTransformationMatrix", identity)
            program.setFloatsUniform("uTexTransformationMatrix", identity)
            regions.forEachIndexed { index, rect ->
                program.setFloatsUniform(
                    "uRegion$index",
                    floatArrayOf(
                        rect.left.coerceIn(0f, 1f),
                        rect.top.coerceIn(0f, 1f),
                        rect.right.coerceIn(0f, 1f),
                        rect.bottom.coerceIn(0f, 1f)
                    )
                )
            }
            program.setIntUniform("uRegionCount", regions.size)
            program.setIntUniform("uMode", mode.coerceIn(0, 1))
            program.setFloatUniform("uBlockSizePx", blockSizePx.coerceIn(4f, 64f))
            program.setIntUniform("uEnhanceLevel", enhanceLevel.coerceIn(0, 2))
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            program.setFloatsUniform("uFrameSize", floatArrayOf(inputWidth.toFloat(), inputHeight.toFloat()))
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            } catch (error: GlUtil.GlException) {
                throw VideoFrameProcessingException(error, presentationTimeUs)
            }
        }

        override fun release() {
            try {
                super.release()
            } finally {
                try {
                    program.delete()
                } catch (error: GlUtil.GlException) {
                    throw VideoFrameProcessingException(error)
                }
            }
        }
    }

    private companion object {
        const val MAX_REGIONS = 12
        const val VERTEX_SHADER_PATH = "shaders/vertex_shader_transformation_es2.glsl"
        const val FRAGMENT_SHADER_PATH = "shaders/fragment_shader_region_retouch_es2.glsl"
    }
}
