package com.galgame.portalvr.content

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import kotlin.math.abs
import kotlin.math.roundToInt

private val PanelShape = RoundedCornerShape(24.dp)
private val SurfaceShape = RoundedCornerShape(14.dp)
private val LayerOrder = listOf(LayerKind.UI, LayerKind.CHARACTER, LayerKind.BACKGROUND)

private fun LayerKind.title(): String = when (this) {
    LayerKind.UI -> "界面"
    LayerKind.CHARACTER -> "人物"
    LayerKind.BACKGROUND -> "背景"
}

private fun LayerKind.tag(): String = when (this) {
    LayerKind.UI -> "ui"
    LayerKind.CHARACTER -> "character"
    LayerKind.BACKGROUND -> "background"
}

private fun LayerKind.adjustable(capabilities: LayerCapabilities): Boolean = when (this) {
    LayerKind.UI -> capabilities.canEditUi
    LayerKind.CHARACTER -> capabilities.canEditCharacter
    LayerKind.BACKGROUND -> capabilities.canEditBackgroundDepth
}

private fun LayerProfile.requestedCm(layer: LayerKind): Float = when (layer) {
    LayerKind.UI -> uiZCm
    LayerKind.CHARACTER -> charZCm
    LayerKind.BACKGROUND -> bgZCm
}

private fun LayerProfile.effectiveCm(layer: LayerKind, capabilities: LayerCapabilities): Float =
    resolve(capabilities).let {
        when (layer) {
            LayerKind.UI -> it.uiZCm
            LayerKind.CHARACTER -> it.charZCm
            LayerKind.BACKGROUND -> it.bgZCm
        }
    }

/** Step from the actual presented coordinate in limited mode, not a deeper saved
 * preference that may be clamped. No-op steps preserve the original preset.
 * The model remains the authority on ranges and adjacent-layer constraints. */
internal fun stepLayerDepth(
    profile: LayerProfile,
    capabilities: LayerCapabilities,
    layer: LayerKind,
    deltaCm: Float,
): LayerProfile {
    if (!layer.adjustable(capabilities) || !deltaCm.isFinite() || deltaCm == 0f) return profile
    val current = profile.effectiveCm(layer, capabilities)
    val next = when (layer) {
        LayerKind.UI -> profile.customized(uiZCm = current + deltaCm)
        LayerKind.CHARACTER -> profile.customized(charZCm = current + deltaCm)
        LayerKind.BACKGROUND -> if (capabilities.mode == LayerMode.FLAT) {
            // A shallow composite-frame placement is independent of geometry that
            // will only be visible once the engine separates this game's layers.
            profile.customized(flatBgZCm = (current + deltaCm).coerceIn(LayerProfile.FLAT_BG_Z_RANGE))
        } else {
            profile.customized(bgZCm = current + deltaCm)
        }
    }
    return if (abs(next.effectiveCm(layer, capabilities) - current) < .001f) profile else next
}

internal fun stepLayerRelief(
    profile: LayerProfile,
    capabilities: LayerCapabilities,
    deltaCm: Float,
    layer: LayerKind = LayerKind.BACKGROUND,
): LayerProfile {
    if (!deltaCm.isFinite() || deltaCm == 0f) return profile
    return when (layer) {
        LayerKind.BACKGROUND -> if (!capabilities.canEditRelief) profile else {
            val next = profile.customized(bgReliefCm = profile.bgReliefCm + deltaCm)
            if (abs(next.bgReliefCm - profile.bgReliefCm) < .001f) profile else next
        }
        LayerKind.CHARACTER -> if (!capabilities.canEditCharRelief) profile else {
            val next = profile.customized(charReliefCm = profile.charReliefCm + deltaCm)
            if (abs(next.charReliefCm - profile.charReliefCm) < .001f) profile else next
        }
        LayerKind.UI -> profile
    }
}

