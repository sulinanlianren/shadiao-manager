package com.shadiao.manager.repacker

import com.shadiao.manager.browser.RootShellHelper
import java.io.File

object BatchPackageInstaller {

    data class SingleResult(
        val target: String,
        val success: Boolean,
        val output: String
    )

    data class BatchResult(
        val total: Int,
        val succeeded: Int,
        val failed: Int,
        val details: List<SingleResult>
    )

    fun shellQuote(arg: String): String {
        return "'" + arg.replace("'", "'\"'\"'") + "'"
    }

    fun buildSilentInstallCommand(apkPath: String): String {
        return "pm install -r -d ${shellQuote(apkPath)} 2>&1"
    }

    fun buildSilentUninstallCommand(packageName: String, keepData: Boolean = false): String {
        val flag = if (keepData) "-k " else ""
        return "pm uninstall $flag${shellQuote(packageName)} 2>&1"
    }

    fun isPmSuccess(lines: List<String>?): Boolean {
        if (lines == null) return false
        return lines.any { it.trim().equals("Success", ignoreCase = true) }
    }

    fun installApkSilent(apkFile: File): SingleResult {
        if (!apkFile.isFile) {
            return SingleResult(apkFile.name, false, "APK 文件不存在: ${apkFile.absolutePath}")
        }
        val cmd = buildSilentInstallCommand(apkFile.absolutePath)
        val lines = RootShellHelper.runCommandLines(cmd, timeoutSec = 45)
            ?: return SingleResult(apkFile.name, false, "未获取到 Root / Shizuku 权限或执行超时")
        val ok = isPmSuccess(lines)
        val msg = lines.joinToString("\n").ifBlank { if (ok) "Success" else "未知错误" }
        return SingleResult(apkFile.name, ok, msg)
    }

    fun batchInstallApks(apkFiles: List<File>): BatchResult {
        val results = apkFiles.map { installApkSilent(it) }
        val okCount = results.count { it.success }
        return BatchResult(
            total = results.size,
            succeeded = okCount,
            failed = results.size - okCount,
            details = results
        )
    }

    fun uninstallPackageSilent(packageName: String, keepData: Boolean = false): SingleResult {
        if (packageName.isBlank()) {
            return SingleResult(packageName, false, "包名为空")
        }
        val cmd = buildSilentUninstallCommand(packageName, keepData)
        val lines = RootShellHelper.runCommandLines(cmd, timeoutSec = 25)
            ?: return SingleResult(packageName, false, "未获取到 Root / Shizuku 权限或执行超时")
        val ok = isPmSuccess(lines)
        val msg = lines.joinToString("\n").ifBlank { if (ok) "Success" else "未知错误" }
        return SingleResult(packageName, ok, msg)
    }

    fun batchUninstallPackages(packages: List<String>, keepData: Boolean = false): BatchResult {
        val results = packages.map { uninstallPackageSilent(it, keepData) }
        val okCount = results.count { it.success }
        return BatchResult(
            total = results.size,
            succeeded = okCount,
            failed = results.size - okCount,
            details = results
        )
    }
}
