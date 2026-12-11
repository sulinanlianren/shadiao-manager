package com.shadiao.manager.settings

import android.content.Intent
import java.io.File
import androidx.core.content.FileProvider
import android.widget.ScrollView
import android.graphics.Typeface
import android.content.Context
import android.content.ClipboardManager
import android.content.ClipData
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.widget.SwitchCompat
import android.content.pm.PackageManager
import androidx.lifecycle.lifecycleScope
import com.shadiao.manager.R
import com.shadiao.manager.browser.RootShellHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

class SettingsActivity : AppCompatActivity() {

    private lateinit var settings: AppSettings
    private lateinit var container: LinearLayout

    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == 3002) {
            runOnUiThread {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    Toast.makeText(this, "已获取 Shizuku 授权", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "Shizuku 授权被拒绝", Toast.LENGTH_SHORT).show()
                }
                buildSettingsList()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        window.statusBarColor = Color.parseColor("#262626")

        settings = AppSettings(this)
        RootShellHelper.rootEnabled = settings.allowRootShell
        container = findViewById(R.id.settingsContainer)
        findViewById<TextView>(R.id.btnSettingsBack).setOnClickListener { finish() }
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuListener) }

        buildSettingsList()
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuListener) }
        super.onDestroy()
    }

    private fun buildSettingsList() {
        container.removeAllViews()
        val isDark = ThemeHelper.isDarkMode(this)
        (container.parent as? android.view.View)?.setBackgroundColor(Color.parseColor(if (isDark) "#121418" else "#F5F5F5"))
        container.setBackgroundColor(Color.parseColor(if (isDark) "#121418" else "#F5F5F5"))

        // 启动
        addCategoryHeader("启动")
        addOptionItem(
            title = "启动路径 - 左窗口",
            subtitle = settings.leftHomePath.ifEmpty { "默认 (/storage/emulated/0)" }
        ) {
            pickHomePathDialog(isLeft = true)
        }
        addOptionItem(
            title = "启动路径 - 右窗口",
            subtitle = settings.rightHomePath.ifEmpty { "默认 (/storage/emulated/0)" }
        ) {
            pickHomePathDialog(isLeft = false)
        }
        addOptionItem(
            title = "所有文件访问权限",
            subtitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()) {
                "已授权"
            } else {
                "点击检查或前往系统设置授权"
            }
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:$packageName")
                        )
                    )
                }.onFailure {
                    startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                }
            } else {
                Toast.makeText(this, "当前系统版本无需单独开启此项", Toast.LENGTH_SHORT).show()
            }
        }

        // 超级用户与权限
        addCategoryHeader("超级用户与权限")
        val suSubtitle = when {
            !settings.allowRootShell -> "已关闭（打开开关后可使用 Root 权限访问系统目录）"
            RootShellHelper.isSuGrantedCached() -> "已获取 Root 权限 (uid=0)"
            else -> "已开启（如未弹窗请点击下方“申请 / 检测 Root 权限”）"
        }
        addSwitchItem(
            title = "获取 Root 权限",
            subtitle = suSubtitle,
            checked = settings.allowRootShell
        ) { enabled ->
            settings.allowRootShell = enabled
            RootShellHelper.rootEnabled = enabled
            if (enabled) {
                Toast.makeText(this, "正在申请 Root 权限...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { RootShellHelper.hasSuAccess(forceRefresh = true) }
                    Toast.makeText(
                        this@SettingsActivity,
                        if (ok) "已获取 Root 权限 (uid=0)" else "未获取到 Root 权限（请检查 Magisk / KernelSU 授权）",
                        Toast.LENGTH_SHORT
                    ).show()
                    buildSettingsList()
                }
            } else {
                buildSettingsList()
            }
        }
        addOptionItem(
            title = "申请 / 检测 Root 权限",
            subtitle = if (RootShellHelper.isSuGrantedCached()) {
                "当前状态：已授权 (uid=0)，点击可重新检测"
            } else {
                "点击主动弹出超级用户授权请求（su）"
            }
        ) {
            settings.allowRootShell = true
            RootShellHelper.rootEnabled = true
            Toast.makeText(this, "正在请求 Root 授权...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) { RootShellHelper.hasSuAccess(forceRefresh = true) }
                Toast.makeText(
                    this@SettingsActivity,
                    if (ok) "Root 授权成功 (uid=0)" else "未获取到 Root 权限，请确认设备已 Root 并允许授权",
                    Toast.LENGTH_LONG
                ).show()
                buildSettingsList()
            }
        }
        val shizukuRunning = RootShellHelper.isShizukuRunning()
        val shizukuGranted = RootShellHelper.hasShizukuAccess()
        addOptionItem(
            title = "Shizuku 授权",
            subtitle = when {
                shizukuGranted -> "当前状态：已授权（免 Root 可访问 Android/data 等目录）"
                shizukuRunning -> "当前状态：Shizuku 服务运行中，点击立即申请授权"
                else -> "当前状态：Shizuku 服务未启动（点击了解或前往启动）"
            }
        ) {
            when {
                RootShellHelper.hasShizukuAccess() -> {
                    Toast.makeText(this, "Shizuku 已处于授权状态", Toast.LENGTH_SHORT).show()
                    buildSettingsList()
                }
                RootShellHelper.isShizukuRunning() -> {
                    runCatching { Shizuku.requestPermission(3002) }.onFailure {
                        Toast.makeText(this, "请求 Shizuku 授权失败：${it.message}", Toast.LENGTH_SHORT).show()
                    }
                }
                else -> {
                    val launchIntent = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                    if (launchIntent != null) {
                        AlertDialog.Builder(this)
                            .setTitle("Shizuku 服务未启动")
                            .setMessage("请先打开 Shizuku 并通过无线调试或电脑 ADB 启动服务，然后再回来点击授权。")
                            .setPositiveButton("打开 Shizuku") { _, _ -> startActivity(launchIntent) }
                            .setNegativeButton("取消", null)
                            .show()
                    } else {
                        AlertDialog.Builder(this)
                            .setTitle("未检测到 Shizuku")
                            .setMessage("手机尚未安装或启动 Shizuku。若设备未 Root，可安装并启动 Shizuku 后再来此授权。")
                            .setPositiveButton("知道了", null)
                            .show()
                    }
                }
            }
        }

        // 安全与防误删
        addCategoryHeader("安全与防误删")
        val pinSet = settings.appLockPin.isNotEmpty()
        addOptionItem(
            title = "应用锁 (PIN 密码)",
            subtitle = if (pinSet) "已启用（4~8 位数字密码保护，点击修改或清除）" else "未设置（点击设置启动密码锁）"
        ) {
            showAppLockPinDialog()
        }
        addSwitchItem(
            title = "防误删保护",
            subtitle = "开启后拦截删除系统根目录及已设为“防误删保护”的文件/文件夹",
            checked = settings.deleteProtectionEnabled
        ) { enabled ->
            settings.deleteProtectionEnabled = enabled
            buildSettingsList()
        }
        val protectedCount = settings.getProtectedPaths().size
        addOptionItem(
            title = "受保护文件与目录管理",
            subtitle = if (protectedCount == 0) "暂无自定义受保护项（在文件列表长按文件即可设为防误删）" else "当前已保护 $protectedCount 项（点击查看或移除）"
        ) {
            showProtectedPathsDialog()
        }

        // 外观
        addCategoryHeader("外观")
        addOptionItem(
            title = "主题颜色",
            subtitle = when (settings.themeMode) {
                "light" -> "浅色主题"
                "dark" -> "深色主题"
                else -> "跟随系统"
            }
        ) {
            val labels = arrayOf("跟随系统", "浅色主题", "深色主题")
            val values = arrayOf("follow_system", "light", "dark")
            AlertDialog.Builder(this)
                .setTitle("主题颜色")
                .setItems(labels) { _, which ->
                    settings.themeMode = values[which]
                    ThemeHelper.applyNightMode(values[which])
                    Toast.makeText(this, "已切换为${labels[which]}", Toast.LENGTH_SHORT).show()
                    recreate()
                }
                .show()
        }
        addOptionItem(
            title = "文件列表大小",
            subtitle = when (settings.listDensity) {
                ListDensity.SMALL -> "小"
                ListDensity.MEDIUM -> "中"
                ListDensity.LARGE -> "大"
            }
        ) {
            val labels = arrayOf("小", "中", "大")
            val values = arrayOf(ListDensity.SMALL, ListDensity.MEDIUM, ListDensity.LARGE)
            AlertDialog.Builder(this)
                .setTitle("文件列表大小")
                .setItems(labels) { _, which ->
                    settings.listDensity = values[which]
                    buildSettingsList()
                }
                .show()
        }
        addOptionItem(
            title = "文件名最大行数",
            subtitle = "${settings.maxNameLines}"
        ) {
            val labels = arrayOf("1 行", "2 行", "3 行")
            AlertDialog.Builder(this)
                .setTitle("文件名最大行数")
                .setItems(labels) { _, which ->
                    settings.maxNameLines = which + 1
                    buildSettingsList()
                }
                .show()
        }
        addOptionItem(
            title = "时间日期格式",
            subtitle = settings.datePattern
        ) {
            val patterns = arrayOf("yy-MM-dd HH:mm", "yyyy-MM-dd HH:mm:ss", "MM-dd HH:mm")
            AlertDialog.Builder(this)
                .setTitle("时间日期格式")
                .setItems(patterns) { _, which ->
                    settings.datePattern = patterns[which]
                    buildSettingsList()
                }
                .show()
        }
        addSwitchItem(
            title = "显示隐藏文件",
            subtitle = "显示以 . 开头的隐藏文件与目录",
            checked = settings.showHiddenFiles
        ) { checked ->
            settings.showHiddenFiles = checked
        }

        // 常规
        addCategoryHeader("常规")
        addSwitchItem(
            title = "生成备份文件",
            subtitle = "修改并重打包 APK 前自动备份原包",
            checked = settings.autoBackupOnModify
        ) { checked ->
            settings.autoBackupOnModify = checked
        }
        addSwitchItem(
            title = "保留文件时间",
            subtitle = "在复制文件时保留原文件的修改时间",
            checked = settings.preserveFileTimestamp
        ) { checked ->
            settings.preserveFileTimestamp = checked
        }

        // 回收站
        addCategoryHeader("回收站")
        addSwitchItem(
            title = "启用回收站功能",
            subtitle = "删除本地文件时先移入回收站，可在侧边栏恢复",
            checked = settings.enableRecycleBin
        ) { checked ->
            settings.enableRecycleBin = checked
        }

        // APK 与安装
        addCategoryHeader("安装与 APK")
        addSwitchItem(
            title = "APK 安装验证",
            subtitle = "安装 APK 前显示包名、版本号与签名方案",
            checked = settings.verifyApkBeforeInstall
        ) { checked ->
            settings.verifyApkBeforeInstall = checked
        }
        addSwitchItem(
            title = "安装 APK 前二次确认",
            subtitle = "调用系统安装器前弹窗确认",
            checked = settings.confirmBeforeInstall
        ) { checked ->
            settings.confirmBeforeInstall = checked
        }

        // 用户数据备份与恢复（设置、书签、编辑器快捷键）
        addCategoryHeader("用户数据备份与恢复")
        addOptionItem(
            title = "导出配置与快捷键备份 (.json)",
            subtitle = "备份所有偏好设置、书签、搜索记录与编辑器快捷键到 Download 目录"
        ) {
            exportUserBackupJson()
        }
        addOptionItem(
            title = "从本地备份恢复 (.json)",
            subtitle = "从 Download 目录选择已导出的备份文件一键还原"
        ) {
            importUserBackupJson()
        }

        // 运行日志（调试诊断）
        addCategoryHeader("运行日志（调试诊断）")
        val runtimeCount = AppRuntimeLogger.getLineCount(this)
        addOptionItem(
            title = "查看与复制运行日志",
            subtitle = "已记录 $runtimeCount 条运行日志 · 点击查看并一键复制给 AI 排查"
        ) {
            showRuntimeLogsDialog()
        }
        addOptionItem(
            title = "清空运行日志",
            subtitle = "清除本地保存的运行诊断日志"
        ) {
            AppRuntimeLogger.clear(this)
            Toast.makeText(this, "已清空运行日志", Toast.LENGTH_SHORT).show()
            buildSettingsList()
        }

        // 崩溃日志（AI 分析）
        addCategoryHeader("崩溃日志（AI 分析）")
        val crashLogs = CrashLogManager.listLogs(filesDir)
        addOptionItem(
            title = "查看与复制崩溃日志 (MD)",
            subtitle = if (crashLogs.isEmpty()) {
                "暂无崩溃记录（发生未捕获异常时将自动保存 .md 报告）"
            } else {
                "共 ${crashLogs.size} 条记录 · 最新: ${crashLogs.first().name}"
            }
        ) {
            showCrashLogsPickerDialog()
        }
        addOptionItem(
            title = "导出崩溃日志为 .md 文件",
            subtitle = "一键导出 Markdown 报告到 Download 目录，可直接丢给 AI 分析"
        ) {
            exportAllCrashLogsAsMd()
        }
        addOptionItem(
            title = "清空崩溃日志",
            subtitle = "删除本地已保存的崩溃报告"
        ) {
            val current = CrashLogManager.listLogs(filesDir)
            if (current.isEmpty()) {
                Toast.makeText(this, "当前没有崩溃日志", Toast.LENGTH_SHORT).show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle("清空崩溃日志")
                    .setMessage("确定删除全部 ${current.size} 条崩溃日志？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("清空") { _, _ ->
                        CrashLogManager.clearLogs(filesDir)
                        Toast.makeText(this, "已清空崩溃日志", Toast.LENGTH_SHORT).show()
                        buildSettingsList()
                    }
                    .show()
            }
        }

        // 其它
        addCategoryHeader("其它")
        addOptionItem(
            title = "默认打开方式管理",
            subtitle = "查看或清除长按设置的各文件类型默认打开应用"
        ) {
            com.shadiao.manager.ui.MtDialogs.showDefaultOpenManagerDialog(this)
        }
        addOptionItem(
            title = "使用帮助与详细教程",
            subtitle = "图文级功能说明，教你一步步使用双栏、Shizuku、内置解析器与逆向工具"
        ) {
            startActivity(Intent(this, UserGuideActivity::class.java))
        }
        addOptionItem(
            title = "关于 SD管理器",
            subtitle = "整体技术框架与 GitHub 免费开源计划"
        ) {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        addOptionItem(
            title = "特别鸣谢",
            subtitle = "为SD管理器提供底层支撑的开源项目"
        ) {
            startActivity(Intent(this, CreditsActivity::class.java))
        }
        val verName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrDefault("3.6.0")
        addOptionItem(
            title = "版本信息",
            subtitle = "SD管理器 v$verName (arm64-v8a · 免费开源)"
        ) {
            startActivity(Intent(this, AboutActivity::class.java))
        }
    }


    private fun exportUserBackupJson() {
        runCatching {
            val json = settings.exportAllToJson(this)
            val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                ?: filesDir
            if (!dl.exists()) dl.mkdirs()
            val out = File(dl, "SD管理器_backup_${System.currentTimeMillis() / 1000}.json")
            out.writeText(json, Charsets.UTF_8)
            AlertDialog.Builder(this)
                .setTitle("备份导出成功")
                .setMessage("已保存：\n${out.absolutePath}")
                .setPositiveButton("确定", null)
                .show()
        }.onFailure {
            Toast.makeText(this, "导出失败：${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun importUserBackupJson() {
        val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
        val files = dl.listFiles { f ->
            f.isFile && f.name.startsWith("SD管理器_backup_") && f.name.endsWith(".json", true)
        }?.sortedByDescending { it.lastModified() }.orEmpty()
        if (files.isEmpty()) {
            Toast.makeText(this, "Download 目录下未找到 SD管理器_backup_*.json", Toast.LENGTH_LONG).show()
            return
        }
        val names = files.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择备份文件恢复")
            .setItems(names) { _, which ->
                runCatching {
                    val count = settings.importAllFromJson(this, files[which].readText(Charsets.UTF_8))
                    Toast.makeText(this, "已恢复 $count 项配置与数据", Toast.LENGTH_SHORT).show()
                    buildSettingsList()
                }.onFailure {
                    Toast.makeText(this, "恢复失败：${it.message}", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showRuntimeLogsDialog() {
        val logText = AppRuntimeLogger.getAllLogs(this)
        val d = resources.displayMetrics.density
        val tv = TextView(this).apply {
            text = logText
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#212121"))
            setTextIsSelectable(true)
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
        }
        val scroll = ScrollView(this).apply {
            addView(tv)
            post { fullScroll(ScrollView.FOCUS_DOWN) }
        }
        AlertDialog.Builder(this)
            .setTitle("运行日志 (${AppRuntimeLogger.getLineCount(this)} 条)")
            .setView(scroll)
            .setPositiveButton("复制全部日志") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("runtime_logs", logText))
                Toast.makeText(this, "已复制全部运行日志，可直接粘贴给 AI 排查", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("清空日志") { _, _ ->
                AppRuntimeLogger.clear(this)
                Toast.makeText(this, "已清空运行日志", Toast.LENGTH_SHORT).show()
                buildSettingsList()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showCrashLogsPickerDialog() {
        val logs = CrashLogManager.listLogs(filesDir)
        if (logs.isEmpty()) {
            Toast.makeText(this, "暂无崩溃日志记录", Toast.LENGTH_SHORT).show()
            return
        }
        if (logs.size == 1) {
            showSingleCrashMarkdownDialog(logs.first())
            return
        }
        val labels = logs.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择崩溃日志 (${logs.size})")
            .setItems(labels) { _, which ->
                showSingleCrashMarkdownDialog(logs[which])
            }
            .setNegativeButton("关闭", null)
            .setPositiveButton("查看全部汇总") { _, _ ->
                val md = CrashLogManager.combineLogsAsMarkdown(logs)
                showMarkdownPreviewDialog("全部崩溃日志汇总.md", md)
            }
            .show()
    }

    private fun showSingleCrashMarkdownDialog(logFile: File) {
        val md = runCatching { logFile.readText(Charsets.UTF_8) }.getOrElse { "读取失败：${it.message}" }
        showMarkdownPreviewDialog(logFile.name, md)
    }

    private fun showMarkdownPreviewDialog(title: String, md: String) {
        val d = resources.displayMetrics.density
        val tv = TextView(this).apply {
            text = md
            textSize = 11.5f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#212121"))
            setTextIsSelectable(true)
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
        }
        val scroll = ScrollView(this).apply { addView(tv) }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(scroll)
            .setPositiveButton("复制 MD") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("crash_log_md", md))
                Toast.makeText(this, "已复制 Markdown 崩溃日志，可直接粘贴给 AI 分析", Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton("导出 .md") { _, _ ->
                exportMarkdownContent(md, title)
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun exportAllCrashLogsAsMd() {
        val logs = CrashLogManager.listLogs(filesDir)
        if (logs.isEmpty()) {
            Toast.makeText(this, "暂无崩溃日志可导出", Toast.LENGTH_SHORT).show()
            return
        }
        val md = CrashLogManager.combineLogsAsMarkdown(logs)
        exportMarkdownContent(md)
    }

    private fun exportMarkdownContent(md: String, suggestedName: String? = null) {
        val saved = if (suggestedName != null && suggestedName.endsWith(".md")) {
            CrashLogManager.exportMarkdownToPublicOrAppDir(this, md, suggestedName)
        } else {
            CrashLogManager.exportMarkdownToPublicOrAppDir(this, md)
        }
        AlertDialog.Builder(this)
            .setTitle("已导出 Markdown 崩溃日志")
            .setMessage("保存路径：\n${saved.absolutePath}")
            .setPositiveButton("分享给 AI") { _, _ ->
                runCatching {
                    val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", saved)
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/markdown"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_TEXT, md)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(intent, "分享崩溃日志 (.md)"))
                }.onFailure {
                    Toast.makeText(this, "分享失败：${it.message}", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("复制内容") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("crash_log_md", md))
                Toast.makeText(this, "已复制 MD 内容", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("确定", null)
            .show()
    }

    private fun showAppLockPinDialog() {
        val currentPin = settings.appLockPin
        if (currentPin.isEmpty()) {
            val input = android.widget.EditText(this).apply {
                hint = "输入 4~8 位数字密码"
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            }
            AlertDialog.Builder(this)
                .setTitle("设置应用锁 PIN")
                .setView(input)
                .setPositiveButton("保存") { _, _ ->
                    val pin = input.text.toString().trim()
                    if (!FileProtectionGuard.isValidPin(pin)) {
                        Toast.makeText(this, "请输入 4~8 位纯数字密码", Toast.LENGTH_SHORT).show()
                    } else {
                        settings.appLockPin = pin
                        Toast.makeText(this, "应用锁已启用", Toast.LENGTH_SHORT).show()
                        buildSettingsList()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        } else {
            val input = android.widget.EditText(this).apply {
                hint = "输入当前 PIN 以修改或关闭"
                inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            }
            AlertDialog.Builder(this)
                .setTitle("验证当前 PIN")
                .setView(input)
                .setPositiveButton("修改密码") { _, _ ->
                    if (input.text.toString().trim() != currentPin) {
                        Toast.makeText(this, "当前 PIN 不正确", Toast.LENGTH_SHORT).show()
                    } else {
                        settings.appLockPin = ""
                        showAppLockPinDialog()
                    }
                }
                .setNeutralButton("关闭应用锁") { _, _ ->
                    if (input.text.toString().trim() != currentPin) {
                        Toast.makeText(this, "当前 PIN 不正确", Toast.LENGTH_SHORT).show()
                    } else {
                        settings.appLockPin = ""
                        Toast.makeText(this, "应用锁已关闭", Toast.LENGTH_SHORT).show()
                        buildSettingsList()
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun showProtectedPathsDialog() {
        val list = settings.getProtectedPaths().sorted()
        if (list.isEmpty()) {
            Toast.makeText(this, "暂无自定义受保护文件或目录", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("受保护文件与目录（点击移除保护）")
            .setItems(list.toTypedArray()) { _, which ->
                val target = list[which]
                settings.removeProtectedPath(target)
                Toast.makeText(this, "已解除保护：$target", Toast.LENGTH_SHORT).show()
                buildSettingsList()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun pickHomePathDialog(isLeft: Boolean) {
        val sd = Environment.getExternalStorageDirectory()?.absolutePath ?: "/storage/emulated/0"
        val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.absolutePath
            ?: "$sd/Download"
        val appDir = filesDir.absolutePath
        val labels = arrayOf("默认 (/storage/emulated/0)", "Download ($dl)", "应用备份/重打包目录")
        val paths = arrayOf("", dl, appDir)

        AlertDialog.Builder(this)
            .setTitle(if (isLeft) "启动路径 - 左窗口" else "启动路径 - 右窗口")
            .setItems(labels) { _, which ->
                if (isLeft) settings.leftHomePath = paths[which]
                else settings.rightHomePath = paths[which]
                buildSettingsList()
            }
            .show()
    }

    private fun addCategoryHeader(title: String) {
        val d = resources.displayMetrics.density
        val tv = TextView(this).apply {
            text = title
            textSize = 13f
            setTextColor(Color.parseColor("#1976D2"))
            setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (6 * d).toInt())
        }
        container.addView(tv)
    }

    private fun addOptionItem(title: String, subtitle: String, onClick: () -> Unit) {
        val d = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
            isClickable = true
            isFocusable = true
            val ta = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            background = ta.getDrawable(0)
            ta.recycle()
            setOnClickListener { onClick() }
        }
        val titleTv = TextView(this).apply {
            text = title
            textSize = 15.5f
            setTextColor(Color.parseColor("#212121"))
        }
        val subTv = TextView(this).apply {
            text = subtitle
            textSize = 12.5f
            setTextColor(Color.parseColor("#757575"))
            setPadding(0, (2 * d).toInt(), 0, 0)
        }
        row.addView(titleTv)
        row.addView(subTv)
        container.addView(row)
    }

    private fun addSwitchItem(
        title: String,
        subtitle: String,
        checked: Boolean,
        onToggle: (Boolean) -> Unit
    ) {
        val d = resources.displayMetrics.density
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * d).toInt(), (12 * d).toInt(), (16 * d).toInt(), (12 * d).toInt())
            isClickable = true
            isFocusable = true
            val ta = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
            background = ta.getDrawable(0)
            ta.recycle()
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            text = title
            textSize = 15.5f
            setTextColor(Color.parseColor("#212121"))
        }
        val subTv = TextView(this).apply {
            text = subtitle
            textSize = 12.5f
            setTextColor(Color.parseColor("#757575"))
            setPadding(0, (2 * d).toInt(), 0, 0)
        }
        textCol.addView(titleTv)
        textCol.addView(subTv)

        val sw = SwitchCompat(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.setOnClickListener { sw.toggle() }
        row.addView(textCol)
        row.addView(sw)
        container.addView(row)
    }
}
