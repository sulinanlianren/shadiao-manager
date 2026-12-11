package com.shadiao.manager.browser

import android.content.pm.PackageManager
import com.shadiao.manager.settings.AppRuntimeLogger
import com.shadiao.manager.settings.SortBy
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Elevated shell filesystem helper supporting both Root (`su`) and Shizuku (ADB shell)
 * for browsing `/`, `/data`, `/system`, `/Android/data`, etc.
 */
object RootShellHelper {

    @Volatile
    var rootEnabled: Boolean = true

    @Volatile
    private var cachedSuAvailable: Boolean? = null

    fun isSuGrantedCached(): Boolean = rootEnabled && cachedSuAvailable == true

    fun hasSuAccess(forceRefresh: Boolean = false): Boolean {
        if (!rootEnabled) return false
        if (!forceRefresh) {
            cachedSuAvailable?.let { return it }
        }
        val available = runCatching {
            val process = ProcessBuilder("su", "-c", "id")
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(3, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                false
            } else {
                val out = process.inputStream.bufferedReader().use { it.readText() }
                process.exitValue() == 0 && out.contains("uid=0")
            }
        }.getOrDefault(false)
        cachedSuAvailable = available
        AppRuntimeLogger.i("RootShell", "hasSuAccess(force=$forceRefresh) = $available")
        return available
    }

    fun isShizukuRunning(): Boolean {
        return runCatching { Shizuku.pingBinder() }.getOrDefault(false)
    }

