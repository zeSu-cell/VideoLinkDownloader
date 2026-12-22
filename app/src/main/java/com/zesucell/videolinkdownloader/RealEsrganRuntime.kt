package com.zesucell.videolinkdownloader

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Optional local Real-ESRGAN/NCNN runtime.
 *
 * The model bundle is intentionally downloaded on demand rather than bundled in
 * the APK. This class processes one decoded image/frame; video frame extraction
 * and remuxing are handled by a separate pipeline.
 */
object RealEsrganRuntime {
    private const val BUNDLE_URL =
        "https://github.com/tumuyan/RealSR-NCNN-Android/releases/download/1.11.1/assets.zip"
    private const val BUNDLE_NAME = "realsr-assets-1.11.1.zip"

    data class InstallResult(val executable: File, val modelDirectory: File)

    interface InstallCallback {
        fun onProgress(percent: Int, downloadedBytes: Long, totalBytes: Long)
        fun onComplete(result: InstallResult)
        fun onError(message: String)
    }

    interface ProcessCallback {
        fun onComplete(output: File, backend: String)
        fun onError(message: String)
    }

    private val upscaleCancelled = AtomicBoolean(false)
    private val upscaleBusy = AtomicBoolean(false)
    private val installCancelled = AtomicBoolean(false)
    private val installBusy = AtomicBoolean(false)
    @Volatile private var activeProcess: Process? = null
    @Volatile private var activeInstallConnection: HttpURLConnection? = null

    fun cancelInstall() {
        installCancelled.set(true)
        activeInstallConnection?.disconnect()
    }

    private fun checkInstallNotCancelled() {
        if (installCancelled.get()) throw InterruptedException("已取消 AI 模型安装。")
    }

    fun isInstalled(context: Context): Boolean = findRuntime(context) != null

    fun beginUpscale() {
        upscaleCancelled.set(false)
    }

    fun cancelUpscale() {
        upscaleCancelled.set(true)
        activeProcess?.destroy()
        if (activeProcess?.isAlive == true) activeProcess?.destroyForcibly()
    }

