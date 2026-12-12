package com.galgame.portalvr.content

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.galgame.portalvr.krkr.KrkrLibraryStore
import com.galgame.portalvr.krkr.LibraryGame
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A quiet graphite reading room, with warm paper and celadon for the active task. */
internal object LibraryInk {
    val Canvas = Color(0xFF181C1C)
    val Panel = Color(0xFF252B2A)
    val Surface = Color(0xFF2B3230)
    val Inset = Color(0xFF1C2221)
    val Hover = Color(0xFF394540)
    val Line = Color(0xFF444D48)
    val Paper = Color(0xFFF4F0E7)
    val Muted = Color(0xFFB8C2BA)
    val Celadon = Color(0xFFB3DCBC)
    val Bright = Color(0xFFD0EBD3)
    val OnCeladon = Color(0xFF182D22)
    val Warning = Color(0xFFF0C0A5)
    val Scrim = Color(0xC40D1110)
    val PanelShape = RoundedCornerShape(28.dp)
    val CardShape = RoundedCornerShape(17.dp)
    val ControlShape = RoundedCornerShape(11.dp)
}

internal enum class LibraryButtonTone { Primary, Secondary, Quiet, Danger }

@Composable
internal fun LibraryButton(
    label: String, modifier: Modifier = Modifier,
    tone: LibraryButtonTone = LibraryButtonTone.Secondary, enabled: Boolean = true,
    actionLabel: String? = null, onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val primary = tone == LibraryButtonTone.Primary
    val danger = tone == LibraryButtonTone.Danger
    val quiet = tone == LibraryButtonTone.Quiet
    val shape = LibraryInk.ControlShape
    val fill = when {
        !enabled -> LibraryInk.Inset
        primary && hovered -> LibraryInk.Bright
        primary -> LibraryInk.Celadon
        danger && hovered -> Color(0xFF563C33)
        danger -> Color(0xFF382D28)
        hovered -> LibraryInk.Hover
        quiet -> Color.Transparent
        else -> LibraryInk.Surface
    }
    val ink = when {
        !enabled -> LibraryInk.Muted.copy(alpha = 0.47f)
        primary -> LibraryInk.OnCeladon
        danger -> LibraryInk.Warning
        else -> LibraryInk.Paper
    }
    Box(
        modifier.heightIn(min = 44.dp).clip(shape).background(fill)
            .border(1.dp, when {
                !enabled -> LibraryInk.Line.copy(alpha = 0.5f)
                primary -> LibraryInk.Celadon
                danger -> Color(0xFF785748)
                quiet && !hovered -> Color.Transparent
                else -> LibraryInk.Line
            }, shape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled,
                role = Role.Button, onClickLabel = actionLabel, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = ink, fontSize = 14.sp,
            fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium, maxLines = 1)
    }
}

@Composable
internal fun LibraryPanel(content: @Composable BoxScope.() -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(max = 1000.dp).heightIn(max = 620.dp).fillMaxSize()
            .clip(LibraryInk.PanelShape)
            .background(Brush.verticalGradient(listOf(LibraryInk.Panel, LibraryInk.Canvas)))
            .border(1.dp, LibraryInk.Line, LibraryInk.PanelShape), content = content)
    }
}

@Composable
internal fun LibraryDivider() {
    Spacer(Modifier.fillMaxWidth().height(1.dp).background(LibraryInk.Line))
}