    fun hasShizukuAccess(): Boolean {
        return runCatching {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun hasRootAccess(forceRefresh: Boolean = false): Boolean {
        return hasSuAccess(forceRefresh) || hasShizukuAccess()
    }

    private fun startShellProcess(command: String, redirectError: Boolean = false): Process? {
        if (hasSuAccess()) {
            return runCatching {
                ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(redirectError)
                    .start()
            }.onFailure {
                AppRuntimeLogger.e("RootShell", "su 启动失败: $command", it)
            }.getOrNull()
        }
        if (hasShizukuAccess()) {
            return runCatching {
                val method = Shizuku::class.java.getDeclaredMethod(
                    "newProcess",
                    Array<String>::class.java,
                    Array<String>::class.java,
                    String::class.java
                )
                method.isAccessible = true
                method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            }.onFailure {
                AppRuntimeLogger.e("RootShell", "Shizuku newProcess 失败: $command", it)
            }.getOrNull()
        }
        return null
    }

    fun runCommandLines(command: String, timeoutSec: Long = 6): List<String>? {
        return runShellLines(command, timeoutSec)
    }

    fun listDirectory(
        dirPath: String,
        showHidden: Boolean = true,
        sortBy: SortBy = SortBy.NAME,
        ascending: Boolean = true,
        filterQuery: String = ""
    ): PaneListing? {
        if (!hasRootAccess()) return null
        val normalized = if (dirPath == "/") "/" else dirPath.trimEnd('/')
        val escaped = shellQuote(normalized)
        val targetArg = if (normalized == "/") "/" else "$escaped/"
        val cmd = "ls -la $targetArg 2>/dev/null"
        val lines = runShellLines(cmd) ?: return null

        val q = filterQuery.trim().lowercase(Locale.getDefault())
        val dirs = mutableListOf<PaneItem>()
        val files = mutableListOf<PaneItem>()

        for (rawLine in lines) {
            val parsed = parseLsLine(normalized, rawLine) ?: continue
            if (parsed.name == "." || parsed.name == "..") continue
            if (!showHidden && parsed.name.startsWith(".")) continue
            if (q.isNotEmpty() && !parsed.name.lowercase(Locale.getDefault()).contains(q)) continue
            if (parsed.isDirectory) {
                dirs.add(parsed)
            } else {
                files.add(parsed)
            }
        }

        val comparator = buildItemComparator(sortBy, ascending)
        dirs.sortWith(comparator)
        files.sortWith(comparator)

        val items = mutableListOf<PaneItem>()
        if (normalized != "/") {
            val parent = File(normalized).parentFile?.absolutePath ?: "/"
            items.add(
                PaneItem(
                    name = "..",
                    path = parent,
                    isDirectory = true,
                    isParentLink = true
                )
            )
        }
        items.addAll(dirs)
        items.addAll(files)
        AppRuntimeLogger.i("RootShell", "listDirectory($normalized) -> dirs=${dirs.size}, files=${files.size} (su=${cachedSuAvailable == true}, shizuku=${hasShizukuAccess()})")
        return PaneListing(items = items, folderCount = dirs.size, fileCount = files.size)
    }

    fun isDirectory(path: String): Boolean {
        if (!hasRootAccess()) return false
        val out = runShellLines("test -d ${shellQuote(path)} && echo DIR") ?: return false
        return out.any { it.trim() == "DIR" }
    }

    fun readTextFile(path: String, maxBytes: Int = 512 * 1024): String? {
        if (!hasRootAccess()) return null
        return runCatching {
            val process = startShellProcess("head -c $maxBytes ${shellQuote(path)}", redirectError = false)
                ?: return@runCatching null
            val text = process.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            if (!process.waitFor(5, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@runCatching null
            }
            if (process.exitValue() == 0) text else null
        }.getOrNull()
    }

    fun copyToLocalFile(remotePath: String, destFile: File): Boolean {
        if (!hasRootAccess()) return false
        return runCatching {
            destFile.parentFile?.mkdirs()
            val process = startShellProcess("cat ${shellQuote(remotePath)}", redirectError = false)
                ?: return@runCatching false
            process.inputStream.use { input ->
                destFile.outputStream().use { output -> input.copyTo(output) }
            }
            if (!process.waitFor(15, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@runCatching false
            }
            process.exitValue() == 0 && destFile.exists()
        }.getOrDefault(false)
    }

    private fun runShellLines(command: String, timeoutSec: Long = 6): List<String>? {
        return runCatching {
            val process = startShellProcess(command, redirectError = false) ?: return@runCatching null
            val lines = BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                reader.readLines()
            }
            if (!process.waitFor(timeoutSec, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@runCatching null
            }
            if (process.exitValue() == 0 || lines.isNotEmpty()) lines else null
        }.getOrNull()
    }

    private fun parseLsLine(parentPath: String, line: String): PaneItem? {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("total ")) return null
        val typeChar = trimmed[0]
        if (typeChar !in charArrayOf('d', '-', 'l', 'c', 'b', 'p', 's')) return null

        val dateMatcher = Regex("""\b(\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}(?::\d{2})?)\s+(.+)$""").find(trimmed)
        val rawNamePart: String
        val timeMs: Long
        val sizeBytes: Long

        if (dateMatcher != null) {
            val dateStr = dateMatcher.groupValues[1]
            rawNamePart = dateMatcher.groupValues[2]
            timeMs = parseDateMs(dateStr)
            val prefixTokens = trimmed.substring(0, dateMatcher.range.first).trim().split(Regex("\\s+"))
            sizeBytes = prefixTokens.lastOrNull()?.toLongOrNull() ?: 0L
        } else {
            val tokens = trimmed.split(Regex("\\s+"), limit = 8)
            if (tokens.size < 8) return null
            sizeBytes = tokens[4].toLongOrNull() ?: 0L
            timeMs = 0L
            rawNamePart = tokens[7]
        }

        val cleanName = if (typeChar == 'l' && rawNamePart.contains(" -> ")) {
            rawNamePart.substringBefore(" -> ").trim()
        } else {
            rawNamePart.trim()
        }
        if (cleanName.isEmpty()) return null

        val fullPath = if (parentPath == "/") "/$cleanName" else "$parentPath/$cleanName"
        val isDir = typeChar == 'd' || (typeChar == 'l' && isDirectory(fullPath))
        return PaneItem(
            name = cleanName,
            path = fullPath,
            isDirectory = isDir,
            sizeBytes = if (isDir) 0L else sizeBytes,
            lastModifiedMs = timeMs,
            isApkFile = !isDir && cleanName.lowercase(Locale.getDefault()).endsWith(".apk")
        )
    }

    private fun parseDateMs(dateStr: String): Long {
        val pattern = if (dateStr.count { it == ':' } == 2) "yyyy-MM-dd HH:mm:ss" else "yyyy-MM-dd HH:mm"
        return runCatching {
            SimpleDateFormat(pattern, Locale.US).parse(dateStr)?.time ?: 0L
        }.getOrDefault(0L)
    }

    private fun buildItemComparator(sortBy: SortBy, ascending: Boolean): Comparator<PaneItem> {
        return Comparator { a, b ->
            val cmp = when (sortBy) {
                SortBy.NAME -> a.name.lowercase(Locale.getDefault())
                    .compareTo(b.name.lowercase(Locale.getDefault()))
                SortBy.TIME -> a.lastModifiedMs.compareTo(b.lastModifiedMs)
                SortBy.SIZE -> a.sizeBytes.compareTo(b.sizeBytes)
                SortBy.TYPE -> {
                    val extA = a.name.substringAfterLast('.', "").lowercase(Locale.getDefault())
                    val extB = b.name.substringAfterLast('.', "").lowercase(Locale.getDefault())
                    val c = extA.compareTo(extB)
                    if (c != 0) c else a.name.lowercase(Locale.getDefault())
                        .compareTo(b.name.lowercase(Locale.getDefault()))
                }
            }
            if (ascending) cmp else -cmp
        }
    }

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
