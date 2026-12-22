package com.zesucell.videolinkdownloader

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object Diagnostics {
    private const val PREFS = "video_workstation_diagnostics"
    private const val KEY_EVENTS = "events"
    private const val MAX_EVENTS = 120
    private val lock = Any()

    fun record(context: Context, stage: String, message: String, detail: String? = null) {
        synchronized(lock) {
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val events = JSONArray(prefs.getString(KEY_EVENTS, "[]") ?: "[]")
                val item = JSONObject().apply {
                    put("time", System.currentTimeMillis())
                    put("stage", clean(stage, 80))
                    put("message", clean(message, 500))
                    if (!detail.isNullOrBlank()) put("detail", clean(detail, 2400))
                }
                val next = JSONArray()
                val start = (events.length() - MAX_EVENTS + 1).coerceAtLeast(0)
                for (i in start until events.length()) next.put(events.getJSONObject(i))
                next.put(item)
                prefs.edit().putString(KEY_EVENTS, next.toString()).apply()
            }
        }
    }

    fun recordDownloadManagerStateOnce(
        context: Context,
        taskId: Long,
        status: Int,
        reason: Int,
        message: String
    ) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val stateKey = "download_state_${taskId}_${status}_${reason}"
        synchronized(lock) {
            val reported = JSONArray(prefs.getString("reported_download_states", "[]") ?: "[]")
            for (i in 0 until reported.length()) {
                if (reported.optString(i) == stateKey) return
            }
            val next = JSONArray()
            val start = (reported.length() - 199).coerceAtLeast(0)
            for (i in start until reported.length()) next.put(reported.optString(i))
            next.put(stateKey)
            prefs.edit().putString("reported_download_states", next.toString()).apply()
        }
        record(context, "系统下载管理器", message, "任务ID=$taskId；原因码=$reason")
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(KEY_EVENTS)
            .remove("reported_download_states")
            .apply()
    }

    fun report(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val events = JSONArray(prefs.getString(KEY_EVENTS, "[]") ?: "[]")
        val date = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val output = StringBuilder()
        output.append("视频工作站 · 诊断报告\n")
        output.append("生成时间：").append(date.format(Date())).append('\n')
        output.append("应用包名：").append(context.packageName).append('\n')
        output.append("Android：").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")\n")
        output.append("设备：").append(clean(Build.MANUFACTURER + " " + Build.MODEL, 120)).append('\n')
        output.append("记录数量：").append(events.length()).append("\n\n")
        for (i in 0 until events.length()) {
            val item = events.optJSONObject(i) ?: continue
            output.append('[').append(date.format(Date(item.optLong("time")))).append("] ")
            output.append(item.optString("stage")).append(" · ").append(item.optString("message")).append('\n')
            val detail = item.optString("detail")
            if (detail.isNotBlank()) output.append("详情：").append(detail).append('\n')
            output.append('\n')
        }
        output.append("隐私说明：报告不会自动上传；分享前请检查内容。链接查询参数、Cookie 和认证信息会被过滤。")
        return output.toString()
    }

    fun share(activity: android.app.Activity) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "视频工作站诊断报告")
            putExtra(Intent.EXTRA_TEXT, report(activity))
        }
        activity.startActivity(Intent.createChooser(intent, "分享诊断报告"))
    }

    fun eventCount(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return runCatching { JSONArray(prefs.getString(KEY_EVENTS, "[]") ?: "[]").length() }.getOrDefault(0)
    }

    private fun clean(raw: String, limit: Int): String {
        var value = raw
            .replace(Regex("(?i)(cookie|authorization|token|password|passwd)\\s*[:=]\\s*[^\\s,;]+"), "$1=[已隐藏]")
            .replace(Regex("https?://[^\\s\\\"'<>]+")) { match ->
                runCatching {
                    val uri = Uri.parse(match.value)
                    (uri.host ?: "链接") + "/[链接参数已隐藏]"
                }.getOrDefault("[链接已隐藏]")
            }
        if (value.length > limit) value = value.take(limit) + "…"
        return value
    }
}