@Composable
internal fun LibraryHome(
    games: List<LibraryGame>, loaded: Boolean, store: KrkrLibraryStore,
    duplicateLabels: Map<String, String>, enabled: Boolean, overlayActive: Boolean,
    message: String, working: Boolean, onAdd: () -> Unit, onDemo: (() -> Unit)?,
    onSelect: (LibraryGame) -> Unit, onManage: (LibraryGame) -> Unit,
) {
    val shelf = remember(games) { libraryShelf(games) }
    Column(Modifier.fillMaxSize().then(if (overlayActive) Modifier.clearAndSetSemantics {} else Modifier)
        .padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(androidx.compose.ui.res.stringResource(com.galgame.portalvr.R.string.app_name),
                color = LibraryInk.Paper, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
            if (loaded && games.isNotEmpty()) {
                Text("${games.size} 款游戏", color = LibraryInk.Muted, fontSize = 13.sp)
            }
            Spacer(Modifier.weight(1f))
            if (loaded && games.isNotEmpty()) {
                if (onDemo != null) LibraryButton("体验示例", enabled = enabled, onClick = onDemo)
                LibraryButton("＋ 添加游戏", tone = LibraryButtonTone.Primary, enabled = enabled, onClick = onAdd)
            }
        }
        LibraryDivider()
        Box(Modifier.fillMaxWidth().weight(1f)) {
            when {
                !loaded -> Text("正在加载…", Modifier.align(Alignment.Center), color = LibraryInk.Muted, fontSize = 18.sp)
                shelf.featured == null -> EmptyShelf(enabled, onAdd, onDemo)
                else -> BoxWithConstraints(Modifier.fillMaxSize()) {
                    val wide = maxWidth >= 650.dp
                    val columns = when {
                        maxWidth >= 810.dp -> 3
                        maxWidth >= 560.dp -> 2
                        else -> 1
                    }
                    val single = games.size == 1
                    LazyColumn(Modifier.fillMaxSize(),
                        verticalArrangement = if (single) Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
                            else Arrangement.spacedBy(15.dp)) {
                        val game = shelf.featured
                        item(key = "featured-" + game.id) {
                            FeaturedGame(game, store, duplicateLabels[game.id], single, wide, enabled,
                                onSelect = { onSelect(game) }, onManage = { onManage(game) })
                        }
                        if (shelf.recent.isNotEmpty()) {
                            shelfSection("最近游玩", shelf.recent, columns, store, duplicateLabels, enabled, onSelect, onManage)
                        }
                        if (shelf.unplayed.isNotEmpty()) {
                            shelfSection("未游玩", shelf.unplayed, columns, store, duplicateLabels, enabled, onSelect, onManage)
                        }
                    }
                }
            }
        }
        // Transient receipts belong to the active surface, not permanent library chrome.
        if (message.isNotEmpty()) {
            Text(message, color = if (working) LibraryInk.Celadon else LibraryInk.Paper,
                fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EmptyShelf(enabled: Boolean, onAdd: () -> Unit, onDemo: (() -> Unit)?) {
    Column(Modifier.fillMaxSize().clip(LibraryInk.CardShape).background(LibraryInk.Inset)
        .border(1.dp, LibraryInk.Line, LibraryInk.CardShape),
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally) {
        BookMotif(large = true)
        Text("还没有游戏", color = LibraryInk.Paper, fontSize = 25.sp, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (onDemo != null) LibraryButton("体验示例", enabled = enabled, onClick = onDemo)
            LibraryButton("＋ 添加游戏", tone = LibraryButtonTone.Primary, enabled = enabled, onClick = onAdd)
        }
    }
}

/** An intentional neutral cover, not invented artwork or duplicate title text. */
@Composable
private fun BookMotif(large: Boolean = false) {
    val scale = if (large) 1.3f else 0.76f
    Row(Modifier.clearAndSetSemantics { }.padding(8.dp),
        horizontalArrangement = Arrangement.spacedBy((4 * scale).dp), verticalAlignment = Alignment.Bottom) {
        listOf(Triple(24, 57, Color(0xFF536E61)), Triple(21, 69, Color(0xFFADC1A8)),
            Triple(27, 51, Color(0xFF68736A))).forEach { (w, h, color) ->
            Column(Modifier.width((w * scale).dp).height((h * scale).dp)
                .clip(RoundedCornerShape(3.dp)).background(color)
                .padding(horizontal = (4 * scale).dp, vertical = (7 * scale).dp),
                verticalArrangement = Arrangement.SpaceBetween) {
                Spacer(Modifier.fillMaxWidth().height(2.dp).background(LibraryInk.Canvas.copy(alpha = 0.42f)))
                Spacer(Modifier.fillMaxWidth().height(2.dp).background(LibraryInk.Canvas.copy(alpha = 0.42f)))
            }
        }
    }
}

@Composable
internal fun LibraryCover(game: LibraryGame, store: KrkrLibraryStore, modifier: Modifier, large: Boolean = false) {
    val maxEdge = if (large) 1024 else 512
    val cover by produceState<android.graphics.Bitmap?>(null, game.coverPath, game.lastPlayedAt, maxEdge) {
        value = null
        value = game.coverPath?.let { withContext(Dispatchers.IO) { store.decodeCover(it, maxEdge) } }
    }
    Box(modifier.clip(RoundedCornerShape(10.dp))
        .background(Brush.linearGradient(listOf(Color(0xFF40554B), Color(0xFF25352E), LibraryInk.Inset)))
        .border(1.dp, LibraryInk.Line.copy(alpha = 0.65f), RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
        val image = cover
        if (image != null) {
            Image(bitmap = image.asImageBitmap(), contentDescription = null,
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else BookMotif(large)
    }
}

private fun LibraryGame.accessibleName(location: String?): String = listOfNotNull(title, location).joinToString("，")

private fun LibraryGame.history(): String = if (lastPlayedAt > 0) "上次游玩 · ${relativeDate(lastPlayedAt)}" else "未游玩"

/** One launch/repair surface; the separately clickable Management button is the only nested action. */
@Composable
private fun Modifier.gameTarget(game: LibraryGame, location: String?, enabled: Boolean, onSelect: () -> Unit): Modifier {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    return clip(LibraryInk.CardShape)
        .background(if (hovered && enabled) LibraryInk.Hover else LibraryInk.Surface)
        .border(1.dp, if (hovered && enabled) LibraryInk.Celadon else LibraryInk.Line, LibraryInk.CardShape)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button,
            onClickLabel = if (game.available) "启动 ${game.accessibleName(location)}" else "修复 ${game.accessibleName(location)}",
            onClick = onSelect)
}

@Composable
private fun FeaturedGame(game: LibraryGame, store: KrkrLibraryStore, location: String?, single: Boolean, wide: Boolean,
                         enabled: Boolean, onSelect: () -> Unit, onManage: () -> Unit) {
    val target = Modifier.fillMaxWidth().gameTarget(game, location, enabled, onSelect).padding(if (single) 20.dp else 14.dp)
    if (wide) {
        Row(target, verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (single) 24.dp else 18.dp)) {
            LibraryCover(game, store,
                if (single) Modifier.weight(1.08f).height(278.dp) else Modifier.width(296.dp).height(166.dp),
                large = single)
            FeaturedInfo(game, location, single, enabled, onManage, Modifier.weight(1f))
        }
    } else {
        Column(target, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            LibraryCover(game, store, Modifier.fillMaxWidth().height(if (single) 210.dp else 152.dp), large = single)
            FeaturedInfo(game, location, single, enabled, onManage, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun FeaturedInfo(game: LibraryGame, location: String?, single: Boolean, enabled: Boolean,
                         onManage: () -> Unit, modifier: Modifier) {
    val repair = !game.available
    Column(modifier, verticalArrangement = Arrangement.spacedBy(if (single) 13.dp else 8.dp)) {
        if (repair) {
            Text("目录需修复", color = LibraryInk.Warning, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        } else if (game.lastPlayedAt > 0) {
            Text("最近游玩", color = LibraryInk.Celadon, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        Text(game.title, color = LibraryInk.Paper, fontSize = if (single) 32.sp else 25.sp,
            fontWeight = FontWeight.SemiBold, maxLines = if (single) 3 else 2, overflow = TextOverflow.Ellipsis)
        if (location != null) Text(location, color = LibraryInk.Muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(game.history(), color = LibraryInk.Muted, fontSize = 13.sp)
        Spacer(Modifier.height(if (single) 5.dp else 0.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            // This is a visual affordance on the already clickable featured card, not a second launch action.
            Box(Modifier.weight(1f, fill = false).heightIn(min = 44.dp).clip(LibraryInk.ControlShape)
                .background(when {
                    !enabled -> LibraryInk.Inset
                    repair -> Color(0xFF47362E)
                    else -> LibraryInk.Celadon
                })
                .padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(when {
                    repair -> "修复目录"
                    game.lastPlayedAt > 0 -> "▶ 继续游玩"
                    else -> "▶ 开始游玩"
                }, color = when {
                    !enabled -> LibraryInk.Muted.copy(alpha = 0.47f)
                    repair -> LibraryInk.Warning
                    else -> LibraryInk.OnCeladon
                },
                    fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
            LibraryButton("管理", enabled = enabled, actionLabel = "管理 ${game.accessibleName(location)}", onClick = onManage)
        }
    }
}

private fun LazyListScope.shelfSection(title: String, games: List<LibraryGame>, columns: Int, store: KrkrLibraryStore,
                         duplicateLabels: Map<String, String>, enabled: Boolean,
                         onSelect: (LibraryGame) -> Unit, onManage: (LibraryGame) -> Unit) {
    item(key = "section-" + title) {
        Text(title, color = LibraryInk.Paper, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
    }
    items(games.chunked(columns), key = { "row-" + it.first().id }) { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(11.dp)) {
            row.forEach { game ->
                key(game.id) {
                    ShelfGame(game, store, duplicateLabels[game.id], Modifier.weight(1f), row.size == 1, enabled,
                        onSelect = { onSelect(game) }, onManage = { onManage(game) })
                }
            }
        }
    }
}

@Composable
private fun ShelfGame(game: LibraryGame, store: KrkrLibraryStore, location: String?, modifier: Modifier,
                      horizontal: Boolean, enabled: Boolean, onSelect: () -> Unit, onManage: () -> Unit) {
    val target = modifier.gameTarget(game, location, enabled, onSelect).padding(10.dp)
    if (horizontal) {
        Row(target, horizontalArrangement = Arrangement.spacedBy(13.dp), verticalAlignment = Alignment.CenterVertically) {
            LibraryCover(game, store, Modifier.width(132.dp).height(80.dp))
            ShelfInfo(game, location, enabled, onManage, Modifier.weight(1f))
        }
    } else {
        Column(target.heightIn(min = 188.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            LibraryCover(game, store, Modifier.fillMaxWidth().height(126.dp))
            ShelfInfo(game, location, enabled, onManage, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun ShelfInfo(game: LibraryGame, location: String?, enabled: Boolean, onManage: () -> Unit, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(game.title, color = LibraryInk.Paper, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (location != null) Text(location, color = LibraryInk.Muted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (game.available) game.history() else "目录需修复", color = if (game.available) LibraryInk.Muted else LibraryInk.Warning,
                fontSize = 12.sp, maxLines = 2)
        }
        LibraryButton("管理", enabled = enabled, actionLabel = "管理 ${game.accessibleName(location)}", onClick = onManage)
    }
}

internal fun relativeDate(time: Long): String {
    val minutes = ((System.currentTimeMillis() - time) / 60_000L).coerceAtLeast(0)
    return when {
        minutes < 1 -> "刚刚"
        minutes < 60 -> "$minutes 分钟前"
        minutes < 1440 -> "${minutes / 60} 小时前"
        else -> "${minutes / 1440} 天前"
    }
}

@Composable
internal fun LibraryDialog(content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.fillMaxSize().background(LibraryInk.Scrim), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(0.86f).fillMaxHeight(0.94f)
            .wrapContentHeight(Alignment.CenterVertically).clip(LibraryInk.PanelShape)
            .background(LibraryInk.Panel).border(1.dp, LibraryInk.Line, LibraryInk.PanelShape)
            .verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
    }
}

@Composable
internal fun LaunchModeDialog(game: LibraryGame, store: LayerProfileStore, enabled: Boolean, message: String,
                              onClassic: () -> Unit, onSpatial: (LayerProfile) -> Unit, onClose: () -> Unit) {
    var spatial by remember(game.id) { mutableStateOf(false) }
    var selected by remember(game.id) { mutableStateOf<LayerProfile?>(null) }
    var editing by remember(game.id) { mutableStateOf<LayerProfile?>(null) }
    LaunchedEffect(game.id, spatial) {
        if (spatial && selected == null) selected = withContext(Dispatchers.IO) { store.load(game.id) }
    }
    val draft = editing
    if (draft != null) {
        Box(Modifier.fillMaxSize().background(LibraryInk.Scrim), contentAlignment = Alignment.Center) {
            LayerEditorPanel(
                profile = draft, capabilities = LayerCapabilities(LayerMode.SEPARATED), beforeLaunch = true,
                onProfileChange = { editing = it; true }, onCancel = { editing = null },
                onDone = { selected = editing; editing = null },
            )
        }
        return
    }
    LibraryDialog {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(game.title, Modifier.weight(1f), color = LibraryInk.Paper, fontSize = 23.sp,
                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            LibraryButton("取消", tone = LibraryButtonTone.Quiet, enabled = enabled, onClick = onClose)
        }
        LibraryDivider()
        Row(
            Modifier.fillMaxWidth().clip(LibraryInk.ControlShape)
                .toggleable(value = spatial, enabled = enabled, role = Role.Checkbox) { spatial = it }
                .heightIn(min = 48.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val checkShape = RoundedCornerShape(6.dp)
            Box(Modifier.size(24.dp).clip(checkShape)
                .background(if (spatial) LibraryInk.Celadon else LibraryInk.Inset)
                .border(1.dp, if (spatial) LibraryInk.Celadon else LibraryInk.Muted, checkShape)
                .clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                if (spatial) Text("✓", color = LibraryInk.OnCeladon, fontSize = 16.sp)
            }
            Text("3D 分层（实验性）", color = LibraryInk.Paper, fontSize = 17.sp)
        }
        if (spatial) {
            val current = selected
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(current?.let { it.preset?.title() ?: "自定义" } ?: "正在读取配置…",
                        color = LibraryInk.Paper, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    if (current != null) {
                        val targets = listOfNotNull("背景".takeIf { current.wantsRelief },
                            "人物".takeIf { current.wantsCharRelief })
                        Text(if (targets.isEmpty()) "仅图层视差" else "${targets.joinToString("、")}使用深度模型",
                            color = LibraryInk.Muted, fontSize = 13.sp)
                    }
                }
                LibraryButton("配置图层", enabled = enabled && current != null, onClick = { editing = current })
            }
        }
        LibraryButton(if (spatial) "3D 启动" else "2D 标准启动", Modifier.fillMaxWidth(),
            tone = LibraryButtonTone.Primary, enabled = enabled && (!spatial || selected != null),
            onClick = { if (spatial) selected?.let(onSpatial) else onClassic() })
        if (message.isNotEmpty()) Text(message, color = LibraryInk.Warning, fontSize = 13.sp)
    }
}

@Composable
internal fun ArchiveChoiceDialog(archives: List<java.io.File>, enabled: Boolean, message: String,
                                 onPick: (java.io.File) -> Unit, onBack: () -> Unit) {
    LibraryDialog {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("选择启动封包", Modifier.weight(1f), color = LibraryInk.Paper, fontSize = 21.sp)
            LibraryButton("返回", tone = LibraryButtonTone.Quiet, enabled = enabled, onClick = onBack)
        }
        Text("此目录包含多个 XP3。请选择游戏主封包。", color = LibraryInk.Muted, fontSize = 13.sp)
        archives.forEach { file ->
            LibraryButton(file.name, Modifier.fillMaxWidth(), enabled = enabled, onClick = { onPick(file) })
        }
        if (message.isNotEmpty()) Text(message, color = LibraryInk.Warning, fontSize = 13.sp)
    }
}

@Composable
internal fun LibraryManageDialog(game: LibraryGame, store: KrkrLibraryStore, enabled: Boolean,
                                 onClose: () -> Unit, onRepair: () -> Unit, onRename: () -> Unit, onRemove: () -> Unit) {
    LibraryDialog {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("管理游戏", Modifier.weight(1f), color = LibraryInk.Paper, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            LibraryButton("关闭", tone = LibraryButtonTone.Quiet, onClick = onClose)
        }
        LibraryDivider()
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            LibraryCover(game, store, Modifier.width(140.dp).height(86.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(game.title, color = LibraryInk.Paper, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(game.history(), color = LibraryInk.Muted, fontSize = 12.sp)
                Text(if (game.available) game.packageLabel else "目录缺失或不可访问", color = if (game.available) LibraryInk.Celadon else LibraryInk.Warning, fontSize = 12.sp)
            }
        }
        Column(Modifier.fillMaxWidth().clip(LibraryInk.CardShape).background(LibraryInk.Inset)
            .border(1.dp, LibraryInk.Line, LibraryInk.CardShape).padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("本地目录", color = LibraryInk.Muted, fontSize = 12.sp)
            Text(game.path, color = LibraryInk.Paper, fontSize = 14.sp)
            val source = sourceLocation(game)
            if (source != game.path) {
                Text("来源", color = LibraryInk.Muted, fontSize = 12.sp)
                Text(source, color = LibraryInk.Paper, fontSize = 13.sp)
            }
        }
        if (!game.available) LibraryButton(if (store.isDemo(game)) "恢复内置示例" else "重新选择目录",
            Modifier.fillMaxWidth(), tone = LibraryButtonTone.Primary, enabled = enabled, onClick = onRepair)
        LibraryButton("重命名", Modifier.fillMaxWidth(), enabled = enabled, onClick = onRename)
        LibraryDivider()
        LibraryButton("从游戏库移除（保留文件）", Modifier.fillMaxWidth(), tone = LibraryButtonTone.Danger, enabled = enabled, onClick = onRemove)
    }
}

@Composable
internal fun LibraryRenameDialog(text: String, enabled: Boolean, onTextChange: (String) -> Unit,
                                 onClose: () -> Unit, onSave: () -> Unit) {
    LibraryDialog {
        Text("重命名游戏", color = LibraryInk.Paper, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
        Text("游戏名称", color = LibraryInk.Muted, fontSize = 13.sp)
        BasicTextField(text, onTextChange, Modifier.fillMaxWidth().clip(LibraryInk.ControlShape)
            .background(LibraryInk.Inset).border(1.dp, LibraryInk.Line, LibraryInk.ControlShape).padding(15.dp),
            singleLine = true, textStyle = TextStyle(color = LibraryInk.Paper, fontSize = 19.sp), cursorBrush = SolidColor(LibraryInk.Celadon))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            LibraryButton("取消", Modifier.weight(1f), onClick = onClose)
            LibraryButton("保存", Modifier.weight(1f), tone = LibraryButtonTone.Primary, enabled = text.isNotBlank() && enabled, onClick = onSave)
        }
    }
}
