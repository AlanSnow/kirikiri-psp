package com.galgame.portalvr.content

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.ui.design.Text
import kotlinx.coroutines.delay

internal val PortalHudWidth = 560.dp
private val gearSize = 44.dp
private val glassShape = RoundedCornerShape(22.dp)

/** The gear stays centered while the two control groups expand around it. */
@Composable
internal fun PortalHud(
    live: Boolean,
    skipping: Boolean,
    gameplayInputAllowed: Boolean,
    gameplayInputEpoch: Long,
    transientBadge: String,
    onReturn: () -> Unit,
    onOpenLayers: () -> Unit,
    onSkip: () -> Unit,
    onRightClick: () -> Unit,
    onBacklog: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val expandedWidth = if (live) PortalHudWidth else 220.dp
    // Anchor the gear to the center of the aperture in both menu states.
    val sideWidth = (expandedWidth - gearSize) / 2
    var state by remember { mutableStateOf(PortalHudState.enter(SystemClock.elapsedRealtime())) }
    LaunchedEffect(state.deadlineMs) {
        val deadline = state.deadlineMs ?: return@LaunchedEffect
        delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        state = state.advance(SystemClock.elapsedRealtime())
    }
    val gearInteraction = remember { MutableInteractionSource() }
    val gearHovered by gearInteraction.collectIsHoveredAsState()
    val fill = Brush.verticalGradient(listOf(Color(0xF12C3132), Color(0xF0181D1E)))
    val rim = Brush.verticalGradient(listOf(Color(0x55F7F1E5), Color(0x1AF7F1E5)))
    fun action(block: () -> Unit) {
        state = state.controlClicked(SystemClock.elapsedRealtime())
        block()
    }
    Column(modifier.width(expandedWidth), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.width(if (state.expanded) expandedWidth else gearSize).height(gearSize)
                .pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.type == PointerEventType.Exit) {
                                state = state.hover(false, SystemClock.elapsedRealtime())
                            } else if (event.type == PointerEventType.Enter || event.type == PointerEventType.Move) {
                                val change = event.changes.firstOrNull() ?: continue
                                if (change.pressed || change.previousPressed) continue
                                val p = change.position
                                val inside = p.x >= 0f && p.y >= 0f && p.x < size.width && p.y < size.height
                                state = state.hover(inside, SystemClock.elapsedRealtime())
                            }
                        }
                    }
                }
                .clip(glassShape).background(fill).border(1.dp, rim, glassShape),
        ) {
            if (state.expanded) {
                Row(
                    Modifier.align(Alignment.CenterStart).width(sideWidth)
                        .height(gearSize).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                ) {
                    GlassChip("游戏库", false, true, "hud-library") { action(onReturn) }
                    if (live) {
                        HudDivider()
                        GlassChip("图层", false, true, tag = "hud-layers", actionLabel = "打开图层编辑器", emphasized = true) {
                            action(onOpenLayers)
                        }
                    }
                }
                Row(
                    Modifier.align(Alignment.CenterEnd).width(sideWidth).height(gearSize).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                ) {
                    if (live) {
                        key(gameplayInputEpoch) {
                            GlassChip("快进", skipping, gameplayInputAllowed, "hud-skip", selectable = true) { action(onSkip) }
                            GlassChip("游戏菜单", false, gameplayInputAllowed, "hud-menu") { action(onRightClick) }
                            GlassChip("回看", false, gameplayInputAllowed, "hud-backlog") { action(onBacklog) }
                        }
                    }
                }
            }
            Box(
                Modifier.align(Alignment.Center).size(gearSize).clip(CircleShape)
                    .background(if (gearHovered || state.manual) PortalUiPalette.Accent.copy(alpha = .16f) else Color.Transparent)
                    .testTag("hud-gear")
                    .semantics { contentDescription = when {
                        !state.expanded -> "展开设置"
                        state.manual -> "收起设置"
                        else -> "保持设置展开"
                    } }
                    .clickable(interactionSource = gearInteraction, indication = null, role = Role.Button) {
                        state = state.gearClicked(SystemClock.elapsedRealtime())
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("⚙", fontSize = 23.sp, color = PortalUiPalette.Text)
                if (skipping || transientBadge.isNotEmpty()) {
                    val dotColor = if (skipping) PortalUiPalette.Accent else Color(0xFFFFD598)
                    Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(7.dp)
                        .border(1.dp, Color(0x9FFFFFFF), CircleShape).background(dotColor, CircleShape))
                }
            }
        }
        if (state.expanded && (skipping || transientBadge.isNotEmpty())) {
            Text(transientBadge.ifEmpty { "快进中" }, modifier = Modifier.padding(top = 3.dp),
                fontSize = 11.sp, color = PortalUiPalette.Muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
@Composable
private fun HudDivider() {
    Box(Modifier.width(1.dp).height(22.dp).background(PortalUiPalette.Border))
}

@Composable
private fun GlassChip(
    label: String,
    active: Boolean,
    enabled: Boolean,
    tag: String,
    actionLabel: String? = null,
    emphasized: Boolean = false,
    selectable: Boolean = false,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val shape = RoundedCornerShape(16.dp)
    val fill = when {
        !enabled -> Color.Transparent
        active -> PortalUiPalette.Accent.copy(alpha = .23f)
        emphasized -> PortalUiPalette.Accent.copy(alpha = if (hovered) .24f else .11f)
        hovered -> PortalUiPalette.Text.copy(alpha = .10f)
        else -> Color.Transparent
    }
    val outline = when {
        active || emphasized -> PortalUiPalette.Accent.copy(alpha = .55f)
        hovered && enabled -> PortalUiPalette.Border
        else -> Color.Transparent
    }
    Box(
        Modifier.height(40.dp).clip(shape).background(fill).border(1.dp, outline, shape)
            .testTag(tag)
            .then(if (selectable) Modifier.semantics { selected = active } else Modifier)
            .clickable(enabled = enabled, interactionSource = interaction, indication = null,
                role = Role.Button, onClickLabel = actionLabel, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 14.sp, fontWeight = if (active || emphasized) FontWeight.Medium else FontWeight.Normal,
            color = when {
                !enabled -> PortalUiPalette.Disabled
                active || emphasized -> PortalUiPalette.Accent
                else -> PortalUiPalette.Text
            }, maxLines = 1)
    }
}
