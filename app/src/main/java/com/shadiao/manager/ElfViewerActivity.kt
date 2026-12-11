package com.shadiao.manager

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.shadiao.manager.decompiler.ElfParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.zip.ZipFile

/**
 * SO / ELF 分析器 (#7)：
 * 支持 ELF32/64 头部信息、动态库依赖、节区表、符号表、字符串与 .text 基础反汇编
 */
class ElfViewerActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FILE_PATH = "extra_file_path"
        const val EXTRA_APK_PATH = "extra_apk_path"
        const val EXTRA_ENTRY_PATH = "extra_entry_path"
        const val EXTRA_DISPLAY_TITLE = "extra_display_title"
    }

    private lateinit var tvTitle: TextView
    private lateinit var tvSub: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var etSearch: EditText
    private lateinit var contentTv: TextView
    private val tabButtons = mutableListOf<TextView>()

    private var elfInfo: ElfParser.ElfInfo? = null
    private var currentTab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#262626")

        val filePath = intent.getStringExtra(EXTRA_FILE_PATH).orEmpty()
        val apkPath = intent.getStringExtra(EXTRA_APK_PATH).orEmpty()
        val entryPath = intent.getStringExtra(EXTRA_ENTRY_PATH).orEmpty()
        val displayTitle = intent.getStringExtra(EXTRA_DISPLAY_TITLE)
            ?: File(entryPath.ifEmpty { filePath }).name.ifEmpty { "SO/ELF 分析" }

        val d = resources.displayMetrics.density
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#14171D"))
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#1E232B"))
            setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
        }
        val btnBack = ImageView(this).apply {
            setImageResource(R.drawable.ic_nav_back)
            setColorFilter(Color.WHITE)
            setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
            layoutParams = LinearLayout.LayoutParams((36 * d).toInt(), (36 * d).toInt())
            setOnClickListener { finish() }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8 * d).toInt()
            }
        }
        tvTitle = TextView(this).apply {
            text = displayTitle
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
        }
        tvSub = TextView(this).apply {
            text = "正在解析 ELF 结构..."
            textSize = 11.5f
            setTextColor(Color.parseColor("#90A4AE"))
            maxLines = 1
        }
        col.addView(tvTitle)
        col.addView(tvSub)
        toolbar.addView(btnBack)
        toolbar.addView(col)

        if (filePath.isNotEmpty() && File(filePath).isFile) {
            val btnHex = TextView(this).apply {
                text = "十六进制"
                textSize = 12f
                setTextColor(Color.parseColor("#80CBC4"))
                setPadding((8 * d).toInt(), (6 * d).toInt(), (8 * d).toInt(), (6 * d).toInt())
                setOnClickListener {
                    startActivity(
                        Intent(this@ElfViewerActivity, HexEditorActivity::class.java).apply {
                            putExtra(HexEditorActivity.EXTRA_FILE_PATH, filePath)
                        }
                    )
                }
            }
            toolbar.addView(btnHex)
        }
        root.addView(toolbar)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (3 * d).toInt())
        }
        root.addView(progressBar)

        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#1B2028"))
        }
        val labels = listOf("概览/依赖", "节区", "符号表", "字符串", ".text汇编")
        labels.forEachIndexed { idx, label ->
            val tv = TextView(this).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding((4 * d).toInt(), (9 * d).toInt(), (4 * d).toInt(), (9 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    currentTab = idx
                    renderCurrentTab()
                }
            }
            tabButtons.add(tv)
            tabRow.addView(tv)
        }
        root.addView(tabRow)

        etSearch = EditText(this).apply {
            hint = "过滤符号 / 节区 / 字符串..."
            textSize = 13f
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#78909C"))
            setBackgroundColor(Color.parseColor("#1F252F"))
            setPadding((12 * d).toInt(), (8 * d).toInt(), (12 * d).toInt(), (8 * d).toInt())
            isSingleLine = true
        }
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { renderCurrentTab() }
        })
        root.addView(etSearch)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        contentTv = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#E0E6ED"))
            setTextIsSelectable(true)
            setPadding((12 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (20 * d).toInt())
        }
        scroll.addView(contentTv)
        root.addView(scroll)
        setContentView(root)

        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    if (apkPath.isNotEmpty() && entryPath.isNotEmpty()) {
                        val bytes = ZipFile(File(apkPath)).use { zf ->
                            val e = zf.getEntry(entryPath) ?: throw IllegalArgumentException("找不到条目: $entryPath")
                            zf.getInputStream(e).readBytes()
                        }
                        ElfParser.parseBytes(File(entryPath).name, bytes)
                    } else {
                        ElfParser.parse(File(filePath))
                    }
                }
            }
            progressBar.visibility = View.GONE
            res.onSuccess { info ->
                elfInfo = info
                val arch = if (info.header.is64Bit) "64位" else "32位"
                tvSub.text = "${info.header.machine} · $arch · ${info.sections.size} 节区 · ${info.symbols.size} 符号"
                renderCurrentTab()
            }.onFailure { err ->
                Toast.makeText(this@ElfViewerActivity, "ELF 解析失败：${err.message}", Toast.LENGTH_LONG).show()
                contentTv.text = "ELF 解析失败：${err.message}"
            }
        }
    }

    private fun renderCurrentTab() {
        tabButtons.forEachIndexed { idx, tv ->
            if (idx == currentTab) {
                tv.setTextColor(Color.parseColor("#80CBC4"))
                tv.setTypeface(null, Typeface.BOLD)
            } else {
                tv.setTextColor(Color.parseColor("#90A4AE"))
                tv.setTypeface(null, Typeface.NORMAL)
            }
        }
        val info = elfInfo ?: return
        val q = etSearch.text?.toString().orEmpty().trim().lowercase(Locale.ROOT)

        contentTv.text = when (currentTab) {
            0 -> buildOverview(info)
            1 -> buildSections(info, q)
            2 -> buildSymbols(info, q)
            3 -> buildStrings(info, q)
            else -> buildDisasm(info, q)
        }
    }

    private fun buildOverview(info: ElfParser.ElfInfo): String = buildString {
        val h = info.header
        append("=== ELF 文件头 ===\n")
        append("文件名：${info.fileName} (${info.fileSize} B)\n")
        append("架构位宽：${if (h.is64Bit) "ELF64" else "ELF32"} (${if (h.isLittleEndian) "小端 Little-Endian" else "大端 Big-Endian"})\n")
        append("文件类型：${h.elfType}\n")
        append("目标指令集：${h.machine}\n")
        append("入口地址：0x${h.entryPoint.toString(16)}\n")
        append("Program Headers：${h.phCount} 个\n")
        append("Section Headers：${h.shCount} 个\n\n")

        append("=== 依赖的动态库 (DT_NEEDED: ${info.neededLibraries.size}) ===\n")
        if (info.neededLibraries.isEmpty()) {
            append("(无)\n")
        } else {
            info.neededLibraries.forEach { append("• $it\n") }
        }
        append("\n=== 程序段 (Program Headers) ===\n")
        info.programHeaders.forEach { ph ->
            append(
                String.format(
                    Locale.US,
                    "%-13s %-4s off=0x%06x vaddr=0x%08x file=%d mem=%d\n",
                    ph.type, ph.flags, ph.offset, ph.vaddr, ph.fileSize, ph.memSize
                )
            )
        }
    }

    private fun buildSections(info: ElfParser.ElfInfo, q: String): String = buildString {
        val list = info.sections.filter { q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q) || it.type.lowercase(Locale.ROOT).contains(q) }
        append("共 ${list.size} 个节区：\n\n")
        list.forEach { s ->
            append(
                String.format(
                    Locale.US,
                    "[%2d] %-18s %-9s %-3s off=0x%06x addr=0x%08x size=%d\n",
                    s.index, s.name, s.type, s.flags, s.offset, s.addr, s.size
                )
            )
        }
    }

    private fun buildSymbols(info: ElfParser.ElfInfo, q: String): String = buildString {
        val list = info.symbols.filter { q.isEmpty() || it.name.lowercase(Locale.ROOT).contains(q) }
        append("共 ${list.size} 个符号（显示前 1000 条）：\n\n")
        list.take(1000).forEach { sym ->
            val src = if (sym.isDynamic) "DYN" else "SYM"
            append(
                String.format(
                    Locale.US,
                    "[%s] %-6s %-7s 0x%08x (%4dB) %s\n",
                    src, sym.binding, sym.type, sym.value, sym.size, sym.name
                )
            )
        }
    }

    private fun buildStrings(info: ElfParser.ElfInfo, q: String): String = buildString {
        val list = info.strings.filter { q.isEmpty() || it.value.lowercase(Locale.ROOT).contains(q) }
        append("共 ${list.size} 条可读字符串：\n\n")
        list.take(1000).forEach { st ->
            append(String.format(Locale.US, "[%s +0x%06x] %s\n", st.sectionName, st.offset, st.value))
        }
    }

    private fun buildDisasm(info: ElfParser.ElfInfo, q: String): String {
        if (q.isEmpty()) return info.textDisassembly
        return info.textDisassembly.lineSequence()
            .filter { it.startsWith(";") || it.lowercase(Locale.ROOT).contains(q) }
            .joinToString("\n")
    }
}
