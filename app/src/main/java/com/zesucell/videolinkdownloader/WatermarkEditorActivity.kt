package com.zesucell.videolinkdownloader

import android.app.Activity
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.SeekBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.media3.common.util.UnstableApi

@OptIn(UnstableApi::class)
class WatermarkEditorActivity : Activity() {
    private lateinit var overlay: RegionOverlay
    private lateinit var video: VideoView
    private lateinit var info: TextView
    private lateinit var strengthLabel: TextView
    private var effectMode = 0
    private var blockSizePx = 18f
    private var enhanceLevel = 1
    private var outputHeight = 0
    private var scanHandle: LocalTextScanner.ScanHandle? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: run { finish(); return }
        buildEditor(uri)
    }

    private fun buildEditor(uri: Uri) {
        val scroll = ScrollView(this).apply {
            isFillViewport = false
            background = GlassUi.page(this@WatermarkEditorActivity)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(48), dp(18), dp(20))
            background = GlassUi.page(this@WatermarkEditorActivity)
        }
        scroll.addView(root)
        root.addView(TextView(this).apply {
            text = "视频去水印"
            textSize = 24f
            setTextColor(Color.rgb(39, 49, 69))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "框选水印区域，预览效果后导出处理视频"
            textSize = 13f
            setTextColor(Color.rgb(105, 117, 138))
            setPadding(0, 6, 0, 12)
        })

        // Fixed 16:9 landscape player stage.
        val preview = FrameLayout(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(Color.BLACK)
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(196)
            ).apply { topMargin = dp(8); bottomMargin = dp(8) }
        }
        video = VideoView(this)
        preview.addView(video, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        overlay = RegionOverlay()
        preview.addView(overlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ))
        root.addView(preview)

        info = TextView(this).apply {
            text = "正在载入本地视频…"
            textSize = 12f
            setTextColor(Color.rgb(105, 117, 138))
            setPadding(0, 10, 0, 8)
        }
        root.addView(info)
        val inputDetails = TextView(this).apply {
            text = "正在检查视频轨道、分辨率和音轨…"
            textSize = 11f
            setTextColor(Color.rgb(105, 117, 138))
            setPadding(0, 0, 0, 10)
        }
        root.addView(inputDetails)

        val controller = MediaController(this)
        controller.setAnchorView(preview)
        video.setMediaController(controller)
        video.setVideoURI(uri)
        video.setOnPreparedListener { player ->
            val videoWidth = player.videoWidth
            val videoHeight = player.videoHeight
            if (videoWidth > 0 && videoHeight > 0) {
                overlay.setVideoAspect(videoWidth.toFloat() / videoHeight.toFloat())
                inputDetails.text = "视频比例：" + videoWidth + "×" + videoHeight + " · 横屏播放器 16:9"
            }
            video.start()
            info.text = "视频已载入。横屏预览区可播放；拖动框选区域移动，拖动右下角圆点调整大小。"
            Thread({
                val result = runCatching { VideoInputInspector.inspect(this, uri) }
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) {
                        inputDetails.text = result.getOrElse {
                            "输入检查失败：${it.message ?: "无法读取视频信息"}"
                        }.let { if (it is VideoInputInspector.Summary) it.displayText() else it.toString() }
                    }
                }
            }, "video-input-inspect").start()
        }
        video.setOnErrorListener { _, what, extra ->
            info.text = "视频预览失败（$what/$extra），仍可尝试使用本地文件导出。"
            true
        }

        val scanRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scanRow.addView(toolButton("自动扫描") {
            scanHandle?.cancel()
            info.text = "正在本地扫描视频文字区域…"
            scanHandle = LocalTextScanner.scan(this, uri, object : LocalTextScanner.Callback {
                override fun onProgress(current: Int, total: Int) {
                    info.text = "本地文字扫描：$current / $total 帧"
                }
                override fun onCompleted(candidates: List<LocalTextScanner.Candidate>) {
                    overlay.addRegions(candidates.map { it.observations.firstOrNull()?.bounds ?: it.bounds })
                    info.text = if (candidates.isEmpty()) "没有找到稳定的文字候选区域。可以手动添加区域。" else
                        "找到 ${candidates.size} 个文字候选区域。请逐个检查，删除字幕等误识别区域。"
                }
                override fun onError(message: String) { info.text = "扫描失败：$message" }
            })
        }, weightParams())
        scanRow.addView(toolButton("＋ 添加区域") {
            info.text = if (overlay.addRegion()) "已添加区域。拖动矩形调整位置。" else
                "最多支持 12 个处理区域。"
        }, weightParams())
        scanRow.addView(toolButton("播放 / 暂停") {
            if (video.isPlaying) video.pause() else video.start()
        }, weightParams())
        root.addView(scanRow)

        root.addView(toolButton("自动识别并选择水印") {
            scanHandle?.cancel()
            video.pause()
            val scanProgress = android.app.ProgressDialog(this).apply {
                setTitle("正在扫描视频")
                setMessage("正在逐段识别可能的文字水印…")
                setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
                max = 24
                progress = 0
                setCancelable(true)
                setOnCancelListener {
                    scanHandle?.cancel()
                    info.text = "已取消水印扫描。"
                }
                show()
            }
            scanHandle = LocalTextScanner.scan(this, uri, object : LocalTextScanner.Callback {
                override fun onProgress(current: Int, total: Int) {
                    scanProgress.max = total
                    scanProgress.progress = current
                    scanProgress.setMessage("正在分析画面：$current / $total")
                    info.text = "正在扫描视频文字：$current / $total"
                }

                override fun onCompleted(candidates: List<LocalTextScanner.Candidate>) {
                    scanProgress.dismiss()
                    if (candidates.isEmpty()) {
                        info.text = "没有找到稳定的文字候选。可以手动框选 Logo 或固定水印。"
                        return
                    }
                    reviewDetectedWatermarks(uri, candidates)
                }

                override fun onError(message: String) {
                    scanProgress.dismiss()
                    info.text = "扫描失败：$message"
                    Toast.makeText(this@WatermarkEditorActivity, message, Toast.LENGTH_LONG).show()
                }
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)).apply {
            topMargin = dp(8)
        })
        root.addView(TextView(this).apply {
            text = "自动扫描会寻找疑似文字水印。请检查识别区域，避免把字幕或画面主体误选进去；Logo 水印可手动框选。"
            textSize = 11f
            setTextColor(Color.rgb(105, 117, 138))
            setPadding(0, 5, 0, 8)
        })

        val editRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        editRow.addView(toolButton("清空全部") {
            overlay.clearAll()
            info.text = "已清空所有区域。"
        }, weightParams())
        editRow.addView(toolButton("删除选中") {
            if (overlay.removeSelected()) info.text = "已删除选中区域。"
            else info.text = "请先点选一个区域。"
        }, weightParams())
        root.addView(editRow)

        root.addView(toolButton("AI 智能修复当前帧（MI-GAN）") {
            val regions = overlay.snapshot()
            if (regions.isEmpty()) {
                info.text = "请先点击“自动扫描”或手动添加区域，再进行 AI 修复。"
                return@toolButton
            }
            video.pause()
            val progress = android.app.ProgressDialog(this).apply {
                setTitle("本地 MI-GAN AI 修复")
                setMessage("正在准备 MI-GAN 模型…首次使用需下载并校验约 28MB 模型。")
                setCancelable(true)
                setOnCancelListener {
                    VideoFrameMiGanRepair.cancel()
                    info.text = "已请求取消 MI-GAN 修复；若正在下载模型，将在下载完成后停止推理。"
                }
                show()
            }
            VideoFrameMiGanRepair.repair(this, uri, video.currentPosition.toLong(), regions,
                object : VideoFrameMiGanRepair.Callback {
                    override fun onProgress(message: String) {
                        runOnUiThread {
                            if (!isFinishing) progress.setMessage(message)
                            info.text = message
                        }
                    }
                    override fun onCompleted(output: Uri) {
                        progress.dismiss()
                        info.text = "MI-GAN 当前帧 AI 修复完成，已保存到 Pictures/VideoStudio。注意：这是单帧图片，不是整段视频。"
                        showOutputActions(output, "image/jpeg", "AI 修复完成",
                            "已保存修复图片。请检查修复边缘、纹理和背景细节。当前结果是单帧图片。")
                    }
                    override fun onError(message: String) {
                        progress.dismiss()
                        info.text = "MI-GAN AI 修复失败：$message"
                        Toast.makeText(this@WatermarkEditorActivity, message, Toast.LENGTH_LONG).show()
                    }
                })
        }.apply { background = GlassUi.button(this@WatermarkEditorActivity) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 48).apply {
                topMargin = 8
            })
        root.addView(TextView(this).apply {
            text = "此功能用于修复当前播放帧并保存为图片，不会替代整段视频去水印。"
            textSize = 11f
            setTextColor(Color.rgb(105, 117, 138))
            setPadding(0, 5, 0, 8)
        })

        val effectButton = toolButton("效果：像素马赛克") {
            info.text = "点击切换局部马赛克或局部模糊。"
        }
        effectButton.setOnClickListener {
            effectMode = 1 - effectMode
            effectButton.text = if (effectMode == 0) "效果：像素马赛克" else "效果：局部模糊"
            info.text = if (effectMode == 0) "已选择局部像素马赛克。" else "已选择局部柔化模糊。"
        }
        root.addView(effectButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 44).apply { topMargin = 6 })

        strengthLabel = TextView(this).apply {
            text = "处理强度（模糊半径 / 像素块）：${blockSizePx.toInt()} px"
            setTextColor(Color.rgb(39, 49, 69))
            textSize = 13f
            setPadding(0, 8, 0, 0)
        }
        root.addView(strengthLabel)
        root.addView(SeekBar(this).apply {
            max = 44
            progress = 14
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    blockSizePx = (value + 4).toFloat()
                    strengthLabel.text = "处理强度 / 像素块：${blockSizePx.toInt()} px"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        })
        lateinit var enhanceButton: TextView
        enhanceButton = toolButton("画质增强：标准") {
            enhanceLevel = (enhanceLevel + 1) % 3
            enhanceButton.text = when (enhanceLevel) {
                0 -> "画质增强：关闭"
                1 -> "画质增强：标准"
                else -> "画质增强：强"
            }
            info.text = when (enhanceLevel) {
                0 -> "已关闭画质增强，仅执行去水印。"
                1 -> "已选择标准增强：细节锐化、轻度对比度与色彩优化。"
                else -> "已选择强增强：更明显的细节锐化与色彩优化，可能放大噪点。"
            }
        }
        root.addView(enhanceButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 44).apply { topMargin = 6 })
        root.addView(TextView(this).apply {
            text = "可在导出时同时进行轻度锐化和色彩优化；增强效果取决于原视频质量。"
            textSize = 11f
            setTextColor(Color.rgb(105, 117, 138))
            setPadding(0, 5, 0, 8)
        })
        lateinit var resolutionButton: TextView
        resolutionButton = toolButton("输出尺寸：保持原分辨率") {
            outputHeight = when (outputHeight) {
                0 -> 720
                720 -> 1080
                1080 -> 1440
                else -> 0
            }
            resolutionButton.text = when (outputHeight) {
                0 -> "输出尺寸：保持原分辨率"
                else -> "输出尺寸：${outputHeight}P（普通缩放）"
            }
            info.text = if (outputHeight == 0) "将保持原视频分辨率。" else
                "输出高度设置为 ${outputHeight}P。此为 Media3 尺寸缩放，不等同于 AI 超分辨率。"
        }
        root.addView(resolutionButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 44).apply { topMargin = 6 })
        root.addView(TextView(this).apply {
            text = "输出尺寸调整只改变画面尺寸，不等同于 AI 超分辨率。"
            textSize = 11f
            setTextColor(Color.rgb(105, 117, 138))
            setPadding(0, 5, 0, 8)
        })
        root.addView(TextView(this).apply {
            text = "整段画质增强可单独使用；如需同时去水印，请先框选水印区域再导出。"
            textSize = 11f
            setTextColor(Color.rgb(105, 117, 138))
            setPadding(0, 10, 0, 8)
        })
        root.addView(toolButton("一键增强整段视频（自动）") {
            video.pause()
            val progress = android.app.ProgressDialog(this).apply {
                setTitle("正在增强整段视频")
                setMessage("本地 GPU 正在逐帧优化画面，请保持应用打开…")
                setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
                max = 100
                progress = 0
                setCancelable(true)
                setOnCancelListener { VideoEnhanceExporter.cancel() }
                show()
            }
            VideoEnhanceExporter.export(this, uri, enhanceLevel, outputHeight, object : VideoEnhanceExporter.Callback {
                override fun onProgress(percent: Int) {
                    if (!isFinishing && progress.isShowing) {
                        if (percent < 0) {
                            progress.isIndeterminate = true
                            progress.setCancelable(false)
                            progress.setMessage("视频编码完成，正在保存到相册…")
                        } else {
                            progress.isIndeterminate = false
                            progress.progress = percent
                            progress.setMessage("本地 GPU 正在处理整段视频：$percent%")
                        }
                    }
                }
                override fun onCompleted(output: Uri) {
                    progress.dismiss()
                    info.text = "整段视频画质增强完成，已保存到 Movies/VideoStudio。原视频保持不变。"
                    showOutputActions(output, "video/mp4", "视频增强完成",
                        "整段视频已完成本地画面增强，原视频保持不变。")
                }
                override fun onError(message: String) {
                    progress.dismiss()
                    info.text = "视频增强失败：$message"
                    Toast.makeText(this@WatermarkEditorActivity, message, Toast.LENGTH_LONG).show()
                }
            })
        }.apply { background = GlassUi.button(this@WatermarkEditorActivity) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 48).apply { topMargin = 4 })
        root.addView(toolButton("安装 / 检查本地 AI 超分引擎") {
            installAiEngine()
        }.apply { background = GlassUi.button(this@WatermarkEditorActivity) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 44).apply { topMargin = 8 })
        root.addView(TextView(this).apply {
            text = "AI 超分当前画面：读取播放头所在帧，使用本地 Real-ESRGAN 放大 4 倍并保存为图片；不会改动原视频。"
            textSize = 11f
            setTextColor(Color.rgb(105, 117, 138))
            setPadding(0, 5, 0, 8)
        })
        root.addView(toolButton("AI 超分当前画面（4倍）") {
            if (!RealEsrganRuntime.isInstalled(this)) {
                Toast.makeText(this, "请先在本页面安装本地 AI 超分引擎。", Toast.LENGTH_LONG).show()
                return@toolButton
            }
            val progress = android.app.ProgressDialog(this).apply {
                setTitle("AI 正在增强画面")
                setMessage("正在提取当前视频帧并进行本地超分…")
                setCancelable(true)
                setOnCancelListener {
                    VideoFrameUpscaler.cancel()
                    info.text = "已请求取消当前画面 AI 超分。"
                }
                show()
            }
            VideoFrameUpscaler.upscaleCurrentFrame(this, uri, video.currentPosition.toLong(),
                object : VideoFrameUpscaler.Callback {
                    override fun onStarted() { info.text = "正在运行本地 Real-ESRGAN 4 倍超分…" }
                    override fun onCompleted(uri: Uri, backend: String) {
                        progress.dismiss()
                        info.text = "当前画面 AI 超分完成（$backend），已保存到图片目录。"
                        showOutputActions(uri, "image/jpeg", "AI 超分完成",
                            "处理引擎：$backend。已保存当前画面增强图片，原视频没有被修改。")
                    }
                    override fun onError(message: String) {
                        progress.dismiss()
                        info.text = "AI 超分失败：$message"
                        Toast.makeText(this@WatermarkEditorActivity, message, Toast.LENGTH_LONG).show()
                    }
                })
        }.apply { background = GlassUi.button(this@WatermarkEditorActivity) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 46).apply { topMargin = 6 })
        root.addView(toolButton("导出处理后的视频") {
            val regions = overlay.snapshot()
            if (regions.isEmpty()) {
                info.text = "请先添加至少一个遮挡区域。"
                return@toolButton
            }
            video.pause()
            val exportProgress = android.app.ProgressDialog(this).apply {
                setTitle("正在修复并增强整段视频")
                setMessage("正在处理视频帧…")
                setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
                max = 100
                progress = 0
                setCancelable(true)
                setOnCancelListener {
                    WatermarkExporter.cancel()
                    info.text = "已请求取消视频修复导出。"
                }
                show()
            }
            info.text = "正在按所选区域处理水印，并同时应用清晰度 / 色彩增强和输出尺寸设置…请保持应用打开。"
            WatermarkExporter.export(
                this, uri, regions, effectMode, blockSizePx, enhanceLevel, outputHeight,
                object : WatermarkExporter.Callback {
                    override fun onProgress(percent: Int) {
                        if (!isFinishing && exportProgress.isShowing) {
                            if (percent < 0) {
                                exportProgress.isIndeterminate = true
                                exportProgress.setCancelable(false)
                                exportProgress.setMessage("视频编码完成，正在保存到相册…")
                            } else {
                                exportProgress.isIndeterminate = false
                                exportProgress.progress = percent
                                exportProgress.setMessage("正在处理整段视频：$percent%")
                            }
                        }
                    }

                    override fun onCompleted(output: Uri) {
                        exportProgress.dismiss()
                        info.text = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) "整段视频处理完成：区域遮挡处理与所选画质增强已合并导出，保存到 Movies/VideoStudio。请检查结果。" else "整段视频处理完成：区域遮挡处理与所选画质增强已合并导出到应用专属 Movies 文件夹。请检查结果。"
                        showOutputActions(output, "video/mp4", "视频修复完成",
                            "整段视频已按所选区域处理水印，并应用当前清晰度增强和输出尺寸设置。原视频保持不变。")
                    }

                    override fun onError(message: String) {
                        exportProgress.dismiss()
                        info.text = "导出失败：$message"
                        Toast.makeText(this@WatermarkEditorActivity, message, Toast.LENGTH_LONG).show()
                    }
                }
            )
        }.apply { background = GlassUi.button(this@WatermarkEditorActivity) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 50).apply {
                topMargin = 8
            })
        root.addView(toolButton("返回首页") { finish() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 46).apply {
                topMargin = 8
            })
        setContentView(scroll)
    }

    private fun reviewDetectedWatermarks(
        source: Uri,
        candidates: List<LocalTextScanner.Candidate>
    ) {
        // OCR may find subtitles and scene text. Require explicit confirmation.
        val choices = candidates.take(12)
        val checked = BooleanArray(choices.size) { index ->
            val b = choices[index].bounds
            val centerX = (b.left + b.right) / 2f
            val centerY = (b.top + b.bottom) / 2f
            !(centerY > 0.76f && centerX in 0.12f..0.88f && b.width() < 0.78f)
        }
        val labels = choices.mapIndexed { index, candidate ->
            val text = candidate.sampleText.ifBlank { "文字区域 " + (index + 1) }
                .replace("\n", " ").take(22)
            text + " · 出现 " + candidate.hits + " 次 · " +
                (candidate.bounds.left * 100).toInt() + "%, " +
                (candidate.bounds.top * 100).toInt() + "%"
        }.toTypedArray()

        android.app.AlertDialog.Builder(this)
            .setTitle("检查识别结果")
            .setMessage("勾选确实属于水印的项目。字幕、标题和画面中的文字请取消勾选。")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("处理所选区域") { _, _ ->
                val selected = choices.filterIndexed { index, _ -> checked[index] }
                if (selected.isEmpty()) {
                    info.text = "没有选择水印区域。"
                    return@setPositiveButton
                }
                fun padded(bounds: RectF): RectF = RectF(bounds).apply {
                    val padX = (width() * 0.14f).coerceAtLeast(0.004f)
                    val padY = (height() * 0.20f).coerceAtLeast(0.004f)
                    left = (left - padX).coerceAtLeast(0f)
                    top = (top - padY).coerceAtLeast(0f)
                    right = (right + padX).coerceAtMost(1f)
                    bottom = (bottom + padY).coerceAtMost(1f)
                }
                val tracks = selected.map { candidate ->
                    candidate.copy(
                        bounds = padded(candidate.bounds),
                        observations = candidate.observations.map { observation ->
                            LocalTextScanner.Observation(observation.timeMs, padded(observation.bounds))
                        }
                    )
                }
                val regions = tracks.map { RectF(it.bounds) }
                overlay.clearAll()
                overlay.addRegions(regions)
                val progress = android.app.ProgressDialog(this).apply {
                    setTitle("正在处理整段视频")
                    setMessage("正在按识别到的水印轨迹进行局部修复…")
                    setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
                    max = 100
                    progress = 0
                    setCancelable(true)
                    setOnCancelListener {
                        WatermarkExporter.cancel()
                        info.text = "已请求取消视频处理。"
                    }
                    show()
                }
                WatermarkExporter.export(
                    this, source, regions, 1, blockSizePx, enhanceLevel, outputHeight,
                    object : WatermarkExporter.Callback {
                        override fun onProgress(percent: Int) {
                            if (isFinishing || !progress.isShowing) return
                            if (percent < 0) {
                                progress.isIndeterminate = true
                                progress.setMessage("视频编码完成，正在保存…")
                            } else {
                                progress.isIndeterminate = false
                                progress.progress = percent
                                progress.setMessage("正在修复整段视频：$percent%")
                            }
                            info.text = "正在修复整段视频：" + percent + "%"
                        }

                        override fun onCompleted(output: Uri) {
                            progress.dismiss()
                            info.text = "处理完成：已按 " + tracks.size + " 条文字水印轨迹修复整段视频。请检查输出效果。"
                            showOutputActions(output, "video/mp4", "视频去水印完成",
                                "已处理 " + tracks.size + " 个选定区域，原视频保持不变。")
                        }

                        override fun onError(message: String) {
                            progress.dismiss()
                            info.text = "视频处理失败：$message"
                            Toast.makeText(this@WatermarkEditorActivity, message, Toast.LENGTH_LONG).show()
                        }
                    },
                    dynamicTracks = tracks
                )
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun installAiEngine() {
        if (RealEsrganRuntime.isInstalled(this)) {
            android.app.AlertDialog.Builder(this)
                .setTitle("AI 超分引擎已就绪")
                .setMessage("本地 Real-ESRGAN 模型已安装，可用于当前画面 AI 超分。整段视频逐帧 AI 超分仍在开发。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val progress = android.app.ProgressDialog(this).apply {
            setTitle("安装本地 AI 超分引擎")
            setMessage("正在下载开源运行文件和模型，请保持网络连接…")
            setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
            isIndeterminate = true
            setCancelable(true)
            setOnCancelListener {
                RealEsrganRuntime.cancelInstall()
                info.text = "已请求取消 AI 模型安装，正在停止下载或解压…"
            }
            show()
        }
        RealEsrganRuntime.install(this, object : RealEsrganRuntime.InstallCallback {
            override fun onProgress(percent: Int, downloadedBytes: Long, totalBytes: Long) {
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    progress.isIndeterminate = percent < 0
                    if (percent >= 0) progress.progress = percent
                    val done = downloadedBytes / (1024.0 * 1024.0)
                    val total = if (totalBytes > 0) totalBytes / (1024.0 * 1024.0) else 0.0
                    progress.setMessage(if (total > 0) {
                        String.format(java.util.Locale.getDefault(), "下载中：%.1f / %.1f MB", done, total)
                    } else {
                        String.format(java.util.Locale.getDefault(), "已下载：%.1f MB", done)
                    })
                }
            }
            override fun onComplete(result: RealEsrganRuntime.InstallResult) {
                runOnUiThread {
                    if (!isFinishing) {
                        progress.dismiss()
                        android.app.AlertDialog.Builder(this@WatermarkEditorActivity)
                            .setTitle("AI 超分引擎安装完成")
                            .setMessage("模型已保存在手机本地。当前可用于视频单帧 AI 超分；整段视频 AI 超分尚未接入。")
                            .setPositiveButton("完成", null)
                            .show()
                    }
                }
            }
            override fun onError(message: String) {
                runOnUiThread {
                    if (!isFinishing) {
                        progress.dismiss()
                        android.app.AlertDialog.Builder(this@WatermarkEditorActivity)
                            .setTitle("安装失败")
                            .setMessage(message)
                            .setPositiveButton("知道了", null)
                            .show()
                    }
                }
            }
        })
    }

    private fun showOutputActions(uri: Uri, mimeType: String, title: String, message: String) {
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("立即查看") { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, mimeType)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                } catch (_: Exception) {
                    Toast.makeText(this, "手机没有可打开此文件的应用。", Toast.LENGTH_LONG).show()
                }
            }
            .setNeutralButton("分享") { _, _ ->
                try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = mimeType
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "分享处理结果"))
                } catch (_: Exception) {
                    Toast.makeText(this, "暂时无法分享此文件。", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("稍后", null)
            .show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun weightParams() = LinearLayout.LayoutParams(0, dp(50), 1f).apply {
        marginEnd = dp(6)
        topMargin = dp(6)
    }

    private fun toolButton(label: String, action: () -> Unit) = TextView(this).apply {
        val primary = label.contains("一键") || label.contains("导出") ||
            label.contains("开始处理") || label.contains("自动去水印")
        val symbol = when {
            label.contains("扫描") -> "⌕"
            label.contains("添加") -> "+"
            label.contains("播放") -> "▶"
            label.contains("清空") -> "↺"
            label.contains("删除") -> "×"
            label.contains("修复") -> "✦"
            label.contains("增强") -> "✧"
            label.contains("超分") -> "HD"
            label.contains("导出") -> "⇧"
            label.contains("返回") -> "‹"
            label.contains("效果") -> "◈"
            label.contains("输出") -> "▣"
            else -> "•"
        }
        text = "$symbol  $label"
        textSize = 14f
        setTextColor(if (primary) Color.WHITE else Color.rgb(39, 49, 69))
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        gravity = Gravity.CENTER
        includeFontPadding = false
        minHeight = dp(48)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        val shape = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(15).toFloat()
            setColor(if (primary) Color.rgb(42, 132, 238) else Color.argb(224, 255, 255, 255))
            if (!primary) setStroke(dp(1), Color.argb(110, 126, 165, 205))
        }
        background = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(
                if (primary) Color.argb(55, 255, 255, 255) else Color.argb(35, 45, 112, 190)
            ),
            shape,
            null
        )
        elevation = dp(if (primary) 3 else 1).toFloat()
        isClickable = true
        isFocusable = true
        setOnClickListener { action() }
    }

    override fun onDestroy() {
        scanHandle?.cancel()
        scanHandle = null
        // If the editor is actually being closed, stop background exports as well.
        // Do not cancel on configuration changes where the Activity is being recreated.
        if (isFinishing) {
            WatermarkExporter.cancel()
            VideoEnhanceExporter.cancel()
        }
        super.onDestroy()
    }

    override fun onPause() {
        super.onPause()
        if (::video.isInitialized && video.isPlaying) video.pause()
    }

    private inner class RegionOverlay : View(this@WatermarkEditorActivity) {
        private val regions = mutableListOf<RectF>()
        private var selected = -1
        private var lastX = 0f
        private var lastY = 0f
        private var resizing = false
        private var videoAspect = 16f / 9f
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        fun setVideoAspect(aspect: Float) {
            if (aspect > 0f && aspect.isFinite()) {
                videoAspect = aspect
                invalidate()
            }
        }

        private fun contentRect(): RectF {
            if (width <= 0 || height <= 0) return RectF()
            val viewAspect = width.toFloat() / height.toFloat()
            return if (videoAspect >= viewAspect) {
                val contentHeight = width / videoAspect
                val top = (height - contentHeight) / 2f
                RectF(0f, top, width.toFloat(), top + contentHeight)
            } else {
                val contentWidth = height * videoAspect
                val left = (width - contentWidth) / 2f
                RectF(left, 0f, left + contentWidth, height.toFloat())
            }
        }

        private fun toViewRect(normalized: RectF, content: RectF) = RectF(
            content.left + normalized.left * content.width(),
            content.top + normalized.top * content.height(),
            content.left + normalized.right * content.width(),
            content.top + normalized.bottom * content.height()
        )

        init { isClickable = true }

        fun addRegion(): Boolean {
            if (regions.size >= 12) return false
            regions.add(RectF(0.35f, 0.38f, 0.65f, 0.58f))
            selected = regions.lastIndex
            invalidate()
            return true
        }

        fun snapshot(): List<RectF> = regions.map { RectF(it) }

        fun addRegions(items: List<RectF>) {
            items.take((12 - regions.size).coerceAtLeast(0)).forEach { candidate ->
                regions.add(RectF(candidate))
            }
            selected = if (regions.isEmpty()) -1 else regions.lastIndex
            invalidate()
        }

        fun clearAll() {
            regions.clear()
            selected = -1
            invalidate()
        }

        fun removeSelected(): Boolean {
            if (selected !in regions.indices) return false
            regions.removeAt(selected)
            selected = -1
            invalidate()
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val content = contentRect()
            regions.forEachIndexed { index, normalized ->
                val rect = toViewRect(normalized, content)
                paint.style = Paint.Style.FILL
                paint.color = if (index == selected) 0x667F62FF else 0x5574D8FF
                canvas.drawRect(rect, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = if (index == selected) 4f else 2f
                paint.color = if (index == selected) Color.rgb(39, 49, 69) else 0xFF74D8FF.toInt()
                canvas.drawRect(rect, paint)
                paint.style = Paint.Style.FILL
                if (index == selected) canvas.drawCircle(rect.right, rect.bottom, 12f, paint)
                paint.textSize = 28f
                canvas.drawText("区域 ${index + 1}", rect.left + 8f, rect.top + 30f, paint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    val content = contentRect()
                    if (!content.contains(event.x, event.y)) return false
                    lastX = event.x
                    lastY = event.y
                    selected = regions.indexOfLast { normalized ->
                        val rect = toViewRect(normalized, content)
                        event.x >= rect.left && event.x <= rect.right &&
                            event.y >= rect.top && event.y <= rect.bottom
                    }
                    val selectedRect = if (selected in regions.indices)
                        toViewRect(regions[selected], content) else null
                    resizing = selectedRect != null && kotlin.math.hypot(
                        (event.x - selectedRect.right).toDouble(),
                        (event.y - selectedRect.bottom).toDouble()
                    ) <= 42.0
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val content = contentRect()
                    if (selected in regions.indices && content.width() > 0f && content.height() > 0f) {
                        val dx = (event.x - lastX) / content.width()
                        val dy = (event.y - lastY) / content.height()
                        val region = regions[selected]
                        if (resizing) {
                            region.right = (region.right + dx).coerceIn(region.left + 0.06f, 1f)
                            region.bottom = (region.bottom + dy).coerceIn(region.top + 0.06f, 1f)
                        } else {
                            val w = region.width()
                            val h = region.height()
                            val left = (region.left + dx).coerceIn(0f, 1f - w)
                            val top = (region.top + dy).coerceIn(0f, 1f - h)
                            region.set(left, top, left + w, top + h)
                        }
                        lastX = event.x
                        lastY = event.y
                        invalidate()
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    performClick()
                    return true
                }
            }
            return true
        }

        override fun performClick(): Boolean {
            super.performClick()
            return true
        }
    }
}
