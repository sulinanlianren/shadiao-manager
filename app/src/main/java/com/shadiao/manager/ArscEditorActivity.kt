package com.shadiao.manager

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.reandroid.apk.ApkModule
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.value.ValueType
import com.shadiao.manager.repacker.ApkBackupManager
import com.shadiao.manager.repacker.ApkInstaller
import com.shadiao.manager.repacker.ApkRepacker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Arsc 编辑器++ 与 Arsc 资源查询（支持按资源ID/名称/类型/内容检索，支持就地编辑与回编签名）
 */
class ArscEditorActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_APK_PATH = "extra_apk_path"
        const val EXTRA_OUTPUT_DIR = "extra_output_dir"
    }

    data class ArscItem(
        val packageName: String,
        val resourceId: Int,
        val resourceIdHex: String,
        val typeName: String,
        val name: String,
        var valuePreview: String,
        val valueType: ValueType?,
        val editable: Boolean
    )

    private lateinit var apkFile: File
    private lateinit var outputDir: File
    private lateinit var tvTitle: TextView
    private lateinit var tvStats: TextView
    private lateinit var searchInput: EditText
    private lateinit var typeFilterBar: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var listView: ListView
    private lateinit var btnRepack: TextView

    private val allItems = mutableListOf<ArscItem>()
    private val filteredItems = mutableListOf<ArscItem>()
    private val pendingEdits = linkedMapOf<Int, String>()
    private var selectedType: String = "全部"

    private val adapter = object : BaseAdapter() {
        override fun getCount(): Int = filteredItems.size
        override fun getItem(position: Int): Any = filteredItems[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val d = resources.displayMetrics.density
            val item = filteredItems[position]
            val isEdited = pendingEdits.containsKey(item.resourceId)

            val box = (convertView as? LinearLayout) ?: LinearLayout(this@ArscEditorActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((14 * d).toInt(), (9 * d).toInt(), (14 * d).toInt(), (9 * d).toInt())
            }
            box.removeAllViews()
            box.setBackgroundColor(if (isEdited) Color.parseColor("#FFF8E1") else Color.WHITE)

            val topRow = LinearLayout(this@ArscEditorActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            topRow.addView(TextView(this@ArscEditorActivity).apply {
                text = item.resourceIdHex
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                setTextColor(Color.parseColor("#1976D2"))
            })
            topRow.addView(TextView(this@ArscEditorActivity).apply {
                text = "  [${item.typeName}]  "
                textSize = 11.5f
                setTextColor(Color.parseColor("#388E3C"))
            })
            topRow.addView(TextView(this@ArscEditorActivity).apply {
                text = item.name + if (isEdited) "  (已修改)" else ""
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#212121"))
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            box.addView(topRow)

            box.addView(TextView(this@ArscEditorActivity).apply {
                text = item.valuePreview
                textSize = 12.5f
                setTextColor(Color.parseColor("#616161"))
                maxLines = 2
                setPadding(0, (3 * d).toInt(), 0, 0)
            })
            return box
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra(EXTRA_APK_PATH).orEmpty()
        apkFile = File(path)
        outputDir = File(intent.getStringExtra(EXTRA_OUTPUT_DIR).orEmpty().ifBlank { filesDir.absolutePath })

        window.statusBarColor = Color.parseColor("#262626")
        val d = resources.displayMetrics.density

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F5F5F5"))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#262626"))
            setPadding((8 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())
        }
        val btnBack = ImageView(this).apply {
            val sz = (36 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(sz, sz)
            setPadding((6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
            setImageResource(R.drawable.ic_nav_back)
            setColorFilter(Color.WHITE)
            setOnClickListener { finish() }
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8 * d).toInt()
            }
        }
        tvTitle = TextView(this).apply {
            text = "Arsc 编辑器++ (${apkFile.name})"
            textSize = 16f
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            maxLines = 1
        }
        tvStats = TextView(this).apply {
            text = "正在解析 resources.arsc..."
            textSize = 11.5f
            setTextColor(Color.parseColor("#BDBDBD"))
        }
        titleCol.addView(tvTitle)
        titleCol.addView(tvStats)

        btnRepack = TextView(this).apply {
            text = "保存回编"
            textSize = 13.5f
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1976D2"))
            setPadding((12 * d).toInt(), (6 * d).toInt(), (12 * d).toInt(), (6 * d).toInt())
            visibility = View.GONE
            setOnClickListener { repackArscAndSign() }
        }

        topBar.addView(btnBack)
        topBar.addView(titleCol)
        topBar.addView(btnRepack)
        root.addView(topBar)

        searchInput = EditText(this).apply {
            hint = "资源查询：输入资源 ID (0x7f...)、名称或值"
            isSingleLine = true
            textSize = 13.5f
            setBackgroundColor(Color.WHITE)
            setPadding((14 * d).toInt(), (10 * d).toInt(), (14 * d).toInt(), (10 * d).toInt())
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) { applyFilter() }
            })
        }
        root.addView(searchInput)

        val filterScroll = android.widget.HorizontalScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#FAFAFA"))
            isHorizontalScrollBarEnabled = false
        }
        typeFilterBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding((10 * d).toInt(), (6 * d).toInt(), (10 * d).toInt(), (6 * d).toInt())
        }
        filterScroll.addView(typeFilterBar)
        root.addView(filterScroll)

        progressBar = ProgressBar(this).apply {
            setPadding(0, (16 * d).toInt(), 0, (16 * d).toInt())
        }
        root.addView(progressBar)

        listView = ListView(this).apply {
            divider = ColorDrawable(Color.parseColor("#E0E0E0"))
            dividerHeight = 1
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            adapter = this@ArscEditorActivity.adapter
            setOnItemClickListener { _, _, position, _ ->
                showItemDetailOrEdit(filteredItems[position])
            }
        }
        root.addView(listView)
        setContentView(root)

        if (!apkFile.exists()) {
            Toast.makeText(this, "文件不存在：$path", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        loadArscResources()
    }

    private fun loadArscResources() {
        progressBar.visibility = View.VISIBLE
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val parsed = mutableListOf<ArscItem>()
                    if (apkFile.name.endsWith(".arsc", ignoreCase = true)) {
                        val table = TableBlock.load(apkFile)
                        collectFromTable(table, parsed)
                    } else {
                        val module = ApkModule.loadApkFile(apkFile)
                        try {
                            val table = module.tableBlock ?: error("APK 不含 resources.arsc")
                            collectFromTable(table, parsed)
                        } finally {
                            module.close()
                        }
                    }
                    parsed
                }
            }
            progressBar.visibility = View.GONE
            res.onSuccess { list ->
                allItems.clear()
                allItems.addAll(list)
                rebuildTypeChips()
                applyFilter()
            }.onFailure { err ->
                tvStats.text = "解析失败：${err.message}"
                Toast.makeText(this@ArscEditorActivity, "Arsc 解析失败：${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun collectFromTable(table: TableBlock, out: MutableList<ArscItem>) {
        for (pkg in table.listPackages()) {
            val pkgName = pkg.name ?: "pkg"
            val iter = pkg.getResources()
            while (iter.hasNext()) {
                val resEntry = iter.next()
                val resId = resEntry.resourceId
                val hexId = resEntry.hexId ?: "0x%08x".format(resId)
                val typeName = resEntry.type ?: "unknown"
                val resName = resEntry.name ?: hexId
                val defaultEntry = runCatching { resEntry.get() }.getOrNull()
                val resValue = defaultEntry?.resValue
                val vt = resValue?.valueType
                val editable = vt == ValueType.STRING
                val preview = when {
                    resValue == null -> "(空)"
                    vt == ValueType.STRING -> resValue.valueAsString ?: ""
                    vt == ValueType.COLOR_ARGB8 || vt == ValueType.COLOR_RGB8 ||
                        vt == ValueType.COLOR_ARGB4 || vt == ValueType.COLOR_RGB4 ->
                        "#%08X".format(resValue.data)
                    vt == ValueType.BOOLEAN -> (resValue.data != 0).toString()
                    vt == ValueType.DEC -> resValue.data.toString()
                    vt == ValueType.HEX -> "0x%08X".format(resValue.data)
                    vt == ValueType.REFERENCE -> "@0x%08x".format(resValue.data)
                    else -> runCatching { resValue.valueAsString }.getOrNull() ?: "data=0x%08x".format(resValue.data)
                }
                out.add(
                    ArscItem(
                        packageName = pkgName,
                        resourceId = resId,
                        resourceIdHex = hexId,
                        typeName = typeName,
                        name = resName,
                        valuePreview = preview,
                        valueType = vt,
                        editable = editable
                    )
                )
            }
        }
    }

    private fun rebuildTypeChips() {
        val d = resources.displayMetrics.density
        typeFilterBar.removeAllViews()
        val types = listOf("全部") + allItems.map { it.typeName }.distinct().sorted()
        types.forEach { t ->
            val count = if (t == "全部") allItems.size else allItems.count { it.typeName == t }
            val chip = TextView(this).apply {
                text = "$t ($count)"
                textSize = 12f
                val active = (t == selectedType)
                setTextColor(if (active) Color.WHITE else Color.parseColor("#424242"))
                setBackgroundColor(if (active) Color.parseColor("#1976D2") else Color.parseColor("#E0E0E0"))
                setPadding((10 * d).toInt(), (5 * d).toInt(), (10 * d).toInt(), (5 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = (6 * d).toInt() }
                setOnClickListener {
                    selectedType = t
                    rebuildTypeChips()
                    applyFilter()
                }
            }
            typeFilterBar.addView(chip)
        }
    }

    private fun applyFilter() {
        val q = searchInput.text?.toString().orEmpty().trim().lowercase()
        filteredItems.clear()
        for (item in allItems) {
            if (selectedType != "全部" && item.typeName != selectedType) continue
            if (q.isNotEmpty()) {
                val match = item.resourceIdHex.lowercase().contains(q) ||
                    item.name.lowercase().contains(q) ||
                    item.valuePreview.lowercase().contains(q) ||
                    item.typeName.lowercase().contains(q)
                if (!match) continue
            }
            filteredItems.add(item)
        }
        adapter.notifyDataSetChanged()
        tvStats.text = "共 ${allItems.size} 项资源 · 当前显示 ${filteredItems.size} 项" +
            if (pendingEdits.isNotEmpty()) " · 已修改 ${pendingEdits.size} 项" else ""
    }

    private fun showItemDetailOrEdit(item: ArscItem) {
        val d = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (14 * d).toInt(), (20 * d).toInt(), (8 * d).toInt())
        }
        box.addView(TextView(this).apply {
            text = "ID：${item.resourceIdHex}\n包名：${item.packageName}\n类型：${item.typeName}\n名称：${item.name}\n值类型：${item.valueType?.name ?: "未知"}"
            textSize = 13f
            setTextColor(Color.parseColor("#424242"))
        })

        if (item.editable && !apkFile.name.endsWith(".arsc", ignoreCase = true)) {
            val edit = EditText(this).apply {
                setText(pendingEdits[item.resourceId] ?: item.valuePreview)
                textSize = 14f
                setTextColor(Color.parseColor("#212121"))
            }
            box.addView(TextView(this).apply {
                text = "\n编辑字符串值："
                textSize = 13f
                setTextColor(Color.parseColor("#1976D2"))
            })
            box.addView(edit)

            AlertDialog.Builder(this)
                .setTitle("编辑资源：${item.name}")
                .setView(box)
                .setPositiveButton("应用修改") { _, _ ->
                    val newVal = edit.text?.toString().orEmpty()
                    pendingEdits[item.resourceId] = newVal
                    item.valuePreview = newVal
                    btnRepack.visibility = View.VISIBLE
                    applyFilter()
                }
                .setNegativeButton("取消", null)
                .show()
        } else {
            box.addView(TextView(this).apply {
                text = "\n当前值：\n${item.valuePreview}"
                textSize = 13.5f
                setTextIsSelectable(true)
                setTextColor(Color.parseColor("#212121"))
            })
            AlertDialog.Builder(this)
                .setTitle("资源详情：${item.name}")
                .setView(box)
                .setPositiveButton("确定", null)
                .show()
        }
    }

    private fun repackArscAndSign() {
        if (pendingEdits.isEmpty()) return
        progressBar.visibility = View.VISIBLE
        Toast.makeText(this, "正在回编 resources.arsc 并签名...", Toast.LENGTH_SHORT).show()

        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                    val workDir = File(cacheDir, "arsc_edit_work").apply { mkdirs() }
                    val unsignedApk = File(workDir, "${apkFile.nameWithoutExtension}_arsc_unsigned.apk")
                    val outDir = if (outputDir.canWrite()) outputDir else File(filesDir, "repacked").apply { mkdirs() }
                    val finalApk = File(outDir, "${apkFile.nameWithoutExtension}_arsc_edited.apk")

                    val module = ApkModule.loadApkFile(apkFile)
                    try {
                        val table = module.tableBlock ?: error("APK 不含 resources.arsc")
                        for (pkg in table.listPackages()) {
                            val iter = pkg.getResources()
                            while (iter.hasNext()) {
                                val resEntry = iter.next()
                                val edited = pendingEdits[resEntry.resourceId] ?: continue
                                val defaultEntry = runCatching { resEntry.get() }.getOrNull() ?: continue
                                val rv = defaultEntry.resValue ?: continue
                                if (rv.valueType == ValueType.STRING) {
                                    rv.setValueAsString(edited)
                                }
                            }
                        }
                        table.refresh()
                        module.writeApk(unsignedApk)
                    } finally {
                        module.close()
                    }

                    val repacker = ApkRepacker()
                    repacker.openBundledKeystore(this@ArscEditorActivity).use { ks ->
                        repacker.repackAndSign(unsignedApk, finalApk, emptyMap(), ks)
                    }
                    unsignedApk.delete()
                    finalApk
                }
            }
            progressBar.visibility = View.GONE
            res.onSuccess { outApk ->
                pendingEdits.clear()
                btnRepack.visibility = View.GONE
                applyFilter()
                AlertDialog.Builder(this@ArscEditorActivity)
                    .setTitle("Arsc 回编与签名完成")
                    .setMessage("输出 APK：\n${outApk.absolutePath}")
                    .setPositiveButton("立即安装") { _, _ ->
                        if (ApkInstaller.canInstallPackages(this@ArscEditorActivity)) {
                            ApkInstaller.installApk(this@ArscEditorActivity, outApk)
                        } else {
                            ApkInstaller.openUnknownSourcesSettings(this@ArscEditorActivity)
                        }
                    }
                    .setNegativeButton("关闭", null)
                    .show()
            }.onFailure { err ->
                AlertDialog.Builder(this@ArscEditorActivity)
                    .setTitle("Arsc 回编失败")
                    .setMessage(err.message ?: "未知错误")
                    .setPositiveButton("知道了", null)
                    .show()
            }
        }
    }
}