internal fun setLayerModel(
    profile: LayerProfile,
    capabilities: LayerCapabilities,
    layer: LayerKind,
    enabled: Boolean,
): LayerProfile = when (layer) {
    LayerKind.BACKGROUND -> if (capabilities.canEditRelief && profile.bgModelEnabled != enabled)
        profile.customized(bgModelEnabled = enabled) else profile
    LayerKind.CHARACTER -> if (capabilities.canEditCharRelief && profile.charModelEnabled != enabled)
        profile.customized(charModelEnabled = enabled) else profile
    LayerKind.UI -> profile
}

/** Keep the tree ordinal even when searching, so duplicate author names remain distinct. */
internal data class OriginalLayerRow(val ordinal: Int, val layer: OriginalGameLayer)

internal fun filterOriginalLayers(originalLayers: List<OriginalGameLayer>, query: String): List<OriginalLayerRow> {
    val term = query.trim()
    return originalLayers.mapIndexedNotNull { index, layer ->
        if (term.isEmpty() || layer.name.contains(term, ignoreCase = true) ||
            layer.id.contains(term, ignoreCase = true) || "#${index + 1}" == term
        ) OriginalLayerRow(index + 1, layer) else null
    }
}

internal fun selectOriginalLayer(rows: List<OriginalLayerRow>, layerId: String?): OriginalLayerRow? =
    rows.firstOrNull { it.layer.id == layerId } ?: rows.firstOrNull { it.layer.editable } ?: rows.firstOrNull()

internal fun stepOriginalLayerTransform(
    profile: LayerProfile,
    layer: OriginalGameLayer,
    scaleDelta: Float = 0f,
    offsetDelta: Float = 0f,
): LayerProfile {
    if (!layer.editable || !scaleDelta.isFinite() || !offsetDelta.isFinite() ||
        (scaleDelta == 0f && offsetDelta == 0f)) return profile
    val current = profile.originalTransform(layer.id)
    val scale = current.scale + scaleDelta
    val offset = current.offsetX + offsetDelta
    val next = OriginalLayerTransform(
        if (scaleDelta == 0f) current.scale else if (abs(scale - 1f) < .00001f) 1f else scale,
        if (offsetDelta == 0f) current.offsetX else if (abs(offset) < .00001f) 0f else offset,
    ).normalized()
    return if (current == next) profile else profile.withOriginalTransform(layer.id, next)
}

internal fun resetOriginalLayer(profile: LayerProfile, layer: OriginalGameLayer): LayerProfile =
    if (layer.editable) profile.withOriginalTransform(layer.id, OriginalLayerTransform.DEFAULT) else profile

/** At least tenths of a centimetre are retained, e.g. the 0.8 cm UI minimum. */
internal fun formatLayerCm(cm: Float, signed: Boolean = true): String {
    val tenths = (cm * 10f).roundToInt()
    val absolute = abs(tenths)
    val prefix = when {
        tenths < 0 -> "−"
        signed && tenths > 0 -> "+"
        else -> ""
    }
    val magnitude = if (absolute % 10 == 0) "${absolute / 10}" else "${absolute / 10}.${absolute % 10}"
    return "$prefix$magnitude cm"
}

internal fun DepthLevel.title(): String = when (this) {
    DepthLevel.L0 -> "平面"
    DepthLevel.L1 -> "轻柔"
    DepthLevel.L2 -> "自然"
    DepthLevel.L3 -> "深景"
    DepthLevel.L4 -> "出屏"
}

/**
 * Fixed attachment footprint. Only the middle scrolls, keeping Cancel and Done
 * reachable even at larger text scales. HomeStage owns the editable profile,
 * scene preview, persistence and restoring the incoming profile on cancellation.
 */
