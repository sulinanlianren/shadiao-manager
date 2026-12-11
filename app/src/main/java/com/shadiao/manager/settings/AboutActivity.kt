package com.shadiao.manager.settings

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.shadiao.manager.R

class AboutActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val isDark = ThemeHelper.isDarkMode(this)
        window.statusBarColor = Color.parseColor(if (isDark) "#181B20" else "#262626")
        val d = resources.displayMetrics.density

        val bgColor = Color.parseColor(if (isDark) "#121418" else "#F5F5F5")
        val cardBgColor = Color.parseColor(if (isDark) "#1E2128" else "#FFFFFF")
        val cardStrokeColor = Color.parseColor(if (isDark) "#2C303A" else "#E6E6E6")
        val dividerColor = Color.parseColor(if (isDark) "#2C303A" else "#EEEEEE")
        val textPrimary = Color.parseColor(if (isDark) "#E8EAED" else "#212121")
        val textSecondary = Color.parseColor(if (isDark) "#9AA0A6" else "#616161")
        val accentColor = Color.parseColor(if (isDark) "#64B5F6" else "#1976D2")

        fun createCardBackground(): GradientDrawable = GradientDrawable().apply {
            setColor(cardBgColor)
            cornerRadius = 12 * d
            setStroke((1 * d).toInt(), cardStrokeColor)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgColor)
        }

        // 顶部栏
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor(if (isDark) "#181B20" else "#262626"))
            setPadding((8 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (10 * d).toInt())
        }
        val btnBack = ImageView(this).apply {
            val sz = (36 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
            setImageResource(R.drawable.ic_nav_back)
            setColorFilter(Color.WHITE)
            setOnClickListener { finish() }
        }
        val titleTv = TextView(this).apply {
            text = "关于 SD管理器"
            textSize = 18f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            setPadding((8 * d).toInt(), 0, 0, 0)
        }
        topBar.addView(btnBack)
        topBar.addView(titleTv)
        root.addView(topBar)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((14 * d).toInt(), (14 * d).toInt(), (14 * d).toInt(), (24 * d).toInt())
        }

        val verName = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrDefault("4.4.0")

        // 1. 应用头部卡片
        val headerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = createCardBackground()
            setPadding((18 * d).toInt(), (20 * d).toInt(), (18 * d).toInt(), (18 * d).toInt())
        }
        headerCard.addView(ImageView(this).apply {
            val sz = (64 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setImageResource(R.mipmap.ic_launcher)
        })
        headerCard.addView(TextView(this).apply {
            text = "SD管理器"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textPrimary)
            setPadding(0, (10 * d).toInt(), 0, (2 * d).toInt())
        })
        headerCard.addView(TextView(this).apply {
            text = "版本 v$verName · arm64-v8a · 免费开源"
            textSize = 13f
            setTextColor(accentColor)
        })
        headerCard.addView(TextView(this).apply {
            text = "集双栏文件管理、Shizuku/Root 特权访问与 Android APK 逆向分析/重打包于一体的原生工具。"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(textSecondary)
            setPadding(0, (8 * d).toInt(), 0, 0)
        })
        content.addView(headerCard)

        val ta = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
        val rippleDrawable = ta.getDrawable(0)
        ta.recycle()

        fun addSectionCard(
            sectionTitle: String,
            items: List<Pair<String, String>>,
            onHelpClick: (() -> Unit)? = null
        ) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = createCardBackground()
                setPadding((16 * d).toInt(), (14 * d).toInt(), (16 * d).toInt(), (14 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (12 * d).toInt() }
            }
            card.addView(TextView(this).apply {
                text = sectionTitle
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(accentColor)
                setPadding(0, 0, 0, (8 * d).toInt())
            })
            items.forEachIndexed { idx, (k, v) ->
                if (idx > 0) {
                    card.addView(View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1).apply {
                            topMargin = (8 * d).toInt()
                            bottomMargin = (8 * d).toInt()
                        }
                        setBackgroundColor(dividerColor)
                    })
                }
                val isHelpItem = onHelpClick != null && (k.contains("帮助") || k.contains("教程"))
                val itemBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    if (isHelpItem) {
                        isClickable = true
                        isFocusable = true
                        if (rippleDrawable != null) background = rippleDrawable
                        setPadding(0, (4 * d).toInt(), 0, (4 * d).toInt())
                        setOnClickListener { onHelpClick?.invoke() }
                    }
                }
                itemBox.addView(TextView(this).apply {
                    text = if (isHelpItem) "$k  ›" else k
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(if (isHelpItem) accentColor else textPrimary)
                })
                itemBox.addView(TextView(this).apply {
                    text = v
                    textSize = 12.5f
                    setTextColor(textSecondary)
                    setPadding(0, (3 * d).toInt(), 0, 0)
                })
                card.addView(itemBox)
            }
            content.addView(card)
        }

        // 2. 开源计划与使用帮助
        addSectionCard(
            sectionTitle = "开源计划与使用帮助",
            items = listOf(
                "GitHub 开源计划" to "本软件后期将完整开源发布至 GitHub，所有代码与核心逆向模块永久免费向社区开放，欢迎学习与共建。",
                "用户帮助文档（点击查看详细教程）" to "内置完整使用手册，涵盖双栏管理、Shizuku/Root、内置解析器、AXML/ARSC/DEX 逆向与工具使用。"
            ),
            onHelpClick = {
                startActivity(Intent(this, UserGuideActivity::class.java))
            }
        )

        // 3. 版本更新日志
        addSectionCard(
            sectionTitle = "近期版本更新日志",
            items = listOf(
                "v4.4.0 (当前版本)" to "• 修复「定位到文件位置」仅进目录不选中文件的 Bug，支持自动滚动居中并金黄色高亮目标文件\n• 加强版去签名校验（PMS Hook + 原包回填 + 强力校验方法绕过 + 扫描结果一键复制）\n• 新增应用锁 PIN、文件/目录防误删保护，以及 Root/Shizuku 批量静默安装与卸载\n• 完善帮助手册全部 13 个条目的图文指引",
                "v4.3.0" to "• 新增悬浮 Activity 记录器（实时抓取当前包名与类名，支持历史记录）\n• 新增交互式 VT-100 终端（支持 sh / su 切换与历史命令）与 .sh 脚本运行器",
                "v4.2.0" to "• Java 反编译升级为 JADX / CFR / Vineflower / Procyon 四引擎自由切换\n• 新增 DEX ↔ JAR 一键互转、SO/ELF 分析器与 Smali 大纲/跳转定义/查找引用",
                "v4.1.0" to "• 新增多选/横滑勾选/长按连选与批量删除、GIF 逐帧查看与导出、文本对比/合并、批量重命名及文件夹对比同步"
            )
        )

        // 4. 整体技术架构
        addSectionCard(
            sectionTitle = "整体技术框架与核心栈",
            items = listOf(
                "1. 基础开发框架" to "Kotlin + Android SDK (minSdk 26 / targetSdk 35 / compileSdk 35) + Kotlin Coroutines 异步并发 + AndroidX / Material Components。",
                "2. 双栏文件系统与安全防护" to "DualPaneFsManager 双栏文件引擎 + 精确定位高亮 + Root (su) / Shizuku API 13.1.5 批量静默装卸 (BatchPackageInstaller) + FileProtectionGuard 防误删与 PIN 应用锁。",
                "3. 多引擎 DEX / Smali / SO 逆向" to "smali / baksmali 3.0.10 + jadx-core 1.5.6 + CFR + Vineflower + Procyon 四引擎反编译 + dex2jar 2.4.39 + 自研 ELF/SO 解析器 + Smali 大纲/引用导航。",
                "4. AXML / ARSC 资源与加强去签" to "REAndroid ARSCLib 1.4.0 + apktool-lib 2.11.1 + 多模式去签名校验（PMS Hook / 原包回填 / 强力校验方法绕过）+ APKS/XAPK/APKM 合并转 APK。",
                "5. APK 签名与对齐" to "Google apksig 9.5.1（支持 V1/V2/V3 签名与验签、自定义 .p12/.jks/.keystore 密钥签名）+ 4 字节 ZipAlign 字节对齐。",
                "6. 终端、浮窗、脚本与对比套件" to "VT-100 ANSI 交互式终端 + 悬浮 Activity 记录器 + Shell 脚本运行器 + 文本/文件夹/DEX/ARSC 对比工具 + GIF 逐帧导出。"
            )
        )

        val scroll = ScrollView(this).apply { addView(content) }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }
}
