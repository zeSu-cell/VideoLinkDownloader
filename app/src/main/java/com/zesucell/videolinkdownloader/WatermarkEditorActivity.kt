package com.zesucell.videolinkdownloader

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import android.widget.MediaController
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min

class WatermarkEditorActivity : Activity() {
    private lateinit var overlay: RegionOverlay
    private lateinit var video: VideoView
    private lateinit var info: TextView
    private var effect = "马赛克"
    private var strength = 55

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: run { finish(); return }
        buildEditor(uri)
    }

    private fun buildEditor(uri: Uri) {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(18, 22, 18, 18)
            setBackgroundColor(Color.rgb(10, 13, 28))
        }
        val title = TextView(this).apply {
            text = "AI 视频去水印"
            textSize = 24f
            setTextColor(Color.WHITE)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        root.addView(title)
        root.addView(TextView(this).apply {
            text = "本地编辑 · 手动选区"
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(0, 6, 0, 14)
        })

        val preview = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            )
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

        val controller = MediaController(this)
        controller.setAnchorView(preview)
        video.setMediaController(controller)
        video.setVideoURI(uri)
        video.setOnPreparedListener { player ->
            player.isLooping = false
            video.start()
            info.text = "视频已载入。拖动画面中的矩形可调整遮罩位置。"
        }

        info = TextView(this).apply {
            text = "正在载入视频…"
            textSize = 12f
            setTextColor(Color.LTGRAY)
            setPadding(0, 10, 0, 10)
        }
        root.addView(info)

        val tools = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tools.addView(toolButton("＋ 添加区域") {
            overlay.addRegion()
            info.text = "已添加遮罩区域。拖动矩形可调整位置。"
        }, weightParams())
        tools.addView(toolButton("删除选中") {
            if (overlay.removeSelected()) info.text = "已删除选中区域。"
            else info.text = "请先选中一个区域。"
        }, weightParams())
        root.addView(tools)

        val effects = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        effects.addView(toolButton("马赛克") {
            effect = "马赛克"
            overlay.invalidate()
            info.text = "已选择马赛克效果（强度 $strength）。"
        }, weightParams())
        effects.addView(toolButton("模糊") {
            effect = "模糊"
            overlay.invalidate()
            info.text = "已选择模糊效果（强度 $strength）。"
        }, weightParams())
        root.addView(effects)

        root.addView(TextView(this).apply {
            text = "遮挡不透明度："
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(0, 8, 0, 0)
        })
        root.addView(SeekBar(this).apply {
            max = 100
            progress = strength
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                    strength = value
                    info.text = "遮挡不透明度：$strength%"
                }
                override fun onStartTrackingTouch(bar: SeekBar?) {}
                override fun onStopTrackingTouch(bar: SeekBar?) {}
            })
        })

        root.addView(toolButton("导出处理后视频") {
            Toast.makeText(
                this,
                "编辑选区已可用；视频逐帧渲染与导出引擎仍在开发，当前不会生成假文件。",
                Toast.LENGTH_LONG
            ).show()
        }.apply { setBackgroundColor(Color.rgb(94, 76, 190)) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 50).apply {
                topMargin = 8
            })
        root.addView(toolButton("返回首页") { finish() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 46).apply {
                topMargin = 8
            })
        setContentView(root)
    }

    private fun weightParams() = LinearLayout.LayoutParams(0, 46, 1f).apply {
        marginEnd = 6
        topMargin = 6
    }

    private fun toolButton(label: String, action: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setTextColor(Color.WHITE)
        setOnClickListener { action() }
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
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
            regions.add(RectF(0.68f, 0.04f, 0.96f, 0.18f))
        }

        fun addRegion() {
            regions.add(RectF(0.35f, 0.38f, 0.65f, 0.58f))
            selected = regions.lastIndex
            invalidate()
        }

        fun snapshot(): List<RectF> = regions.map { RectF(it) }

        fun removeSelected(): Boolean {
            if (selected !in regions.indices) return false
            regions.removeAt(selected)
            selected = -1
            invalidate()
            return true
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            regions.forEachIndexed { index, normalized ->
                val rect = RectF(
                    normalized.left * width, normalized.top * height,
                    normalized.right * width, normalized.bottom * height
                )
                paint.style = Paint.Style.FILL
                paint.color = if (index == selected) 0x667F62FF else 0x5574D8FF
                canvas.drawRect(rect, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = if (index == selected) 4f else 2f
                paint.color = if (index == selected) Color.WHITE else 0xFF74D8FF.toInt()
                canvas.drawRect(rect, paint)
                paint.style = Paint.Style.FILL
                paint.textSize = 28f
                canvas.drawText("遮罩 ${index + 1}", rect.left + 8f, rect.top + 30f, paint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.x
                    lastY = event.y
                    selected = regions.indexOfLast {
                        event.x >= it.left * width && event.x <= it.right * width &&
                        event.y >= it.top * height && event.y <= it.bottom * height
                    }
                    invalidate()
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (selected in regions.indices && width > 0 && height > 0) {
                        val dx = (event.x - lastX) / width
                        val dy = (event.y - lastY) / height
                        val r = regions[selected]
                        val w = r.width()
                        val h = r.height()
                        val left = (r.left + dx).coerceIn(0f, 1f - w)
                        val top = (r.top + dy).coerceIn(0f, 1f - h)
                        r.set(left, top, left + w, top + h)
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