@Composable
internal fun LayerEditorPanel(
    profile: LayerProfile,
    capabilities: LayerCapabilities,
    onProfileChange: (LayerProfile) -> Boolean,
    onDone: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    beforeLaunch: Boolean = false,
    previewError: String? = null,
    doneEnabled: Boolean = true,
    originalLayers: List<OriginalGameLayer> = emptyList(),
) {
    var activeLayer by remember {
        mutableStateOf(if (capabilities.canEditCharacter) LayerKind.CHARACTER else LayerKind.BACKGROUND)
    }
    var originalTab by remember { mutableStateOf(true) }
    var originalQuery by remember { mutableStateOf("") }
    var activeOriginalId by remember { mutableStateOf<String?>(null) }
    val showingOriginal = !beforeLaunch && originalTab
    val latestOriginalLayers by rememberUpdatedState(originalLayers)
    // Between pointer releases and the next composition, accumulate successive
    // steps on the last delivered draft instead of a stale captured value.
    val clickProfile = remember(profile) { mutableStateOf(profile) }
    val latestChange by rememberUpdatedState(onProfileChange)
    fun change(transform: (LayerProfile) -> LayerProfile) {
        val next = transform(clickProfile.value)
        if (next != clickProfile.value && latestChange(next)) clickProfile.value = next
    }

    Column(
        modifier.size(720.dp, if (beforeLaunch) 480.dp else 400.dp)
            .clip(PanelShape)
            .background(PortalUiPalette.Panel)
            .border(1.dp, PortalUiPalette.Border, PanelShape)
            .testTag("layer-editor")
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // A factual capability label, deliberately distinct from a chosen preset.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (beforeLaunch) "整组景深" else "3D 图层", modifier = Modifier.weight(1f), color = PortalUiPalette.Text,
                fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            val badge = if (beforeLaunch) "启动配置" else when (capabilities.mode) {
                LayerMode.SEPARATED -> "独立图层"
                LayerMode.FLAT -> "平面画面"
                LayerMode.PENDING -> "等待画面"
            }
            Box(Modifier.clip(RoundedCornerShape(12.dp))
                .background(if (capabilities.mode == LayerMode.SEPARATED)
                    PortalUiPalette.Accent.copy(alpha = .13f) else PortalUiPalette.Surface)
                .border(1.dp, PortalUiPalette.Border, RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 5.dp).testTag("layer-capability")) {
                Text(badge, color = if (capabilities.mode == LayerMode.SEPARATED)
                    PortalUiPalette.Accent else PortalUiPalette.Muted, fontSize = 13.sp, maxLines = 1)
            }
        }

        if (!beforeLaunch) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditorButton("原图层", modifier = Modifier.weight(1f), tag = "layer-tab-original",
                    selected = showingOriginal) { originalTab = true }
                EditorButton("整组景深", modifier = Modifier.weight(1f), tag = "layer-tab-depth",
                    selected = !showingOriginal) { originalTab = false }
            }
        }

        if (showingOriginal) {
            OriginalLayersEditor(
                profile = profile,
                originalLayers = originalLayers,
                query = originalQuery,
                onQueryChange = { originalQuery = it },
                activeId = activeOriginalId,
                onSelect = { activeOriginalId = it },
                onStep = { id, scale, offset ->
                    change { current ->
                        // Recheck the current tree when an input arrives during a native scene change.
                        latestOriginalLayers.firstOrNull { it.id == id }
                            ?.let { stepOriginalLayerTransform(current, it, scale, offset) } ?: current
                    }
                },
                onReset = { id ->
                    change { current ->
                        latestOriginalLayers.firstOrNull { it.id == id }
                            ?.let { resetOriginalLayer(current, it) } ?: current
                    }
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
        } else {
            Column(
                Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (beforeLaunch) {
                    Text("配置将用于本次 3D 启动；独立图层可用时生效。",
                        fontSize = 13.sp, color = PortalUiPalette.Muted)
                } else when (capabilities.mode) {
                    LayerMode.FLAT -> Text("合成画面仅可微调距离；独立图层与深度模型设定仍保留。",
                        fontSize = 13.sp, color = PortalUiPalette.Muted)
                    LayerMode.PENDING -> Text("画面准备中。可先选预设，图层可用后再精调。",
                        fontSize = 13.sp, color = PortalUiPalette.Muted)
                    LayerMode.SEPARATED -> Unit
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("靠近你", color = PortalUiPalette.Muted, fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            Text("│ 窗口 0", color = PortalUiPalette.Muted, fontSize = 12.sp)
                            Spacer(Modifier.weight(1f))
                            Text("向里", color = PortalUiPalette.Muted, fontSize = 12.sp)
                        }
                        LayerOrder.forEach { layer ->
                            val available = layer.adjustable(capabilities)
                            LayerRow(
                                layer, activeLayer == layer, available,
                                profile.effectiveCm(layer, capabilities),
                            ) { activeLayer = layer }
                        }
                    }
                    val shownLayer = activeLayer
                    // A pointer pressed on one layer must not release on a control
                    // for a newly selected layer (or a different capability mode).
                    key(shownLayer, capabilities.mode) {
                        LayerDetail(
                            modifier = Modifier.weight(1f),
                            layer = shownLayer,
                            profile = profile,
                            capabilities = capabilities,
                            onDepthStep = { delta -> change { stepLayerDepth(it, capabilities, shownLayer, delta) } },
                            onReliefStep = { delta -> change { stepLayerRelief(it, capabilities, delta, shownLayer) } },
                            onModelToggle = { checked -> change { setLayerModel(it, capabilities, shownLayer, checked) } },
                            beforeLaunch = beforeLaunch,
                        )
                    }
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("预设", color = PortalUiPalette.Muted, fontSize = 14.sp)
                    DepthLevel.entries.forEach { level ->
                        EditorButton(
                            label = level.title(), modifier = Modifier.weight(1f),
                            tag = "layer-preset-${level.level}", selected = profile.preset == level,
                        ) { change { it.withPreset(level) } }
                    }
                    if (profile.preset == null) {
                        Text("自定义", color = PortalUiPalette.Accent, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }

        previewError?.let {
            Text(it, color = Color(0xFFFFBAA4), fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().testTag("layer-preview-error"))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(PortalUiPalette.Border))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!showingOriginal) {
                EditorButton("恢复默认", tag = "layer-reset", enabled = profile != profile.withPreset(DepthLevel.L2)) {
                    change { it.withPreset(DepthLevel.L2) }
                }
            }
            Spacer(Modifier.weight(1f))
            EditorButton("取消", tag = "layer-cancel", modifier = Modifier.widthIn(min = 80.dp), onClick = onCancel)
            EditorButton("完成", tag = "layer-done", modifier = Modifier.widthIn(min = 100.dp),
                enabled = doneEnabled, primary = true, onClick = onDone)
        }
    }
}

@Composable
private fun OriginalLayersEditor(
    profile: LayerProfile,
    originalLayers: List<OriginalGameLayer>,
    query: String,
    onQueryChange: (String) -> Unit,
    activeId: String?,
    onSelect: (String?) -> Unit,
    onStep: (id: String, scaleDelta: Float, offsetDelta: Float) -> Unit,
    onReset: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rows = remember(originalLayers, query) { filterOriginalLayers(originalLayers, query) }
    val current = selectOriginalLayer(rows, activeId)
    val listState = rememberLazyListState()
    LaunchedEffect(current?.layer?.id, originalLayers.isEmpty()) {
        if (current != null && current.layer.id != activeId) {
            onSelect(current.layer.id)
            listState.scrollToItem(rows.indexOf(current))
        }
        else if (originalLayers.isEmpty() && activeId != null) onSelect(null)
    }
    LaunchedEffect(query, originalLayers.isEmpty()) {
        if (rows.isNotEmpty()) listState.scrollToItem(rows.indexOfFirst { it.layer.id == current?.layer?.id }.coerceAtLeast(0))
    }

    if (originalLayers.isEmpty()) {
        Box(modifier, contentAlignment = Alignment.Center) {
            Text("当前没有原图层", color = PortalUiPalette.Muted, fontSize = 15.sp)
        }
        return
    }

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f).heightIn(min = 38.dp)
                        .clip(SurfaceShape).background(PortalUiPalette.Surface)
                        .border(1.dp, PortalUiPalette.Border, SurfaceShape)
                        .testTag("original-layer-search").padding(horizontal = 10.dp, vertical = 8.dp),
                    singleLine = true,
                    textStyle = TextStyle(color = PortalUiPalette.Text, fontSize = 14.sp),
                    cursorBrush = SolidColor(PortalUiPalette.Accent),
                    decorationBox = { field ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) Text("搜索图层名称", color = PortalUiPalette.Muted, fontSize = 14.sp)
                            field()
                        }
                    },
                )
                if (query.isNotEmpty()) {
                    EditorButton("清除", tag = "original-layer-search-clear") { onQueryChange("") }
                }
                Text("${rows.size}/${originalLayers.size}", color = PortalUiPalette.Muted, fontSize = 12.sp)
            }
            if (rows.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text("未找到匹配图层", color = PortalUiPalette.Muted, fontSize = 14.sp)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f).testTag("original-layer-list"),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    items(rows, key = { it.layer.id }) { row ->
                        OriginalLayerCard(row, current?.layer?.id == row.layer.id) { onSelect(row.layer.id) }
                    }
                }
            }
        }
        if (current == null) {
            Box(Modifier.weight(1f).fillMaxHeight().clip(SurfaceShape)
                .background(PortalUiPalette.Surface), contentAlignment = Alignment.Center) {
                Text("请选择图层", color = PortalUiPalette.Muted, fontSize = 14.sp)
            }
        } else {
            // The pressed controls belong only to the selected tree node, not its former position.
            key(current.layer.id, current.layer.editable) {
                OriginalLayerDetail(
                    row = current,
                    profile = profile,
                    onStep = { scale, offset -> onStep(current.layer.id, scale, offset) },
                    onReset = { onReset(current.layer.id) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )
            }
        }
    }
}

