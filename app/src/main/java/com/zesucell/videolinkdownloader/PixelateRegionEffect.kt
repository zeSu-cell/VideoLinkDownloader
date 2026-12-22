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
    private val enhanceLevel: Int = 0,
    private val regionTracks: List<LocalTextScanner.Candidate> = emptyList()
) : GlEffect {
    private val normalizedRegions = regions.take(MAX_REGIONS).map { RectF(it) }
    private val normalizedTracks = regionTracks.take(MAX_REGIONS)

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        return RegionShaderProgram(
            context, useHdr, normalizedRegions, mode, blockSizePx, enhanceLevel, normalizedTracks
        )
    }

    private class RegionShaderProgram(
        context: Context,
        useHdr: Boolean,
        regions: List<RectF>,
        mode: Int,
        blockSizePx: Float,
        enhanceLevel: Int,
        regionTracks: List<LocalTextScanner.Candidate>
    ) : BaseGlShaderProgram(useHdr, 1) {
        private val dynamicTracks = regionTracks.take(MAX_REGIONS)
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
                setRegionUniform(index, rect)
            }
            dynamicTracks.forEachIndexed { index, track ->
                setRegionUniform(index, track.bounds)
            }
            program.setIntUniform(
                "uRegionCount",
                if (dynamicTracks.isNotEmpty()) dynamicTracks.size else regions.size
            )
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
                if (dynamicTracks.isNotEmpty()) {
                    val timeMs = (presentationTimeUs / 1000L).coerceAtLeast(0L)
                    dynamicTracks.forEachIndexed { index, track ->
                        val observations = track.observations
                        // OCR samples are spaced several seconds apart. Extend each track
                        // by half its local sample interval so persistent logos do not
                        // reappear in the unsampled head/tail of a clip.
                        val intervals = observations.zipWithNext { a, b ->
                            (b.timeMs - a.timeMs).coerceAtLeast(0L)
                        }.sorted()
                        val toleranceMs = intervals.getOrNull(intervals.size / 2)
                            ?.div(2L)?.coerceAtMost(8_000L) ?: 0L
                        val active = observations.isEmpty() ||
                            (timeMs >= (observations.first().timeMs - toleranceMs).coerceAtLeast(0L) &&
                                timeMs <= observations.last().timeMs + toleranceMs)
                        if (active) {
                            setRegionUniform(index, interpolateBounds(track, timeMs))
                        } else {
                            // Outside the observed track window, leave the source untouched.
                            setInactiveRegionUniform(index)
                        }
                    }
                    }
                }
                program.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            } catch (error: GlUtil.GlException) {
                throw VideoFrameProcessingException(error, presentationTimeUs)
            }
        }

        private fun setRegionUniform(index: Int, rect: RectF) {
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

        private fun setInactiveRegionUniform(index: Int) {
            // Deliberately outside normalized frame coordinates; unlike a zero-size rectangle,
            // this cannot create a feathered pixel at the top-left edge.
            program.setFloatsUniform("uRegion$index", floatArrayOf(2f, 2f, 3f, 3f))
        }

        private fun interpolateBounds(track: LocalTextScanner.Candidate, timeMs: Long): RectF {
            val observations = track.observations
            if (observations.isEmpty()) return RectF(track.bounds)
            if (timeMs <= observations.first().timeMs) return RectF(observations.first().bounds)
            if (timeMs >= observations.last().timeMs) return RectF(observations.last().bounds)
            val nextIndex = observations.indexOfFirst { it.timeMs >= timeMs }
            if (nextIndex <= 0) return RectF(track.bounds)
            val before = observations[nextIndex - 1]
            val after = observations[nextIndex]
            val span = (after.timeMs - before.timeMs).coerceAtLeast(1L).toFloat()
            val fraction = ((timeMs - before.timeMs).toFloat() / span).coerceIn(0f, 1f)
            fun mix(a: Float, b: Float) = a + (b - a) * fraction
            return RectF(
                mix(before.bounds.left, after.bounds.left),
                mix(before.bounds.top, after.bounds.top),
                mix(before.bounds.right, after.bounds.right),
                mix(before.bounds.bottom, after.bounds.bottom)
            )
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
