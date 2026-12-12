package com.galgame.portalvr.content

import android.content.Context
import android.os.Environment
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.galgame.portalvr.krkr.GameDirectoryCheck
import com.galgame.portalvr.krkr.KrkrLibraryStore
import com.galgame.portalvr.krkr.LibraryGame
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

private data class FolderListing(val directory: File, val storageAllowed: Boolean, val folders: List<File>, val check: GameDirectoryCheck)

@Composable
internal fun FolderImporter(context: Context, storageAllowed: Boolean, repair: LibraryGame?, busy: Boolean, message: String,
                           onClose: () -> Unit, onMessage: (String) -> Unit, onSystemPicker: () -> Unit,
                           onScan: () -> Unit, onAdd: (File) -> Unit) {
    val storage = Environment.getExternalStorageDirectory()
    val privateDir = remember(context) { context.getExternalFilesDir("games") ?: File(context.filesDir, "games").apply { mkdirs() } }
    val internalDir = remember(context) { File(context.filesDir, "games").apply { mkdirs() } }
    val galgameDir = remember(storage) { File(storage, "Galgame") }
    val roots = remember(storage, privateDir, internalDir) {
        listOf("全部存储" to storage, "Galgame" to galgameDir, "下载" to File(storage, "Download"),
            "文档" to File(storage, "Documents"), "应用目录" to privateDir) +
            if (privateDir != internalDir) listOf("应用内部目录" to internalDir) else emptyList()
    }
    fun File.isWithin(root: File): Boolean {
        val path = absolutePath
        val base = root.absolutePath
        return path == base || path.startsWith("$base/")
    }
    fun isPrivate(dir: File) = dir.isWithin(privateDir) || dir.isWithin(internalDir)
    var directory by remember(repair?.id) {
        val old = repair?.let { File(it.path) }
        val initial = when {
            old != null && (old.isWithin(storage) || isPrivate(old)) -> old.takeIf { it.isDirectory } ?: old.parentFile
            storageAllowed -> galgameDir.takeIf { it.isDirectory } ?: storage
            else -> privateDir
        }
        mutableStateOf(initial ?: privateDir)
    }
    var chooseLocation by remember { mutableStateOf(false) }
    var scanRequested by remember { mutableStateOf(false) }
    val folderScroll = remember(directory, chooseLocation) { ScrollState(0) }
    val listing by produceState<FolderListing?>(null, directory, storageAllowed) {
        value = null
        val selected = directory
        val permission = storageAllowed
        value = withContext(Dispatchers.IO) {
            val folders = runCatching { selected.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() } }.getOrNull().orEmpty()
            FolderListing(selected, permission, folders, KrkrLibraryStore.inspect(selected))
        }
    }
    // produceState changes asynchronously. Never enable Add from the previous directory's
    // validation during the transition to a different folder or permission state.
    val current = listing?.takeIf { it.directory == directory && it.storageAllowed == storageAllowed }
    val check = current?.check
    val limitedByPermission = !storageAllowed && !isPrivate(directory) && check != null && !check.valid
    val needsPermission = limitedByPermission && check?.readable == false
    val boundary = when {
        directory.isWithin(privateDir) -> privateDir
        directory.isWithin(internalDir) -> internalDir
        directory.isWithin(storage) -> storage
        else -> directory
    }
    val parent = directory.parentFile?.takeIf { directory != boundary && it.isWithin(boundary) }
    fun navigate(to: File) {
        directory = to
        chooseLocation = false
        scanRequested = false
        onMessage("")
    }
    fun requestPermission() {
        runCatching { openStoragePermission(context) }.onFailure {
            onMessage("无法打开授权页面，请使用系统选择器")
        }
    }

    Box(Modifier.fillMaxSize().background(LibraryInk.Scrim), contentAlignment = Alignment.Center) {
        Column(Modifier.fillMaxWidth(0.92f).fillMaxHeight(0.94f).clip(LibraryInk.PanelShape)
            .background(LibraryInk.Panel).border(1.dp, LibraryInk.Line, LibraryInk.PanelShape)
            .padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (repair == null) "选择游戏文件夹" else "修复 · ${repair.title}", Modifier.weight(1f),
                    color = LibraryInk.Paper, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                LibraryButton("系统选择器", enabled = !busy, onClick = onSystemPicker)
                LibraryButton("关闭", tone = LibraryButtonTone.Quiet, enabled = !busy, onClick = onClose)
            }
            LibraryDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                LibraryButton(if (chooseLocation) "位置 ▴" else "位置 ▾", enabled = !busy) { chooseLocation = !chooseLocation }
                LibraryButton("← 上一级", enabled = !busy && parent != null && !chooseLocation) { parent?.let(::navigate) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("当前位置", color = LibraryInk.Muted, fontSize = 11.sp)
                    Text(directory.absolutePath, color = LibraryInk.Paper, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(Modifier.fillMaxWidth().weight(1f).clip(LibraryInk.CardShape).background(LibraryInk.Inset)
                .border(1.dp, LibraryInk.Line, LibraryInk.CardShape).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Text(if (chooseLocation) "存储位置" else "文件夹", Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    color = LibraryInk.Muted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(folderScroll), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (chooseLocation) {
                        roots.forEach { (label, dir) -> FolderRow(label, enabled = !busy) { navigate(dir) } }
                    } else when {
                        current == null -> FolderListNote("正在读取目录…")
                        needsPermission -> {
                            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("此位置需要本地存储访问权限。也可以使用系统选择器。", color = LibraryInk.Muted, fontSize = 14.sp)
                                LibraryButton("授权访问", enabled = !busy, onClick = ::requestPermission)
                            }
                        }
                        !current.check.readable -> FolderListNote("无法读取此处，选择其他位置")
                        current.folders.isEmpty() -> FolderListNote("没有子文件夹")
                        else -> current.folders.forEach { folder -> FolderRow(folder.name, enabled = !busy) { navigate(folder) } }
                    }
                }
            }
            val validation = when {
                check == null -> "正在校验…"
                needsPermission -> "未能校验目录"
                !check.exists -> "目录不存在"
                !check.readable -> "目录不可读取"
                !check.valid -> "未找到 startup.tjs 或 XP3 游戏封包"
                check.xp3Count > 0 -> "✓ 已找到游戏文件 · ${check.xp3Count} 个 XP3"
                else -> "✓ 已找到游戏文件 · startup.tjs"
            }
            // Keep folder validation adjacent to the commit action, separate from navigation.
            Column(Modifier.fillMaxWidth().clip(LibraryInk.ControlShape).background(LibraryInk.Surface)
                .border(1.dp, if (!chooseLocation && check?.valid == true) LibraryInk.Celadon.copy(alpha = 0.5f) else LibraryInk.Line,
                    LibraryInk.ControlShape).padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (chooseLocation) "选择一个存储位置继续浏览" else validation,
                    color = when {
                        chooseLocation -> LibraryInk.Muted
                        check?.valid == true -> LibraryInk.Celadon
                        check != null && !check.readable -> LibraryInk.Warning
                        else -> LibraryInk.Muted
                    }, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                if (message.isNotBlank()) Text(message, color = LibraryInk.Paper, fontSize = 13.sp, maxLines = 3)
                if (!chooseLocation && limitedByPermission && !needsPermission) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("公共目录中的部分文件可能不可访问。", Modifier.weight(1f), color = LibraryInk.Muted, fontSize = 12.sp)
                        LibraryButton("授权访问", enabled = !busy, onClick = ::requestPermission)
                    }
                }
                if (scanRequested) {
                    Text("常用目录：Galgame、下载/Galgame、文档/Galgame、应用目录", color = LibraryInk.Muted, fontSize = 12.sp)
                    if (!storageAllowed && !limitedByPermission) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("扫描公共目录需要访问权限。", Modifier.weight(1f), color = LibraryInk.Muted, fontSize = 12.sp)
                            LibraryButton("授权访问", enabled = !busy, onClick = ::requestPermission)
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                if (repair == null) LibraryButton("扫描常用目录", enabled = !busy) {
                    scanRequested = true
                    onScan()
                }
                Spacer(Modifier.weight(1f))
                LibraryButton(if (repair == null) "添加此文件夹" else "使用此文件夹", tone = LibraryButtonTone.Primary,
                    enabled = check?.valid == true && !busy && !chooseLocation) { onAdd(directory) }
            }
        }
    }
}

@Composable
private fun FolderListNote(message: String) {
    Text(message, Modifier.padding(12.dp), color = LibraryInk.Muted, fontSize = 14.sp)
}

@Composable
private fun FolderRow(name: String, enabled: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clip(LibraryInk.ControlShape)
        .background(if (hover && enabled) LibraryInk.Hover else LibraryInk.Surface)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(24.dp).height(21.dp)) {
            Box(Modifier.align(Alignment.TopStart).width(11.dp).height(9.dp)
                .clip(RoundedCornerShape(3.dp)).background(LibraryInk.Celadon))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(15.dp)
                .clip(RoundedCornerShape(3.dp)).background(LibraryInk.Celadon))
        }
        Spacer(Modifier.width(12.dp))
        Text(name, Modifier.weight(1f), color = LibraryInk.Paper, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("›", color = LibraryInk.Muted, fontSize = 20.sp)
    }
}