private fun OriginalGameLayer.displayName(): String = name.ifBlank { "未命名" }

@Composable
private fun OriginalLayerCard(row: OriginalLayerRow, isSelected: Boolean, onClick: () -> Unit) {
    val layer = row.layer
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val color = if (isSelected) PortalUiPalette.Accent else PortalUiPalette.Text
    Column(
        Modifier.fillMaxWidth().padding(start = (layer.depth.coerceIn(0, 5) * 10).dp)
            .clip(SurfaceShape).background(when {
                isSelected -> PortalUiPalette.Accent.copy(alpha = .12f)
                hover -> PortalUiPalette.Text.copy(alpha = .07f)
                else -> PortalUiPalette.Surface
            }).border(1.dp, if (isSelected) PortalUiPalette.Accent else PortalUiPalette.Border, SurfaceShape)
            .testTag("original-layer-select-${layer.id}")
            .semantics {
                selected = isSelected
                stateDescription = if (layer.editable) "可调节" else "不可调节"
            }
            .clickable(interactionSource = interaction, indication = null, role = Role.Button,
                onClickLabel = "选择 #${row.ordinal} ${layer.displayName()}", onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(layer.displayName(), color = color, fontSize = 15.sp, maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("#${row.ordinal} · 层级 ${layer.depth}", color = PortalUiPalette.Muted, fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            if (!layer.editable) Text("不可调节", color = PortalUiPalette.Disabled, fontSize = 12.sp)
        }
    }
}

@Composable
private fun OriginalLayerDetail(
    row: OriginalLayerRow,
    profile: LayerProfile,
    onStep: (scaleDelta: Float, offsetDelta: Float) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val layer = row.layer
    val transform = profile.originalTransform(layer.id)
    val offsetPercent = (transform.offsetX * 100f).roundToInt()
    val offsetLabel = when {
        offsetPercent > 0 -> "+${offsetPercent}%"
        offsetPercent < 0 -> "−${abs(offsetPercent)}%"
        else -> "0%"
    }
    Column(
        modifier.clip(SurfaceShape).background(PortalUiPalette.Surface)
            .border(1.dp, PortalUiPalette.Border, SurfaceShape)
            .verticalScroll(rememberScrollState()).padding(10.dp)
            .testTag("original-layer-detail"),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(layer.displayName(), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = PortalUiPalette.Text)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("#${row.ordinal} · 层级 ${layer.depth}", modifier = Modifier.weight(1f),
                color = PortalUiPalette.Muted, fontSize = 12.sp)
            if (!layer.editable) Text("不可调节", color = PortalUiPalette.Disabled, fontSize = 12.sp)
        }
        OriginalTransformControl(
            label = "缩放", value = "${(transform.scale * 100f).roundToInt()}%", tag = "original-scale",
            lesser = "−5%", greater = "+5%", decreaseLabel = "缩小 5%", increaseLabel = "放大 5%",
            canDecrease = layer.editable && transform.scale > OriginalLayerTransform.SCALE_RANGE.start,
            canIncrease = layer.editable && transform.scale < OriginalLayerTransform.SCALE_RANGE.endInclusive,
            onDecrease = { onStep(-.05f, 0f) }, onIncrease = { onStep(.05f, 0f) },
        )
        OriginalTransformControl(
            label = "横移", value = offsetLabel, tag = "original-offset",
            lesser = "← 5%", greater = "5% →", decreaseLabel = "左移舞台宽度的 5%", increaseLabel = "右移舞台宽度的 5%",
            canDecrease = layer.editable && transform.offsetX > OriginalLayerTransform.OFFSET_X_RANGE.start,
            canIncrease = layer.editable && transform.offsetX < OriginalLayerTransform.OFFSET_X_RANGE.endInclusive,
            onDecrease = { onStep(0f, -.05f) }, onIncrease = { onStep(0f, .05f) },
        )
        EditorButton("重置当前层", modifier = Modifier.fillMaxWidth(), tag = "original-layer-reset",
            enabled = layer.editable && transform != OriginalLayerTransform.DEFAULT, onClick = onReset)
    }
}

@Composable
private fun OriginalTransformControl(
    label: String,
    value: String,
    tag: String,
    lesser: String,
    greater: String,
    decreaseLabel: String,
    increaseLabel: String,
    canDecrease: Boolean,
    canIncrease: Boolean,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, color = PortalUiPalette.Text, fontSize = 14.sp, modifier = Modifier.width(44.dp))
        EditorButton(lesser, modifier = Modifier.width(64.dp), tag = "$tag-less",
            actionLabel = decreaseLabel, enabled = canDecrease, onClick = onDecrease)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Text(value, color = PortalUiPalette.Accent, fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("$tag-value"), maxLines = 1)
        }
        EditorButton(greater, modifier = Modifier.width(64.dp), tag = "$tag-more",
            actionLabel = increaseLabel, enabled = canIncrease, onClick = onIncrease)
    }
}

