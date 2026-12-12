package com.galgame.portalvr.content

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

internal class GazeTurnController {
    var state by mutableStateOf(GazeTurnState())
        private set

    fun available(value: Boolean) { state = state.available(value) }
    fun cancel() { state = state.cancel() }
    fun interrupt() { state = state.interrupt() }
    fun reset() { state = GazeTurnState() }
    fun hover(inside: Boolean, settings: GazeTurnSettings) {
        state = state.hover(inside, SystemClock.elapsedRealtime(), settings)
    }
    fun tick(): Boolean {
        val result = state.tick(SystemClock.elapsedRealtime())
        state = result.state
        return result.advance
    }
}

/** Fixed icon sharing the HUD attachment. Temporary guards affect activation,
 * not visibility or geometry. Only compose when opted in and running. */
@Composable
internal fun GazeTurnTarget(
    controller: GazeTurnController,
    settings: GazeTurnSettings,
    allowed: Boolean,
    allowedNow: () -> Boolean,
    onAdvance: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val latestSettings by rememberUpdatedState(settings)
    val latestAllowed by rememberUpdatedState(allowedNow)
    val latestAdvance by rememberUpdatedState(onAdvance)
    SideEffect { controller.available(allowed && latestAllowed()) }
    DisposableEffect(controller) { onDispose { controller.reset() } }
    val state = controller.state
    LaunchedEffect(state.nextDeadlineMs) {
        val deadline = state.nextDeadlineMs ?: return@LaunchedEffect
        delay((deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L))
        controller.available(latestAllowed())
        if (controller.tick() && latestAllowed()) {
            latestAdvance()
        }
    }
    val fill = when {
        !allowed -> Color(0xE02A3040)
        state.phase == GazeTurnPhase.DWELL -> Color(0xEE29596F)
        state.phase == GazeTurnPhase.WAIT_EXIT -> Color(0xEE29464C)
        else -> Color(0xEE202B38)
    }
    Box(
        modifier.size(40.dp).background(fill, CircleShape)
            .border(1.dp, Color(0xA6D6F6FF), CircleShape)
            .semantics { contentDescription = "注视鼠标左键 ${settings.dwellMs} 毫秒翻页" }
            .pointerInput(controller) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        controller.available(latestAllowed())
                        val change = event.changes.singleOrNull()
                        if (event.type == PointerEventType.Exit) {
                            controller.hover(false, latestSettings)
                        } else if (change == null || change.pressed || change.previousPressed ||
                            event.type == PointerEventType.Press || event.type == PointerEventType.Release) {
                            controller.interrupt()
                            event.changes.forEach { it.consume() }
                        } else if (event.type == PointerEventType.Enter || event.type == PointerEventType.Move) {
                            val p = change.position
                            controller.hover(p.x >= 0f && p.y >= 0f && p.x < size.width && p.y < size.height, latestSettings)
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(22.dp, 28.dp)) {
            val w = size.width
            val h = size.height
            val stroke = 1.5.dp.toPx()
            val radius = w * .44f
            val leftButton = Path().apply {
                moveTo(w * .5f, stroke)
                quadraticTo(stroke, stroke, stroke, h * .40f)
                lineTo(w * .5f, h * .40f)
                close()
            }
            drawPath(leftButton, if (allowed) Color(0xFF8BE5FF) else Color(0xFF7793A4))
            drawRoundRect(Color.White, Offset(stroke / 2, stroke / 2),
                Size(w - stroke, h - stroke), CornerRadius(radius), style = Stroke(stroke))
            drawLine(Color.White, Offset(w * .5f, stroke), Offset(w * .5f, h * .40f), stroke)
            drawLine(Color.White, Offset(stroke, h * .40f), Offset(w - stroke, h * .40f), stroke)
        }
    }
}