    fun install(context: Context, callback: InstallCallback) {
        if (!installBusy.compareAndSet(false, true)) {
            callback.onError("AI 模型正在安装，请勿重复启动。")
            return
        }
        val app = context.applicationContext
        installCancelled.set(false)
        thread(name = "realesrgan-install") {
            val root = File(app.filesDir, "ai-realesrgan")
            val archive = File(root, BUNDLE_NAME)
            val staging = File(root, "staging")
            var temporary: File? = null
            try {
                checkInstallNotCancelled()
                if (!root.exists() && !root.mkdirs()) {
                    throw IllegalStateException("无法创建 AI 模型目录")
                }
                if (!archive.exists() || archive.length() == 0L) {
                    val connection = (URL(BUNDLE_URL).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20_000
                        readTimeout = 60_000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "VideoLinkDownloader/1.0")
                    }
                    activeInstallConnection = connection
                    try {
                        checkInstallNotCancelled()
                        connection.connect()
                        if (connection.responseCode !in 200..299) {
                            throw IllegalStateException("模型下载失败：HTTP ${connection.responseCode}")
                        }
                        val total = connection.contentLengthLong
                        val tempFile = File(root, "$BUNDLE_NAME.part")
                        temporary = tempFile
                        BufferedInputStream(connection.inputStream).use { input ->
                            FileOutputStream(tempFile).use { output ->
                                val buffer = ByteArray(64 * 1024)
                                var count: Int
                                var downloaded = 0L
                                var lastPercent = -1
                                while (input.read(buffer).also { count = it } >= 0) {
                                    checkInstallNotCancelled()
                                    if (count == 0) continue
                                    output.write(buffer, 0, count)
                                    downloaded += count
                                    val percent = if (total > 0) {
                                        ((downloaded * 100) / total).toInt().coerceIn(0, 100)
                                    } else -1
                                    if (percent != lastPercent) {
                                        lastPercent = percent
                                        callback.onProgress(percent, downloaded, total)
                                    }
                                }
                                output.fd.sync()
                            }
                        }
                        checkInstallNotCancelled()
                        if (tempFile.length() < 1024 * 1024) {
                            tempFile.delete()
                            throw IllegalStateException("下载文件异常，模型包不完整")
                        }
                        if (!tempFile.renameTo(archive)) {
                            tempFile.copyTo(archive, overwrite = true)
                            tempFile.delete()
                        }
                        temporary = null
                    } finally {
                        connection.disconnect()
                        if (activeInstallConnection === connection) activeInstallConnection = null
                    }
                }

                staging.deleteRecursively()
                if (!staging.mkdirs()) throw IllegalStateException("无法创建模型解压目录")
                checkInstallNotCancelled()
                ZipInputStream(BufferedInputStream(archive.inputStream())).use { zip ->
                    val buffer = ByteArray(64 * 1024)
                    var extractedBytes = 0L
                    val maxExtractedBytes = 1024L * 1024L * 1024L
                    while (true) {
                        checkInstallNotCancelled()
                        val entry = zip.nextEntry ?: break
                        val output = File(staging, entry.name).canonicalFile
                        val base = staging.canonicalFile
                        if (output != base && !output.path.startsWith(base.path + File.separator)) {
                            throw SecurityException("模型包包含非法路径")
                        }
                        if (entry.isDirectory) {
                            if (!output.exists() && !output.mkdirs()) {
                                throw IllegalStateException("无法创建模型目录")
                            }
                        } else {
                            output.parentFile?.let { if (!it.exists() && !it.mkdirs()) {
                                throw IllegalStateException("无法创建模型文件目录")
                            } }
                            FileOutputStream(output).use { stream ->
                                var count: Int
                                while (zip.read(buffer).also { count = it } > 0) {
                                    checkInstallNotCancelled()
                                    extractedBytes += count
                                    if (extractedBytes > maxExtractedBytes) {
                                        throw IllegalStateException("AI 模型压缩包解压体积超过 1GB，已停止安装。")
                                    }
                                    stream.write(buffer, 0, count)
                                }
                            }
                        }
                        zip.closeEntry()
                    }
                }

                checkInstallNotCancelled()
                val executable = staging.walkTopDown().firstOrNull {
                    it.isFile && it.name == "realsr-ncnn"
                } ?: throw IllegalStateException("模型包中没有找到 realsr-ncnn 运行程序")
                if (!isArm64Elf(executable)) {
                    throw IllegalStateException("当前安装包仅支持 ARM64，下载的 Real-ESRGAN 执行文件不是 ARM64。")
                }
                val model = staging.walkTopDown().firstOrNull {
                    it.isDirectory && it.name.startsWith("models-") &&
                        File(it, "x4.param").exists() && File(it, "x4.bin").exists()
                } ?: staging.walkTopDown().firstOrNull { directory ->
                    if (!directory.isDirectory || !directory.name.startsWith("models-")) {
                        false
                    } else {
                        val files = directory.listFiles().orEmpty().map { it.name }.toSet()
                        val paramStems = files.filter { it.endsWith(".param") }.map { it.removeSuffix(".param") }.toSet()
                        val weightStems = files.filter { it.endsWith(".bin") }.map { it.removeSuffix(".bin") }.toSet()
                        paramStems.intersect(weightStems).isNotEmpty()
                    }
                } ?: throw IllegalStateException("模型包中没有找到成对的 .param / .bin Real-ESRGAN 模型文件")

                checkInstallNotCancelled()
                executable.setExecutable(true, true)
                val executableRelativePath = executable.relativeTo(staging).path
                val modelRelativePath = model.relativeTo(staging).path
                val finalRoot = File(root, "runtime")
                val backupRoot = File(root, "runtime.previous")
                if (backupRoot.exists()) {
                    val currentExe = finalRoot.walkTopDown().firstOrNull {
                        it.isFile && it.name == "realsr-ncnn" && isArm64Elf(it)
                    }
                    val currentModelValid = finalRoot.walkTopDown().any { directory ->
                        if (!directory.isDirectory || !directory.name.startsWith("models-")) false
                        else {
                            val names = directory.listFiles().orEmpty().map { it.name }.toSet()
                            names.any { it.endsWith(".param") &&
                                it.removeSuffix(".param") + ".bin" in names }
                        }
                    }
                    val currentRuntimeValid = currentExe != null && currentModelValid
                    if (!currentRuntimeValid) {
                        finalRoot.deleteRecursively()
                        if (!backupRoot.renameTo(finalRoot)) {
                            throw IllegalStateException("发现旧模型备份但无法恢复，已停止安装以保护数据。")
                        }
                    } else {
                        backupRoot.deleteRecursively()
                    }
                }

                // Keep the previous working engine until the new bundle is fully
                // installed and validated. The swap is deliberately not cancellable:
                // cancellation is honored before this short commit section starts.
                checkInstallNotCancelled()
                var previousMoved = false
                try {
                    if (finalRoot.exists()) {
                        if (!finalRoot.renameTo(backupRoot)) {
                            throw IllegalStateException("无法备份现有 AI 模型，已保留原安装。")
                        }
                        previousMoved = true
                    }
                    if (!staging.renameTo(finalRoot)) {
                        staging.copyRecursively(finalRoot, overwrite = true)
                        staging.deleteRecursively()
                    }

                    val installedExe = File(finalRoot, executableRelativePath)
                    val installedModel = File(finalRoot, modelRelativePath)
                    installedExe.setExecutable(true, true)
                    val hasParam = installedModel.listFiles().orEmpty().any { it.extension == "param" }
                    val hasWeights = installedModel.listFiles().orEmpty().any { it.extension == "bin" }
                    if (!installedExe.isFile || !isArm64Elf(installedExe) || !hasParam || !hasWeights) {
                        throw IllegalStateException("新 AI 模型安装校验失败，正在恢复旧版本。")
                    }
                    backupRoot.deleteRecursively()
                    archive.delete()
                    callback.onComplete(InstallResult(installedExe, installedModel))
                } catch (swapError: Exception) {
                    finalRoot.deleteRecursively()
                    if (previousMoved && backupRoot.exists() && !backupRoot.renameTo(finalRoot)) {
                        throw IllegalStateException("新模型安装失败，旧模型恢复失败；备份目录：" + backupRoot.name, swapError)
                    }
                    throw swapError
                }
            } catch (error: Exception) {
                temporary?.delete()
                File(root, "$BUNDLE_NAME.part").delete()
                staging.deleteRecursively()
                // Never remove runtime here: it may be the last known-good install.
                callback.onError(if (installCancelled.get()) "已取消 AI 模型安装。" else error.message ?: "安装 AI 模型失败")
            } finally {
                activeInstallConnection?.disconnect()
                activeInstallConnection = null
                installBusy.set(false)
            }
        }
    }

    fun upscaleFrame(
        context: Context,
        input: File,
        output: File,
        scale: Int = 4,
        callback: ProcessCallback
    ) {
        if (!upscaleBusy.compareAndSet(false, true)) {
            callback.onError("已有 Real-ESRGAN 超分任务正在运行，请稍后再试。")
            return
        }
        thread(name = "realesrgan-frame") {
            try {
                require(input.isFile && input.length() > 0L) { "找不到有效的待处理图片帧" }
                require(input.canonicalFile != output.canonicalFile) { "输入图片和输出路径不能相同" }
                verifyInputImage(input)
                val runtime = findRuntime(context) ?: throw IllegalStateException("请先下载并安装 AI 模型")
                output.parentFile?.let { if (!it.exists() && !it.mkdirs()) {
                    throw IllegalStateException("无法创建输出目录")
                } }
                val common = listOf(
                    runtime.executable.absolutePath,
                    "-i", input.absolutePath,
                    "-o", output.absolutePath,
                    "-s", scale.coerceIn(2, 4).toString(),
                    "-t", "128",
                    "-m", runtime.modelDirectory.absolutePath
                )
                val gpu = runCatching {
                    check(!upscaleCancelled.get()) { "已取消 AI 超分处理。" }
                    output.delete()
                    runProcess(common + listOf("-g", "0"))
                    verifyOutputImage(output, "Vulkan")
                }
                if (upscaleCancelled.get()) throw InterruptedException("已取消 AI 超分处理。")
                val backend = if (gpu.isSuccess) "Vulkan GPU" else {
                    output.delete()
                    check(!upscaleCancelled.get()) { "已取消 AI 超分处理。" }
                    runProcess(common + listOf("-g", "-1"))
                    verifyOutputImage(output, "CPU")
                    "CPU fallback"
                }
                callback.onComplete(output, backend)
            } catch (error: Exception) {
                output.delete()
                callback.onError(if (upscaleCancelled.get()) "已取消 AI 超分处理。" else error.message ?: "AI 超分处理失败")
            } finally {
                activeProcess = null
                upscaleBusy.set(false)
            }
        }
    }

    private fun verifyInputImage(file: File) {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            throw IllegalArgumentException("待处理文件不是有效图片，无法执行 AI 超分")
        }
        val pixels = options.outWidth.toLong() * options.outHeight.toLong()
        if (pixels > 40_000_000L) {
            throw IllegalArgumentException("输入画面超过 4000 万像素，暂不支持直接超分，请先降低分辨率")
        }
    }

    private fun verifyOutputImage(file: File, backend: String) {
        if (!file.isFile || file.length() <= 0L) {
            throw IllegalStateException("$backend 模式没有生成有效结果")
        }
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) {
            throw IllegalStateException("$backend 模式生成的图片无法识别")
        }
        val pixels = options.outWidth.toLong() * options.outHeight.toLong()
        if (pixels > 100_000_000L) {
            throw IllegalStateException("AI 超分结果分辨率过高，已阻止加载以避免内存不足")
        }
    }

    private data class RuntimeFiles(val executable: File, val modelDirectory: File)

    private fun findRuntime(context: Context): RuntimeFiles? {
        val root = File(context.applicationContext.filesDir, "ai-realesrgan/runtime")
        if (!root.isDirectory) return null
        val executable = root.walkTopDown().firstOrNull {
            it.isFile && it.name == "realsr-ncnn" && it.canExecute() && isArm64Elf(it)
        } ?: return null
        val model = root.walkTopDown().firstOrNull { directory ->
            if (!directory.isDirectory || !directory.name.startsWith("models-")) {
                false
            } else {
                val files = directory.listFiles().orEmpty().map { it.name }.toSet()
                val paramStems = files.filter { it.endsWith(".param") }.map { it.removeSuffix(".param") }.toSet()
                val weightStems = files.filter { it.endsWith(".bin") }.map { it.removeSuffix(".bin") }.toSet()
                paramStems.intersect(weightStems).isNotEmpty()
            }
        } ?: return null
        return RuntimeFiles(executable, model)
    }

    private fun isArm64Elf(file: File): Boolean {
        return runCatching {
            file.inputStream().use { input ->
                val header = ByteArray(20)
                var offset = 0
                while (offset < header.size) {
                    val count = input.read(header, offset, header.size - offset)
                    if (count < 0) return@use false
                    offset += count
                }
                header[0] == 0x7f.toByte() &&
                    header[1] == 'E'.code.toByte() &&
                    header[2] == 'L'.code.toByte() &&
                    header[3] == 'F'.code.toByte() &&
                    header[4] == 2.toByte() &&
                    header[5] == 1.toByte() &&
                    (header[18].toInt() and 0xff) == 183
            }
        }.getOrDefault(false)
    }

    private fun runProcess(arguments: List<String>) {
        check(!upscaleCancelled.get()) { "已取消 AI 超分处理。" }
        val executableDirectory = File(arguments.first()).parentFile
            ?: throw IllegalStateException("AI 引擎运行目录无效")
        val process = ProcessBuilder(arguments)
            .directory(executableDirectory)
            .redirectErrorStream(true)
            .apply {
                val previous = environment()["LD_LIBRARY_PATH"].orEmpty()
                environment()["LD_LIBRARY_PATH"] = if (previous.isBlank()) {
                    executableDirectory.absolutePath
                } else {
                    executableDirectory.absolutePath + File.pathSeparator + previous
                }
            }
            .start()
        activeProcess = process
        // Close the race where cancellation arrives after the pre-start check
        // but before this newly created process is registered as active.
        if (upscaleCancelled.get()) {
            process.destroyForcibly()
            if (activeProcess === process) activeProcess = null
            throw InterruptedException("已取消 AI 超分处理。")
        }
        val reader = java.util.concurrent.Executors.newSingleThreadExecutor()
        try {
            val outputFuture = reader.submit<String> {
                process.inputStream.bufferedReader().use { it.readText() }
            }
            if (!process.waitFor(20, java.util.concurrent.TimeUnit.MINUTES)) {
                process.destroyForcibly()
                throw IllegalStateException("AI 超分运行超时，已停止本次处理")
            }
            val output = runCatching {
                outputFuture.get(10, java.util.concurrent.TimeUnit.SECONDS)
            }.getOrDefault("")
            val exitCode = process.exitValue()
            if (exitCode != 0) throw IllegalStateException(
                output.takeLast(1200).ifBlank { "Real-ESRGAN 运行失败（退出码 $exitCode）" }
            )
        } finally {
            reader.shutdownNow()
            if (process.isAlive) process.destroyForcibly()
            if (activeProcess === process) activeProcess = null
        }
    }
}
