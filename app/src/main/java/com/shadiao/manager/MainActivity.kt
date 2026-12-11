package com.shadiao.manager

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Spinner
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.lifecycleScope
import com.shadiao.manager.browser.BuiltInFileKind
import com.shadiao.manager.browser.DefaultOpenManager
import com.shadiao.manager.browser.DualPaneFsManager
import com.shadiao.manager.browser.UriPathResolver
import com.shadiao.manager.browser.FilePropertiesHelper
import com.shadiao.manager.browser.ArchiveFormat
import com.shadiao.manager.browser.BatchRenameEngine
import com.shadiao.manager.browser.FileTypeDetector
import com.shadiao.manager.browser.FolderSyncEngine
import com.shadiao.manager.browser.MultiArchiveEngine
import com.shadiao.manager.browser.EntryType
import com.shadiao.manager.browser.HistoryFavoritesManager
import com.shadiao.manager.browser.MtSearchHit
import com.shadiao.manager.browser.MtSearchDialogs
import com.shadiao.manager.browser.HistoryItem
import com.shadiao.manager.browser.PaneAdapter
import com.shadiao.manager.browser.PaneItem
import com.shadiao.manager.browser.RecycleBinManager
import com.shadiao.manager.browser.RootShellHelper
import com.shadiao.manager.repacker.ApkDataReuseOptimizer
import com.shadiao.manager.repacker.ApkFileProviderInjector
import com.shadiao.manager.repacker.ApkSignatureBypassPatcher
import com.shadiao.manager.repacker.ApkZipAligner
import com.shadiao.manager.repacker.DexLogInjector
import com.shadiao.manager.decompiler.DecompilerEngine
import com.shadiao.manager.decompiler.DexClassItem
import com.shadiao.manager.decompiler.DexGlobalSearcher
import com.shadiao.manager.decompiler.DexStringDecoder
import com.shadiao.manager.decompiler.DexRepartitioner
import com.shadiao.manager.decompiler.AxmlSearchMode
import com.shadiao.manager.decompiler.XmlResourceDecoder
import com.shadiao.manager.repacker.ApksConverter
import com.shadiao.manager.repacker.DexRepairHelper
import com.shadiao.manager.parser.ApkInfo
import com.shadiao.manager.parser.ApkInspectionNotices
import com.shadiao.manager.parser.ApkParser
import com.shadiao.manager.parser.ApkRiskDetector
import com.shadiao.manager.repacker.ApkBackupManager
import com.shadiao.manager.repacker.ApkBinaryResourceEngine
import com.shadiao.manager.repacker.ApkInstaller
import com.shadiao.manager.repacker.ApkRepacker
import com.shadiao.manager.repacker.ApkXmlTools
import com.shadiao.manager.repacker.BackupEntry
import com.shadiao.manager.settings.AppRuntimeLogger
import com.shadiao.manager.settings.AppSettings
import rikka.shizuku.Shizuku
import com.shadiao.manager.settings.BookmarkItem
import com.shadiao.manager.settings.AboutActivity
import com.shadiao.manager.settings.ThemeHelper
import com.shadiao.manager.settings.UserGuideActivity
import com.shadiao.manager.settings.CreditsActivity
import com.shadiao.manager.settings.SettingsActivity
import com.shadiao.manager.settings.SortBy
import com.shadiao.manager.ui.GridMenuAction
import com.shadiao.manager.ui.ApkFunctionDialogs
import com.shadiao.manager.ui.MtDialogs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale
import java.util.zip.ZipFile

data class PaneLocation(
    val localDir: File,
    val openedApk: File? = null,
    val apkSubDir: String = ""
) {
    val isInsideApk: Boolean get() = openedApk != null

    fun displayPath(): String {
        return if (openedApk != null) {
            if (apkSubDir.isEmpty()) "${openedApk.absolutePath}!/"
            else "${openedApk.absolutePath}!/$apkSubDir"
        } else {
            val p = localDir.absolutePath
            if (p.endsWith("/")) p else "$p/"
        }
    }
}

class PaneState(var location: PaneLocation) {
    var items: List<PaneItem> = emptyList()
    var folderCount: Int = 0
    var fileCount: Int = 0
    var filterQuery: String = ""
    val backStack = ArrayDeque<PaneLocation>()
    val forwardStack = ArrayDeque<PaneLocation>()
    var selectionMode: Boolean = false
    val selectedPaths = linkedSetOf<String>()
    var lastSelectedPos: Int = -1
    var pendingLocatePath: String? = null
    var loadGeneration: Int = 0
    var lastLocateAtMs: Long = 0L
}

class MainActivity : AppCompatActivity() {

