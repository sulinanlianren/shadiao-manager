package com.shadiao.manager.settings

import android.app.Dialog
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class UserGuideActivity : AppCompatActivity() {

    private data class GuideSection(
        val category: String,
        val title: String,
        val summary: String,
        val imageAsset: String? = null,
        val imageCaption: String? = null,
        val steps: List<String>
    )

    private val sections = listOf(
        GuideSection(
            category = "第一步：认识主界面和左右两个窗口",
            title = "1. 左右两栏怎么看、怎么换位置",
            summary = "软件打开就是左右两个文件窗口，两边互相独立，方便把左边的文件直接放到右边去。",
            imageAsset = "guide/guide_home.jpg",
            imageCaption = "首页双栏示意图（点击图片可放大查看）",
            steps = listOf(
                "1）怎么切换当前操作哪一边：你想操作左边，就点一下左边列表；想操作右边，就点一下右边列表。最上面会显示你当前正在看哪个文件夹。",
                "2）怎么交换左右两个窗口（⇄）：点屏幕最下面那一排第 4 个「双向箭头 ⇄」，左边和右边的文件夹就会立刻对调。",
                "3）怎么让另一边跳到当前文件夹：长按下面第 4 个「双向箭头 ⇄」，另一边窗口就会自动跟着跳过来。",
                "4）怎么退回上一层：点列表最上面的「..」，或者点屏幕最下面最右边的「向上箭头 ↑」，就能退回上一层文件夹。",
                "5）怎么前进和后退：点最下面第 1 个「←」和第 2 个「→」，就像浏览器一样往前/往后翻刚才看过的文件夹。"
            )
        ),
        GuideSection(
            category = "第一步：认识主界面和左右两个窗口",
            title = "2. 怎么复制、移动、新建、改名和删除",
            summary = "不用先复制再去找路径粘贴，直接从一边传到另一边就行。",
            imageAsset = "guide/guide_sec2.png",
            imageCaption = "双栏复制、移动与回收站恢复指引（点击放大）",
            steps = listOf(
                "1）复制或移动到另一边：先让另一边窗口停在你要放进去的文件夹里，然后回到这边「长按」你要操作的文件，点「复制 ->」或「移动 ->」，文件就直接过去了。",
                "2）新建文件夹或空白文件：点最下面中间的「+」号，选新建文件夹或新建文件，输入名字点确定就行。",
                "3）误删了怎么找回来：平时删文件不会直接彻底抹掉，而是先放进「回收站」。万一删错了，点左上角三道杠 ->「回收站」就能一键还原回原来的地方。"
            )
        ),
        GuideSection(
            category = "第二步：快捷手势与常用功能入口",
            title = "3. 底部往上滑：一秒找回最近打开的文件夹",
            summary = "不用一层一层点文件夹，从底部往上滑就能直接跳。",
            imageAsset = "guide/guide_recent.jpg",
            imageCaption = "底部上滑弹出的「最近 / 书签」面板（点击放大）",
            steps = listOf(
                "1）怎么呼出：手指放在屏幕最下面那一排工具栏上，轻轻往上一滑（或者长按「+」号），就会弹出「最近 / 书签」面板。",
                "2）快速搜索：点面板右上角的「放大镜」，输入文件夹名字就能立刻过滤出来。",
                "3）收藏常用文件夹：点面板右上角「三个点」->「添加分组/书签」，或者长按文件夹选「添加书签」，以后点一下就能直达。"
            )
        ),
        GuideSection(
            category = "第二步：快捷手势与常用功能入口",
            title = "4. 在浏览器下载完文件，怎么一键找到它",
            summary = "不用去记浏览器把东西下载到哪个角落了。",
            imageAsset = "guide/guide_locate.jpg",
            imageCaption = "在系统分享面板点「定位所在位置」直接跳进文件夹（点击放大）",
            steps = listOf(
                "1）在手机浏览器、下载管理或者其他软件里，找到你刚下载好的文件，点「分享」或「用其他应用打开」。",
                "2）在弹出来的图标列表里，找到并点一下「定位所在位置」（SD管理器图标）。",
                "3）软件会自动打开并进到对应文件夹，自动滚动到那个文件并用金黄色高亮标出，不用自己翻找。"
            )
        ),
        GuideSection(
            category = "第三步：看手机自带应用和系统根目录",
            title = "5. 怎么打开系统根目录 / 和手机自带软件",
            summary = "手机没 Root 也能用，只要配合 Shizuku 授权就行。",
            imageAsset = "guide/guide_apps.jpg",
            imageCaption = "「已安装应用」支持用户应用与系统应用切换与秒开缓存（点击放大）",
            steps = listOf(
                "1）看手机里的全部软件：点左上角「三道杠」打开侧边栏 -> 点「已安装应用」。顶部可以切换「用户应用」和「系统应用」，点任意软件就能提取出它的安装包（APK）。",
                "2）为什么第二次点进去这么快：软件会自动记住刚加载好的列表，返回后再点进去不用重新转圈；如果你刚装了新软件，点右上角「三个点 -> 刷新」即可。",
                "3）怎么进系统根目录 /：在侧边栏点「根目录 /」。如果手机已经 Root，会弹出超级用户授权；如果没 Root，请先在手机里启动 Shizuku，再点「根目录 /」并允许授权，就能正常浏览系统目录。"
            )
        ),
        GuideSection(
            category = "第三步：看手机自带应用和系统根目录",
            title = "6. 左侧边栏和深浅主题怎么用",
            summary = "常用工具、存储空间、回收站和设置都在左侧边栏里。",
            imageAsset = "guide/guide_drawer.jpg",
            imageCaption = "左侧边栏功能总览（点击图片可放大）",
            steps = listOf(
                "1）打开侧边栏：点左上角「三道杠」，或者从屏幕最左边往右滑。",
                "2）怎么切换深色/浅色主题：点侧边栏下面的「设置」-> 点「主题颜色」，选择「深色主题」、「浅色主题」或「跟随系统」，首页、设置、帮助和文件查看器都会一起变色。"
            )
        ),
        GuideSection(
            category = "第四步：各种文件直接点开就能看",
            title = "7. 图片、视频、音乐、PDF、表格、字体怎么看",
            summary = "常见文件全部内置好了播放器/查看器，不用每次都跳到别的软件。",
            imageAsset = "guide/guide_sec5.png",
            imageCaption = "多媒体、文档表格与压缩包处理指引（点击放大）",
            steps = listOf(
                "• 看图片与 GIF 逐帧拆帧：点开 JPG / PNG / WEBP 可双指缩放、旋转 90°；点开 GIF 动图会显示逐帧进度条，支持暂停/播放、上一帧/下一帧微调、「导出当前帧」和「全部拆帧 PNG」直接把每一帧存成图片。",
                "• 看 SVG 矢量图与点九图（.9.png）：点开 .svg 文件可直接缩放查看并导出 PNG；点开 .9.png 可进入点九图编辑器，可视化调整拉伸黑线和文字内容边距并保存。",
                "• 看网页与网页调试（.html / .htm）：点开即可直接运行 HTML 动画和 JS 脚本；点击工具栏「网页调试」可打开控制台，实时查看 Console 日志、DOM 节点、LocalStorage 和执行 JS 表达式。",
                "• 看视频与音乐（MP4 / MKV / MP3 / FLAC 等）：直接点开播放，视频支持快进/快退 10 秒和 0.5x~2.0x 倍速；极少数特殊编码若播不了，点右上角「系统打开」。",
                "• 看 PDF 文档与字体（.ttf / .otf）：PDF 支持翻页和输入页码跳页；字体可直接预览不同字号的中英文效果。",
                "• 编辑数据库（.db / .sqlite）：点开能浏览所有数据表，支持新增行、修改单元格、删除行，以及直接输入并执行自定义 SQL 语句。",
                "• 多格式压缩包与分卷打包：除 ZIP / JAR / APKS 外，现已支持 7Z、TAR、TAR.GZ/TGZ、TAR.BZ2、TAR.XZ、TAR.ZST、GZ/BZ2/XZ/ZST 以及 .001 分卷压缩与解压；长按文件选「压缩打包...」即可挑选格式和分卷大小。"
            )
        ),
        GuideSection(
            category = "第五步：修改安装包（APK）傻瓜式步骤",
            title = "8. 怎么改软件文字、打包签名、做多开共存",
            summary = "不用懂编程也能改软件名称、文字和共存分身。",
            imageAsset = "guide/guide_sec8.png",
            imageCaption = "APK 内部浏览、ARSC/XML 编辑与签名指引（点击放大）",
            steps = listOf(
                "1）查看安装包信息：随便点一下一个 .apk 文件，就会弹出卡片，显示软件名、包名、版本号和风险提示，还可以直接点「安装」或「浏览」。",
                "2）怎么修改软件里的文字：点开一个 APK 选「浏览」，找到并点开「resources.arsc」，选第一个「Arsc 编辑器++」，在顶部搜索框搜你想改的字（比如软件名字），点进去改成新文字并保存。",
                "3）怎么修改软件权限或配置文件：在 APK 里点开「AndroidManifest.xml」选「反编译/编辑」，用放大镜搜关键词改完保存即可。",
                "4）怎么给修改后的安装包签名：改完保存会自动重新打包并签名；如果你自己单独做了未签名的 APK，长按该文件选「签名」就能一键签名安装。",
                "5）怎么把分包（APKS / XAPK / APKM）转成普通安装包：点击或长按该文件，选择「转单个 APK」，稍等几秒就会生成可直接安装的单个 .apk 文件。"
            )
        ),
        GuideSection(
            category = "第六步：代码编辑器、对比与出错排查",
            title = "9. 写代码、对比两个文件差异、遇到闪退怎么办",
            summary = "内置编辑器、十六进制查看、文件对比和日志记录。",
            imageAsset = "guide/guide_sec10.png",
            imageCaption = "代码编辑、文件对比与崩溃日志导出指引（点击放大）",
            steps = listOf(
                "• 编辑文本/代码：点击 .txt / .json / .xml / .kt / .java / .smali 等文件会直接进入编辑器，支持行号、自动换行、查找替换、撤销/重做和底部快捷符号栏。",
                "• 对比两个文件有哪里不一样：把旧文件放左栏、新文件放右栏，长按其中一个选「文件对比」，软件会自动标出两边不一样的地方。",
                "• 遇到闪退或异常怎么办：进入「设置 -> 运行日志 / 崩溃日志」，里面记录了每次操作的报错原因，可以一键复制发给开发者排查。"
            )
        ),
        GuideSection(
            category = "第七步：批量效率工具与新功能速查",
            title = "10. 批量重命名、文件夹同步、文本逐字合并与 APK 输出位置",
            summary = "不用写命令，点几下就能批量改名、同步两个文件夹、合并文本差异。",
            imageAsset = "guide/guide_sec9.png",
            imageCaption = "批量重命名、文件夹同步与 APK 输出目录指引（点击放大）",
            steps = listOf(
                "0）多选、连选与批量删除：在任意文件上「左右横滑」或长按选「多选...」（也可点右上角三个点 ->「多选模式」），即可进入多选模式；点击单选、再次横滑切换，长按另一项还能「连选」中间全部文件。底部工具栏支持一键「全选 / 反选 / 复制 / 移动 / 压缩 / 改名 / 删除 / 退出」。",
                "1）批量重命名：长按任意文件选「批量重命名...」（或点右上角三个点 ->「批量重命名...」）。支持普通替换、正则表达式（支持 $1 分组）、命名模板（如 {name}_{n:3}.{ext}、{date}）以及全大写/全小写转换。下面会实时预览改完的名字，有重名冲突会变红提醒，确认无误再点「执行重命名」。",
                "2）文件夹对比与同步：左边窗口打开目录 A、右边窗口打开目录 B，点右上角「三个点 -> 文件夹对比与同步」。软件会自动扫描并标出「仅左侧、仅右侧、左侧较新、右侧较新、大小不同」，然后可选择「双向增量同步」、「左 → 右增量」、「左 → 右镜像（删右侧多余）」或「右 → 左镜像」一键完成。",
                "3）文本逐字对比与合并：左栏放旧文件、右栏放新文件，长按其中一个选「打开方式 -> 对比结果」，左右两栏会同步对齐并高亮具体改动的字符；点击顶部「仅看差异」可只看修改行，点击任意差异行可直接选「左 → 右」或「右 → 左」合并，最后点右上角「保存」。",
                "4）改完的 APK 在哪里：所有去除签名校验、改包名、多开共存、批量替换等生成的安装包，都会直接保存在原 APK 所在的当前文件夹里，名字带有对应后缀，刷新一下就能看到。"
            )
        ),
        GuideSection(
            category = "第八步：进阶逆向分析（多引擎反编译 / DEX↔JAR / SO / Smali 导航）",
            title = "11. 多引擎 Java 反编译、DEX 与 JAR 互转、SO/ELF 与 Smali 跳转",
            summary = "一个反编译引擎看不顺眼随时换另外三个；DEX/JAR 一键互转；SO 底层库和 Smali 跳转全部内置。",
            imageAsset = "guide/guide_sec11.png",
            imageCaption = "四引擎反编译、DEX↔JAR 与 SO/Smali 导航指引（点击放大）",
            steps = listOf(
                "1）四引擎 Java 反编译（JADX / CFR / Vineflower / Procyon）：在 APK 里打开任意 .dex -> 点开一个类 -> 点右上角「切到 Java」，再点右上角「三个点 -> 反编译引擎」就能自由切换 JADX、CFR、Vineflower 或 Procyon；直接点开本地 .class 或 .jar 里的 .class 文件也能用 CFR / Vineflower / Procyon 查看 Java 源码。",
                "2）DEX 与 JAR 互转：在 APK 里点 classes.dex 选「DEX 转 JAR」，或直接点本地的 .dex 文件选「DEX 转 JAR」，会在原文件同一文件夹里生成同名的 .jar 文件；反过来，长按 .jar 或 .class 文件 ->「打开方式 -> Jar 功能 / Class 功能 -> 转 DEX」，就能在当前文件夹生成 .dex 文件。",
                "3）SO / ELF 底层库分析：直接点击本地的 .so 文件，或者进入 APK 的 lib 目录点击里面的 .so，会自动打开 SO/ELF 分析器，顶部 5 个标签页分别查看「概览与依赖库、节区表、符号表、字符串、.text 基础反汇编」，还支持关键词搜索和一键转到十六进制查看。",
                "4）Smali 大纲、跳转定义与查找引用：在 Smali 代码页面点右上角「三个点」，选「类结构大纲」可一键跳到任意 .field 或 .method；把光标停在某行调用指令或标签上点「跳转定义」，同类的标签/方法/字段会直接跳到定义行，跨类引用会自动跳到 APK 里对应的类；点「查找引用」可列出当前类内所有调用位置。"
            )
        ),
        GuideSection(
            category = "第九步：悬浮记录器、终端与脚本插件",
            title = "12. 悬浮 Activity 记录器、交互式终端与脚本运行器",
            summary = "不用连电脑，手机上就能看当前界面类名、敲 Shell 命令、跑自定义脚本。",
            imageAsset = "guide/guide_sec12.png",
            imageCaption = "悬浮 Activity 记录器、终端与脚本运行器指引（点击放大）",
            steps = listOf(
                "1）悬浮 Activity 记录器：打开左侧边栏 -> 点「悬浮 Activity 记录器」，首次使用按提示开启「显示在其他应用上层」悬浮窗权限。开启后屏幕上方会出现可拖动的小浮窗，实时显示当前打开的软件包名和 Activity 类名（配合 Root 或 Shizuku 使用），点「复制」或「历史」可查看最近 20 条切换记录，再点一次侧边栏按钮或点浮窗「✕」即可关闭。",
                "2）交互式终端：打开左侧边栏 -> 点「交互式终端」，会自动进入你当前窗口所在的文件夹。底部支持历史命令「↑ / ↓」和常用快捷按钮（ls -la、pwd、id、df -h、clear、Ctrl+C），点顶部绿色「sh」可切换为 Root（su）模式。",
                "3）脚本 / 插件运行器：打开左侧边栏 -> 点「脚本 / 插件运行器」，内置设备信息、查找大文件、筛选包名、网络 Ping 等常用脚本，也可以点右上角「+ 新建」写自己的 .sh 脚本，或者在文件列表长按任意 .sh 文件 ->「打开方式 -> Linux 脚本 -> 运行脚本」，勾选「以 Root 权限运行」即可流式查看输出日志。"
            )
        ),
        GuideSection(
            category = "第十步：精确定位、加强去签、安全锁与静默装卸",
            title = "13. 精确定位高亮、加强版去签名校验、应用锁防误删与批量静默装卸",
            summary = "定位直达具体文件并高亮；去签名校验支持多模式绕过；重要文件防误删、多选 APK 静默装卸一步到位。",
            imageAsset = "guide/guide_sec13.png",
            imageCaption = "v4.4.0 精确定位、去签名校验、应用锁与静默装卸指引（点击放大）",
            steps = listOf(
                "1）精确定位到具体文件：从系统分享选「定位所在位置」、从「已安装应用」点「定位到安装包所在目录」、或搜索结果点跳转，软件会自动打开所在文件夹、滚动到该文件所在位置并用金黄色高亮标出。",
                "2）加强版去签名校验：点开 APK ->「功能」->「去除签名校验」，支持 PMS Hook + 原包回填过签 + 强力校验方法绕过；点「扫描」后可点「复制结果」一键复制全部签名校验引用位置；成品直接输出到原 APK 所在文件夹。",
                "3）应用锁与防误删保护：在「设置 -> 安全与防误删」中可设置 4~8 位数字 PIN 应用锁；在文件列表长按任意文件或文件夹选「防误删保护」，删除时会自动拦截并提示（也可在设置里集中管理受保护项）。",
                "4）Root / Shizuku 批量静默安装与卸载：在文件列表长按多选多个 .apk 文件后点底部「安装」即可静默批量安装；进入「已安装应用」长按多选后点右下角红色「卸」按钮即可批量静默卸载。"
            )
        )
    )

    private lateinit var listContainer: LinearLayout
    private lateinit var countTv: TextView
    private var isDark = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isDark = ThemeHelper.isDarkMode(this)
        val d = resources.displayMetrics.density

        val bgPage = Color.parseColor(if (isDark) "#121418" else "#F5F6F8")
        val bgTopBar = Color.parseColor(if (isDark) "#1B1F26" else "#2B3440")
        val bgSearchBar = Color.parseColor(if (isDark) "#1A1D24" else "#FFFFFF")
        val bgInput = Color.parseColor(if (isDark) "#262B34" else "#F1F3F5")
        val fgInput = Color.parseColor(if (isDark) "#E6E9EF" else "#212121")
        val hintInput = Color.parseColor(if (isDark) "#8A94A6" else "#757575")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgPage)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top Bar (matches main app dark slate header)
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(bgTopBar)
            setPadding((8 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        }
        val btnBack = TextView(this).apply {
            text = "←"
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding((10 * d).toInt(), (4 * d).toInt(), (14 * d).toInt(), (4 * d).toInt())
            setOnClickListener { finish() }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "新手教程与使用帮助"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        countTv = TextView(this).apply {
            text = "大白话图文指南 · 共 ${sections.size} 个操作步骤"
            textSize = 11.5f
            setTextColor(Color.parseColor("#B0BEC5"))
        }
        titleCol.addView(countTv)
        topBar.addView(btnBack)
        topBar.addView(titleCol)
        root.addView(topBar)

        // Search box
        val searchBoxWrap = LinearLayout(this).apply {
            setBackgroundColor(bgSearchBar)
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
        }
        val searchInput = EditText(this).apply {
            hint = "想查什么直接搜（比如：交换、视频、根目录、回收站、改字）"
            textSize = 13.5f
            setTextColor(fgInput)
            setHintTextColor(hintInput)
            setSingleLine(true)
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            background = GradientDrawable().apply {
                setColor(bgInput)
                cornerRadius = 8 * d
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        searchBoxWrap.addView(searchInput)
        root.addView(searchBoxWrap)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (24 * d).toInt())
        }
        scroll.addView(listContainer)
        root.addView(scroll)
        setContentView(root)

        renderSections("")

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                renderSections(s?.toString().orEmpty())
            }
        })
    }

    private fun renderSections(query: String) {
        val d = resources.displayMetrics.density
        listContainer.removeAllViews()
        val q = query.trim().lowercase(Locale.ROOT)
        val filtered = if (q.isEmpty()) sections else sections.filter { sec ->
            sec.category.lowercase(Locale.ROOT).contains(q) ||
                sec.title.lowercase(Locale.ROOT).contains(q) ||
                sec.summary.lowercase(Locale.ROOT).contains(q) ||
                sec.steps.any { it.lowercase(Locale.ROOT).contains(q) }
        }
        countTv.text = if (q.isEmpty()) "大白话图文指南 · 共 ${sections.size} 个功能讲解" else "找到 ${filtered.size} 条相关帮助"

        val catColor = Color.parseColor(if (isDark) "#64B5F6" else "#1976D2")
        val cardBg = Color.parseColor(if (isDark) "#1E222A" else "#FFFFFF")
        val cardStroke = Color.parseColor(if (isDark) "#2E3440" else "#E5E7EB")
        val titleColor = Color.parseColor(if (isDark) "#F1F5F9" else "#212121")
        val summaryColor = Color.parseColor(if (isDark) "#94A3B8" else "#546E7A")
        val dividerColor = Color.parseColor(if (isDark) "#2E3440" else "#F0F0F0")
        val stepColor = Color.parseColor(if (isDark) "#CBD5E1" else "#37474F")
        val captionBg = Color.parseColor(if (isDark) "#262B34" else "#F8FAFC")

        if (filtered.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "没有找到“$query”相关的教程，换个词试试看。"
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(summaryColor)
                setPadding(0, (40 * d).toInt(), 0, 0)
            })
            return
        }

        var lastCategory = ""
        for (sec in filtered) {
            if (sec.category != lastCategory) {
                lastCategory = sec.category
                listContainer.addView(TextView(this).apply {
                    text = sec.category
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(catColor)
                    setPadding((4 * d).toInt(), (10 * d).toInt(), 0, (6 * d).toInt())
                })
            }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = GradientDrawable().apply {
                    setColor(cardBg)
                    cornerRadius = 10 * d
                    setStroke((1 * d).toInt(), cardStroke)
                }
                setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (10 * d).toInt()
                }
            }

            card.addView(TextView(this).apply {
                text = sec.title
                textSize = 15.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(titleColor)
            })

            card.addView(TextView(this).apply {
                text = sec.summary
                textSize = 13f
                setTextColor(summaryColor)
                setPadding(0, (4 * d).toInt(), 0, (8 * d).toInt())
            })

            card.addView(View(this).apply {
                setBackgroundColor(dividerColor)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    bottomMargin = (8 * d).toInt()
                }
            })

            if (sec.imageAsset != null) {
                val bmp = runCatching {
                    assets.open(sec.imageAsset).use { BitmapFactory.decodeStream(it) }
                }.getOrNull()
                if (bmp != null) {
                    val imgWrap = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        background = GradientDrawable().apply {
                            setColor(captionBg)
                            cornerRadius = 8 * d
                            setStroke((1 * d).toInt(), cardStroke)
                        }
                        setPadding((8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            bottomMargin = (10 * d).toInt()
                        }
                        setOnClickListener {
                            showZoomImageDialog(sec.imageAsset, sec.title)
                        }
                    }
                    val iv = ImageView(this).apply {
                        setImageBitmap(bmp)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        adjustViewBounds = true
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            (220 * d).toInt()
                        )
                    }
                    imgWrap.addView(iv)
                    if (!sec.imageCaption.isNullOrBlank()) {
                        imgWrap.addView(TextView(this).apply {
                            text = sec.imageCaption
                            textSize = 11.5f
                            setTextColor(catColor)
                            gravity = Gravity.CENTER
                            setPadding(0, (5 * d).toInt(), 0, 0)
                        })
                    }
                    card.addView(imgWrap)
                }
            }

            sec.steps.forEach { step ->
                card.addView(TextView(this).apply {
                    text = step
                    textSize = 13.5f
                    setLineSpacing(0f, 1.3f)
                    setTextColor(stepColor)
                    setPadding(0, 0, 0, (6 * d).toInt())
                })
            }

            listContainer.addView(card)
        }
    }

    private fun showZoomImageDialog(assetPath: String, title: String) {
        val bmp = runCatching {
            assets.open(assetPath).use { BitmapFactory.decodeStream(it) }
        }.getOrNull() ?: return
        val d = resources.displayMetrics.density
        val dlg = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#EE111317"))
            setPadding((12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt(), (12 * d).toInt())
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = title
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        top.addView(TextView(this).apply {
            text = "关闭 ✕"
            textSize = 14f
            setTextColor(Color.parseColor("#80CBC4"))
            setPadding((10 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
            setOnClickListener { dlg.dismiss() }
        })
        box.addView(top)
        box.addView(ImageView(this).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            setOnClickListener { dlg.dismiss() }
        })
        dlg.setContentView(box)
        dlg.show()
    }
}