@Composable
private fun LayerRow(
    layer: LayerKind,
    isSelected: Boolean,
    available: Boolean,
    coordinate: Float,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val fill = when {
        isSelected -> PortalUiPalette.Accent.copy(alpha = .12f)
        hover -> PortalUiPalette.Text.copy(alpha = .07f)
        else -> PortalUiPalette.Surface
    }
    val color = if (isSelected) PortalUiPalette.Accent else PortalUiPalette.Text
    Column(
        Modifier.fillMaxWidth().heightIn(min = 49.dp).clip(SurfaceShape).background(fill)
            .border(1.dp, if (isSelected) PortalUiPalette.Accent.copy(alpha = .7f)
                else PortalUiPalette.Border, SurfaceShape)
            .testTag("layer-select-${layer.tag()}")
            .semantics {
                selected = isSelected
                stateDescription = if (available) formatLayerCm(coordinate) else "当前画面不可调节"
            }
            .clickable(interactionSource = interaction, indication = null,
                role = Role.Button, onClickLabel = "选择${layer.title()}图层", onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(layer.title(), color = color, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                fontSize = 15.sp)
            Spacer(Modifier.weight(1f))
            Text(if (available) formatLayerCm(coordinate) else "不可调节",
                color = if (available) color else PortalUiPalette.Disabled, fontSize = 13.sp, maxLines = 1)
        }
        // Common scale across all three rows. Positive Z is nearer the viewer
        // (left); the tall neutral tick marks the physical portal plane.
        Canvas(Modifier.fillMaxWidth().height(10.dp)) {
            val margin = 6.dp.toPx()
            val span = (size.width - margin * 2).coerceAtLeast(0f)
            fun x(z: Float) = margin + span * ((15f - z) / 115f).coerceIn(0f, 1f)
            val middle = size.height / 2f
            drawLine(PortalUiPalette.Border, Offset(margin, middle), Offset(margin + span, middle),
                strokeWidth = 2.dp.toPx())
            drawLine(PortalUiPalette.Muted.copy(alpha = .7f), Offset(x(0f), 0f),
                Offset(x(0f), size.height), strokeWidth = 1.dp.toPx())
            if (available) {
                val marker = if (isSelected) PortalUiPalette.Accent else PortalUiPalette.Muted
                drawLine(marker.copy(alpha = .45f), Offset(x(0f), middle), Offset(x(coordinate), middle),
                    strokeWidth = 2.dp.toPx())
                drawCircle(marker, radius = 4.dp.toPx(), center = Offset(x(coordinate), middle))
            }
        }
    }
}

