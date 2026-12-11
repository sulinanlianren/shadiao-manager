package com.shadiao.manager.settings

import android.content.Context
import android.os.Build
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CrashLogManager {

    private const val DIR_NAME = "crash_logs"
    private const val MAX_LOGS = 20

    @Volatile
    private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val appContext = context.applicationContext
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                recordCrash(appContext, thread, throwable)
            }
            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    fun getLogsDir(filesDir: File): File = File(filesDir, DIR_NAME).apply { mkdirs() }

    fun listLogs(filesDir: File): List<File> {
        val dir = getLogsDir(filesDir)
        return dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    fun clearLogs(filesDir: File) {
        listLogs(filesDir).forEach { it.delete() }
    }

    fun recordCrash(context: Context, thread: Thread, throwable: Throwable): File {
        val pkgInfo = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0)
        }.getOrNull()
        val versionName = pkgInfo?.versionName ?: "unknown"
        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo?.longVersionCode ?: 0L
        } else {
            @Suppress("DEPRECATION")
            (pkgInfo?.versionCode ?: 0).toLong()
        }
        return writeCrashFile(
            filesDir = context.filesDir,
            threadName = thread.name,
            throwable = throwable,
            versionName = versionName,
            versionCode = versionCode
        )
    }

    fun writeCrashFile(
        filesDir: File,
        threadName: String,
        throwable: Throwable,
        versionName: String,
        versionCode: Long,
        nowMs: Long = System.currentTimeMillis()
    ): File {
        val dir = getLogsDir(filesDir)
        val fileFmt = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
        val timeFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val tsFile = fileFmt.format(Date(nowMs))
        val tsDisplay = timeFmt.format(Date(nowMs))

        val md = buildMarkdownReport(
            threadName = threadName,
            throwable = throwable,
            versionName = versionName,
            versionCode = versionCode,
            timestampStr = tsDisplay
        )
        val outFile = File(dir, "crash_$tsFile.md")
        outFile.writeText(md, Charsets.UTF_8)
        pruneOldLogs(dir)
        return outFile
    }

    fun buildMarkdownReport(
        threadName: String,
        throwable: Throwable,
        versionName: String,
        versionCode: Long,
        timestampStr: String
    ): String {
        val stack = throwable.stackTraceToString()
        val device = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Unknown" }
        val os = "Android ${Build.VERSION.RELEASE ?: "?"} (API ${Build.VERSION.SDK_INT})"
        val abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "arm64-v8a"
        val exName = throwable::class.java.name
        val exMsg = throwable.message ?: "(no message)"

        return buildString {
            appendLine("# ShadiaoManager 崩溃日志报告")
            appendLine()
            appendLine("请直接分析以下 Android 崩溃堆栈并给出根因定位与 Kotlin 修复建议。")
            appendLine()
            appendLine("## 基本信息")
            appendLine("- **应用版本**：v$versionName (code $versionCode)")
            appendLine("- **发生时间**：$timestampStr")
            appendLine("- **设备型号**：$device")
            appendLine("- **系统版本**：$os")
            appendLine("- **CPU 架构**：$abi")
            appendLine("- **崩溃线程**：`$threadName`")
            appendLine("- **异常类型**：`$exName`")
            appendLine("- **异常信息**：`$exMsg`")
            appendLine()
            appendLine("## 完整堆栈 (Stack Trace)")
            appendLine("```text")
            appendLine(stack.trimEnd())
            appendLine("```")
        }
    }

    fun combineLogsAsMarkdown(files: List<File>): String {
        if (files.isEmpty()) return ""
        if (files.size == 1) return files.first().readText(Charsets.UTF_8)
        return files.joinToString("\n\n---\n\n") { file ->
            file.readText(Charsets.UTF_8).trim()
        }
    }

    fun exportMarkdownToPublicOrAppDir(
        context: Context,
        markdownContent: String,
        fileName: String = "ShadiaoManager_Crash_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())}.md"
    ): File {
        val dlDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (dlDir != null && (dlDir.exists() || dlDir.mkdirs()) && dlDir.canWrite()) {
            val target = File(dlDir, fileName)
            val ok = runCatching { target.writeText(markdownContent, Charsets.UTF_8) }.isSuccess
            if (ok) return target
        }
        val fallbackDir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        fallbackDir.mkdirs()
        val fallback = File(fallbackDir, fileName)
        fallback.writeText(markdownContent, Charsets.UTF_8)
        return fallback
    }

    private fun pruneOldLogs(dir: File) {
        val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".md") }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        if (files.size > MAX_LOGS) {
            files.drop(MAX_LOGS).forEach { it.delete() }
        }
    }
}
