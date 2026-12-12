package com.galgame.portalvr.content

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.galgame.portalvr.krkr.KrkrGameEntry
import com.galgame.portalvr.krkr.ClassicStartup
import com.galgame.portalvr.krkr.KrkrLibraryStore
import com.galgame.portalvr.krkr.LibraryGame
import com.galgame.portalvr.krkr.SafGameImporter
import com.galgame.portalvr.platform.GameFolderPickerActivity
import com.galgame.portalvr.platform.ClassicPlayerActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal fun openStoragePermission(context: Context) {
    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try { context.startActivity(intent) } catch (_: Exception) {
        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private data class ImportRequest(val repair: LibraryGame? = null)

@Composable
fun GameLibraryScreen(store: KrkrLibraryStore, returnMessage: String?, onSpatialPlay: (KrkrGameEntry) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layerStore = remember(context) { LayerProfileStore(context) }
    var games by remember { mutableStateOf(emptyList<LibraryGame>()) }
    var loaded by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    var storageAllowed by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    var message by remember { mutableStateOf(returnMessage.orEmpty()) }
    var importer by remember { mutableStateOf<ImportRequest?>(null) }
    var launchTarget by remember { mutableStateOf<LibraryGame?>(null) }
    var archiveChoices by remember { mutableStateOf(emptyList<File>()) }
    var pickerRequestId by rememberSaveable { mutableStateOf<String?>(null) }
    var menuId by remember { mutableStateOf<String?>(null) }
    var renameId by remember { mutableStateOf<String?>(null) }
    var renameText by remember { mutableStateOf("") }

    // Scan automatically at entry; import, rename and permission refresh must not silently
    // discover unrelated games or compete with a repair's chosen directory.
    suspend fun refresh(scan: Boolean = false) {
        games = withContext(Dispatchers.IO) { store.refresh(scan) }
        loaded = true
    }
    fun runTask(label: String, task: suspend () -> Unit) {
        if (working) return
        working = true
        message = label
        scope.launch {
            try { task() } catch (e: CancellationException) { throw e }
            catch (e: Exception) { message = e.message ?: "操作失败，请重试"; loaded = true }
            finally { working = false }
        }
    }
    fun openDemo() = runTask("正在准备内置示例…") {
        pickerRequestId = null
        menuId = null
        val demo = withContext(Dispatchers.IO) { store.prepareDemo() }
        if (games.none { it == demo }) refresh()
        message = ""
        launchTarget = demo
    }
    fun openImport(repair: LibraryGame? = null) {
        pickerRequestId = null
        menuId = null
        message = ""
        importer = ImportRequest(repair)
    }
    fun addComplete(added: LibraryGame, repair: Boolean) {
        importer = null
        message = if (repair) "已修复 ${added.title}" else "已添加 ${added.title}"
    }

    LaunchedEffect(Unit) {
        try { refresh(scan = true) } catch (e: CancellationException) { throw e }
        catch (e: Exception) { message = "无法读取游戏库：${e.message}"; loaded = true }
        var permissionDirty = false
        while (true) {
            delay(900)
            val now = Environment.isExternalStorageManager()
            if (now != storageAllowed) { storageAllowed = now; permissionDirty = true }
            if (permissionDirty && !working && pickerRequestId == null) {
                permissionDirty = false
                // The folder browser reacts to the permission state immediately. Re-check
                // existing records, without discovering new ones behind the import dialog.
                runTask("正在重新校验…") { refresh(); message = "" }
            }
        }
    }
    LaunchedEffect(Unit) {
        GameFolderPickerActivity.results.collect { selection ->
            if (selection.requestId != pickerRequestId) return@collect
            pickerRequestId = null
            val uri = selection.uri
            val repairId = selection.repairId
            if (uri == null) {
                selection.error?.let {
                    openImport(games.firstOrNull { game -> game.id == repairId })
                    message = it
                }
                return@collect
            }
            importer = ImportRequest(games.firstOrNull { it.id == repairId })
            val selectedName = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty().ifBlank { "所选目录" }
            runTask("正在校验并导入 $selectedName…") {
                val added = try {
                    withContext(Dispatchers.IO) { SafGameImporter.import(context, store, uri, repairId) }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    throw IllegalArgumentException("$selectedName：${e.message ?: "无法读取所选目录"}", e)
                }
                refresh()
                addComplete(added, repairId != null)
            }
        }
    }
    LaunchedEffect(message, working, importer) {
        // Successful receipts are useful immediately, not persistent library chrome.
        if (!working && importer == null &&
            listOf("已添加 ", "已修复 ", "已移除 ", "已重命名", "发现 ").any { message.startsWith(it) }) {
            delay(4500)
            message = ""
        }
    }
    suspend fun launchClassic(game: LibraryGame, entryFile: File) {
        val tasks = context.getSystemService(android.app.ActivityManager::class.java).appTasks
        val active = tasks.firstOrNull {
            val info = it.taskInfo
            info.numActivities > 0 && info.isRunning && info.topActivity?.className == ClassicPlayerActivity::class.java.name
        }
        if (active != null) {
            active.moveToFront()
            if (active.taskInfo.baseIntent.getStringExtra(ClassicPlayerActivity.EXTRA_GAME_ID) != game.id) {
                android.widget.Toast.makeText(context, "请先结束当前游戏，再启动其他作品", android.widget.Toast.LENGTH_SHORT).show()
            }
            launchTarget = null
            archiveChoices = emptyList()
            message = ""
            return
        }
        context.startActivity(Intent(context, ClassicPlayerActivity::class.java)
            .putExtra(ClassicPlayerActivity.EXTRA_GAME_ID, game.id)
            .putExtra(ClassicPlayerActivity.EXTRA_ARCHIVE, entryFile.takeUnless { it.path == game.path }?.name)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        launchTarget = null
        archiveChoices = emptyList()
        withContext(Dispatchers.IO) { store.markPlayed(game.id) }
        refresh()
        message = ""
    }
    fun play(game: LibraryGame, spatialProfile: LayerProfile? = null) = runTask("正在校验 ${game.title}…") {
        val candidates = if (spatialProfile == null) {
            withContext(Dispatchers.IO) { ClassicStartup.candidates(File(game.path)) }
        } else emptyList()
        val check = if (candidates.isEmpty()) {
            withContext(Dispatchers.IO) { KrkrLibraryStore.inspect(File(game.path)) }
        } else null
        if (check != null && !check.valid) {
            launchTarget = null
            refresh()
            openImport(games.firstOrNull { it.id == game.id } ?: game)
            message = "原目录不可用：${check.message}"
        } else if (spatialProfile != null) {
            check(withContext(Dispatchers.IO) { layerStore.save(game.id, spatialProfile) }) {
                "图层配置未能保存，请重试"
            }
            launchTarget = null
            onSpatialPlay(game.entry())
        } else {
            require(candidates.isNotEmpty()) { "找不到可读的启动文件" }
            if (candidates.size == 1) launchClassic(game, candidates.single())
            else {
                archiveChoices = candidates
                message = ""
            }
        }
    }
    val enabled = loaded && !working
    val overlayActive = importer != null || menuId != null || renameId != null || launchTarget != null
    val homeEnabled = enabled && !overlayActive
    val duplicateLabels = remember(games) { duplicateLocationLabels(games) }
    val demoInLibrary = remember(games, store) { games.any(store::isDemo) }

    LibraryPanel {
        LibraryHome(
            games = games, loaded = loaded, store = store, duplicateLabels = duplicateLabels,
            enabled = homeEnabled, overlayActive = overlayActive,
            message = message.takeIf { !overlayActive }.orEmpty(), working = working,
            onAdd = { openImport() },
            onDemo = if (demoInLibrary) null else ::openDemo,
            onSelect = { game ->
                pickerRequestId = null
                when {
                    store.isDemo(game) -> openDemo()
                    game.available -> { message = ""; launchTarget = game }
                    else -> openImport(game)
                }
            },
            onManage = { game -> pickerRequestId = null; message = ""; menuId = game.id },
        )
        launchTarget?.let { game ->
            if (archiveChoices.isEmpty()) LaunchModeDialog(game, layerStore, enabled, message.takeUnless { working }.orEmpty(),
                onClassic = { play(game) }, onSpatial = { profile -> play(game, profile) },
                onClose = { launchTarget = null; message = "" })
            else ArchiveChoiceDialog(archiveChoices, enabled, message.takeUnless { working }.orEmpty(),
                onPick = { file -> runTask("正在启动…") { launchClassic(game, file) } },
                onBack = { archiveChoices = emptyList(); message = "" })
        }
        val request = importer
        if (request != null) {
            FolderImporter(context, storageAllowed, request.repair, busy = working, message = message,
                onClose = { importer = null; message = "" },
                onMessage = { message = it },
                onSystemPicker = {
                    val id = UUID.randomUUID().toString()
                    pickerRequestId = id
                    // PICO can close the external window without returning an activity result.
                    // Hand control back to the library before opening that window.
                    importer = null
                    message = ""
                    runCatching { GameFolderPickerActivity.open(context, id, request.repair?.id) }.onFailure {
                        pickerRequestId = null
                        importer = request
                        message = "系统目录选择器无法打开，请使用内置目录"
                    }
                },
                onScan = {
                    runTask("正在扫描常用目录…") {
                        val before = games.map { it.id }.toSet()
                        refresh(scan = true)
                        val added = games.count { it.id !in before }
                        if (added > 0) importer = null
                        message = if (added == 0) "未发现新游戏" else "发现 $added 款游戏"
                        if (!storageAllowed) message += "（仅扫描可访问目录）"
                    }
                },
                onAdd = { directory ->
                    runTask(if (request.repair != null) "正在修复目录…" else "正在添加游戏…") {
                        val added = withContext(Dispatchers.IO) {
                            request.repair?.let { store.relink(it.id, directory) } ?: store.add(directory)
                        }
                        refresh()
                        addComplete(added, request.repair != null)
                    }
                })
        }
        val menu = games.firstOrNull { it.id == menuId }
        if (menu != null) LibraryManageDialog(
            game = menu, store = store, enabled = enabled,
            onClose = { menuId = null },
            onRepair = { if (store.isDemo(menu)) openDemo() else openImport(menu) },
            onRename = {
                renameId = menu.id
                renameText = menu.title
                menuId = null
            },
            onRemove = {
                menuId = null
                runTask("正在移除记录…") {
                    withContext(Dispatchers.IO) { store.remove(menu.id) }
                    refresh()
                    message = "已移除 ${menu.title}，本地文件保留"
                }
            },
        )
        val rename = games.firstOrNull { it.id == renameId }
        if (rename != null) LibraryRenameDialog(
            text = renameText, enabled = enabled,
            onTextChange = { renameText = it.take(100) },
            onClose = { renameId = null },
            onSave = {
                val title = renameText
                renameId = null
                runTask("正在保存名称…") {
                    withContext(Dispatchers.IO) { store.rename(rename.id, title) }
                    refresh(); message = "已重命名"
                }
            },
        )
    }
}