@Composable
private fun LayerDetail(
    layer: LayerKind,
    profile: LayerProfile,
    capabilities: LayerCapabilities,
    onDepthStep: (Float) -> Unit,
    onReliefStep: (Float) -> Unit,
    onModelToggle: (Boolean) -> Unit,
    beforeLaunch: Boolean,
    modifier: Modifier = Modifier,
) {
    val available = layer.adjustable(capabilities)
    val coordinate = profile.effectiveCm(layer, capabilities)
    val request = profile.requestedCm(layer)
    Column(
        modifier.clip(SurfaceShape).background(PortalUiPalette.Surface)
            .border(1.dp, PortalUiPalette.Border, SurfaceShape).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("${layer.title()} · 距窗口", modifier = Modifier.weight(1f),
                fontSize = 15.sp, color = PortalUiPalette.Text, fontWeight = FontWeight.Medium)
            Text(if (available) formatLayerCm(coordinate) else "不可调节",
                modifier = Modifier.testTag("layer-current-cm"), fontSize = if (available) 22.sp else 15.sp,
                color = if (available) PortalUiPalette.Accent else PortalUiPalette.Disabled,
                fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
        if (available) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf(-5f, -1f, 1f, 5f).forEach { delta ->
                    val near = delta > 0f
                    val label = (if (near) "+" else "−") + abs(delta).toInt()
                    EditorButton(
                        label, modifier = Modifier.weight(1f),
                        tag = "layer-depth-${if (near) "near" else "far"}-${abs(delta).toInt()}",
                        actionLabel = "${layer.title()}往${if (near) "前" else "后"} ${abs(delta).toInt()} 厘米",
                        enabled = stepLayerDepth(profile, capabilities, layer, delta) != profile,
                    ) { onDepthStep(delta) }
                }
            }
            Text("− 向里  /  + 靠近你", fontSize = 12.sp, color = PortalUiPalette.Muted)
            if (abs(request - coordinate) >= .05f) {
                Text("独立层设定：${formatLayerCm(request)}", fontSize = 12.sp, color = PortalUiPalette.Muted)
            }
        } else {
            Text(if (capabilities.mode == LayerMode.PENDING) "等待画面就绪"
                else "当前画面未确认独立图层。",
                color = PortalUiPalette.Muted, fontSize = 13.sp)
            Text("保存设定：${formatLayerCm(request)}", fontSize = 13.sp, color = PortalUiPalette.Muted)
        }
        if (layer != LayerKind.UI) {
            val background = layer == LayerKind.BACKGROUND
            val canEditModel = if (background) capabilities.canEditRelief else capabilities.canEditCharRelief
            val checked = if (background) profile.bgModelEnabled else profile.charModelEnabled
            val modelReady = if (background) capabilities.reliefAvailable else capabilities.charReliefAvailable
            val strength = if (background) profile.bgReliefCm else profile.charReliefCm
            val step = if (background) 5f else 1f
            val tag = if (background) "layer-relief" else "layer-char-relief"
            Box(Modifier.fillMaxWidth().height(1.dp).background(PortalUiPalette.Border))
            ModelCheckbox(checked, canEditModel, "layer-model-${layer.tag()}", onModelToggle)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text("强度", color = PortalUiPalette.Text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                EditorButton("−${step.toInt()}", modifier = Modifier.width(42.dp), tag = "$tag-less",
                    actionLabel = "减少${layer.title()}浮雕 ${step.toInt()} 厘米",
                    enabled = stepLayerRelief(profile, capabilities, -step, layer) != profile) { onReliefStep(-step) }
                Text(formatLayerCm(strength, signed = false),
                    modifier = Modifier.testTag("$tag-cm"), fontSize = 15.sp,
                    color = if (canEditModel) PortalUiPalette.Accent else PortalUiPalette.Disabled)
                EditorButton("+${step.toInt()}", modifier = Modifier.width(42.dp), tag = "$tag-more",
                    actionLabel = "增加${layer.title()}浮雕 ${step.toInt()} 厘米",
                    enabled = stepLayerRelief(profile, capabilities, step, layer) != profile) { onReliefStep(step) }
            }
            val status = when {
                !canEditModel -> "已保存，独立图层可用时生效。"
                !checked -> "保持平面，强度设定仍保留。"
                strength <= 0f -> "当前强度为零；可调整距离以增加空间。"
                !beforeLaunch && !modelReady -> "深度数据未就绪，当前保持平面。"
                !beforeLaunch -> "深度模型已就绪。"
                else -> null
            }
            status?.let { Text(it, color = PortalUiPalette.Muted, fontSize = 12.sp) }
        } else {
            Text("界面与文字保持清晰平面，始终位于人物前方。",
                fontSize = 12.sp, color = PortalUiPalette.Muted)
        }
    }
}