    private lateinit var drawerLayout: DrawerLayout
    private var firstLaunchAboutDialog: AlertDialog? = null
    private val handledLocateIntents = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Intent, Boolean>())
    private lateinit var topPathText: TextView
    private lateinit var topStatsText: TextView
    private lateinit var activeFilterBanner: TextView
    private lateinit var leftIndicator: View
    private lateinit var rightIndicator: View
    private lateinit var leftListView: ListView
    private lateinit var rightListView: ListView

    private lateinit var drawerRootProgress: ProgressBar
    private lateinit var drawerRootStats: TextView
    private lateinit var drawerInternalProgress: ProgressBar
    private lateinit var drawerInternalStats: TextView
    private lateinit var drawerBookmarksContainer: LinearLayout
    private lateinit var drawerToolsContainer: LinearLayout

    private lateinit var leftAdapter: PaneAdapter
    private lateinit var rightAdapter: PaneAdapter
    private lateinit var appSettings: AppSettings

    private val fsManager = DualPaneFsManager()
    private val apkParser = ApkParser()
    private val riskDetector = ApkRiskDetector()
    private val decompilerEngine = DecompilerEngine()
    private val dexSearcher = DexGlobalSearcher(decompilerEngine)

    private lateinit var leftPane: PaneState
    private lateinit var rightPane: PaneState
    private var activeSide: Int = 0
    private var lastInspectedApk: File? = null
    private var lastSearchHits: List<MtSearchHit> = emptyList()
    private var bottomSwipeStartY = 0f
    private var bottomSwipeTracking = false
    private lateinit var bottomBarView: View
    private var multiSelectBar: LinearLayout? = null
    private var multiSelectCountTv: TextView? = null
    private var isAppUnlocked: Boolean = false

    private val shizukuRootListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == 3001) {
            AppRuntimeLogger.i("RootShell", "Shizuku 根目录授权回调 grantResult=$grantResult")
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this, "已通过 Shizuku 授权进入 /", Toast.LENGTH_SHORT).show()
                navigateTo(activeSide, PaneLocation(File("/")))
            } else {
                Toast.makeText(this, "Shizuku 权限被拒绝", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val pickApkLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            importUriApkAndInspect(uri)
        }
    }

    private val requestLegacyStorageLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshBothPanes()
        applyThemeColors()
    }

    private val installedAppsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val data = result.data
            val inspectPath = data?.getStringExtra(InstalledAppsActivity.EXTRA_SELECTED_APK_PATH)
            val locatePath = data?.getStringExtra(InstalledAppsActivity.EXTRA_LOCATE_APK_PATH)
            if (!inspectPath.isNullOrBlank()) {
                val f = File(inspectPath)
                if (f.exists()) inspectApkCard(activeSide, f)
            } else if (!locatePath.isNullOrBlank()) {
                locateFileInPane(activeSide, File(locatePath))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        AppRuntimeLogger.init(this)
        appSettings = AppSettings(this)
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuRootListener) }
        applySavedTheme()
        super.onCreate(savedInstanceState)
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, true)
        setContentView(R.layout.activity_main)
        window.statusBarColor = Color.parseColor("#262626")
        if (appSettings.appLockPin.isNotEmpty() && !isAppUnlocked) {
            showAppLockPrompt()
        } else {
            isAppUnlocked = true
        }

        drawerLayout = findViewById(R.id.drawerLayout)
        topPathText = findViewById(R.id.topPathText)
        topStatsText = findViewById(R.id.topStatsText)
        activeFilterBanner = findViewById(R.id.activeFilterBanner)
        leftIndicator = findViewById(R.id.leftIndicator)
        rightIndicator = findViewById(R.id.rightIndicator)
        leftListView = findViewById(R.id.leftListView)
        rightListView = findViewById(R.id.rightListView)

        drawerRootProgress = findViewById(R.id.drawerRootProgress)
        drawerRootStats = findViewById(R.id.drawerRootStats)
        drawerInternalProgress = findViewById(R.id.drawerInternalProgress)
        drawerInternalStats = findViewById(R.id.drawerInternalStats)
        drawerBookmarksContainer = findViewById(R.id.drawerBookmarksContainer)
        drawerToolsContainer = findViewById(R.id.drawerToolsContainer)

        leftAdapter = PaneAdapter(this, fsManager)
        rightAdapter = PaneAdapter(this, fsManager)
        leftListView.adapter = leftAdapter
        rightListView.adapter = rightAdapter

        val leftStart = resolveStartDir(appSettings.leftHomePath)
        val rightStart = resolveStartDir(appSettings.rightHomePath)
        leftPane = PaneState(PaneLocation(leftStart))
        rightPane = PaneState(PaneLocation(rightStart))

        leftListView.setOnItemClickListener { _, _, position, _ ->
            setActiveSide(0)
            onPaneItemClicked(0, position)
        }
        rightListView.setOnItemClickListener { _, _, position, _ ->
            setActiveSide(1)
            onPaneItemClicked(1, position)
        }
        leftListView.setOnItemLongClickListener { _, _, position, _ ->
            setActiveSide(0)
            onPaneItemLongClicked(0, position)
            true
        }
        rightListView.setOnItemLongClickListener { _, _, position, _ ->
            setActiveSide(1)
            onPaneItemLongClicked(1, position)
            true
        }
        attachHorizontalSwipeSelect(leftListView, 0)
        attachHorizontalSwipeSelect(rightListView, 1)

        findViewById<ImageView>(R.id.btnMenu).setOnClickListener {
            refreshDrawerContent()
            drawerLayout.openDrawer(GravityCompat.START)
        }
        findViewById<LinearLayout>(R.id.topPathClickArea).setOnClickListener {
            showJumpPathDialog()
        }
        findViewById<ImageView>(R.id.btnMore).setOnClickListener { anchor ->
            showTopRightPopupMenu(anchor)
        }
        activeFilterBanner.setOnClickListener {
            getPane(activeSide).filterQuery = ""
            loadPane(activeSide)
        }

        findViewById<LinearLayout>(R.id.drawerRootStorage).setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
            openRootDirectoryWithCheck(forceRefresh = false)
        }
        findViewById<LinearLayout>(R.id.drawerInternalStorage).setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
            navigateTo(activeSide, PaneLocation(resolveInitialDirectory()))
        }
        findViewById<ImageView>(R.id.btnDrawerMore).setOnClickListener {
            showDrawerMorePopup()
        }

        findViewById<ImageView>(R.id.btnNavBack).setOnClickListener { navigateBack(activeSide) }
        findViewById<ImageView>(R.id.btnNavForward).setOnClickListener { navigateForward(activeSide) }
        findViewById<ImageView>(R.id.btnNavAdd).setOnClickListener { showCreateDialog(activeSide) }
        findViewById<ImageView>(R.id.btnNavAdd).setOnLongClickListener {
            openRecentBookmarksSheet()
            true
        }
        findViewById<ImageView>(R.id.btnNavSync).setOnClickListener { swapPanes() }
        findViewById<ImageView>(R.id.btnNavSync).setOnLongClickListener {
            syncInactivePaneToActive()
            true
        }
        findViewById<ImageView>(R.id.btnNavUp).setOnClickListener { navigateUp(activeSide) }

        bottomBarView = findViewById(R.id.bottomBar)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (drawerLayout.isDrawerOpen(GravityCompat.START)) {
                    drawerLayout.closeDrawer(GravityCompat.START)
                    return
                }
                val pane = getPane(activeSide)
                if (pane.selectionMode) {
                    exitSelectionMode(activeSide)
                    return
                }
                if (pane.filterQuery.isNotEmpty()) {
                    pane.filterQuery = ""
                    loadPane(activeSide)
                    return
                }
                if (pane.location.isInsideApk || pane.backStack.isNotEmpty()) {
                    if (pane.backStack.isNotEmpty()) {
                        navigateBack(activeSide)
                    } else {
                        navigateUp(activeSide)
                    }
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        applyAdapterSettings()
        setActiveSide(0)
        refreshDrawerContent()
        refreshBothPanes()
        val verName = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "3.8.9"
        findViewById<TextView>(R.id.drawerSubtitle)?.text = "v$verName · 免费开源逆向工具"
        findViewById<View>(R.id.drawerHeaderBox)?.setOnClickListener {
            drawerLayout.closeDrawer(GravityCompat.START)
            startActivity(Intent(this, AboutActivity::class.java))
        }
        checkStoragePermissionHint()
        handleIncomingLocateIntent(intent)
        showFirstLaunchAboutDialogIfNeeded(verName)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (::bottomBarView.isInitialized) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val loc = IntArray(2)
                    bottomBarView.getLocationOnScreen(loc)
                    val topY = loc[1].toFloat()
                    if (ev.rawY >= topY - 12f) {
                        bottomSwipeStartY = ev.rawY
                        bottomSwipeTracking = true
                    } else {
                        bottomSwipeTracking = false
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (bottomSwipeTracking) {
                        val dy = bottomSwipeStartY - ev.rawY
                        val threshold = 48f * resources.displayMetrics.density
                        if (dy > threshold) {
                            bottomSwipeTracking = false
                            openRecentBookmarksSheet()
                            val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                            super.dispatchTouchEvent(cancel)
                            cancel.recycle()
                            return true
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    bottomSwipeTracking = false
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        runCatching {
            if (firstLaunchAboutDialog?.isShowing == true) {
                firstLaunchAboutDialog?.dismiss()
            }
        }
        firstLaunchAboutDialog = null
        super.onDestroy()
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuRootListener) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingLocateIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        applyThemeColors()
        applyAdapterSettings()
        val initial = resolveInitialDirectory()
        val now = System.currentTimeMillis()
        val leftLocating = leftPane.pendingLocatePath != null || (now - leftPane.lastLocateAtMs) < 1500L
        if (!leftLocating && hasStorageAccess() && leftPane.location.localDir == filesDir && initial != filesDir && appSettings.leftHomePath.isEmpty()) {
            leftPane.location = PaneLocation(initial)
            rightPane.location = PaneLocation(initial)
        }
        refreshDrawerContent()
        if (!leftLocating) {
            loadPane(0)
        }
        val rightLocating = rightPane.pendingLocatePath != null || (now - rightPane.lastLocateAtMs) < 1500L
        if (!rightLocating) {
            loadPane(1)
        }
    }

    private fun defaultBookmarks(): List<BookmarkItem> = listOfNotNull(
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)?.let {
            BookmarkItem("Download", it.absolutePath)
        },
        BookmarkItem("重打包与备份目录", filesDir.absolutePath)
    )

    private fun openRecentBookmarksSheet() {
        MtDialogs.showRecentBookmarksBottomSheet(
            context = this,
            settings = appSettings,
            defaultBookmarks = defaultBookmarks()
        ) { path ->
            jumpToRawPath(path)
        }
    }

    private fun applySavedTheme() {
        ThemeHelper.applyNightMode(appSettings.themeMode)
        applyThemeColors()
    }

    private fun applyThemeColors() {
        if (!::leftListView.isInitialized) return
        val dark = ThemeHelper.isDarkMode(this)
        val paneBg = Color.parseColor(if (dark) "#121418" else "#FFFFFF")
        val barBg = Color.parseColor(if (dark) "#1E222A" else "#F5F5F5")
        leftListView.setBackgroundColor(paneBg)
        rightListView.setBackgroundColor(paneBg)
        bottomBarView.setBackgroundColor(barBg)
        leftAdapter.isDarkMode = dark
        rightAdapter.isDarkMode = dark
        leftAdapter.notifyDataSetChanged()
        rightAdapter.notifyDataSetChanged()
    }

    private fun applyAdapterSettings() {
        listOf(leftAdapter, rightAdapter).forEach { adapter ->
            adapter.listDensity = appSettings.listDensity
            adapter.maxNameLines = appSettings.maxNameLines
            adapter.datePattern = appSettings.datePattern
        }
    }

    private fun resolveStartDir(savedPath: String): File {
        if (savedPath.isNotEmpty()) {
            val f = File(savedPath)
            if (f.exists() && f.isDirectory && f.canRead()) return f
        }
        return resolveInitialDirectory()
    }

    private fun resolveInitialDirectory(): File {
        val sdcard = Environment.getExternalStorageDirectory()
        if (sdcard != null && sdcard.exists() && sdcard.canRead()) {
            val list = sdcard.listFiles()
            if (list != null) return sdcard
        }
        return getExternalFilesDir(null) ?: filesDir
    }

    private fun hasStorageAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun checkStoragePermissionHint() {
        if (hasStorageAccess()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            AlertDialog.Builder(this)
                .setTitle("需要存储访问权限")
                .setMessage("为了浏览 /storage/emulated/0/ 中的目录和 APK，请授予“所有文件访问权限”。")
                .setPositiveButton("去授权") { _, _ -> requestAllFilesPermission() }
                .setNegativeButton("先用应用目录", null)
                .show()
        } else {
            requestLegacyStorageLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }

    private fun requestAllFilesPermission() {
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
            requestLegacyStorageLauncher.launch(
                arrayOf(
                    Manifest.permission.READ_EXTERNAL_STORAGE,
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                )
            )
        }
    }

    private fun getPane(side: Int): PaneState = if (side == 0) leftPane else rightPane

    private fun setActiveSide(side: Int) {
        activeSide = side
        leftIndicator.visibility = View.GONE
        rightIndicator.visibility = View.GONE
        updateTopHeader()
    }

    private fun updateTopHeader() {
        val pane = getPane(activeSide)
        topPathText.text = pane.location.displayPath()
        val storageText = formatStorageSummary(pane.location.localDir)
        topStatsText.text = "文件夹: ${pane.folderCount}  文件: ${pane.fileCount}  储存: $storageText"
        if (pane.filterQuery.isNotEmpty()) {
            activeFilterBanner.visibility = View.VISIBLE
            activeFilterBanner.text = "当前过滤：\"${pane.filterQuery}\"（点击清除）"
        } else {
            activeFilterBanner.visibility = View.GONE
        }
    }

    private fun formatStorageSummary(dir: File): String {
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            val total = stat.totalBytes.toDouble()
            val used = (stat.totalBytes - stat.availableBytes).toDouble()
            val gb = 1024.0 * 1024.0 * 1024.0
            String.format(Locale.US, "%.2fG/%.2fG", used / gb, total / gb)
        }.getOrDefault("--/--")
    }

    private fun refreshBothPanes() {
        loadPane(0)
        loadPane(1)
    }

    private fun loadPane(side: Int) {
        val pane = getPane(side)
        val loc = pane.location
        val adapter = if (side == 0) leftAdapter else rightAdapter
        val gen = ++pane.loadGeneration

        lifecycleScope.launch {
            val listing = withContext(Dispatchers.IO) {
                runCatching {
                    if (loc.openedApk != null && loc.openedApk.exists()) {
                        fsManager.listInsideApk(loc.openedApk, loc.apkSubDir, pane.filterQuery)
                    } else {
                        fsManager.listLocalDirectory(
                            dir = loc.localDir,
                            showHidden = appSettings.showHiddenFiles,
                            sortBy = appSettings.sortBy,
                            ascending = appSettings.sortAscending,
                            filterQuery = pane.filterQuery
                        )
                    }
                }.getOrNull()
            }
            if (gen != pane.loadGeneration) return@launch
            if (listing != null) {
                pane.items = listing.items
                pane.folderCount = listing.folderCount
                pane.fileCount = listing.fileCount
                val locateTarget = pane.pendingLocatePath
                if (locateTarget != null) {
                    pane.pendingLocatePath = null
                    val targetName = File(locateTarget).name
                    val idx = pane.items.indexOfFirst {
                        !it.isParentLink && (it.path == locateTarget || it.name == targetName)
                    }
                    if (idx >= 0) {
                        adapter.highlightedPath = pane.items[idx].path
                        adapter.submitList(listing.items)
                        val lv = if (side == 0) leftListView else rightListView
                        val scrollAction = Runnable {
                            val offset = if (lv.height > 0) lv.height / 3 else 240
                            lv.setSelectionFromTop(idx, offset)
                        }
                        lv.post(scrollAction)
                        lv.postDelayed(scrollAction, 120)
                        lv.postDelayed(scrollAction, 300)
                    } else {
                        adapter.highlightedPath = null
                        adapter.submitList(listing.items)
                    }
                } else {
                    adapter.submitList(listing.items)
                }
            } else {
                pane.items = emptyList()
                pane.folderCount = 0
                pane.fileCount = 0
                adapter.submitList(emptyList())
            }
            if (side == activeSide) {
                updateTopHeader()
            }
        }
    }

    private fun navigateTo(side: Int, target: PaneLocation, recordHistory: Boolean = true) {
        val pane = getPane(side)
        if (pane.selectionMode) exitSelectionMode(side)
        if (recordHistory && pane.location != target) {
            pane.backStack.addLast(pane.location)
            if (pane.backStack.size > 40) pane.backStack.removeFirst()
            pane.forwardStack.clear()
        }
        if (pane.pendingLocatePath == null) {
            (if (side == 0) leftAdapter else rightAdapter).highlightedPath = null
        }
        pane.filterQuery = ""
        pane.location = target
        appSettings.recordRecentPath(target.openedApk?.absolutePath ?: target.localDir.absolutePath)
        loadPane(side)
    }

    private fun navigateBack(side: Int) {
        val pane = getPane(side)
        if (pane.backStack.isEmpty()) {
            Toast.makeText(this, "没有上一页记录", Toast.LENGTH_SHORT).show()
            return
        }
        pane.forwardStack.addLast(pane.location)
        pane.filterQuery = ""
        pane.location = pane.backStack.removeLast()
        loadPane(side)
    }

    private fun navigateForward(side: Int) {
        val pane = getPane(side)
        if (pane.forwardStack.isEmpty()) {
            Toast.makeText(this, "没有下一页记录", Toast.LENGTH_SHORT).show()
            return
        }
        pane.backStack.addLast(pane.location)
        pane.filterQuery = ""
        pane.location = pane.forwardStack.removeLast()
        loadPane(side)
    }

    private fun navigateUp(side: Int) {
        val pane = getPane(side)
        val loc = pane.location
        if (loc.isInsideApk) {
            if (loc.apkSubDir.isEmpty()) {
                navigateTo(side, PaneLocation(localDir = loc.localDir))
            } else {
                val parentSub = loc.apkSubDir.substringBeforeLast('/', "")
                navigateTo(side, loc.copy(apkSubDir = parentSub))
            }
        } else {
            val parent = loc.localDir.parentFile
            if (parent == null) {
                Toast.makeText(this, "已到达系统根目录 /", Toast.LENGTH_SHORT).show()
            } else if (parent.canRead()) {
                navigateTo(side, PaneLocation(localDir = parent))
            } else {
                lifecycleScope.launch {
                    val hasRoot = withContext(Dispatchers.IO) { RootShellHelper.hasRootAccess() }
                    if (hasRoot) {
                        navigateTo(side, PaneLocation(localDir = parent))
                    } else {
                        Toast.makeText(this@MainActivity, "无权访问上级目录（需要 Root 权限）", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun syncInactivePaneToActive() {
        val activeLoc = getPane(activeSide).location
        val otherSide = 1 - activeSide
        navigateTo(otherSide, activeLoc)
        Toast.makeText(this, "已同步路径到另一侧窗口", Toast.LENGTH_SHORT).show()
    }

    private fun swapPanes() {
        val leftLoc = leftPane.location
        val rightLoc = rightPane.location
        val leftFilter = leftPane.filterQuery
        val rightFilter = rightPane.filterQuery
        val leftBack = leftPane.backStack.toList()
        val rightBack = rightPane.backStack.toList()
        val leftFwd = leftPane.forwardStack.toList()
        val rightFwd = rightPane.forwardStack.toList()

        leftPane.location = rightLoc
        rightPane.location = leftLoc
        leftPane.filterQuery = rightFilter
        rightPane.filterQuery = leftFilter
        leftPane.backStack.clear()
        leftPane.backStack.addAll(rightBack)
        rightPane.backStack.clear()
        rightPane.backStack.addAll(leftBack)
        leftPane.forwardStack.clear()
        leftPane.forwardStack.addAll(rightFwd)
        rightPane.forwardStack.clear()
        rightPane.forwardStack.addAll(leftFwd)

        setActiveSide(1 - activeSide)
        refreshBothPanes()
        Toast.makeText(this, "已交换左右窗口", Toast.LENGTH_SHORT).show()
    }

    private fun jumpToRawPath(raw: String) {
        val target = File(raw)
        when {
            target.exists() && target.isDirectory && target.canRead() -> {
                navigateTo(activeSide, PaneLocation(target))
            }
            target.exists() && target.isFile && target.name.endsWith(".apk", ignoreCase = true) -> {
                val parent = target.parentFile ?: getPane(activeSide).location.localDir
                navigateTo(activeSide, PaneLocation(localDir = parent, openedApk = target))
            }
            target.exists() && target.isFile -> {
                locateFileInPane(activeSide, target)
            }
            else -> {
                lifecycleScope.launch {
                    val isRootDir = withContext(Dispatchers.IO) { RootShellHelper.isDirectory(raw) }
                    if (isRootDir) {
                        navigateTo(activeSide, PaneLocation(target))
                    } else {
                        Toast.makeText(this@MainActivity, "路径不存在或无权限访问：$raw", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    private fun showJumpPathDialog() {
        val d = resources.displayMetrics.density
        val current = getPane(activeSide).location.displayPath()
        val input = EditText(this).apply {
            setText(current)
            setSelection(0, current.length)
            isSingleLine = true
            textSize = 15f
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (10 * d).toInt(), (20 * d).toInt(), (4 * d).toInt())
            addView(input)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("跳转")
            .setView(box)
            .setNeutralButton("粘贴", null)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ ->
                val raw = input.text?.toString().orEmpty().trim()
                if (raw.isNotEmpty()) jumpToRawPath(raw)
            }
            .create()

        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty().trim()
            if (clipText.isNotEmpty()) {
                input.setText(clipText)
                input.setSelection(clipText.length)
            } else {
                Toast.makeText(this, "剪贴板为空", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // 1:1 复刻录屏 00:05-00:06 右上角带矢量图标悬浮菜单
    private fun showTopRightPopupMenu(anchor: View) {
        val d = resources.displayMetrics.density
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_dialog_rounded)
            elevation = 12 * d
            setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
        }

        val popup = PopupWindow(
            card,
            (196 * d).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            true
        ).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = 12 * d
        }

        fun addMenuItem(iconRes: Int, label: String, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * d).toInt(), (11 * d).toInt(), (16 * d).toInt(), (11 * d).toInt())
                val ta = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                background = ta.getDrawable(0)
                ta.recycle()
                setOnClickListener {
                    popup.dismiss()
                    onClick()
                }
            }
            val iconIv = ImageView(this).apply {
                val sz = (20 * d).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                setImageResource(iconRes)
            }
            val labelTv = TextView(this).apply {
                text = label
                textSize = 15f
                setTextColor(Color.parseColor("#212121"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (14 * d).toInt()
                }
            }
            row.addView(iconIv)
            row.addView(labelTv)
            card.addView(row)
        }

        addMenuItem(R.drawable.ic_drawer_refresh, "刷新") { refreshBothPanes() }
        addMenuItem(R.drawable.ic_drawer_search, "搜索") { showWildcardSearchDialog() }
        if (lastSearchHits.isNotEmpty()) {
            addMenuItem(R.drawable.ic_drawer_search, "搜索结果") { openLastSearchResults() }
        }
        addMenuItem(R.drawable.ic_drawer_filter, "过滤") { showFilterDialog() }
        addMenuItem(R.drawable.ic_drawer_sort, "排序方式") { showSortDialog() }
        addMenuItem(
            R.drawable.ic_drawer_info,
            if (appSettings.showHiddenFiles) "隐藏文件 (已开启)" else "隐藏文件 (已关闭)"
        ) {
            appSettings.showHiddenFiles = !appSettings.showHiddenFiles
            refreshBothPanes()
        }
        addMenuItem(R.drawable.ic_drawer_bookmark, "添加书签") { showAddBookmarkDialog() }
        addMenuItem(R.drawable.ic_drawer_home, "设为首页") { setCurrentAsHome() }
        addMenuItem(R.drawable.ic_mt_folder, "多选模式") { enterSelectionMode(activeSide, null, -1) }
        addMenuItem(R.drawable.ic_action_rename, "批量重命名...") { showBatchRenameDialog(activeSide) }
        addMenuItem(R.drawable.ic_nav_swap, "文件夹对比与同步") { showFolderSyncDialog() }
        addMenuItem(R.drawable.ic_nav_swap, "交换窗口") { swapPanes() }
        addMenuItem(R.drawable.ic_drawer_settings, "设置") {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        addMenuItem(R.drawable.ic_drawer_info, "使用帮助") {
            startActivity(Intent(this, UserGuideActivity::class.java))
        }
        addMenuItem(R.drawable.ic_drawer_info, "关于软件") {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        addMenuItem(R.drawable.ic_drawer_exit, "退出") { finishAffinity() }

        popup.showAsDropDown(anchor, -(144 * d).toInt(), -(44 * d).toInt())
    }

    private fun showWildcardSearchDialog() {
        val loc = getPane(activeSide).location
        if (loc.isInsideApk) {
            loc.openedApk?.let { showGlobalDexSearchDialog(it) }
            return
        }
        MtSearchDialogs.showSearchInputDialog(this, loc.localDir) { req ->
            MtSearchDialogs.executeSearchWithProgress(this, lifecycleScope, req) { hits ->
                lastSearchHits = hits
                if (hits.isEmpty()) {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("搜索结果(0)")
                        .setMessage("未找到匹配 \"${req.query}\" 的文件或目录。")
                        .setPositiveButton("确定", null)
                        .show()
                } else {
                    openLastSearchResults()
                }
            }
        }
    }

    private fun openLastSearchResults() {
        if (lastSearchHits.isEmpty()) return
        MtSearchDialogs.showSearchResultsDialog(
            context = this,
            hits = lastSearchHits,
            datePattern = appSettings.datePattern,
            onPickHit = { hit ->
                val f = hit.file
                if (f.isDirectory) {
                    navigateTo(activeSide, PaneLocation(f))
                } else {
                    locateFileInPane(activeSide, f)
                    if (f.name.endsWith(".apk", ignoreCase = true)) {
                        inspectApkCard(activeSide, f)
                    } else {
                        showOpenWithForLocalFile(activeSide, f)
                    }
                }
            },
            onClearResults = {
                lastSearchHits = emptyList()
                Toast.makeText(this, "已清除搜索结果", Toast.LENGTH_SHORT).show()
            }
        )
    }

    private fun showFilterDialog() {
        val pane = getPane(activeSide)
        val input = EditText(this).apply {
            setText(pane.filterQuery)
            hint = "输入文件名关键词进行过滤（留空清除）"
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("过滤当前列表")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                pane.filterQuery = input.text?.toString().orEmpty().trim()
                loadPane(activeSide)
            }
            .setNeutralButton("清除") { _, _ ->
                pane.filterQuery = ""
                loadPane(activeSide)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showSortDialog() {
        val options = arrayOf(
            "按名称 (A → Z)",
            "按名称 (Z → A)",
            "按修改时间 (新 → 旧)",
            "按修改时间 (旧 → 新)",
            "按大小 (大 → 小)",
            "按大小 (小 → 大)",
            "按类型 (A → Z)"
        )
        AlertDialog.Builder(this)
            .setTitle("排序方式")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> { appSettings.sortBy = SortBy.NAME; appSettings.sortAscending = true }
                    1 -> { appSettings.sortBy = SortBy.NAME; appSettings.sortAscending = false }
                    2 -> { appSettings.sortBy = SortBy.TIME; appSettings.sortAscending = false }
                    3 -> { appSettings.sortBy = SortBy.TIME; appSettings.sortAscending = true }
                    4 -> { appSettings.sortBy = SortBy.SIZE; appSettings.sortAscending = false }
                    5 -> { appSettings.sortBy = SortBy.SIZE; appSettings.sortAscending = true }
                    6 -> { appSettings.sortBy = SortBy.TYPE; appSettings.sortAscending = true }
                }
                refreshBothPanes()
            }
            .show()
    }

    private fun showAddBookmarkDialog() {
        val dir = getPane(activeSide).location.localDir
        val input = EditText(this).apply {
            setText(dir.name.ifBlank { dir.absolutePath })
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("添加书签")
            .setMessage("路径：${dir.absolutePath}")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                appSettings.addBookmark(input.text?.toString().orEmpty(), dir.absolutePath)
                refreshDrawerContent()
                Toast.makeText(this, "已添加到侧边栏书签", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun setCurrentAsHome() {
        val path = getPane(activeSide).location.localDir.absolutePath
        if (activeSide == 0) {
            appSettings.leftHomePath = path
            Toast.makeText(this, "已将左窗口首页设为：$path", Toast.LENGTH_SHORT).show()
        } else {
            appSettings.rightHomePath = path
            Toast.makeText(this, "已将右窗口首页设为：$path", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDrawerMorePopup() {
        val options = arrayOf(
            "添加当前路径为书签",
            "使用帮助",
            "打开设置"
        )
        AlertDialog.Builder(this)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showAddBookmarkDialog()
                    1 -> {
                        drawerLayout.closeDrawer(GravityCompat.START)
                        startActivity(Intent(this, UserGuideActivity::class.java))
                    }
                    2 -> {
                        drawerLayout.closeDrawer(GravityCompat.START)
                        startActivity(Intent(this, SettingsActivity::class.java))
                    }
                }
            }
            .show()
    }

    private fun refreshDrawerContent() {
        updateStorageRow(File("/"), drawerRootProgress, drawerRootStats)
        updateStorageRow(resolveInitialDirectory(), drawerInternalProgress, drawerInternalStats)

        val bookmarks = appSettings.getBookmarks(defaultBookmarks())
        val d = resources.displayMetrics.density
        drawerBookmarksContainer.removeAllViews()
        bookmarks.forEach { bm ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * d).toInt(), (9 * d).toInt(), (16 * d).toInt(), (9 * d).toInt())
                val ta = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                background = ta.getDrawable(0)
                ta.recycle()
                setOnClickListener {
                    drawerLayout.closeDrawer(GravityCompat.START)
                    jumpToRawPath(bm.path)
                }
                setOnLongClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle(bm.title)
                        .setMessage("删除此书签？")
                        .setPositiveButton("删除") { _, _ ->
                            appSettings.removeBookmark(bm.path)
                            refreshDrawerContent()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                    true
                }
            }
            val iconIv = ImageView(this).apply {
                val sz = (24 * d).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                setImageResource(R.drawable.ic_mt_folder)
            }
            val textCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (16 * d).toInt()
                }
            }
            textCol.addView(TextView(this).apply {
                text = bm.title
                textSize = 14.5f
                setTextColor(Color.parseColor("#212121"))
            })
            textCol.addView(TextView(this).apply {
                text = bm.path
                textSize = 11f
                setTextColor(Color.parseColor("#757575"))
                maxLines = 1
            })
            row.addView(iconIv)
            row.addView(textCol)
            drawerBookmarksContainer.addView(row)
        }

        drawerToolsContainer.removeAllViews()
        val tools = listOf(
            Triple(R.drawable.ic_ed_edit, "文本编辑器") {
                startActivity(
                    Intent(this, CodeEditorActivity::class.java).apply {
                        putExtra(CodeEditorActivity.EXTRA_TITLE, "untitled")
                        putExtra(CodeEditorActivity.EXTRA_CONTENT, "")
                    }
                )
            },
            Triple(R.drawable.ic_drawer_history, "最近与书签") { openRecentBookmarksSheet() },
            Triple(R.drawable.ic_drawer_trash, "回收站") {
                startActivity(Intent(this, RecycleBinActivity::class.java))
            },
            Triple(R.drawable.ic_drawer_apps, "已安装应用") { showInstalledAppsDialog() },
            Triple(R.drawable.ic_drawer_backup, "原包备份与恢复") { showBackupsDialog() },
            Triple(R.drawable.ic_drawer_bookmark, "历史记录与代码收藏") { showHistoryAndFavoritesDialog() },
            Triple(R.drawable.ic_mt_apk, "选择本地 APK") {
                pickApkLauncher.launch(arrayOf("application/vnd.android.package-archive", "*/*"))
            },
            Triple(R.drawable.ic_ed_edit, "交互式终端") {
                val dir = getPane(activeSide).location.localDir.absolutePath
                startActivity(Intent(this, TerminalActivity::class.java).apply {
                    putExtra(TerminalActivity.EXTRA_INITIAL_DIR, dir)
                })
            },
            Triple(R.drawable.ic_mt_dex, "脚本 / 插件运行器") {
                val dir = getPane(activeSide).location.localDir.absolutePath
                startActivity(Intent(this, ScriptRunnerActivity::class.java).apply {
                    putExtra(ScriptRunnerActivity.EXTRA_WORKING_DIR, dir)
                })
            },
            Triple(R.drawable.ic_drawer_apps, "悬浮 Activity 记录器") {
                if (FloatingActivityService.isRunning) {
                    FloatingActivityService.stop(this)
                    Toast.makeText(this, "已关闭悬浮 Activity 记录器", Toast.LENGTH_SHORT).show()
                } else {
                    FloatingActivityService.start(this)
                }
            },
            Triple(R.drawable.ic_drawer_search, "DEX 全局搜索") {
                resolveCurrentApkForAction()?.let { showGlobalDexSearchDialog(it) }
            },
            Triple(R.drawable.ic_action_rename, "DEX 字符串批量替换") {
                resolveCurrentApkForAction()?.let { showBatchReplaceDialog(it) }
            },
            Triple(R.drawable.ic_drawer_settings, "设置") {
                startActivity(Intent(this, SettingsActivity::class.java))
            },
            Triple(R.drawable.ic_drawer_info, "使用帮助") {
                startActivity(Intent(this, UserGuideActivity::class.java))
            },
            Triple(R.drawable.ic_drawer_info, "关于软件") {
                startActivity(Intent(this, AboutActivity::class.java))
            },
            Triple(R.drawable.ic_drawer_info, "特别鸣谢") {
                startActivity(Intent(this, CreditsActivity::class.java))
            }
        )
        tools.forEach { (iconRes, title, action) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((16 * d).toInt(), (11 * d).toInt(), (16 * d).toInt(), (11 * d).toInt())
                val ta = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                background = ta.getDrawable(0)
                ta.recycle()
                setOnClickListener {
                    drawerLayout.closeDrawer(GravityCompat.START)
                    action()
                }
            }
            val iconIv = ImageView(this).apply {
                val sz = (22 * d).toInt()
                layoutParams = LinearLayout.LayoutParams(sz, sz)
                setImageResource(iconRes)
            }
            val titleTv = TextView(this).apply {
                text = title
                textSize = 15f
                setTextColor(Color.parseColor("#212121"))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    marginStart = (16 * d).toInt()
                }
            }
            row.addView(iconIv)
            row.addView(titleTv)
            drawerToolsContainer.addView(row)
        }
    }

    private fun updateStorageRow(dir: File, progressBar: ProgressBar, statsTv: TextView) {
        runCatching {
            val stat = StatFs(dir.absolutePath)
            val total = stat.totalBytes.toDouble()
            val avail = stat.availableBytes.toDouble()
            val used = (total - avail).coerceAtLeast(0.0)
            val pct = if (total > 0) ((used / total) * 100).toInt().coerceIn(0, 100) else 0
            progressBar.progress = pct
            val gb = 1024.0 * 1024.0 * 1024.0
            statsTv.text = String.format(
                Locale.US,
                "%.2fG 已用, %.2fG 可用 (%d%%)",
                used / gb,
                avail / gb,
                pct
            )
        }.onFailure {
            progressBar.progress = 0
            statsTv.text = dir.absolutePath
        }
    }

    private fun onPaneItemClicked(side: Int, position: Int) {
        val pane = getPane(side)
        val item = pane.items.getOrNull(position) ?: return
        val loc = pane.location

        if (pane.selectionMode) {
            if (!item.isParentLink && !loc.isInsideApk) {
                toggleSelection(side, item.path, position)
            }
            return
        }

        if (item.isParentLink) {
            navigateUp(side)
            return
        }

        if (loc.isInsideApk) {
            val apk = loc.openedApk ?: return
            when {
                item.isDirectory -> navigateTo(side, loc.copy(apkSubDir = item.path))
                item.apkEntryType == EntryType.XML -> openCodeViewer(
                    title = item.name,
                    apkFile = apk,
                    mode = CodeViewerActivity.MODE_XML,
                    entryPath = item.path
                )
                item.apkEntryType == EntryType.ARSC -> showArscOpenWithDialog(side, apk, item)
                item.apkEntryType == EntryType.DEX -> showDexOpenWithDialog(apk, item.path)
                item.apkEntryType == EntryType.TEXT -> openCodeViewer(
                    title = item.name,
                    apkFile = apk,
                    mode = CodeViewerActivity.MODE_TEXT,
                    entryPath = item.path
                )
                else -> openInsideArchiveEntry(side, apk, item)
            }
            return
        }

        val targetFile = File(item.path)
        if (item.isDirectory) {
            if (targetFile.canRead()) {
                navigateTo(side, PaneLocation(localDir = targetFile))
            } else {
                lifecycleScope.launch {
                    val hasRoot = withContext(Dispatchers.IO) { RootShellHelper.hasRootAccess() }
                    if (hasRoot) {
                        navigateTo(side, PaneLocation(localDir = targetFile))
                    } else {
                        Toast.makeText(this@MainActivity, "无权限访问该目录", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            return
        }

        if (!targetFile.canRead()) {
            lifecycleScope.launch {
                val copied = withContext(Dispatchers.IO) {
                    if (!RootShellHelper.hasRootAccess()) return@withContext null
                    val tmp = File(cacheDir, "root_tmp/${targetFile.name}")
                    if (RootShellHelper.copyToLocalFile(targetFile.absolutePath, tmp)) tmp else null
                }
                if (copied != null) {
                    if (item.isApkFile) inspectApkCard(side, copied) else showOpenWithForLocalFile(side, copied)
                } else {
                    Toast.makeText(this@MainActivity, "无权限读取该文件", Toast.LENGTH_SHORT).show()
                }
            }
            return
        }

        openLocalFileWithBuiltInParser(side, targetFile, item.isApkFile)
    }

    private fun openLocalFileWithBuiltInParser(side: Int, file: File, isApkFlag: Boolean) {
        val lower = file.name.lowercase(Locale.getDefault())
        if (lower.endsWith(".so") || lower.endsWith(".elf")) {
            startActivity(
                Intent(this, ElfViewerActivity::class.java).apply {
                    putExtra(ElfViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(ElfViewerActivity.EXTRA_DISPLAY_TITLE, file.name)
                }
            )
            return
        }
        if (lower.endsWith(".class")) {
            openCodeViewer(
                title = file.name,
                apkFile = file,
                mode = CodeViewerActivity.MODE_CLASS_FILE
            )
            return
        }
        if (lower.endsWith(".dex")) {
            MtDialogs.showRadioOpenWithDialog(
                this,
                listOf(
                    "DEX 转 JAR" to { convertLocalDexToJar(file) },
                    "DEX 修复（校验头与冗余）" to { repairLocalDexFile(file) },
                    "十六进制查看" to {
                        startActivity(Intent(this, HexEditorActivity::class.java).apply {
                            putExtra(HexEditorActivity.EXTRA_FILE_PATH, file.absolutePath)
                        })
                    }
                )
            )
            return
        }
        when (FileTypeDetector.detect(file.name)) {
            BuiltInFileKind.APK -> inspectApkCard(side, file)
            BuiltInFileKind.ARCHIVE -> enterApkInPane(side, file)
            BuiltInFileKind.IMAGE -> startActivity(
                Intent(this, MediaViewerActivity::class.java).apply {
                    putExtra(MediaViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(MediaViewerActivity.EXTRA_MEDIA_MODE, MediaViewerActivity.MODE_IMAGE)
                }
            )
            BuiltInFileKind.VIDEO -> startActivity(
                Intent(this, MediaViewerActivity::class.java).apply {
                    putExtra(MediaViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(MediaViewerActivity.EXTRA_MEDIA_MODE, MediaViewerActivity.MODE_VIDEO)
                }
            )
            BuiltInFileKind.AUDIO -> startActivity(
                Intent(this, MediaViewerActivity::class.java).apply {
                    putExtra(MediaViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(MediaViewerActivity.EXTRA_MEDIA_MODE, MediaViewerActivity.MODE_AUDIO)
                }
            )
            BuiltInFileKind.PDF -> startActivity(
                Intent(this, DocumentViewerActivity::class.java).apply {
                    putExtra(DocumentViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(DocumentViewerActivity.EXTRA_DOC_MODE, DocumentViewerActivity.MODE_PDF)
                }
            )
            BuiltInFileKind.SQLITE -> startActivity(
                Intent(this, DocumentViewerActivity::class.java).apply {
                    putExtra(DocumentViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(DocumentViewerActivity.EXTRA_DOC_MODE, DocumentViewerActivity.MODE_SQLITE)
                }
            )
            BuiltInFileKind.FONT -> startActivity(
                Intent(this, DocumentViewerActivity::class.java).apply {
                    putExtra(DocumentViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(DocumentViewerActivity.EXTRA_DOC_MODE, DocumentViewerActivity.MODE_FONT)
                }
            )
            BuiltInFileKind.MARKDOWN -> startActivity(
                Intent(this, DocumentViewerActivity::class.java).apply {
                    putExtra(DocumentViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(DocumentViewerActivity.EXTRA_DOC_MODE, DocumentViewerActivity.MODE_MARKDOWN)
                }
            )
            BuiltInFileKind.HTML -> startActivity(
                Intent(this, DocumentViewerActivity::class.java).apply {
                    putExtra(DocumentViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(DocumentViewerActivity.EXTRA_DOC_MODE, DocumentViewerActivity.MODE_HTML)
                }
            )
            BuiltInFileKind.CSV -> startActivity(
                Intent(this, DocumentViewerActivity::class.java).apply {
                    putExtra(DocumentViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(DocumentViewerActivity.EXTRA_DOC_MODE, DocumentViewerActivity.MODE_CSV)
                }
            )
            BuiltInFileKind.SVG -> startActivity(
                Intent(this, DocumentViewerActivity::class.java).apply {
                    putExtra(DocumentViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(DocumentViewerActivity.EXTRA_DOC_MODE, DocumentViewerActivity.MODE_SVG)
                }
            )
            BuiltInFileKind.TEXT_CODE -> {
                if (file.length() <= 2 * 1024 * 1024) {
                    openLocalFileInEditor(file)
                } else {
                    showOpenWithForLocalFile(side, file)
                }
            }
            else -> {
                if (isApkFlag) inspectApkCard(side, file) else showOpenWithForLocalFile(side, file)
            }
        }
    }

    private fun openInsideArchiveEntry(side: Int, archiveFile: File, item: PaneItem) {
        val kind = FileTypeDetector.detect(item.name)
        lifecycleScope.launch {
            val extracted = withContext(Dispatchers.IO) {
                runCatching {
                    val tmpDir = File(cacheDir, "archive_preview").apply { mkdirs() }
                    val out = File(tmpDir, item.name)
                    val bytes = MultiArchiveEngine.readEntryBytes(archiveFile, item.path)
                    out.writeBytes(bytes)
                    out
                }.getOrNull()
            }
            if (extracted == null) {
                Toast.makeText(this@MainActivity, "读取压缩包条目失败", Toast.LENGTH_SHORT).show()
                return@launch
            }
            val lowerName = item.name.lowercase(Locale.getDefault())
            if (lowerName.endsWith(".so") || lowerName.endsWith(".elf")) {
                startActivity(
                    Intent(this@MainActivity, ElfViewerActivity::class.java).apply {
                        putExtra(ElfViewerActivity.EXTRA_FILE_PATH, extracted.absolutePath)
                        putExtra(ElfViewerActivity.EXTRA_DISPLAY_TITLE, item.name)
                    }
                )
                return@launch
            }
            if (lowerName.endsWith(".class")) {
                if (archiveFile.name.endsWith(".jar", true)) {
                    openCodeViewer(
                        title = item.name,
                        apkFile = archiveFile,
                        mode = CodeViewerActivity.MODE_JAR_CLASS,
                        entryPath = item.path
                    )
                } else {
                    openCodeViewer(
                        title = item.name,
                        apkFile = extracted,
                        mode = CodeViewerActivity.MODE_CLASS_FILE
                    )
                }
                return@launch
            }
            if (lowerName.endsWith(".apk")) {
                inspectApkCard(side, extracted)
                return@launch
            }
            if (lowerName.endsWith(".apks") || lowerName.endsWith(".xapk") || lowerName.endsWith(".apkm")) {
                MtDialogs.showRadioOpenWithDialog(
                    this@MainActivity,
                    listOf(
                        "转为单个 APK 并安装" to { convertSplitBundleToApk(extracted) },
                        "浏览内部文件" to { enterApkInPane(side, extracted) },
                        "提取到另一侧窗口" to { extractApkEntryToOtherPane(side, archiveFile, item) }
                    )
                )
                return@launch
            }
            when (kind) {
                BuiltInFileKind.IMAGE,
                BuiltInFileKind.VIDEO,
                BuiltInFileKind.AUDIO,
                BuiltInFileKind.PDF,
                BuiltInFileKind.SQLITE,
                BuiltInFileKind.FONT,
                BuiltInFileKind.MARKDOWN,
                BuiltInFileKind.HTML,
                BuiltInFileKind.CSV -> openLocalFileWithBuiltInParser(side, extracted, isApkFlag = false)
                BuiltInFileKind.TEXT_CODE -> openLocalFileInEditor(extracted)
                else -> MtDialogs.showRadioOpenWithDialog(
                    this@MainActivity,
                    listOf(
                        "Hex 十六进制查看器" to {
                            startActivity(
                                Intent(this@MainActivity, HexEditorActivity::class.java).apply {
                                    putExtra(HexEditorActivity.EXTRA_FILE_PATH, extracted.absolutePath)
                                }
                            )
                        },
                        "文本编辑器查看" to { openLocalFileInEditor(extracted) },
                        "提取到另一侧窗口" to { extractApkEntryToOtherPane(side, archiveFile, item) }
                    )
                )
            }
        }
    }

    private fun showDexOpenWithDialog(apkFile: File, dexName: String) {
        MtDialogs.showRadioOpenWithDialog(
            this,
            listOf(
                "Dex 编辑器（类浏览与反编译）" to { showDexClassesDialog(apkFile, dexName) },
                "Dex 全局搜索" to { showGlobalDexSearchDialog(apkFile) },
                "Dex 字符串批量替换" to { showBatchReplaceDialog(apkFile) },
                "DEX 转 JAR（生成 .jar 供反编译）" to { convertApkDexToJar(apkFile, dexName) },
                "Dex 修复（提取并修复校验头）" to { repairDexFromApk(apkFile, dexName) },
                "Dex 对比（与另一侧窗口 APK/DEX）" to { launchCompareWithOtherPane(activeSide, apkFile, "dex") }
            )
        )
    }

    private fun showArscOpenWithDialog(side: Int, apkFile: File, item: PaneItem) {
        MtDialogs.showRadioOpenWithDialog(
            this,
            listOf(
                "Arsc 编辑器++（资源查询与编辑）" to {
                    startActivity(
                        Intent(this, ArscEditorActivity::class.java).apply {
                            putExtra(ArscEditorActivity.EXTRA_APK_PATH, apkFile.absolutePath)
                            putExtra(ArscEditorActivity.EXTRA_OUTPUT_DIR, resolveShadiaoOutputDir("Output").absolutePath)
                        }
                    )
                },
                "Arsc 字符串查看 (strings.xml)" to {
                    openCodeViewer(
                        title = "strings.xml (from resources.arsc)",
                        apkFile = apkFile,
                        mode = CodeViewerActivity.MODE_STRINGS
                    )
                },
                "Arsc 对比（与另一侧窗口 APK/ARSC）" to { launchCompareWithOtherPane(side, apkFile, "arsc") },
                "提取到另一侧窗口" to { extractApkEntryToOtherPane(side, apkFile, item) }
            )
        )
    }

    private fun onPaneItemLongClicked(side: Int, position: Int) {
        val pane = getPane(side)
        val item = pane.items.getOrNull(position) ?: return
        if (item.isParentLink) return

        val loc = pane.location
        if (loc.isInsideApk) {
            if (item.isDirectory) return
            val apk = loc.openedApk ?: return
            MtDialogs.showIconGridDialog(
                this,
                title = item.name,
                actions = listOf(
                    GridMenuAction(R.drawable.ic_action_copy, "提取到另一侧") {
                        extractApkEntryToOtherPane(side, apk, item)
                    }
                )
            )
            return
        }

        if (pane.selectionMode) {
            selectRangeTo(side, position)
            return
        }

        val file = File(item.path)
        val actions = mutableListOf<GridMenuAction>()
        actions.add(GridMenuAction(R.drawable.ic_mt_folder, "多选...") { enterSelectionMode(side, item.path, position) })
        if (file.isFile) {
            actions.add(GridMenuAction(R.drawable.ic_action_copy, "复制 ->") { copyFileToOtherPane(side, file) })
            actions.add(GridMenuAction(R.drawable.ic_action_move, "移动 ->") { moveFileToOtherPane(side, file) })
        }
        actions.add(GridMenuAction(R.drawable.ic_drawer_trash, "删除") { confirmDeleteFile(side, file) })
        actions.add(GridMenuAction(R.drawable.ic_action_rename, "重命名") { showRenameDialog(side, file) })
        actions.add(GridMenuAction(R.drawable.ic_action_rename, "批量重命名...") { showBatchRenameDialog(side, file) })
        actions.add(GridMenuAction(R.drawable.ic_mt_folder, "压缩打包...") { showCompressDialog(side, listOf(file)) })
        if (file.isFile && (FileTypeDetector.detect(file.name) == BuiltInFileKind.ARCHIVE || MultiArchiveEngine.isMultiArchive(file.name))) {
            actions.add(GridMenuAction(R.drawable.ic_mt_folder, "解压到当前目录") { extractArchiveToDir(side, file, File(file.parentFile, file.nameWithoutExtension)) })
            val otherLoc = getPane(1 - side).location
            if (!otherLoc.isInsideApk) {
                actions.add(GridMenuAction(R.drawable.ic_mt_folder, "解压到另一侧") { extractArchiveToDir(1 - side, file, otherLoc.localDir) })
            }
        }
        actions.add(GridMenuAction(R.drawable.ic_drawer_info, "属性") { showFilePropertiesDialog(file) })
        if (file.isFile) {
            actions.add(GridMenuAction(R.drawable.ic_action_share, "分享") { MtDialogs.shareFile(this, file) })
            actions.add(GridMenuAction(R.drawable.ic_action_open_with, "打开方式...") {
                showOpenWithForLocalFile(side, file)
            })
        }
        val isCustomProtected = appSettings.getProtectedPaths().any {
            com.shadiao.manager.settings.FileProtectionGuard.normalizePath(it) ==
                com.shadiao.manager.settings.FileProtectionGuard.normalizePath(file.absolutePath)
        }
        actions.add(GridMenuAction(
            R.drawable.ic_drawer_info,
            if (isCustomProtected) "取消防误删" else "防误删保护"
        ) {
            if (isCustomProtected) {
                appSettings.removeProtectedPath(file.absolutePath)
                Toast.makeText(this, "已取消防误删保护：${file.name}", Toast.LENGTH_SHORT).show()
            } else {
                appSettings.addProtectedPath(file.absolutePath)
                Toast.makeText(this, "已开启防误删保护：${file.name}", Toast.LENGTH_SHORT).show()
            }
        })
        if (item.isApkFile) {
            actions.add(GridMenuAction(R.drawable.ic_action_sign, "签名") { signApkWithBundledKey(file) })
            actions.add(GridMenuAction(R.drawable.ic_mt_apk, "静默安装") { installApksSilent(listOf(file)) })
            actions.add(GridMenuAction(R.drawable.ic_drawer_backup, "备份原包") { backupApkNow(file) })
        }
        if (file.isDirectory) {
            actions.add(GridMenuAction(R.drawable.ic_drawer_bookmark, "添加书签") {
                appSettings.addBookmark(file.name, file.absolutePath)
                refreshDrawerContent()
                Toast.makeText(this, "已添加书签", Toast.LENGTH_SHORT).show()
            })
        }

        MtDialogs.showIconGridDialog(
            context = this,
            title = file.name,
            subtitleHint = "选择要执行的文件操作",
            actions = actions
        )
    }

    private fun showOpenWithForLocalFile(side: Int, file: File) {
        val isApk = file.name.endsWith(".apk", ignoreCase = true)
        val builtIn = mutableListOf<GridMenuAction>()
        val isSplitBundle = file.name.endsWith(".apks", true) ||
            file.name.endsWith(".xapk", true) ||
            file.name.endsWith(".apkm", true)
        fun openMedia(mode: String) {
            startActivity(Intent(this, MediaViewerActivity::class.java).apply {
                putExtra(MediaViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                putExtra(MediaViewerActivity.EXTRA_MEDIA_MODE, mode)
            })
        }
        fun openDoc(mode: String) {
            startActivity(Intent(this, DocumentViewerActivity::class.java).apply {
                putExtra(DocumentViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                putExtra(DocumentViewerActivity.EXTRA_DOC_MODE, mode)
            })
        }
        fun openHex() {
            startActivity(Intent(this, HexEditorActivity::class.java).apply {
                putExtra(HexEditorActivity.EXTRA_FILE_PATH, file.absolutePath)
            })
        }
        fun compareMode(): String = when {
            isApk || file.name.endsWith(".dex", true) -> "dex"
            file.name.endsWith(".arsc", true) -> "arsc"
            else -> "text"
        }

        // 1:1 对齐 MT 管理器「打开方式 -> 内置」全套 22 项彩色图标入口
        builtIn.add(GridMenuAction(R.drawable.ic_mt_file, "编辑文本", Color.parseColor("#3B66B2")) {
            openLocalFileInEditor(file)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_folder, "浏览压缩包", Color.parseColor("#795548")) {
            enterApkInPane(side, file)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_file, "查看图片", Color.parseColor("#2E9A92")) {
            openMedia(MediaViewerActivity.MODE_IMAGE)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_dex, "十六进制", Color.parseColor("#607D8B")) {
            openHex()
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_file, "播放音乐", Color.parseColor("#E53935")) {
            openMedia(MediaViewerActivity.MODE_AUDIO)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_file, "播放视频", Color.parseColor("#FB8C00")) {
            openMedia(MediaViewerActivity.MODE_VIDEO)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_xml, "Xml 功能", Color.parseColor("#3B66B2")) {
            if (isApk) {
                openCodeViewer("AndroidManifest.xml", file, CodeViewerActivity.MODE_XML, "AndroidManifest.xml")
            } else {
                openLocalFileInEditor(file)
            }
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_dex, "Dex 功能", Color.parseColor("#528F94")) {
            when {
                isApk -> pickDexAndBrowseClasses(file)
                file.name.endsWith(".dex", true) -> MtDialogs.showRadioOpenWithDialog(
                    this,
                    listOf(
                        "DEX 转 JAR" to { convertLocalDexToJar(file) },
                        "DEX 修复（校验头与冗余）" to { repairLocalDexFile(file) }
                    )
                )
                else -> openHex()
            }
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_arsc, "Arsc 功能", Color.parseColor("#D8A334")) {
            launchCompareWithOtherPane(side, file, "arsc")
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_apk, "Apk 信息", Color.parseColor("#43A047")) {
            inspectApkCard(side, file)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_apk, "Apks 功能", Color.parseColor("#795548")) {
            if (isSplitBundle) convertSplitBundleToApk(file) else enterApkInPane(side, file)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_ed_edit, "Linux 脚本", Color.parseColor("#3B66B2")) {
            if (file.name.endsWith(".sh", true) || file.name.endsWith(".bsh", true)) {
                MtDialogs.showRadioOpenWithDialog(
                    this,
                    listOf(
                        "运行脚本 (脚本运行器)" to {
                            startActivity(Intent(this, ScriptRunnerActivity::class.java).apply {
                                putExtra(ScriptRunnerActivity.EXTRA_SCRIPT_PATH, file.absolutePath)
                                putExtra(ScriptRunnerActivity.EXTRA_WORKING_DIR, file.parentFile?.absolutePath ?: filesDir.absolutePath)
                            })
                        },
                        "编辑文本" to { openLocalFileInEditor(file) }
                    )
                )
            } else {
                openLocalFileInEditor(file)
            }
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_file, "查看字体", Color.parseColor("#3949AB")) {
            openDoc(DocumentViewerActivity.MODE_FONT)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_action_sign, "导入签名", Color.parseColor("#607D8B")) {
            if (isApk) signApkWithBundledKey(file) else Toast.makeText(this, "请选择 APK 文件或前往签名前置配置", Toast.LENGTH_SHORT).show()
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_apk, "插件信息", Color.parseColor("#2E9A92")) {
            inspectApkCard(side, file)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_xml, "网页功能", Color.parseColor("#1E88E5")) {
            openDoc(DocumentViewerActivity.MODE_HTML)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_file, "Svg 功能", Color.parseColor("#2E9A92")) {
            openDoc(DocumentViewerActivity.MODE_SVG)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_file, "点九编辑", Color.parseColor("#2E9A92")) {
            startActivity(Intent(this, NinePatchEditorActivity::class.java).apply {
                putExtra(NinePatchEditorActivity.EXTRA_FILE_PATH, file.absolutePath)
            })
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_folder, "Jar 功能", Color.parseColor("#795548")) {
            if (file.name.endsWith(".jar", true)) {
                MtDialogs.showRadioOpenWithDialog(
                    this,
                    listOf(
                        "浏览 JAR 内部类 (.class)" to { enterApkInPane(side, file) },
                        "JAR 转 DEX (生成 .dex)" to { convertJarOrClassToDex(file) }
                    )
                )
            } else {
                enterApkInPane(side, file)
            }
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_dex, "Class 功能", Color.parseColor("#54728C")) {
            if (file.name.endsWith(".class", true)) {
                MtDialogs.showRadioOpenWithDialog(
                    this,
                    listOf(
                        "反编译为 Java (CFR / Vineflower / Procyon)" to {
                            openCodeViewer(file.name, file, CodeViewerActivity.MODE_CLASS_FILE)
                        },
                        "Class 转 DEX (生成 .dex)" to { convertJarOrClassToDex(file) },
                        "十六进制查看" to { openHex() }
                    )
                )
            } else if (file.name.endsWith(".so", true) || file.name.endsWith(".elf", true)) {
                startActivity(Intent(this, ElfViewerActivity::class.java).apply {
                    putExtra(ElfViewerActivity.EXTRA_FILE_PATH, file.absolutePath)
                    putExtra(ElfViewerActivity.EXTRA_DISPLAY_TITLE, file.name)
                })
            } else {
                openHex()
            }
        })
        builtIn.add(GridMenuAction(R.drawable.ic_mt_file, "SQLite 编辑", Color.parseColor("#9C4DCC")) {
            openDoc(DocumentViewerActivity.MODE_SQLITE)
        })
        builtIn.add(GridMenuAction(R.drawable.ic_drawer_search, "对比结果", Color.parseColor("#689F38")) {
            launchCompareWithOtherPane(side, file, compareMode())
        })

        MtDialogs.showOpenWithDialog(this, file, isApk, builtIn)
    }

    private fun showFilePropertiesDialog(file: File) {
        val d = resources.displayMetrics.density
        val isDark = ThemeHelper.isDarkMode(this)
        val titleColor = Color.parseColor(if (isDark) "#F1F5F9" else "#212121")
        val labelColor = Color.parseColor(if (isDark) "#94A3B8" else "#616161")
        val valueColor = Color.parseColor(if (isDark) "#E2E8F0" else "#212121")
        val accentBlue = Color.parseColor("#1976D2")

        val isDir = file.isDirectory
        val typeStr = if (isDir) "文件夹" else "文件"
        val dirPath = (file.parentFile?.absolutePath ?: "/").let { if (it.endsWith("/")) it else "$it/" }
        val timeStr = fsManager.formatTimestamp(file.lastModified(), "yyyy-MM-dd HH:mm:ss")
        val posix = FilePropertiesHelper.readPosixInfo(file)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (isDark) {
                setBackgroundColor(Color.parseColor("#1E222A"))
            } else {
                setBackgroundResource(R.drawable.bg_dialog_rounded)
            }
            setPadding((20 * d).toInt(), (18 * d).toInt(), (20 * d).toInt(), (10 * d).toInt())
        }

        root.addView(TextView(this).apply {
            text = "属性"
            textSize = 18.5f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(titleColor)
            setPadding(0, 0, 0, (12 * d).toInt())
        })

        var sizeValueTv: TextView? = null

        fun addPropRow(label: String, value: String, copyOnClick: Boolean = true): TextView {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, (5 * d).toInt(), 0, (5 * d).toInt())
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(labelColor)
                layoutParams = LinearLayout.LayoutParams((76 * d).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val valTv = TextView(this).apply {
                text = value
                textSize = 14f
                setTextColor(valueColor)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (copyOnClick) {
                    setOnClickListener {
                        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text))
                        Toast.makeText(this@MainActivity, "已复制$label", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            row.addView(valTv)
            root.addView(row)
            return valTv
        }

        addPropRow("名称", file.name)
        addPropRow("目录", dirPath)
        addPropRow("类型", typeStr, copyOnClick = false)
        val initialSize = if (isDir) "正在统计..." else "${fsManager.formatSize(file.length())} (${file.length()})"
        sizeValueTv = addPropRow("大小", initialSize)
        addPropRow("修改时间", timeStr)
        addPropRow("权限", posix.permissionText)
        addPropRow("所有者", posix.ownerText)
        addPropRow("用户组", posix.groupText)

        if (isDir) {
            lifecycleScope.launch {
                val stats = withContext(Dispatchers.IO) {
                    var total = 0L
                    var files = 0
                    var dirs = 0
                    file.walkTopDown().forEach { f ->
                        if (f != file) {
                            if (f.isDirectory) dirs++ else {
                                files++
                                total += f.length()
                            }
                        }
                    }
                    Triple(total, files, dirs)
                }
                sizeValueTv?.text = "${fsManager.formatSize(stats.first)} (${stats.first} B)\n含 ${stats.second} 个文件，${stats.third} 个文件夹"
            }
        }

        lateinit var dialog: AlertDialog

        val btnBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, (14 * d).toInt(), 0, (4 * d).toInt())
        }
        fun makeAction(text: String, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                this.text = text
                textSize = 14f
                setTextColor(accentBlue)
                setPadding((10 * d).toInt(), (8 * d).toInt(), (10 * d).toInt(), (8 * d).toInt())
                setOnClickListener { onClick() }
            }
        }

        btnBar.addView(makeAction("更多") {
            val extra = buildString {
                append("完整路径：${file.absolutePath}\n")
                append("可读/可写/可执行：${file.canRead()} / ${file.canWrite()} / ${file.canExecute()}\n")
                if (FileTypeDetector.isImage(file.name)) {
                    val opts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
                    if (opts.outWidth > 0) append("图片尺寸：${opts.outWidth} × ${opts.outHeight} px\n")
                }
            }
            AlertDialog.Builder(this)
                .setTitle("更多属性")
                .setMessage(extra.trim())
                .setPositiveButton("复制路径") { _, _ ->
                    val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("path", file.absolutePath))
                    Toast.makeText(this, "已复制完整路径", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("关闭", null)
                .show()
        })
        btnBar.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        if (file.isFile) {
            btnBar.addView(makeAction("校验") {
                Toast.makeText(this, "正在计算校验值...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val sums = withContext(Dispatchers.IO) {
                        runCatching { FilePropertiesHelper.computeChecksums(file) }.getOrNull()
                    }
                    if (sums == null) {
                        Toast.makeText(this@MainActivity, "计算校验值失败", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val items = arrayOf(
                        "MD5：${sums.md5}",
                        "SHA1：${sums.sha1}",
                        "SHA256：${sums.sha256}",
                        "CRC32：${sums.crc32}"
                    )
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("文件校验（点击可复制）")
                        .setItems(items) { _, which ->
                            val raw = listOf(sums.md5, sums.sha1, sums.sha256, sums.crc32)[which]
                            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("checksum", raw))
                            Toast.makeText(this@MainActivity, "已复制校验值", Toast.LENGTH_SHORT).show()
                        }
                        .setPositiveButton("关闭", null)
                        .show()
                }
            })
        }
        btnBar.addView(makeAction("关闭") { dialog.dismiss() })
        root.addView(btnBar)

        dialog = AlertDialog.Builder(this)
            .setView(root)
            .create()
        MtDialogs.applyRoundedDialogWindow(dialog)
        dialog.show()
    }

    private fun enterApkInPane(side: Int, apkFile: File) {
        lastInspectedApk = apkFile
        val pane = getPane(side)
        navigateTo(
            side,
            PaneLocation(localDir = pane.location.localDir, openedApk = apkFile, apkSubDir = "")
        )
    }

    private fun inspectApkCard(side: Int, apkFile: File) {
        lastInspectedApk = apkFile
        val cardHandle = MtDialogs.showApkInfoCardDialogInstant(
            context = this@MainActivity,
            apkFile = apkFile,
            fsManager = fsManager,
            onShowFunctions = { info, notices ->
                showApkFunctionsMenu(apkFile, info, notices)
            },
            onBrowseInside = {
                enterApkInPane(side, apkFile)
            },
            onInstall = {
                installApkFile(apkFile)
            }
        )
        val cachedInfo = ApkParser.getCachedFast(apkFile)
        val cachedNotices = ApkRiskDetector.getCachedFast(apkFile)
        if (cachedInfo != null && cachedNotices != null) {
            cardHandle.update(cachedInfo, cachedNotices)
            return
        }
        val fullSigVerify = getSharedPreferences("installed_apps_prefs", MODE_PRIVATE).getBoolean("sig_check", false)
        lifecycleScope.launch {
            val t0 = System.currentTimeMillis()
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val info = if (fullSigVerify) {
                        apkParser.parse(this@MainActivity, apkFile)
                    } else {
                        apkParser.parseFast(this@MainActivity, apkFile)
                    }
                    val notices = riskDetector.inspectFast(apkFile)
                    Pair(info, notices)
                }
            }
            res.onSuccess { (info, notices) ->
                AppRuntimeLogger.i("ApkCard", "打开 ${apkFile.name} 总耗时 ${System.currentTimeMillis() - t0}ms (fullSig=$fullSigVerify)")
                HistoryFavoritesManager(filesDir).recordHistory(
                    HistoryItem(
                        apkPath = apkFile.absolutePath,
                        appName = info.appName,
                        packageName = info.packageName,
                        openedAtMs = System.currentTimeMillis()
                    )
                )
                cardHandle.update(info, notices)
            }.onFailure { err ->
                AppRuntimeLogger.e("ApkCard", "解析 ${apkFile.name} 失败", err)
                cardHandle.showParseError(err.message ?: "解析失败")
            }
        }
    }

    private fun openRootDirectoryWithCheck(forceRefresh: Boolean) {
        val root = File("/")
        if (root.canRead()) {
            navigateTo(activeSide, PaneLocation(root))
            return
        }
        Toast.makeText(this, "正在检测 Root / Shizuku 权限...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val hasAccess = withContext(Dispatchers.IO) {
                RootShellHelper.hasRootAccess(forceRefresh = forceRefresh)
            }
            if (hasAccess) {
                val via = if (RootShellHelper.hasSuAccess()) "Root" else "Shizuku"
                Toast.makeText(this@MainActivity, "已通过 $via 权限进入 /", Toast.LENGTH_SHORT).show()
                navigateTo(activeSide, PaneLocation(root))
            } else if (RootShellHelper.isShizukuRunning() && !RootShellHelper.hasShizukuAccess()) {
                AppRuntimeLogger.i("RootShell", "Shizuku 服务运行中，发起授权请求")
                runCatching { Shizuku.requestPermission(3001) }.onFailure {
                    AppRuntimeLogger.e("RootShell", "Shizuku.requestPermission 失败", it)
                    Toast.makeText(this@MainActivity, "请求 Shizuku 授权失败：${it.message}", Toast.LENGTH_SHORT).show()
                }
            } else {
                val shizukuRunning = RootShellHelper.isShizukuRunning()
                AppRuntimeLogger.w("RootShell", "无法读取 / (shizukuRunning=$shizukuRunning)")
                val builder = AlertDialog.Builder(this@MainActivity)
                    .setTitle("无法读取系统根目录 /")
                    .setMessage(
                        "Android 系统沙盒禁止普通应用直接列出 / 目录。\n\n" +
                            "• 未 Root 设备：请先启动 Shizuku 服务，再点击“重检测权限”并在弹窗中允许 SD管理器。\n" +
                            "• 已 Root 设备：请在超级用户管理器中授予 Root 权限。\n" +
                            "• 日常文件与 APK 请使用“内部存储 (/storage/emulated/0)”。"
                    )
                    .setPositiveButton("进入内部存储") { _, _ ->
                        navigateTo(activeSide, PaneLocation(resolveInitialDirectory()))
                    }
                    .setNeutralButton("重检测权限") { _, _ ->
                        openRootDirectoryWithCheck(forceRefresh = true)
                    }
                if (!hasStorageAccess()) {
                    builder.setNegativeButton("授予文件权限") { _, _ -> requestAllFilesPermission() }
                } else {
                    builder.setNegativeButton("取消", null)
                }
                builder.show()
            }
        }
    }

    private fun resolveShadiaoOutputDir(subDir: String): File {
        val base = if (hasStorageAccess()) {
            File(Environment.getExternalStorageDirectory(), "ShadiaoManager")
        } else {
            File(getExternalFilesDir(null) ?: filesDir, "ShadiaoManager")
        }
        return File(base, subDir).apply { mkdirs() }
    }

    private fun showApkFunctionsMenu(apkFile: File, info: ApkInfo?, notices: ApkInspectionNotices?) {
        val pkg = info?.packageName.orEmpty()
        val actions = listOf<Pair<String, () -> Unit>>(
            "APK 签名" to { showSignDialog(apkFile, pkg) },
            "XML 翻译模式" to { openXmlTranslationMode(apkFile) },
            "AXML 代码搜索" to { showAxmlSearchDialog(apkFile) },
            "Arsc 编辑器++" to {
                startActivity(
                    Intent(this, ArscEditorActivity::class.java).apply {
                        putExtra(ArscEditorActivity.EXTRA_APK_PATH, apkFile.absolutePath)
                        putExtra(ArscEditorActivity.EXTRA_OUTPUT_DIR, resolveShadiaoOutputDir("Output").absolutePath)
                    }
                )
            },
            "APK 优化" to { showOptimizeDialog(apkFile) },
            "XML 批量替换" to { showXmlBatchReplaceDialog(apkFile) },
            "APK 共存" to { showCoexistenceDialog(apkFile, pkg) },
            "RES 资源混淆" to { showResourceObfuscationDialog(apkFile) },
            "RES 资源精简" to { showResourcePruneDialog(apkFile, pkg) },
            "RES 反资源混淆" to { showResourceDeobfuscateDialog(apkFile) },
            "去除签名校验" to { showSignatureBypassDialog(apkFile) },
            "DEX 字符串解密" to { showDexStringDecryptDialog(apkFile) },
            "数据复用优化" to { showDataReuseDialog(apkFile) },
            "DEX 混淆对抗" to { showDexAntiObfDialog(apkFile) },
            "注入日志记录" to { showLogInjectionDialog(apkFile) },
            "DEX 重新划分" to { showDexRepartitionDialog(apkFile) },
            "注入文件提供器" to { showFileProviderInjectionDialog(apkFile, pkg) }
        )
        MtDialogs.showTwoColumnFunctionsDialog(this, actions)
    }

    private fun resolveApkOutputDir(apkFile: File): File {
        val parent = apkFile.parentFile
        return if (parent != null && parent.canWrite()) parent else resolveShadiaoOutputDir("Output")
    }

    private fun finalizeApkOutput(unsignedOrSource: File, finalOut: File, autoSign: Boolean, v1: Boolean = true, v2: Boolean = true, v3: Boolean = true): String {
        return if (autoSign) {
            val repacker = ApkRepacker()
            val signRes = repacker.openBundledKeystore(this).use { ks ->
                repacker.repackAndSign(unsignedOrSource, finalOut, emptyMap(), ks, v1Enabled = v1, v2Enabled = v2, v3Enabled = v3)
            }
            signRes.verifiedSchemes.joinToString(", ")
        } else {
            ApkZipAligner().repackAndAlign(unsignedOrSource, finalOut)
            "未签名（仅对齐）"
        }
    }

    private fun signApkWithBundledKey(apkFile: File) = showSignDialog(apkFile, "")

    private fun showSignDialog(apkFile: File, pkg: String) {
        ApkFunctionDialogs.showApkSignDialog(
            context = this,
            packageName = pkg,
            onManageKeys = {
                val keysDir = resolveShadiaoOutputDir("keys")
                val customKeys = keysDir.listFiles { f ->
                    f.isFile && (f.name.endsWith(".p12", true) || f.name.endsWith(".jks", true) || f.name.endsWith(".keystore", true))
                }?.toList().orEmpty()
                val items = mutableListOf("打开密钥目录 (${keysDir.name})")
                customKeys.forEach { items.add("使用自定义密钥签名：${it.name}") }
                AlertDialog.Builder(this)
                    .setTitle("自定义签名密钥管理")
                    .setItems(items.toTypedArray()) { _, which ->
                        if (which == 0) {
                            navigateTo(activeSide, PaneLocation(keysDir))
                        } else {
                            val keyFile = customKeys[which - 1]
                            promptCustomKeystoreAndSign(apkFile, keyFile)
                        }
                    }
                    .setNegativeButton("关闭", null)
                    .show()
            }
        ) { opts ->
            val v1 = opts.scheme.contains("V1")
            val v2 = opts.scheme.contains("V2")
            val v3 = opts.scheme.contains("V3")
            Toast.makeText(this, "正在签名 (${opts.scheme})...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val candidateDir = apkFile.parentFile
                        val outDir = if (candidateDir != null && candidateDir.canWrite()) candidateDir else resolveShadiaoOutputDir("Output")
                        val outApk = File(outDir, "${apkFile.nameWithoutExtension}_signed.apk")
                        val schemes = finalizeApkOutput(apkFile, outApk, autoSign = true, v1 = v1, v2 = v2, v3 = v3)
                        outApk to schemes
                    }
                }
                res.onSuccess { (outApk, schemes) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("APK 签名完成")
                        .setMessage("签名方案：$schemes\n输出：${outApk.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(outApk) }
                        .setNegativeButton("关闭", null).show()
                }.onFailure { err ->
                    Toast.makeText(this@MainActivity, "签名失败：${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun openXmlTranslationMode(apkFile: File) {
        startActivity(
            Intent(this, XmlTranslationActivity::class.java).apply {
                putExtra(XmlTranslationActivity.EXTRA_APK_PATH, apkFile.absolutePath)
                putExtra(XmlTranslationActivity.EXTRA_OUTPUT_DIR, resolveShadiaoOutputDir("Output").absolutePath)
            }
        )
    }

    private fun showOptimizeDialog(apkFile: File) {
        ApkFunctionDialogs.showApkOptimizeDialog(this) { opts ->
            Toast.makeText(this, "正在优化 ${apkFile.name}...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        val candidateDir = apkFile.parentFile
                        val outDir = if (candidateDir != null && candidateDir.canWrite()) candidateDir else resolveShadiaoOutputDir("Output")
                        val outApk = File(outDir, "${apkFile.nameWithoutExtension}_aligned.apk")
                        val schemes = finalizeApkOutput(apkFile, outApk, autoSign = opts.autoSign)
                        outApk to schemes
                    }
                }
                res.onSuccess { (outApk, schemes) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("APK 优化完成")
                        .setMessage("签名状态：$schemes\n输出：${outApk.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(outApk) }
                        .setNegativeButton("关闭", null).show()
                }.onFailure { err ->
                    Toast.makeText(this@MainActivity, "优化失败：${err.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showXmlBatchReplaceDialog(apkFile: File) {
        ApkFunctionDialogs.showXmlBatchReplaceDialog(this) { opts ->
            Toast.makeText(this, "正在替换 XML 资源...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                        val out = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_xml_replaced.apk")
                        val tempUnsigned = File(cacheDir, "xml_replace_${System.currentTimeMillis()}.apk")
                        val report = ApkBinaryResourceEngine().batchReplaceXml(
                            apkFile, tempUnsigned, opts.find, opts.replace,
                            File(cacheDir, "xml_replace_work_${System.currentTimeMillis()}")
                        )
                        val schemes = finalizeApkOutput(tempUnsigned, out, autoSign = opts.autoSign)
                        tempUnsigned.delete()
                        Triple(report, out, schemes)
                    }
                }
                res.onSuccess { (report, out, schemes) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("XML 批量替换完成")
                        .setMessage("修改 XML 文件：${report.changedFiles}\n替换次数：${report.replacementCount}\n签名：$schemes\n输出：${out.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(out) }
                        .setNegativeButton("关闭", null).show()
                }.onFailure { err ->
                    AlertDialog.Builder(this@MainActivity).setTitle("替换失败")
                        .setMessage(err.message ?: "未知错误").setPositiveButton("知道了", null).show()
                }
            }
        }
    }

    private fun showCoexistenceDialog(apkFile: File, oldPackage: String) {
        ApkFunctionDialogs.showCoexistDialog(this, oldPackage) { opts ->
            Toast.makeText(this, "正在生成共存 APK...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                        val unsigned = File(cacheDir, "coexist_${System.currentTimeMillis()}.apk")
                        val output = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_coexist.apk")
                        val report = ApkBinaryResourceEngine().makeCoexistenceVariant(apkFile, unsigned, opts.newPkg)
                        val schemes = finalizeApkOutput(unsigned, output, autoSign = opts.autoSign)
                        unsigned.delete()
                        Triple(report, output, schemes)
                    }
                }
                result.onSuccess { (report, output, schemes) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity).setTitle("共存 APK 已生成")
                        .setMessage("$report\n\n签名：$schemes\n输出：${output.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(output) }
                        .setNegativeButton("关闭", null).show()
                }.onFailure {
                    AlertDialog.Builder(this@MainActivity).setTitle("共存版本生成失败")
                        .setMessage(it.message).setPositiveButton("知道了", null).show()
                }
            }
        }
    }

    private fun showResourceObfuscationDialog(apkFile: File) {
        ApkFunctionDialogs.showResObfuscateDialog(this) { opts ->
            val root = opts.rootDir.ifBlank { "r${(System.currentTimeMillis() % 9000L) + 1000L}" }
            Toast.makeText(this, "正在混淆资源路径...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val unsigned = File(cacheDir, "res_obfuscate_${System.currentTimeMillis()}.apk")
                        val output = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_res_obfuscated.apk")
                        val changed = ApkBinaryResourceEngine().changeResourceRoot(apkFile, unsigned, root)
                        val schemes = finalizeApkOutput(unsigned, output, autoSign = opts.autoSign)
                        unsigned.delete()
                        Triple(changed, root, output to schemes)
                    }
                }
                result.onSuccess { (changed, rootName, outPair) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity).setTitle("RES 资源混淆完成")
                        .setMessage("资源路径更新：$changed 项\n新根目录：$rootName\n签名：${outPair.second}\n输出：${outPair.first.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(outPair.first) }.setNegativeButton("关闭", null).show()
                }.onFailure { Toast.makeText(this@MainActivity, "混淆失败：${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun showResourcePruneDialog(apkFile: File, pkg: String) {
        lifecycleScope.launch {
            val resTypes = withContext(Dispatchers.IO) {
                runCatching {
                    java.util.zip.ZipFile(apkFile).use { z ->
                        z.entries().asSequence()
                            .filter { !it.isDirectory && it.name.startsWith("res/") }
                            .mapNotNull { it.name.removePrefix("res/").substringBefore('/').substringBefore('-') }
                            .filter { it.isNotBlank() }
                            .distinct()
                            .sorted()
                            .toList()
                    }
                }.getOrDefault(emptyList())
            }
            ApkFunctionDialogs.showResPruneDialog(this@MainActivity, pkg, resTypes) { opts ->
                Toast.makeText(this@MainActivity, "正在精简未使用资源...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                            val unsigned = File(cacheDir, "res_prune_${System.currentTimeMillis()}.apk")
                            val output = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_res_pruned.apk")
                            val removed = ApkBinaryResourceEngine().pruneUnusedResourceSpecs(apkFile, unsigned)
                            val schemes = finalizeApkOutput(unsigned, output, autoSign = true)
                            unsigned.delete()
                            Triple(removed, output, schemes)
                        }
                    }
                    result.onSuccess { (removed, output, schemes) ->
                        refreshBothPanes()
                        AlertDialog.Builder(this@MainActivity).setTitle("RES 资源精简完成")
                            .setMessage("已选配置类型：${opts.selectedTypes.joinToString()}\n资源规格清理数：$removed\n签名：$schemes\n输出：${output.absolutePath}")
                            .setPositiveButton("安装") { _, _ -> installApkFile(output) }
                            .setNegativeButton("关闭", null).show()
                    }.onFailure { err ->
                        AlertDialog.Builder(this@MainActivity).setTitle("资源精简失败")
                            .setMessage(err.message ?: "未知错误").setPositiveButton("知道了", null).show()
                    }
                }
            }
        }
    }

    private fun showResourceDeobfuscateDialog(apkFile: File) {
        ApkFunctionDialogs.showResDeobfuscateDialog(this) { opts ->
            Toast.makeText(this, "正在还原资源路径与名称...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                        val unsigned = File(cacheDir, "res_restore_${System.currentTimeMillis()}.apk")
                        val output = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_res_restored.apk")
                        val changed = ApkBinaryResourceEngine().restoreResourceNames(apkFile, unsigned)
                        val schemes = finalizeApkOutput(unsigned, output, autoSign = opts.autoSign)
                        unsigned.delete()
                        Triple(changed, output, schemes)
                    }
                }
                result.onSuccess { (changed, output, schemes) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity).setTitle("RES 反资源混淆完成")
                        .setMessage("恢复/规范化路径数：$changed\n签名：$schemes\n输出：${output.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(output) }.setNegativeButton("关闭", null).show()
                }.onFailure { Toast.makeText(this@MainActivity, "还原失败：${it.message}", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private fun showSignatureBypassDialog(apkFile: File) {
        ApkFunctionDialogs.showSigBypassDialog(
            context = this,
            onScanOnly = { scanSignatureVerificationReferences(apkFile) }
        ) { opts ->
            val progressDlg = AlertDialog.Builder(this)
                .setTitle("正在去除签名校验")
                .setMessage("正在提取原证书、注入 PMS Hook 并重打包签名，通常需要 5~20 秒，请稍候...")
                .setCancelable(false)
                .show()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                        val workDir = File(cacheDir, "pms_bypass_${System.currentTimeMillis()}").apply { mkdirs() }
                        val unsigned = File(cacheDir, "pms_unsigned_${System.currentTimeMillis()}.apk")
                        val output = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_pms_bypass.apk")
                        val bypassOpts = ApkSignatureBypassPatcher.BypassOptions(
                            useOrigApk = opts.useOrigApk,
                            origApkAssetPath = opts.origApkPath.ifBlank { "assets/origin0.apk" },
                            killCheckMethods = true
                        )
                        val patchRes = ApkSignatureBypassPatcher(decompilerEngine).patch(apkFile, unsigned, workDir, bypassOpts)
                        val schemes = finalizeApkOutput(unsigned, output, autoSign = opts.autoSign)
                        unsigned.delete()
                        workDir.deleteRecursively()
                        Triple(patchRes, schemes, output)
                    }
                }
                progressDlg.dismiss()
                result.onSuccess { (patchRes, schemes, output) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("去除签名校验完成")
                        .setMessage("包名：${patchRes.packageName}\n注入方式：${patchRes.hookMode}\n原证书前缀：${patchRes.certSha1Preview}...\n签名：$schemes\n输出：${output.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(output) }
                        .setNegativeButton("关闭", null).show()
                }.onFailure { err ->
                    AlertDialog.Builder(this@MainActivity).setTitle("去除签名校验失败")
                        .setMessage(err.message ?: "未知错误").setPositiveButton("知道了", null).show()
                }
            }
        }
    }

    private fun scanSignatureVerificationReferences(apkFile: File) {
        val progressDlg = AlertDialog.Builder(this)
            .setTitle("正在扫描签名校验引用")
            .setMessage("正在快速扫描 DEX 中的签名校验与证书引用，请稍候...")
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            val terms = listOf("get_signatures", "get_signing_certificates", "signinginfo", "packagemanager", "messagedigest", "signature", "checksignatures")
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val hits = mutableListOf<String>()
                    val dexFiles = decompilerEngine.listDexFiles(apkFile)
                    for (dexName in dexFiles) {
                        val dexFile = com.android.tools.smali.dexlib2.DexFileFactory.loadDexEntry(
                            apkFile, dexName, true, com.android.tools.smali.dexlib2.Opcodes.getDefault()
                        ).dexFile
                        for (cls in dexFile.classes) {
                            if (hits.size >= 120) break
                            val clsName = decompilerEngine.descriptorToJavaName(cls.type)
                            for (method in cls.methods) {
                                val impl = method.implementation ?: continue
                                for (ins in impl.instructions) {
                                    val ref = (ins as? com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction)?.reference?.toString().orEmpty()
                                    if (ref.isEmpty()) continue
                                    val lower = ref.lowercase()
                                    if (terms.any { lower.contains(it) }) {
                                        hits.add("[$dexName] $clsName.${method.name}\n  → $ref")
                                        if (hits.size >= 120) break
                                    }
                                }
                                if (hits.size >= 120) break
                            }
                        }
                    }
                    hits.distinct()
                }
            }
            if (progressDlg.isShowing) progressDlg.dismiss()
            val message = found.fold(
                onSuccess = { hits -> if (hits.isEmpty()) "未找到明显的签名校验相关字符串/引用。" else hits.joinToString("\n\n") },
                onFailure = { "扫描失败：${it.message}" }
            )
            AlertDialog.Builder(this@MainActivity)
                .setTitle("签名校验引用扫描（共 ${found.getOrNull()?.size ?: 0} 处）")
                .setMessage(message)
                .setNeutralButton("复制结果") { _, _ ->
                    val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("sig_scan", message))
                    Toast.makeText(this@MainActivity, "已复制扫描结果", Toast.LENGTH_SHORT).show()
                }
                .setPositiveButton("关闭", null)
                .show()
        }
    }

    private fun showDexStringDecryptDialog(apkFile: File) {
        ApkFunctionDialogs.showDexStringDecryptDialog(
            context = this,
            onReportOnly = { decodeDexStrings(apkFile) }
        ) { opts ->
            Toast.makeText(this, "正在解码字符串并回编译 DEX...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                        val workDir = File(cacheDir, "dex_str_apply_${System.currentTimeMillis()}").apply { mkdirs() }
                        val applyRes = DexStringDecoder(decompilerEngine).applyDecodedStrings(apkFile, workDir)
                        require(applyRes.replacedStrings > 0) { "未找到可安全写回的编码字符串常量" }
                        val out = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_str_decrypted.apk")
                        try {
                            val schemes = if (opts.autoSign) {
                                val repacker = ApkRepacker()
                                repacker.openBundledKeystore(this@MainActivity).use { ks ->
                                    repacker.repackAndSign(apkFile, out, applyRes.patchedDexFiles, ks).verifiedSchemes.joinToString(", ")
                                }
                            } else {
                                ApkZipAligner().repackAndAlign(apkFile, out, applyRes.patchedDexFiles)
                                "未签名（仅对齐）"
                            }
                            Triple(applyRes, schemes, out)
                        } finally {
                            applyRes.patchedDexFiles.values.forEach { it.delete() }
                            workDir.deleteRecursively()
                        }
                    }
                }
                result.onSuccess { (applyRes, schemes, out) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity).setTitle("DEX 字符串解密完成")
                        .setMessage("修改类数：${applyRes.modifiedClasses}\n替换字符串：${applyRes.replacedStrings} 条\n签名：$schemes\n输出：${out.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(out) }
                        .setNegativeButton("关闭", null).show()
                }.onFailure { err ->
                    AlertDialog.Builder(this@MainActivity).setTitle("DEX 字符串解密失败")
                        .setMessage(err.message ?: "未知错误").setPositiveButton("知道了", null).show()
                }
            }
        }
    }

    private fun decodeDexStrings(apkFile: File) {
        Toast.makeText(this, "正在分析 DEX 中的常见编码字符串...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(resolveShadiaoOutputDir("Reports"), "${apkFile.nameWithoutExtension}_dex_strings.txt")
                    val count = DexStringDecoder(decompilerEngine).writeReport(apkFile, out)
                    Pair(count, out)
                }
            }
            result.onSuccess { (count, file) ->
                AlertDialog.Builder(this@MainActivity).setTitle("DEX 字符串分析预览")
                    .setMessage("识别到 $count 条常见编码候选。\n报告：${file.absolutePath}")
                    .setPositiveButton("查看报告") { _, _ -> openLocalFileInEditor(file) }
                    .setNegativeButton("关闭", null).show()
            }.onFailure { Toast.makeText(this@MainActivity, "分析失败：${it.message}", Toast.LENGTH_LONG).show() }
        }
    }

    private fun showDataReuseDialog(apkFile: File) {
        ApkFunctionDialogs.showDataReuseDialog(this) { autoSign ->
            Toast.makeText(this, "正在执行数据复用与对齐优化...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                        val out = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_optimized_reuse.apk")
                        val repacker = ApkRepacker()
                        repacker.openBundledKeystore(this@MainActivity).use { ks ->
                            ApkDataReuseOptimizer().optimize(apkFile, out, repacker, ks)
                        }
                    }
                }
                result.onSuccess { report ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("数据复用优化完成")
                        .setMessage(
                            "总条目：${report.totalEntries}\n" +
                                "STORED 对齐条目：${report.storedAlignedEntries}\n" +
                                "内嵌 APK：${report.nestedApkCount} 个\n" +
                                "重复内容组：${report.duplicateGroups} 组（冗余 ${fsManager.formatSize(report.duplicateWastedBytes)}）\n" +
                                "体积变化：${fsManager.formatSize(report.originalBytes)} → ${fsManager.formatSize(report.optimizedBytes)}\n" +
                                "输出：${report.outputApk.absolutePath}"
                        )
                        .setPositiveButton("安装") { _, _ -> installApkFile(report.outputApk) }
                        .setNegativeButton("关闭", null).show()
                }.onFailure { err ->
                    AlertDialog.Builder(this@MainActivity).setTitle("优化失败")
                        .setMessage(err.message ?: "未知错误").setPositiveButton("知道了", null).show()
                }
            }
        }
    }

    private fun showDexAntiObfDialog(apkFile: File) {
        ApkFunctionDialogs.showDexAntiObfuscationDialog(
            context = this,
            onOpenTools = { showDexWorkbenchDialog(apkFile) }
        ) { _ ->
            showDexStatsDialog(apkFile)
        }
    }

    private fun showDexWorkbenchDialog(apkFile: File) {
        val actions = listOf<Pair<String, () -> Unit>>(
            "DEX 类浏览（Smali / JADX Java）" to { pickDexAndBrowseClasses(apkFile) },
            "DEX 全局搜索" to { showGlobalDexSearchDialog(apkFile) },
            "DEX 统计与混淆特征" to { showDexStatsDialog(apkFile) },
            "DEX 批量字符串替换并重签" to { showBatchReplaceDialog(apkFile) }
        )
        MtDialogs.showTwoColumnFunctionsDialog(this, actions)
    }

    private fun showLogInjectionDialog(apkFile: File) {
        ApkFunctionDialogs.showLogInjectDialog(
            context = this,
            onPickClass = { pickDexForLogInjection(apkFile) }
        ) { opts ->
            if (opts.targetClasses.isBlank()) {
                pickDexForLogInjection(apkFile)
                return@showLogInjectDialog
            }
            val firstClass = opts.targetClasses.lines().first().trim()
            val descriptor = if (firstClass.startsWith("L") && firstClass.endsWith(";")) {
                firstClass
            } else {
                "L${firstClass.replace('.', '/')};"
            }
            lifecycleScope.launch {
                val dexFound = withContext(Dispatchers.IO) {
                    decompilerEngine.listDexFiles(apkFile).firstOrNull { dex ->
                        decompilerEngine.listDexClasses(apkFile, dex, firstClass).any { it.descriptor == descriptor }
                    }
                }
                if (dexFound == null) {
                    Toast.makeText(this@MainActivity, "未找到类：$firstClass", Toast.LENGTH_LONG).show()
                } else {
                    runLogInjectionOnClass(apkFile, dexFound, descriptor, opts.autoSign)
                }
            }
        }
    }

    private fun pickDexForLogInjection(apkFile: File) {
        lifecycleScope.launch {
            val dexFiles = withContext(Dispatchers.IO) {
                runCatching { decompilerEngine.listDexFiles(apkFile) }.getOrDefault(emptyList())
            }
            if (dexFiles.isEmpty()) {
                Toast.makeText(this@MainActivity, "APK 中未找到 DEX 文件", Toast.LENGTH_SHORT).show()
                return@launch
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("选择 DEX")
                .setItems(dexFiles.toTypedArray()) { _, idx ->
                    pickClassForLogInjection(apkFile, dexFiles[idx])
                }
                .setNegativeButton("取消", null).show()
        }
    }

    private fun pickClassForLogInjection(apkFile: File, dexName: String) {
        val filterInput = EditText(this).apply { hint = "输入类名关键字筛选（例如 MainActivity），留空列出前100个类" }
        AlertDialog.Builder(this)
            .setTitle("筛选要插桩的类 - $dexName")
            .setView(filterInput)
            .setPositiveButton("查找") { _, _ ->
                val query = filterInput.text?.toString().orEmpty()
                lifecycleScope.launch {
                    val classes = withContext(Dispatchers.IO) {
                        runCatching { decompilerEngine.listDexClasses(apkFile, dexName, query).take(100) }.getOrDefault(emptyList())
                    }
                    if (classes.isEmpty()) {
                        Toast.makeText(this@MainActivity, "未找到匹配类", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val names = classes.map { it.fullName }.toTypedArray()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("选择目标类（将注入 Log.d）")
                        .setItems(names) { _, which ->
                            runLogInjectionOnClass(apkFile, dexName, classes[which].descriptor, autoSign = true)
                        }
                        .setNegativeButton("取消", null).show()
                }
            }
            .setNegativeButton("取消", null).show()
    }

    private fun runLogInjectionOnClass(apkFile: File, dexName: String, classDescriptor: String, autoSign: Boolean) {
        Toast.makeText(this, "正在注入 Log.d 并重编译 DEX...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                    val workDir = File(cacheDir, "log_inj_${System.currentTimeMillis()}").apply { mkdirs() }
                    val inj = DexLogInjector(decompilerEngine).injectIntoClass(
                        apkFile = apkFile, dexEntryName = dexName, classDescriptor = classDescriptor, workDir = workDir
                    )
                    val out = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_logged.apk")
                    try {
                        val schemes = if (autoSign) {
                            val repacker = ApkRepacker()
                            repacker.openBundledKeystore(this@MainActivity).use { ks ->
                                repacker.repackAndSign(apkFile, out, inj.patchedDexFiles, ks).verifiedSchemes.joinToString(", ")
                            }
                        } else {
                            ApkZipAligner().repackAndAlign(apkFile, out, inj.patchedDexFiles)
                            "未签名（仅对齐）"
                        }
                        Triple(inj, schemes, out)
                    } finally {
                        inj.patchedDexFiles.values.forEach { it.delete() }
                        workDir.deleteRecursively()
                    }
                }
            }
            result.onSuccess { (inj, schemes, out) ->
                refreshBothPanes()
                AlertDialog.Builder(this@MainActivity).setTitle("注入日志记录完成")
                    .setMessage("目标类：${inj.targetClassName}\n已插桩方法：${inj.injectedMethodCount} 个（Tag: ShadiaoLog）\n签名：$schemes\n输出：${out.absolutePath}")
                    .setPositiveButton("安装") { _, _ -> installApkFile(out) }
                    .setNegativeButton("关闭", null).show()
            }.onFailure { err ->
                AlertDialog.Builder(this@MainActivity).setTitle("日志注入失败")
                    .setMessage(err.message ?: "未知错误").setPositiveButton("知道了", null).show()
            }
        }
    }

    private fun showDexRepartitionDialog(apkFile: File) {
        ApkFunctionDialogs.showDexRepartitionDialog(this) { opts ->
            Toast.makeText(this, "正在重新划分 DEX...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                        val temp = File(cacheDir, "dex_repartition_${System.currentTimeMillis()}").apply { mkdirs() }
                        val data = DexRepartitioner(decompilerEngine).repartition(apkFile, temp, opts.maxCount.coerceIn(100, 10000))
                        val out = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_dex_repartitioned.apk")
                        val schemes = if (opts.autoSign) {
                            val repacker = ApkRepacker()
                            repacker.openBundledKeystore(this@MainActivity).use {
                                repacker.repackAndSign(apkFile, out, data.replacements, it, removedEntries = data.removedEntries).verifiedSchemes.joinToString(", ")
                            }
                        } else {
                            ApkZipAligner().repackAndAlign(apkFile, out, data.replacements, data.removedEntries)
                            "未签名（仅对齐）"
                        }
                        data to (out to schemes)
                    }
                }
                result.onSuccess { (data, signed) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity).setTitle("DEX 重新划分完成")
                        .setMessage("原 DEX：${data.originalDexCount} 个\n新 DEX：${data.outputDexCount} 个\n类定义：${data.classCount} 个\n签名：${signed.second}\n输出：${signed.first.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(signed.first) }
                        .setNegativeButton("关闭", null).show()
                }.onFailure {
                    AlertDialog.Builder(this@MainActivity).setTitle("DEX 重新划分失败")
                        .setMessage(it.message).setPositiveButton("知道了", null).show()
                }
            }
        }
    }

    private fun showFileProviderInjectionDialog(apkFile: File, pkg: String) {
        ApkFunctionDialogs.showFileProviderDialog(this, pkg) { opts ->
            Toast.makeText(this, "正在注入 ShadiaoFileProvider...", Toast.LENGTH_SHORT).show()
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        if (appSettings.autoBackupOnModify) ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                        val workDir = File(cacheDir, "fp_inj_${System.currentTimeMillis()}").apply { mkdirs() }
                        val unsigned = File(cacheDir, "fp_unsigned_${System.currentTimeMillis()}.apk")
                        val out = File(resolveApkOutputDir(apkFile), "${apkFile.nameWithoutExtension}_fileprovider.apk")
                        val inj = ApkFileProviderInjector(decompilerEngine).inject(apkFile, unsigned, opts.authority.takeIf { it.isNotBlank() }, workDir)
                        val schemes = finalizeApkOutput(unsigned, out, autoSign = opts.autoSign)
                        unsigned.delete()
                        workDir.deleteRecursively()
                        Triple(inj, schemes, out)
                    }
                }
                result.onSuccess { (inj, schemes, out) ->
                    refreshBothPanes()
                    AlertDialog.Builder(this@MainActivity).setTitle("注入文件提供器完成")
                        .setMessage("Provider 类：${inj.providerClass}\nAuthority：${inj.authority}\n写入 DEX：${inj.targetDex}\n签名：$schemes\n输出：${out.absolutePath}")
                        .setPositiveButton("安装") { _, _ -> installApkFile(out) }
                        .setNegativeButton("关闭", null).show()
                }.onFailure { err ->
                    AlertDialog.Builder(this@MainActivity).setTitle("注入文件提供器失败")
                        .setMessage(err.message ?: "未知错误").setPositiveButton("知道了", null).show()
                }
            }
        }
    }

    private fun showDexStatsDialog(apkFile: File) {
        lifecycleScope.launch {
            val report = withContext(Dispatchers.IO) {
                runCatching {
                    val dexFiles = decompilerEngine.listDexFiles(apkFile)
                    buildString {
                        appendLine("DEX 文件总数：${dexFiles.size}")
                        appendLine()
                        var totalShortNames = 0
                        dexFiles.forEach { dex ->
                            val classes = decompilerEngine.listDexClasses(apkFile, dex, "")
                            val shortCount = classes.count {
                                val simple = it.fullName.substringAfterLast('.')
                                simple.length <= 2 || simple.any { ch -> ch.code > 127 }
                            }
                            totalShortNames += shortCount
                            appendLine("• $dex：${classes.size} 个类（疑似混淆短名/特殊字符：$shortCount）")
                        }
                        appendLine()
                        appendLine("混淆特征合计：$totalShortNames 个短名/非ASCII 类名")
                    }
                }.getOrElse { "分析失败：${it.message}" }
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("DEX 分布统计 - ${apkFile.name}")
                .setMessage(report)
                .setPositiveButton("确定", null)
                .show()
        }
    }

    private fun extractApkIconToOtherPane(apkFile: File) {
        val otherLoc = getPane(1 - activeSide).location
        if (otherLoc.isInsideApk) {
            Toast.makeText(this, "请先将另一侧窗口切换到本地目录", Toast.LENGTH_SHORT).show()
            return
        }
        val drawable = MtDialogs.loadApkIcon(this, apkFile)
        if (drawable == null) {
            Toast.makeText(this, "未能读取该 APK 的图标", Toast.LENGTH_SHORT).show()
            return
        }
        val w = drawable.intrinsicWidth.coerceAtLeast(192)
        val h = drawable.intrinsicHeight.coerceAtLeast(192)
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        val outFile = File(otherLoc.localDir, "${apkFile.nameWithoutExtension}_icon.png")
        runCatching {
            outFile.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }.onSuccess {
            refreshBothPanes()
            Toast.makeText(this, "图标已提取到：${outFile.absolutePath}", Toast.LENGTH_LONG).show()
        }.onFailure {
            Toast.makeText(this, "提取失败：${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openLocalFileInEditor(file: File) {
        val content = runCatching { file.readText() }.getOrElse {
            Toast.makeText(this, "读取失败：${it.message}", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(
            Intent(this, CodeEditorActivity::class.java).apply {
                putExtra(CodeEditorActivity.EXTRA_TITLE, file.name)
                putExtra(CodeEditorActivity.EXTRA_CONTENT, content)
                putExtra(CodeEditorActivity.EXTRA_SAVE_PATH, file.absolutePath)
            }
        )
    }

    private fun showTextPreviewDialog(file: File) {
        val content = runCatching { file.readText() }.getOrElse { "读取失败：${it.message}" }
        val tv = TextView(this).apply {
            text = content
            textSize = 12f
            setPadding(32, 20, 32, 20)
            setTextIsSelectable(true)
        }
        val scroll = ScrollView(this).apply { addView(tv) }
        AlertDialog.Builder(this)
            .setTitle(file.name)
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun extractApkEntryToOtherPane(side: Int, apkFile: File, item: PaneItem) {
        val otherLoc = getPane(1 - side).location
        if (otherLoc.isInsideApk) {
            Toast.makeText(this, "另一侧窗口正处于 APK 内部，请先切换到本地目录", Toast.LENGTH_SHORT).show()
            return
        }
        val destDir = otherLoc.localDir
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val outFile = File(destDir, item.name)
                    outFile.writeBytes(MultiArchiveEngine.readEntryBytes(apkFile, item.path))
                    outFile
                }
            }
            res.onSuccess {
                Toast.makeText(this@MainActivity, "已提取到 ${it.absolutePath}", Toast.LENGTH_SHORT).show()
                loadPane(1 - side)
            }.onFailure {
                Toast.makeText(this@MainActivity, "提取失败：${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun extractArchiveToDir(refreshSide: Int, archiveFile: File, destDir: File) {
        val dlg = AlertDialog.Builder(this)
            .setTitle("正在解压")
            .setMessage("正在解压 ${archiveFile.name} 到 ${destDir.name}...")
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { MultiArchiveEngine.extractAll(archiveFile, destDir) }
            }
            if (dlg.isShowing) dlg.dismiss()
            res.onSuccess { count ->
                refreshBothPanes()
                Toast.makeText(this@MainActivity, "解压完成（共 $count 个文件）：${destDir.absolutePath}", Toast.LENGTH_LONG).show()
            }.onFailure { err ->
                AlertDialog.Builder(this@MainActivity).setTitle("解压失败")
                    .setMessage(err.message ?: "未知错误").setPositiveButton("知道了", null).show()
            }
        }
    }

    private fun showCompressDialog(side: Int, sources: List<File>) {
        if (sources.isEmpty()) return
        val d = resources.displayMetrics.density
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
        }
        val base = sources.first().nameWithoutExtension.ifBlank { sources.first().name }
        val formats = ArchiveFormat.entries
        var selectedFmtIdx = 1 // Default 7z
        val nameInput = EditText(this).apply {
            setText("$base.${formats[selectedFmtIdx].ext}")
            hint = "压缩包文件名"
        }
        box.addView(TextView(this).apply { text = "输出文件名"; textSize = 12f })
        box.addView(nameInput)

        val fmtSpinner = android.widget.Spinner(this).apply {
            adapter = android.widget.ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                formats.map { it.label }
            )
            setSelection(selectedFmtIdx)
            onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                    selectedFmtIdx = pos
                    val cur = nameInput.text?.toString().orEmpty()
                    val stem = cur.substringBefore('.').ifBlank { base }
                    nameInput.setText("$stem.${formats[pos].ext}")
                }
                override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            }
        }
        box.addView(TextView(this).apply { text = "压缩格式"; textSize = 12f; setPadding(0, (8 * d).toInt(), 0, 0) })
        box.addView(fmtSpinner)

        val splitInput = EditText(this).apply {
            hint = "分卷大小（MB，留空或 0 表示不分卷）"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        box.addView(TextView(this).apply { text = "分卷打包（可选，单位 MB）"; textSize = 12f; setPadding(0, (8 * d).toInt(), 0, 0) })
        box.addView(splitInput)

        AlertDialog.Builder(this)
            .setTitle("压缩打包（${sources.size} 项）")
            .setView(box)
            .setPositiveButton("开始压缩") { _, _ ->
                val outName = nameInput.text?.toString()?.trim().orEmpty().ifBlank { "$base.${formats[selectedFmtIdx].ext}" }
                val outDir = getPane(side).location.localDir
                val outFile = File(outDir, outName)
                val splitMb = splitInput.text?.toString()?.trim()?.toLongOrNull() ?: 0L
                val splitBytes = if (splitMb > 0L) splitMb * 1024L * 1024L else 0L
                val fmt = formats[selectedFmtIdx]

                val dlg = AlertDialog.Builder(this)
                    .setTitle("正在压缩")
                    .setMessage("正在打包为 ${fmt.ext.uppercase()}，请稍候...")
                    .setCancelable(false)
                    .show()
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching { MultiArchiveEngine.compress(sources, outFile, fmt, splitBytes) }
                    }
                    if (dlg.isShowing) dlg.dismiss()
                    res.onSuccess { files ->
                        refreshBothPanes()
                        val msg = if (files.size == 1) "已生成：${files.first().name}" else "已生成 ${files.size} 个分卷：${files.first().name} ~ ${files.last().name}"
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                    }.onFailure { err ->
                        AlertDialog.Builder(this@MainActivity).setTitle("压缩失败")
                            .setMessage(err.message ?: "未知错误").setPositiveButton("知道了", null).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun copyFileToOtherPane(side: Int, srcFile: File) {
        val otherLoc = getPane(1 - side).location
        if (otherLoc.isInsideApk) {
            Toast.makeText(this, "另一侧窗口正处于 APK 内部，请先切换到本地目录", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    fsManager.copyFileToDir(
                        srcFile = srcFile,
                        destDir = otherLoc.localDir,
                        preserveTimestamp = appSettings.preserveFileTimestamp
                    )
                }
            }
            res.onSuccess {
                Toast.makeText(this@MainActivity, "已复制到 ${it.parentFile?.name}/${it.name}", Toast.LENGTH_SHORT).show()
                loadPane(1 - side)
            }.onFailure {
                Toast.makeText(this@MainActivity, "复制失败：${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun moveFileToOtherPane(side: Int, srcFile: File) {
        val otherLoc = getPane(1 - side).location
        if (otherLoc.isInsideApk) {
            Toast.makeText(this, "另一侧窗口正处于 APK 内部，请先切换到本地目录", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val dst = fsManager.copyFileToDir(
                        srcFile = srcFile,
                        destDir = otherLoc.localDir,
                        preserveTimestamp = appSettings.preserveFileTimestamp
                    )
                    srcFile.delete()
                    dst
                }
            }
            res.onSuccess {
                Toast.makeText(this@MainActivity, "已移动到 ${it.parentFile?.name}/${it.name}", Toast.LENGTH_SHORT).show()
                refreshBothPanes()
            }.onFailure {
                Toast.makeText(this@MainActivity, "移动失败：${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showCreateDialog(side: Int) {
        val loc = getPane(side).location
        if (loc.isInsideApk) {
            Toast.makeText(this, "APK 包内不支持直接新建，请先回到本地目录", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("新建 (${loc.localDir.name})")
            .setItems(arrayOf("新建文件夹", "新建空文件")) { _, which ->
                val input = EditText(this).apply {
                    hint = if (which == 0) "输入文件夹名称" else "输入文件名（如 note.txt）"
                    isSingleLine = true
                }
                AlertDialog.Builder(this)
                    .setTitle(if (which == 0) "新建文件夹" else "新建空文件")
                    .setView(input)
                    .setPositiveButton("创建") { _, _ ->
                        val name = input.text?.toString().orEmpty().trim()
                        if (name.isEmpty()) return@setPositiveButton
                        val target = File(loc.localDir, name)
                        val ok = runCatching {
                            if (which == 0) target.mkdirs() else target.createNewFile()
                        }.getOrDefault(false)
                        if (ok) {
                            loadPane(side)
                        } else {
                            Toast.makeText(this, "创建失败（可能已存在或无权限）", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
            .show()
    }

    private fun showRenameDialog(side: Int, file: File) {
        val input = EditText(this).apply {
            setText(file.name)
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("重命名")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val newName = input.text?.toString().orEmpty().trim()
                if (newName.isEmpty() || newName == file.name) return@setPositiveButton
                val target = File(file.parentFile, newName)
                if (file.renameTo(target)) {
                    loadPane(side)
                } else {
                    Toast.makeText(this, "重命名失败", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showBatchRenameDialog(side: Int, anchorFile: File? = null, selectedFiles: List<File>? = null) {
        val loc = getPane(side).location
        if (loc.isInsideApk) {
            Toast.makeText(this, "请先退出压缩包/APK 浏览模式后再批量重命名", Toast.LENGTH_SHORT).show()
            return
        }
        val dir = loc.localDir
        val allTargets = if (!selectedFiles.isNullOrEmpty()) {
            selectedFiles
        } else {
            dir.listFiles()
                ?.filter { appSettings.showHiddenFiles || !it.name.startsWith(".") }
                ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.getDefault()) }))
                .orEmpty()
        }
        if (allTargets.isEmpty()) {
            Toast.makeText(this, "当前目录没有可重命名的文件", Toast.LENGTH_SHORT).show()
            return
        }

        val d = resources.displayMetrics.density
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
        }

        val cbIncludeDirs = CheckBox(this).apply {
            text = "包含文件夹（共 ${allTargets.size} 项）"
            isChecked = anchorFile?.isDirectory == true
        }
        val etFind = EditText(this).apply {
            hint = "查找文本 / 正则表达式（可留空）"
            isSingleLine = true
        }
        val etReplace = EditText(this).apply {
            hint = "替换为（支持正则分组 $1）"
            isSingleLine = true
        }
        val etTemplate = EditText(this).apply {
            hint = "模板（可选，如 {name}_{n:3}.{ext} 或 {date}_{n}.{ext}）"
            isSingleLine = true
        }
        val optRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val cbRegex = CheckBox(this).apply { text = "正则" }
        val cbCase = CheckBox(this).apply { text = "区分大小写" }
        optRow.addView(cbRegex)
        optRow.addView(cbCase)

        val caseSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                BatchRenameEngine.CaseMode.entries.map { it.label }
            )
        }
        val tvPreview = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.parseColor("#333333"))
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        val previewScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (170 * d).toInt())
            addView(tvPreview)
        }

        container.addView(cbIncludeDirs)
        container.addView(etFind)
        container.addView(etReplace)
        container.addView(etTemplate)
        container.addView(optRow)
        container.addView(caseSpinner)
        container.addView(previewScroll)

        fun currentTargets(): List<File> =
            if (cbIncludeDirs.isChecked) allTargets else allTargets.filter { it.isFile }

        fun buildConfig() = BatchRenameEngine.RenameConfig(
            find = etFind.text?.toString().orEmpty(),
            replace = etReplace.text?.toString().orEmpty(),
            useRegex = cbRegex.isChecked,
            caseSensitive = cbCase.isChecked,
            template = etTemplate.text?.toString().orEmpty(),
            caseMode = BatchRenameEngine.CaseMode.entries[caseSpinner.selectedItemPosition]
        )

        fun updatePreview() {
            val targets = currentTargets()
            if (targets.isEmpty()) {
                tvPreview.text = "当前过滤条件下没有可重命名的文件"
                return
            }
            val res = runCatching { BatchRenameEngine.preview(targets, buildConfig()) }
            res.onSuccess { list ->
                val changed = list.count { it.oldName != it.newName }
                val conflicts = list.count { it.hasConflict }
                val header = "预览（共 ${list.size} 项，待改 $changed 项，冲突 $conflicts 项）：\n"
                val lines = list.take(25).joinToString("\n") { item ->
                    val mark = if (item.hasConflict) "⚠ " else if (item.oldName != item.newName) "✔ " else "· "
                    "$mark${item.oldName}  →  ${item.newName}"
                }
                tvPreview.text = header + lines
                tvPreview.setTextColor(if (conflicts > 0) Color.parseColor("#C62828") else Color.parseColor("#333333"))
            }.onFailure { err ->
                tvPreview.text = "表达式错误：${err.message}"
                tvPreview.setTextColor(Color.parseColor("#C62828"))
            }
        }

        val watcher = object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { updatePreview() }
        }
        etFind.addTextChangedListener(watcher)
        etReplace.addTextChangedListener(watcher)
        etTemplate.addTextChangedListener(watcher)
        cbIncludeDirs.setOnCheckedChangeListener { _, _ -> updatePreview() }
        cbRegex.setOnCheckedChangeListener { _, _ -> updatePreview() }
        cbCase.setOnCheckedChangeListener { _, _ -> updatePreview() }
        caseSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, pos: Int, id: Long) {
                updatePreview()
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        updatePreview()

        val outerScroll = ScrollView(this).apply { addView(container) }
        AlertDialog.Builder(this)
            .setTitle("批量重命名 (${dir.name})")
            .setView(outerScroll)
            .setPositiveButton("执行重命名") { _, _ ->
                val targets = currentTargets()
                val cfg = buildConfig()
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching { BatchRenameEngine.execute(targets, cfg) }
                    }
                    res.onSuccess { r ->
                        refreshBothPanes()
                        val errMsg = if (r.errors.isNotEmpty()) "\n失败 ${r.errors.size} 项：${r.errors.first()}" else ""
                        Toast.makeText(
                            this@MainActivity,
                            "已重命名 ${r.renamedCount} 项，跳过 ${r.skippedCount} 项$errMsg",
                            Toast.LENGTH_LONG
                        ).show()
                    }.onFailure { err ->
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("批量重命名失败")
                            .setMessage(err.message ?: "未知错误")
                            .setPositiveButton("确定", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showFolderSyncDialog() {
        val leftLoc = getPane(0).location
        val rightLoc = getPane(1).location
        if (leftLoc.isInsideApk || rightLoc.isInsideApk) {
            Toast.makeText(this, "文件夹同步仅支持左右两侧均为本地目录", Toast.LENGTH_SHORT).show()
            return
        }
        val leftDir = leftLoc.localDir
        val rightDir = rightLoc.localDir
        if (leftDir.absolutePath == rightDir.absolutePath) {
            Toast.makeText(this, "左右两侧当前是同一个文件夹，请先切换另一侧目录", Toast.LENGTH_SHORT).show()
            return
        }

        val progress = AlertDialog.Builder(this)
            .setTitle("正在扫描差异")
            .setMessage("左：${leftDir.name}\n右：${rightDir.name}")
            .setCancelable(false)
            .show()

        lifecycleScope.launch {
            val scanRes = withContext(Dispatchers.IO) {
                runCatching {
                    FolderSyncEngine.scan(leftDir, rightDir, includeHidden = appSettings.showHiddenFiles)
                }
            }
            progress.dismiss()
            scanRes.onFailure { err ->
                Toast.makeText(this@MainActivity, "扫描失败：${err.message}", Toast.LENGTH_LONG).show()
            }.onSuccess { entries ->
                val onlyL = entries.count { it.status == FolderSyncEngine.DiffStatus.ONLY_LEFT }
                val onlyR = entries.count { it.status == FolderSyncEngine.DiffStatus.ONLY_RIGHT }
                val newerL = entries.count { it.status == FolderSyncEngine.DiffStatus.LEFT_NEWER }
                val newerR = entries.count { it.status == FolderSyncEngine.DiffStatus.RIGHT_NEWER }
                val sizeDiff = entries.count { it.status == FolderSyncEngine.DiffStatus.SIZE_DIFF }
                val same = entries.count { it.status == FolderSyncEngine.DiffStatus.IDENTICAL }

                val d = resources.displayMetrics.density
                val box = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding((16 * d).toInt(), (10 * d).toInt(), (16 * d).toInt(), (8 * d).toInt())
                }
                val summaryTv = TextView(this@MainActivity).apply {
                    text = "左：${leftDir.absolutePath}\n右：${rightDir.absolutePath}\n\n" +
                        "仅左侧 $onlyL · 仅右侧 $onlyR · 左较新 $newerL · 右较新 $newerR · 大小不同 $sizeDiff · 一致 $same"
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#212121"))
                }
                val modeSpinner = Spinner(this@MainActivity).apply {
                    adapter = ArrayAdapter(
                        this@MainActivity,
                        android.R.layout.simple_spinner_dropdown_item,
                        FolderSyncEngine.SyncMode.entries.map { it.label }
                    )
                }
                val diffListTv = TextView(this@MainActivity).apply {
                    val diffs = entries.filter { it.status != FolderSyncEngine.DiffStatus.IDENTICAL }
                    text = if (diffs.isEmpty()) {
                        "两侧文件夹内容完全一致"
                    } else {
                        diffs.take(80).joinToString("\n") { "[${it.status.label}] ${it.relativePath}" } +
                            if (diffs.size > 80) "\n...其余 ${diffs.size - 80} 项省略" else ""
                    }
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                    setTextColor(Color.parseColor("#444444"))
                    setPadding(0, (8 * d).toInt(), 0, 0)
                }
                val diffScroll = ScrollView(this@MainActivity).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (200 * d).toInt())
                    addView(diffListTv)
                }
                box.addView(summaryTv)
                box.addView(modeSpinner)
                box.addView(diffScroll)

                AlertDialog.Builder(this@MainActivity)
                    .setTitle("文件夹对比与同步 (${entries.size} 项)")
                    .setView(box)
                    .setPositiveButton("开始同步") { _, _ ->
                        val mode = FolderSyncEngine.SyncMode.entries[modeSpinner.selectedItemPosition]
                        lifecycleScope.launch {
                            val syncRes = withContext(Dispatchers.IO) {
                                runCatching { FolderSyncEngine.sync(entries, leftDir, rightDir, mode) }
                            }
                            syncRes.onSuccess { rep ->
                                refreshBothPanes()
                                AlertDialog.Builder(this@MainActivity)
                                    .setTitle("同步完成")
                                    .setMessage(
                                        "左 → 右 复制：${rep.copiedLeftToRight} 项\n" +
                                            "右 → 左 复制：${rep.copiedRightToLeft} 项\n" +
                                            "删除多余文件：${rep.deletedCount} 项\n" +
                                            "跳过一致文件：${rep.skippedCount} 项"
                                    )
                                    .setPositiveButton("确定", null)
                                    .show()
                            }.onFailure { err ->
                                Toast.makeText(this@MainActivity, "同步失败：${err.message}", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                    .setNegativeButton("关闭", null)
                    .show()
            }
        }
    }

    private fun confirmDeleteFile(side: Int, file: File) {
        if (appSettings.isPathProtected(file.absolutePath)) {
            AlertDialog.Builder(this)
                .setTitle("防误删保护已拦截")
                .setMessage("“${file.name}”处于防误删保护中（或包含受保护的子文件），无法直接删除。\n\n如需删除，请先长按取消“防误删保护”，或在设置中关闭。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val msg = if (appSettings.enableRecycleBin) {
            "确定将 ${file.name} 移入回收站吗？"
        } else {
            "确定彻底删除 ${file.name} 吗？此操作不可恢复。"
        }
        AlertDialog.Builder(this)
            .setTitle("确认删除")
            .setMessage(msg)
            .setPositiveButton("删除") { _, _ ->
                val ok = if (appSettings.enableRecycleBin) {
                    runCatching { RecycleBinManager(filesDir).moveToRecycleBin(file) }.isSuccess
                } else {
                    if (file.isDirectory) file.deleteRecursively() else file.delete()
                }
                if (ok) {
                    loadPane(side)
                    Toast.makeText(
                        this,
                        if (appSettings.enableRecycleBin) "已移入回收站" else "已删除",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(this, "删除失败", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    @Suppress("ClickableViewAccessibility")
    private fun attachHorizontalSwipeSelect(listView: ListView, side: Int) {
        val touchSlop = (28 * resources.displayMetrics.density)
        var startX = 0f
        var startY = 0f
        var startPos = -1
        var handledSwipe = false

        listView.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    startPos = listView.pointToPosition(event.x.toInt(), event.y.toInt())
                    handledSwipe = false
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    if (!handledSwipe && startPos >= 0) {
                        val dx = kotlin.math.abs(event.x - startX)
                        val dy = kotlin.math.abs(event.y - startY)
                        if (dx > touchSlop && dx > dy * 1.6f) {
                            val pane = getPane(side)
                            val item = pane.items.getOrNull(startPos)
                            if (item != null && !item.isParentLink && !pane.location.isInsideApk) {
                                handledSwipe = true
                                setActiveSide(side)
                                if (!pane.selectionMode) {
                                    enterSelectionMode(side, item.path, startPos)
                                } else {
                                    toggleSelection(side, item.path, startPos)
                                }
                                return@setOnTouchListener true
                            }
                        }
                    }
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (handledSwipe) {
                        handledSwipe = false
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    private fun enterSelectionMode(side: Int, initialPath: String?, initialPos: Int) {
        val pane = getPane(side)
        if (pane.location.isInsideApk) {
            Toast.makeText(this, "压缩包内部暂不支持多选，请先在本地目录使用", Toast.LENGTH_SHORT).show()
            return
        }
        pane.selectionMode = true
        pane.selectedPaths.clear()
        if (!initialPath.isNullOrBlank()) {
            pane.selectedPaths.add(initialPath)
            pane.lastSelectedPos = initialPos
        } else {
            pane.lastSelectedPos = -1
        }
        syncSelectionAdapter(side)
        showOrUpdateMultiSelectBar(side)
    }

    private fun exitSelectionMode(side: Int) {
        val pane = getPane(side)
        pane.selectionMode = false
        pane.selectedPaths.clear()
        pane.lastSelectedPos = -1
        syncSelectionAdapter(side)
        if (!leftPane.selectionMode && !rightPane.selectionMode) {
            multiSelectBar?.visibility = View.GONE
            bottomBarView.visibility = View.VISIBLE
        } else {
            val other = if (leftPane.selectionMode) 0 else 1
            showOrUpdateMultiSelectBar(other)
        }
    }

    private fun toggleSelection(side: Int, path: String, pos: Int) {
        val pane = getPane(side)
        if (path in pane.selectedPaths) {
            pane.selectedPaths.remove(path)
        } else {
            pane.selectedPaths.add(path)
        }
        pane.lastSelectedPos = pos
        syncSelectionAdapter(side)
        showOrUpdateMultiSelectBar(side)
    }

    private fun selectRangeTo(side: Int, pos: Int) {
        val pane = getPane(side)
        val anchor = if (pane.lastSelectedPos >= 0) pane.lastSelectedPos else pos
        val start = minOf(anchor, pos)
        val end = maxOf(anchor, pos)
        for (i in start..end) {
            val item = pane.items.getOrNull(i) ?: continue
            if (!item.isParentLink) {
                pane.selectedPaths.add(item.path)
            }
        }
        pane.lastSelectedPos = pos
        syncSelectionAdapter(side)
        showOrUpdateMultiSelectBar(side)
    }

    private fun syncSelectionAdapter(side: Int) {
        val pane = getPane(side)
        val adapter = if (side == 0) leftAdapter else rightAdapter
        adapter.selectionMode = pane.selectionMode
        adapter.selectedPaths.clear()
        adapter.selectedPaths.addAll(pane.selectedPaths)
        adapter.notifyDataSetChanged()
    }

    private fun getSelectedFiles(side: Int): List<File> {
        return getPane(side).selectedPaths.map { File(it) }.filter { it.exists() }
    }

    private fun showOrUpdateMultiSelectBar(side: Int) {
        val parent = bottomBarView.parent as? ViewGroup ?: return
        val d = resources.displayMetrics.density
        if (multiSelectBar == null) {
            val bar = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.parseColor("#1E242D"))
                setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (6 * d).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding((4 * d).toInt(), 0, (4 * d).toInt(), (4 * d).toInt())
            }
            val tvCount = TextView(this).apply {
                textSize = 12f
                setTextColor(Color.parseColor("#80CBC4"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            multiSelectCountTv = tvCount
            topRow.addView(tvCount)

            fun makeMiniBtn(label: String, colorHex: String = "#FFFFFF", onClick: () -> Unit): TextView {
                return TextView(this).apply {
                    text = label
                    textSize = 12f
                    setTextColor(Color.parseColor(colorHex))
                    gravity = Gravity.CENTER
                    setPadding((8 * d).toInt(), (5 * d).toInt(), (8 * d).toInt(), (5 * d).toInt())
                    setOnClickListener { onClick() }
                }
            }

            topRow.addView(makeMiniBtn("全选") {
                val curSide = if (getPane(activeSide).selectionMode) activeSide else side
                val p = getPane(curSide)
                val selectable = p.items.filter { !it.isParentLink }.map { it.path }
                if (p.selectedPaths.size == selectable.size) {
                    p.selectedPaths.clear()
                } else {
                    p.selectedPaths.clear()
                    p.selectedPaths.addAll(selectable)
                }
                syncSelectionAdapter(curSide)
                showOrUpdateMultiSelectBar(curSide)
            })
            topRow.addView(makeMiniBtn("反选") {
                val curSide = if (getPane(activeSide).selectionMode) activeSide else side
                val p = getPane(curSide)
                val selectable = p.items.filter { !it.isParentLink }.map { it.path }
                val next = selectable.filter { it !in p.selectedPaths }
                p.selectedPaths.clear()
                p.selectedPaths.addAll(next)
                syncSelectionAdapter(curSide)
                showOrUpdateMultiSelectBar(curSide)
            })
            topRow.addView(makeMiniBtn("退出", "#EF9A9A") {
                val curSide = if (getPane(activeSide).selectionMode) activeSide else side
                exitSelectionMode(curSide)
            })
            bar.addView(topRow)

            val btnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            fun makeActBtn(label: String, colorHex: String = "#E6E9EF", onClick: () -> Unit): TextView {
                return TextView(this).apply {
                    text = label
                    textSize = 12.5f
                    setTextColor(Color.parseColor(colorHex))
                    gravity = Gravity.CENTER
                    setPadding((4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt())
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { onClick() }
                }
            }
            btnRow.addView(makeActBtn("复制") {
                val curSide = if (getPane(activeSide).selectionMode) activeSide else side
                copyMultipleToOtherPane(curSide)
            })
            btnRow.addView(makeActBtn("移动") {
                val curSide = if (getPane(activeSide).selectionMode) activeSide else side
                moveMultipleToOtherPane(curSide)
            })
            btnRow.addView(makeActBtn("压缩") {
                val curSide = if (getPane(activeSide).selectionMode) activeSide else side
                val files = getSelectedFiles(curSide)
                if (files.isEmpty()) {
                    Toast.makeText(this, "请先选择要压缩的文件", Toast.LENGTH_SHORT).show()
                } else {
                    exitSelectionMode(curSide)
                    showCompressDialog(curSide, files)
                }
            })
            btnRow.addView(makeActBtn("改名") {
                val curSide = if (getPane(activeSide).selectionMode) activeSide else side
                val files = getSelectedFiles(curSide)
                if (files.isEmpty()) {
                    Toast.makeText(this, "请先选择要重命名的文件", Toast.LENGTH_SHORT).show()
                } else {
                    exitSelectionMode(curSide)
                    showBatchRenameDialog(curSide, selectedFiles = files)
                }
            })
            btnRow.addView(makeActBtn("安装", "#81C784") {
                val curSide = if (getPane(activeSide).selectionMode) activeSide else side
                val apks = getSelectedFiles(curSide).filter { it.isFile && it.name.endsWith(".apk", true) }
                if (apks.isEmpty()) {
                    Toast.makeText(this, "请先勾选 .apk 文件再批量静默安装", Toast.LENGTH_SHORT).show()
                } else {
                    exitSelectionMode(curSide)
                    installApksSilent(apks)
                }
            })
            btnRow.addView(makeActBtn("删除", "#EF5350") {
                val curSide = if (getPane(activeSide).selectionMode) activeSide else side
                confirmDeleteMultipleFiles(curSide)
            })
            bar.addView(btnRow)

            val idx = parent.indexOfChild(bottomBarView).coerceAtLeast(0)
            parent.addView(bar, idx)
            multiSelectBar = bar
        }

        val count = getPane(side).selectedPaths.size
        val sideLabel = if (side == 0) "左侧" else "右侧"
        multiSelectCountTv?.text = "$sideLabel 多选：已选 $count 项（横滑勾选 · 长按连选）"
        bottomBarView.visibility = View.GONE
        multiSelectBar?.visibility = View.VISIBLE
    }

    private fun confirmDeleteMultipleFiles(side: Int) {
        val files = getSelectedFiles(side)
        if (files.isEmpty()) {
            Toast.makeText(this, "请先勾选要删除的文件或文件夹", Toast.LENGTH_SHORT).show()
            return
        }
        val blocked = com.shadiao.manager.settings.FileProtectionGuard.findBlockedPaths(
            paths = files.map { it.absolutePath },
            userProtectedPaths = appSettings.getProtectedPaths(),
            protectionEnabled = appSettings.deleteProtectionEnabled
        )
        if (blocked.isNotEmpty()) {
            val blockedPreview = blocked.take(5).joinToString("\n") { "• ${File(it).name}" }
            AlertDialog.Builder(this)
                .setTitle("防误删保护已拦截 (${blocked.size} 项)")
                .setMessage("以下选中的项目处于防误删保护中，本次批量删除已中止：\n\n$blockedPreview")
                .setPositiveButton("知道了", null)
                .show()
            return
        }
        val actionWord = if (appSettings.enableRecycleBin) "移入回收站" else "彻底删除"
        val previewNames = files.take(5).joinToString("\n") { "• ${it.name}" } +
            if (files.size > 5) "\n...等共 ${files.size} 项" else ""
        AlertDialog.Builder(this)
            .setTitle("批量删除 (${files.size} 项)")
            .setMessage("确定将以下项目${actionWord}吗？\n\n$previewNames")
            .setPositiveButton("确定删除") { _, _ ->
                lifecycleScope.launch {
                    val (okCount, failCount) = withContext(Dispatchers.IO) {
                        var ok = 0
                        var fail = 0
                        val recycle = if (appSettings.enableRecycleBin) RecycleBinManager(filesDir) else null
                        for (f in files) {
                            val success = if (recycle != null) {
                                runCatching { recycle.moveToRecycleBin(f) }.isSuccess
                            } else {
                                if (f.isDirectory) f.deleteRecursively() else f.delete()
                            }
                            if (success) ok++ else fail++
                        }
                        ok to fail
                    }
                    exitSelectionMode(side)
                    loadPane(side)
                    Toast.makeText(
                        this@MainActivity,
                        if (failCount == 0) "已${actionWord} $okCount 项" else "成功 $okCount 项，失败 $failCount 项",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun copyAnyToDir(src: File, destDir: File) {
        if (src.isDirectory) {
            val targetDir = File(destDir, src.name).apply { mkdirs() }
            src.listFiles()?.forEach { child ->
                copyAnyToDir(child, targetDir)
            }
            if (appSettings.preserveFileTimestamp) {
                targetDir.setLastModified(src.lastModified())
            }
        } else {
            fsManager.copyFileToDir(src, destDir, appSettings.preserveFileTimestamp)
        }
    }

    private fun copyMultipleToOtherPane(side: Int) {
        val files = getSelectedFiles(side)
        if (files.isEmpty()) {
            Toast.makeText(this, "请先选择要复制的项目", Toast.LENGTH_SHORT).show()
            return
        }
        val otherLoc = getPane(1 - side).location
        if (otherLoc.isInsideApk) {
            Toast.makeText(this, "另一侧窗口正处于 APK 内部，请先切换到本地目录", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val (ok, fail) = withContext(Dispatchers.IO) {
                var o = 0
                var fl = 0
                for (f in files) {
                    val r = runCatching { copyAnyToDir(f, otherLoc.localDir) }
                    if (r.isSuccess) o++ else fl++
                }
                o to fl
            }
            exitSelectionMode(side)
            loadPane(1 - side)
            Toast.makeText(
                this@MainActivity,
                if (fail == 0) "已复制 $ok 项到另一侧" else "复制成功 $ok 项，失败 $fail 项",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun moveMultipleToOtherPane(side: Int) {
        val files = getSelectedFiles(side)
        if (files.isEmpty()) {
            Toast.makeText(this, "请先选择要移动的项目", Toast.LENGTH_SHORT).show()
            return
        }
        val otherLoc = getPane(1 - side).location
        if (otherLoc.isInsideApk) {
            Toast.makeText(this, "另一侧窗口正处于 APK 内部，请先切换到本地目录", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val (ok, fail) = withContext(Dispatchers.IO) {
                var o = 0
                var fl = 0
                for (f in files) {
                    val r = runCatching {
                        copyAnyToDir(f, otherLoc.localDir)
                        if (f.isDirectory) f.deleteRecursively() else f.delete()
                    }
                    if (r.isSuccess) o++ else fl++
                }
                o to fl
            }
            exitSelectionMode(side)
            refreshBothPanes()
            Toast.makeText(
                this@MainActivity,
                if (fail == 0) "已移动 $ok 项到另一侧" else "移动成功 $ok 项，失败 $fail 项",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun resolveCurrentApkForAction(): File? {
        val paneApk = getPane(activeSide).location.openedApk
        val candidate = paneApk ?: lastInspectedApk
        if (candidate == null || !candidate.exists()) {
            Toast.makeText(this, "请先点击选择一个 APK 文件", Toast.LENGTH_SHORT).show()
            return null
        }
        return candidate
    }

    private fun pickDexAndBrowseClasses(apkFile: File) {
        lifecycleScope.launch {
            val dexFiles = withContext(Dispatchers.IO) {
                runCatching { decompilerEngine.listDexFiles(apkFile) }.getOrDefault(emptyList())
            }
            if (dexFiles.isEmpty()) {
                Toast.makeText(this@MainActivity, "未在 APK 中找到 DEX 文件", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (dexFiles.size == 1) {
                showDexClassesDialog(apkFile, dexFiles.first())
            } else {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("选择 DEX 文件")
                    .setItems(dexFiles.toTypedArray()) { _, which ->
                        showDexClassesDialog(apkFile, dexFiles[which])
                    }
                    .show()
            }
        }
    }

    private fun showDexClassesDialog(apkFile: File, dexName: String) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 16, 24, 8)
        }
        val filterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val filterInput = EditText(this).apply {
            hint = "过滤类名 (如 MainActivity)..."
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val filterBtn = Button(this).apply { text = "过滤" }
        filterRow.addView(filterInput)
        filterRow.addView(filterBtn)
        val listView = ListView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                900
            )
        }
        layout.addView(filterRow)
        layout.addView(listView)

        var currentClasses: List<DexClassItem> = emptyList()
        fun reload() {
            val q = filterInput.text?.toString().orEmpty()
            lifecycleScope.launch {
                val classes = withContext(Dispatchers.IO) {
                    runCatching { decompilerEngine.listDexClasses(apkFile, dexName, q) }.getOrDefault(emptyList())
                }
                currentClasses = classes
                listView.adapter = ArrayAdapter(
                    this@MainActivity,
                    android.R.layout.simple_list_item_1,
                    classes.map { it.fullName }
                )
            }
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("$dexName 类列表")
            .setView(layout)
            .setNegativeButton("关闭", null)
            .create()

        filterBtn.setOnClickListener { reload() }
        filterInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                reload()
                true
            } else false
        }
        listView.setOnItemClickListener { _, _, position, _ ->
            val item = currentClasses.getOrNull(position) ?: return@setOnItemClickListener
            dialog.dismiss()
            openCodeViewer(
                title = item.fullName.substringAfterLast('.'),
                apkFile = apkFile,
                mode = CodeViewerActivity.MODE_CLASS,
                dexName = dexName,
                classDescriptor = item.descriptor,
                classFullName = item.fullName
            )
        }

        dialog.show()
        reload()
    }

    private fun showGlobalDexSearchDialog(apkFile: File) {
        val input = EditText(this).apply {
            hint = "输入类名、方法名或字符串常量..."
            isSingleLine = true
        }
        AlertDialog.Builder(this)
            .setTitle("DEX 全局搜索 (${apkFile.name})")
            .setView(input)
            .setPositiveButton("搜索") { _, _ ->
                val query = input.text?.toString().orEmpty().trim()
                if (query.isEmpty()) return@setPositiveButton
                Toast.makeText(this, "正在全包 DEX 搜索...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val hits = withContext(Dispatchers.IO) {
                        runCatching { dexSearcher.searchAcrossDex(apkFile, query) }.getOrDefault(emptyList())
                    }
                    if (hits.isEmpty()) {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("搜索结果")
                            .setMessage("未找到包含 \"$query\" 的类、方法或字符串。")
                            .setPositiveButton("知道了", null)
                            .show()
                        return@launch
                    }
                    val labels = hits.map { hit ->
                        "[${hit.dexName}] ${hit.classFullName.substringAfterLast('.')}\n${hit.detail}"
                    }.toTypedArray()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("找到 ${hits.size} 条结果")
                        .setItems(labels) { _, idx ->
                            val h = hits[idx]
                            openCodeViewer(
                                title = h.classFullName.substringAfterLast('.'),
                                apkFile = apkFile,
                                mode = CodeViewerActivity.MODE_CLASS,
                                dexName = h.dexName,
                                classDescriptor = h.classDescriptor,
                                classFullName = h.classFullName
                            )
                        }
                        .setNegativeButton("关闭", null)
                        .show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showBatchReplaceDialog(apkFile: File) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 10)
        }
        val findInput = EditText(this).apply { hint = "查找字符串常量（精确匹配）" }
        val replaceInput = EditText(this).apply { hint = "替换为..." }
        layout.addView(findInput)
        layout.addView(replaceInput)

        AlertDialog.Builder(this)
            .setTitle("DEX 字符串批量替换并重打包")
            .setView(layout)
            .setPositiveButton("开始替换并打包") { _, _ ->
                val findStr = findInput.text?.toString().orEmpty()
                val replStr = replaceInput.text?.toString().orEmpty()
                if (findStr.isEmpty()) return@setPositiveButton
                Toast.makeText(this, "正在备份并批量回编...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            if (appSettings.autoBackupOnModify) {
                                ApkBackupManager(filesDir).backupBeforeModify(apkFile)
                            }
                            val workDir = File(cacheDir, "batch_work").apply { mkdirs() }
                            val batchRes = dexSearcher.batchReplaceStrings(apkFile, findStr, replStr, workDir)
                            if (batchRes.occurrenceCount == 0) {
                                throw IllegalStateException("DEX 中未找到字符串 \"$findStr\"")
                            }
                            val outDir = File(filesDir, "repacked").apply { mkdirs() }
                            val outApk = File(outDir, "${apkFile.nameWithoutExtension}_batch_repacked.apk")
                            val repacker = ApkRepacker()
                            try {
                                val signRes = repacker.openBundledKeystore(this@MainActivity).use { ks ->
                                    repacker.repackAndSign(apkFile, outApk, batchRes.patchedDexFiles, ks)
                                }
                                Triple(batchRes, signRes, outApk)
                            } finally {
                                batchRes.patchedDexFiles.values.forEach { it.delete() }
                            }
                        }
                    }
                    res.onSuccess { (batchRes, signRes, outApk) ->
                        refreshBothPanes()
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("批量替换并打包成功")
                            .setMessage(
                                "修改类数：${batchRes.modifiedClassCount} 个\n" +
                                    "替换处数：${batchRes.occurrenceCount} 处\n" +
                                    "输出路径：${outApk.absolutePath}\n" +
                                    "签名方案：${signRes.verifiedSchemes.joinToString(", ")}\n\n" +
                                    "⚠️ ${signRes.note}"
                            )
                            .setPositiveButton("立即安装") { _, _ -> installApkFile(outApk) }
                            .setNegativeButton("关闭", null)
                            .show()
                    }.onFailure { err ->
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("批量替换失败")
                            .setMessage(err.message ?: "未知错误")
                            .setPositiveButton("知道了", null)
                            .show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showInstalledAppsDialog() {
        installedAppsLauncher.launch(Intent(this, InstalledAppsActivity::class.java))
    }

    private fun showHistoryAndFavoritesDialog() {
        val mgr = HistoryFavoritesManager(filesDir)
        val history = mgr.getHistory()
        val favorites = mgr.getFavorites()

        val options = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        favorites.forEach { fav ->
            options.add("[收藏] ${fav.title}\n${File(fav.apkPath).name}")
            actions.add {
                val apk = File(fav.apkPath)
                if (!apk.exists()) {
                    Toast.makeText(this, "原 APK 文件已不存在", Toast.LENGTH_SHORT).show()
                } else {
                    openCodeViewer(
                        title = fav.title,
                        apkFile = apk,
                        mode = fav.mode,
                        entryPath = fav.entryPath,
                        dexName = fav.dexName,
                        classDescriptor = fav.classDescriptor,
                        classFullName = fav.classFullName
                    )
                }
            }
        }

        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        history.forEach { h ->
            options.add("[历史] ${h.appName} (${h.packageName})\n${fmt.format(Date(h.openedAtMs))}")
            actions.add {
                val apk = File(h.apkPath)
                if (!apk.exists()) {
                    Toast.makeText(this, "文件已移动或删除", Toast.LENGTH_SHORT).show()
                } else {
                    inspectApkCard(activeSide, apk)
                }
            }
        }

        if (options.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("历史记录与收藏夹")
                .setMessage("暂无记录。查看过 APK 或在代码页点击 ☆ 收藏后会出现在这里。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle("历史记录与收藏 (${options.size})")
            .setItems(options.toTypedArray()) { _, which ->
                actions[which].invoke()
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showBackupsDialog() {
        val manager = ApkBackupManager(filesDir)
        val backups = manager.listBackups()
        if (backups.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("原包备份")
                .setMessage("暂无备份记录。每次修改重打包前会自动备份原包。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }

        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        val items = backups.map { b ->
            "${b.originalName}\n${fmt.format(Date(b.createdAtMs))} · ${fsManager.formatSize(b.sizeBytes)} · ${b.sha256.take(8)}"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("原包备份 (${backups.size})")
            .setItems(items) { _, which ->
                showBackupActionDialog(manager, backups[which])
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showBackupActionDialog(manager: ApkBackupManager, entry: BackupEntry) {
        AlertDialog.Builder(this)
            .setTitle(entry.originalName)
            .setMessage("SHA-256: ${entry.sha256.take(16)}...\n大小: ${fsManager.formatSize(entry.sizeBytes)}")
            .setPositiveButton("恢复到当前目录") { _, _ ->
                val destDir = getPane(activeSide).location.localDir
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            val restored = File(destDir, "restored_${entry.originalName}")
                            manager.restoreToTarget(entry, restored)
                        }
                    }
                    res.onSuccess {
                        Toast.makeText(this@MainActivity, "已恢复：${it.name}", Toast.LENGTH_SHORT).show()
                        loadPane(activeSide)
                    }.onFailure { err ->
                        Toast.makeText(this@MainActivity, "恢复失败：${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNeutralButton("安装原包") { _, _ -> installApkFile(entry.backupApk) }
            .setNegativeButton("删除备份") { _, _ ->
                manager.deleteBackup(entry)
                Toast.makeText(this, "已删除备份", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun backupApkNow(apkFile: File) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching { ApkBackupManager(filesDir).backupBeforeModify(apkFile) }
            }
            res.onSuccess {
                Toast.makeText(this@MainActivity, "已备份：${it.originalName}", Toast.LENGTH_SHORT).show()
            }.onFailure {
                Toast.makeText(this@MainActivity, "备份失败：${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun installApkFile(apkFile: File) {
        val proceed = {
            if (ApkInstaller.canInstallPackages(this)) {
                ApkInstaller.installApk(this, apkFile)
            } else {
                ApkInstaller.openUnknownSourcesSettings(this)
            }
        }
        if (appSettings.verifyApkBeforeInstall || appSettings.confirmBeforeInstall) {
            lifecycleScope.launch {
                val info = if (appSettings.verifyApkBeforeInstall) {
                    withContext(Dispatchers.IO) { runCatching { apkParser.parse(this@MainActivity, apkFile) }.getOrNull() }
                } else null
                val msg = if (info != null) {
                    "应用：${info.appName}\n包名：${info.packageName}\n版本：${info.versionName} (${info.versionCode})\n签名：${info.signatureSchemes.joinToString(", ")}"
                } else {
                    "确定安装 ${apkFile.name}？"
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("安装确认")
                    .setMessage(msg)
                    .setPositiveButton("安装") { _, _ -> proceed() }
                    .setNegativeButton("取消", null)
                    .show()
            }
        } else {
            proceed()
        }
    }

    private fun importUriApkAndInspect(uri: Uri) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching { copyUriToCache(uri) }.getOrNull()
            }
            if (file == null) {
                Toast.makeText(this@MainActivity, "无法读取所选 APK", Toast.LENGTH_SHORT).show()
            } else {
                inspectApkCard(activeSide, file)
            }
        }
    }

    private fun copyUriToCache(uri: Uri): File {
        val name = queryFileName(uri) ?: "selected.apk"
        val outFile = File(cacheDir, "inspect_${System.currentTimeMillis()}_$name")
        contentResolver.openInputStream(uri)?.use { input ->
            outFile.outputStream().use { output -> input.copyTo(output) }
        } ?: throw IllegalStateException("无法读取所选文件")
        return outFile
    }

    private fun queryFileName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                return cursor.getString(idx)
            }
        }
        return null
    }

    private fun openCodeViewer(
        title: String,
        apkFile: File,
        mode: String,
        entryPath: String = "",
        dexName: String = "",
        classDescriptor: String = "",
        classFullName: String = ""
    ) {
        val intent = Intent(this, CodeViewerActivity::class.java).apply {
            putExtra(CodeViewerActivity.EXTRA_TITLE, title)
            putExtra(CodeViewerActivity.EXTRA_APK_PATH, apkFile.absolutePath)
            putExtra(CodeViewerActivity.EXTRA_MODE, mode)
            putExtra(CodeViewerActivity.EXTRA_ENTRY_PATH, entryPath)
            putExtra(CodeViewerActivity.EXTRA_DEX_NAME, dexName)
            putExtra(CodeViewerActivity.EXTRA_CLASS_DESCRIPTOR, classDescriptor)
            putExtra(CodeViewerActivity.EXTRA_CLASS_FULL_NAME, classFullName)
        }
        startActivity(intent)
    }

    private fun formatApkInfo(info: ApkInfo, notices: ApkInspectionNotices): String = buildString {
        if (notices.warnings.isNotEmpty()) {
            appendLine("=== 兼容性与风险提示 ===")
            notices.warnings.forEach { appendLine("⚠️ $it") }
            appendLine()
        }
        appendLine("应用名称：${info.appName}")
        appendLine("包名：${info.packageName}")
        appendLine("版本：${info.versionName} (versionCode: ${info.versionCode})")
        appendLine("SDK：minSdk ${info.minSdk} / targetSdk ${info.targetSdk}")
        appendLine("大小：${fsManager.formatSize(info.fileSizeBytes)}")
        appendLine("签名方案：${if (info.signatureSchemes.isEmpty()) "无" else info.signatureSchemes.joinToString(", ")}")
        appendLine("签名 SHA-256：${info.signatureSha256}")
        appendLine()
        appendLine("权限 (${info.permissions.size})：")
        info.permissions.forEach { appendLine("  • $it") }
        appendLine()
        appendLine("Activity (${info.activities.size})：")
        info.activities.forEach { appendLine("  • $it") }
        appendLine()
        appendLine("Service (${info.services.size})：")
        info.services.forEach { appendLine("  • $it") }
        appendLine()
        appendLine("Receiver (${info.receivers.size})：")
        info.receivers.forEach { appendLine("  • $it") }
        appendLine()
        appendLine("Provider (${info.providers.size})：")
        info.providers.forEach { appendLine("  • $it") }
    }

    private fun promptCustomKeystoreAndSign(apkFile: File, keyFile: File) {
        val d = resources.displayMetrics.density
        val ksPassEt = EditText(this).apply { hint = "密钥库密码 (Store Password)" }
        val aliasEt = EditText(this).apply { hint = "别名 (Alias)" }
        val keyPassEt = EditText(this).apply { hint = "密钥密码 (Key Password，同库可留空)" }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (10 * d).toInt(), (20 * d).toInt(), 0)
            addView(ksPassEt)
            addView(aliasEt)
            addView(keyPassEt)
        }
        AlertDialog.Builder(this)
            .setTitle("使用 ${keyFile.name} 签名")
            .setView(box)
            .setPositiveButton("开始签名") { _, _ ->
                val ksPass = ksPassEt.text?.toString().orEmpty()
                val alias = aliasEt.text?.toString().orEmpty().trim()
                val keyPass = keyPassEt.text?.toString().orEmpty().ifEmpty { ksPass }
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        runCatching {
                            val outDir = apkFile.parentFile?.takeIf { it.canWrite() } ?: resolveShadiaoOutputDir("Output")
                            val outApk = File(outDir, "${apkFile.nameWithoutExtension}_custom_signed.apk")
                            val ksType = if (keyFile.name.endsWith(".p12", true)) "PKCS12" else "JKS"
                            val ks = java.security.KeyStore.getInstance(ksType)
                            keyFile.inputStream().use { ks.load(it, ksPass.toCharArray()) }
                            val actualAlias = alias.ifEmpty { ks.aliases().nextElement() }
                            val priv = ks.getKey(actualAlias, keyPass.toCharArray()) as java.security.PrivateKey
                            val certs = ks.getCertificateChain(actualAlias).map { it as java.security.cert.X509Certificate }
                            val sc = com.android.apksig.ApkSigner.SignerConfig.Builder(actualAlias, priv, certs).build()
                            com.android.apksig.ApkSigner.Builder(listOf(sc))
                                .setInputApk(apkFile)
                                .setOutputApk(outApk)
                                .setV1SigningEnabled(true)
                                .setV2SigningEnabled(true)
                                .setV3SigningEnabled(true)
                                .build()
                                .sign()
                            outApk
                        }
                    }
                    res.onSuccess { outApk ->
                        refreshBothPanes()
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("自定义密钥签名完成")
                            .setMessage("输出：${outApk.absolutePath}")
                            .setPositiveButton("安装") { _, _ -> installApkFile(outApk) }
                            .setNegativeButton("关闭", null)
                            .show()
                    }.onFailure { err ->
                        Toast.makeText(this@MainActivity, "签名失败：${err.message}", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAxmlSearchDialog(apkFile: File) {
        val d = resources.displayMetrics.density
        val modes = AxmlSearchMode.values()
        var selectedMode = AxmlSearchMode.CODE
        val modeBtn = TextView(this).apply {
            text = "搜索类型：${selectedMode.label}  ▾"
            textSize = 14f
            setTextColor(Color.parseColor("#1976D2"))
            setPadding(0, (4 * d).toInt(), 0, (10 * d).toInt())
        }
        modeBtn.setOnClickListener {
            AlertDialog.Builder(this)
                .setItems(modes.map { it.label }.toTypedArray()) { _, w ->
                    selectedMode = modes[w]
                    modeBtn.text = "搜索类型：${selectedMode.label}  ▾"
                }
                .show()
        }
        val queryEt = EditText(this).apply {
            hint = "输入搜索关键词 / 0x7f... / #RRGGBB / 整数"
            isSingleLine = true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((20 * d).toInt(), (12 * d).toInt(), (20 * d).toInt(), 0)
            addView(modeBtn)
            addView(queryEt)
        }
        AlertDialog.Builder(this)
            .setTitle("AXML 代码搜索 (${apkFile.name})")
            .setView(box)
            .setPositiveButton("开始搜索") { _, _ ->
                val q = queryEt.text?.toString().orEmpty().trim()
                if (q.isEmpty()) return@setPositiveButton
                Toast.makeText(this, "正在扫描 APK 内全部二进制 XML...", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val hits = withContext(Dispatchers.IO) {
                        runCatching { XmlResourceDecoder().searchXmlInApk(apkFile, q, selectedMode) }.getOrDefault(emptyList())
                    }
                    if (hits.isEmpty()) {
                        Toast.makeText(this@MainActivity, "未找到匹配的 AXML 内容", Toast.LENGTH_SHORT).show()
                        return@launch
                    }
                    val labels = hits.map { "${it.entryPath} : 第${it.lineNumber}行\n${it.preview}" }.toTypedArray()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("AXML 搜索结果 (${hits.size})")
                        .setItems(labels) { _, which ->
                            val hit = hits[which]
                            openCodeViewer(
                                title = File(hit.entryPath).name,
                                apkFile = apkFile,
                                mode = CodeViewerActivity.MODE_XML,
                                entryPath = hit.entryPath
                            )
                        }
                        .setNegativeButton("关闭", null)
                        .show()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun launchCompareWithOtherPane(side: Int, fileA: File, defaultMode: String) {
        val otherSide = if (side == 0) 1 else 0
        val otherPane = getPane(otherSide)
        val candidates = otherPane.items.filter { !it.isParentLink && !it.isDirectory }
        if (candidates.isEmpty()) {
            Toast.makeText(this, "另一侧窗口没有可对比的文件，请先在另一侧打开目标目录", Toast.LENGTH_LONG).show()
            return
        }
        val names = candidates.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("选择另一侧文件进行对比 (${defaultMode.uppercase()})")
            .setItems(names) { _, which ->
                val fileB = File(candidates[which].path)
                startActivity(
                    Intent(this, CompareActivity::class.java).apply {
                        putExtra(CompareActivity.EXTRA_MODE, defaultMode)
                        putExtra(CompareActivity.EXTRA_FILE_A, fileA.absolutePath)
                        putExtra(CompareActivity.EXTRA_FILE_B, fileB.absolutePath)
                    }
                )
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun convertSplitBundleToApk(bundleFile: File) {
        Toast.makeText(this, "正在合并转换 ${bundleFile.name}...", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val outDir = bundleFile.parentFile?.takeIf { it.canWrite() } ?: resolveShadiaoOutputDir("Output")
                    val outApk = File(outDir, "${bundleFile.nameWithoutExtension}_merged.apk")
                    val workDir = File(cacheDir, "apks_convert_work").apply { mkdirs() }
                    val r = ApksConverter.convertToSingleApk(this@MainActivity, bundleFile, outApk, workDir); "输出：${r.outputApk.absolutePath}\n已合并拆分包：${r.mergedSplitCount} 个 · 总条目：${r.totalEntries}"
                }
            }
            res.onSuccess { msg ->
                refreshBothPanes()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Apks/Xapk 转 APK 成功")
                    .setMessage(msg)
                    .setPositiveButton("确定", null)
                    .show()
            }.onFailure { err ->
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("转换失败")
                    .setMessage(err.message ?: "未知错误")
                    .setPositiveButton("知道了", null)
                    .show()
            }
        }
    }

    private fun convertLocalDexToJar(dexFile: File) {
        lifecycleScope.launch {
            Toast.makeText(this@MainActivity, "正在将 DEX 转为 JAR...", Toast.LENGTH_SHORT).show()
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val outDir = dexFile.parentFile ?: resolveShadiaoOutputDir("Output")
                    val outJar = File(outDir, "${dexFile.nameWithoutExtension}.jar")
                    com.shadiao.manager.decompiler.DexJarConverter.dexToJar(dexFile, outJar)
                }
            }
            res.onSuccess { r ->
                refreshBothPanes()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("DEX 转 JAR 完成")
                    .setMessage("输出文件：${r.outputFile.absolutePath}\n包含类数量：${r.entryCount}\n转换警告：${r.warningCount}")
                    .setPositiveButton("确定", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "DEX 转 JAR 失败：${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun convertApkDexToJar(apkFile: File, dexName: String) {
        lifecycleScope.launch {
            Toast.makeText(this@MainActivity, "正在提取并转换 $dexName...", Toast.LENGTH_SHORT).show()
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val outDir = apkFile.parentFile ?: resolveShadiaoOutputDir("Output")
                    val cleanDex = dexName.replace("/", "_").removeSuffix(".dex")
                    val outJar = File(outDir, "${apkFile.nameWithoutExtension}_$cleanDex.jar")
                    com.shadiao.manager.decompiler.DexJarConverter.apkDexToJar(apkFile, dexName, outJar, cacheDir)
                }
            }
            res.onSuccess { r ->
                refreshBothPanes()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("DEX 转 JAR 完成")
                    .setMessage("输出文件：${r.outputFile.absolutePath}\n包含类数量：${r.entryCount}\n转换警告：${r.warningCount}")
                    .setPositiveButton("确定", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "DEX 转 JAR 失败：${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun convertJarOrClassToDex(inputFile: File) {
        lifecycleScope.launch {
            Toast.makeText(this@MainActivity, "正在转换为 DEX...", Toast.LENGTH_SHORT).show()
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val outDir = inputFile.parentFile ?: resolveShadiaoOutputDir("Output")
                    val outDex = File(outDir, "${inputFile.nameWithoutExtension}.dex")
                    com.shadiao.manager.decompiler.DexJarConverter.jarOrClassToDex(inputFile, outDex)
                }
            }
            res.onSuccess { r ->
                refreshBothPanes()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("转 DEX 完成")
                    .setMessage("输出文件：${r.outputFile.absolutePath}\n包含类数量：${r.entryCount}")
                    .setPositiveButton("确定", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "转 DEX 失败：${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun repairLocalDexFile(dexFile: File) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val out = File(dexFile.parentFile ?: resolveShadiaoOutputDir("Output"), "${dexFile.nameWithoutExtension}_repaired.dex")
                    val r = DexRepairHelper.repairDexFile(dexFile, out)
                    out to r
                }
            }
            res.onSuccess { (out, r) ->
                refreshBothPanes()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("DEX 修复完成")
                    .setMessage("输出：${out.absolutePath}\n原大小：${r.originalSize} B -> 修复后：${r.repairedSize} B\nfile_size 修复：${r.fixedFileSize} · SHA-1 修复：${r.fixedSignature}\nChecksum 修复：${r.fixedChecksum} · 清理尾部冗余：${r.trimmedTrailingBytes} B")
                    .setPositiveButton("确定", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "DEX 修复失败：${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun repairDexFromApk(apkFile: File, dexName: String) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val tmpIn = File(cacheDir, "dex_repair_in_${System.currentTimeMillis()}.dex")
                    val outDir = resolveShadiaoOutputDir("Output")
                    val outDex = File(outDir, "${apkFile.nameWithoutExtension}_${dexName.replace("/", "_")}_repaired.dex")
                    java.util.zip.ZipFile(apkFile).use { zf ->
                        val e = zf.getEntry(dexName) ?: error("找不到 $dexName")
                        zf.getInputStream(e).use { input ->
                            tmpIn.outputStream().use { input.copyTo(it) }
                        }
                    }
                    val r = DexRepairHelper.repairDexFile(tmpIn, outDex)
                    tmpIn.delete()
                    outDex to r
                }
            }
            res.onSuccess { (out, r) ->
                refreshBothPanes()
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("DEX 修复完成")
                    .setMessage("输出：${out.absolutePath}\n原大小：${r.originalSize} B -> 修复后：${r.repairedSize} B\nfile_size 修复：${r.fixedFileSize} · SHA-1 修复：${r.fixedSignature}\nChecksum 修复：${r.fixedChecksum} · 清理尾部冗余：${r.trimmedTrailingBytes} B")
                    .setPositiveButton("确定", null)
                    .show()
            }.onFailure { err ->
                Toast.makeText(this@MainActivity, "DEX 修复失败：${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }


    private fun handleIncomingLocateIntent(incoming: Intent?) {
        if (incoming == null) return
        val action = incoming.action ?: return
        val uri: Uri? = when (action) {
            Intent.ACTION_SEND -> {
                val streamUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    incoming.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    incoming.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                streamUri ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri ?: incoming.data
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    incoming.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                list?.firstOrNull() ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            }
            Intent.ACTION_VIEW -> incoming.data ?: incoming.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            else -> null
        }
        if (uri == null) return
        if (!handledLocateIntents.add(incoming)) return

        lifecycleScope.launch {
            val resolved = withContext(Dispatchers.IO) {
                UriPathResolver.resolveToRealFile(this@MainActivity, uri)
            }
            if (resolved != null) {
                val targetDir = if (resolved.isDirectory) resolved else (resolved.parentFile ?: resolved)
                if (targetDir.exists()) {
                    locateFileInPane(activeSide, resolved)
                    Toast.makeText(this@MainActivity, "已定位到：${resolved.absolutePath}", Toast.LENGTH_LONG).show()
                    return@launch
                }
            }
            val displayName = withContext(Dispatchers.IO) { queryFileName(uri) } ?: "shared_file"
            AlertDialog.Builder(this@MainActivity)
                .setTitle("无法直接定位真实目录")
                .setMessage("对方应用分享的「$displayName」位于其私有沙盒内，系统未开放真实路径。是否另存到 Download 文件夹并定位？")
                .setPositiveButton("另存并定位") { _, _ ->
                    lifecycleScope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            runCatching {
                                val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                                dl.mkdirs()
                                val out = File(dl, displayName)
                                contentResolver.openInputStream(uri)?.use { input ->
                                    out.outputStream().use { output -> input.copyTo(output) }
                                }
                                if (out.exists() && out.length() > 0) out else null
                            }.getOrNull()
                        }
                        if (saved != null) {
                            locateFileInPane(activeSide, saved)
                            Toast.makeText(this@MainActivity, "已保存到：${saved.absolutePath}", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this@MainActivity, "读取分享文件失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun showFirstLaunchAboutDialogIfNeeded(verName: String) {
        val prefs = getSharedPreferences("shadiao_mt_settings", MODE_PRIVATE)
        if (prefs.getBoolean("first_launch_about_v1", false)) return

        val msg = "定位：免费开源的 Android 双栏文件管理与逆向分析工具\n" +
            "开源计划：本软件将在完善后完整开源至 GitHub，永久免费给大家使用。\n\n" +
            "整体技术框架：\n" +
            "• Kotlin + Android SDK + Coroutines\n" +
            "• 双栏文件管理 + Root / Shizuku 13.1.5\n" +
            "• smali / baksmali 3.0.10 + jadx 1.5.6（DEX/Smali/Java + CFG 流程图）\n" +
            "• ARSCLib 1.4.0 + apktool-lib 2.11.1（AXML/ARSC 编辑器++）\n" +
            "• apksig 8.7.3（V1/V2/V3 签名 + 自定义密钥）\n" +
            "• Hex 编辑器 + 文本/DEX/ARSC 对比工具"

        val dlg = AlertDialog.Builder(this)
            .setTitle("关于 SD管理器 v$verName")
            .setMessage(msg)
            .setCancelable(false)
            .setPositiveButton("我知道了") { _, _ ->
                prefs.edit().putBoolean("first_launch_about_v1", true).apply()
            }
            .setNeutralButton("查看完整技术框架") { _, _ ->
                prefs.edit().putBoolean("first_launch_about_v1", true).apply()
                startActivity(Intent(this, AboutActivity::class.java))
            }
            .create()
        dlg.window?.setBackgroundDrawableResource(R.drawable.bg_dialog_rounded)
        if (!isFinishing && !isDestroyed) {
            firstLaunchAboutDialog = dlg
            dlg.show()
        }
    }


    private fun locateFileInPane(side: Int, targetFile: File) {
        if (targetFile.isDirectory) {
            navigateTo(side, PaneLocation(localDir = targetFile))
            return
        }
        val parent = targetFile.parentFile ?: getPane(side).location.localDir
        val pane = getPane(side)
        pane.lastLocateAtMs = System.currentTimeMillis()
        pane.pendingLocatePath = targetFile.absolutePath
        navigateTo(side, PaneLocation(localDir = parent))
    }

    private fun showAppLockPrompt() {
        val input = EditText(this).apply {
            hint = "输入 4~8 位数字密码解锁"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        val dlg = AlertDialog.Builder(this)
            .setTitle("SD管理器已加锁")
            .setMessage("请输入应用锁 PIN 密码以继续")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("解锁", null)
            .setNegativeButton("退出") { _, _ -> finish() }
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val entered = input.text.toString().trim()
            if (entered == appSettings.appLockPin) {
                isAppUnlocked = true
                dlg.dismiss()
            } else {
                input.error = "密码错误，请重试"
                input.setText("")
            }
        }
    }

    private fun installApksSilent(apkFiles: List<File>) {
        if (apkFiles.isEmpty()) return
        val dlg = AlertDialog.Builder(this)
            .setTitle("Root / Shizuku 静默安装 (${apkFiles.size} 项)")
            .setMessage("正在静默安装 APK，请稍候...")
            .setCancelable(false)
            .show()
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                com.shadiao.manager.repacker.BatchPackageInstaller.batchInstallApks(apkFiles)
            }
            dlg.dismiss()
            val failDetails = res.details.filter { !it.success }
                .take(5)
                .joinToString("\n") { "${it.target}: ${it.output}" }
            val msg = buildString {
                append("共 ${res.total} 项：成功 ${res.succeeded} 项，失败 ${res.failed} 项")
                if (failDetails.isNotEmpty()) append("\n\n失败详情：\n$failDetails")
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle("静默安装完成")
                .setMessage(msg)
                .setPositiveButton("确定", null)
                .show()
        }
    }
}