@Composable
private fun ModelCheckbox(
    checked: Boolean,
    enabled: Boolean,
    tag: String,
    onToggle: (Boolean) -> Unit,
) {
    val color = if (!enabled) PortalUiPalette.Disabled else if (checked) PortalUiPalette.Accent else PortalUiPalette.Muted
    Row(
        Modifier.fillMaxWidth().heightIn(min = 38.dp).clip(RoundedCornerShape(8.dp))
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onToggle)
            .testTag(tag).padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val boxShape = RoundedCornerShape(5.dp)
        Box(
            Modifier.size(24.dp).clip(boxShape)
                .background(if (checked) color.copy(alpha = .16f) else PortalUiPalette.Panel)
                .border(1.dp, color, boxShape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Text("✓", fontSize = 16.sp, color = color, fontWeight = FontWeight.SemiBold)
        }
        Text("使用深度模型", color = if (enabled) PortalUiPalette.Text else PortalUiPalette.Disabled,
            fontSize = 14.sp)
    }
}

@Composable
private fun EditorButton(
    label: String,
    modifier: Modifier = Modifier,
    tag: String,
    actionLabel: String? = null,
    enabled: Boolean = true,
    selected: Boolean? = null,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hover by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(11.dp)
    val fill = when {
        !enabled -> PortalUiPalette.Panel
        primary -> if (hover) Color(0xFFC0E9D7) else PortalUiPalette.Accent
        selected == true -> PortalUiPalette.Accent.copy(alpha = if (hover) .25f else .15f)
        hover -> PortalUiPalette.Text.copy(alpha = .12f)
        else -> PortalUiPalette.Surface
    }
    val outline = if (selected == true && enabled) PortalUiPalette.Accent else PortalUiPalette.Border
    Box(modifier.heightIn(min = 42.dp).clip(shape).background(fill)
        .border(1.dp, outline, shape).testTag(tag)
        .then(if (selected != null) Modifier.semantics { this.selected = selected == true } else Modifier)
        .clickable(interactionSource = interaction, indication = null, enabled = enabled,
            role = Role.Button, onClickLabel = actionLabel, onClick = onClick)
        .padding(horizontal = 6.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = when {
            !enabled -> PortalUiPalette.Disabled
            primary -> PortalUiPalette.OnAccent
            selected == true -> PortalUiPalette.Accent
            else -> PortalUiPalette.Text
        }, fontSize = 14.sp, maxLines = 1, fontWeight = if (primary || selected == true)
            FontWeight.SemiBold else FontWeight.Normal)
    }
}
