package com.galgame.portalvr

import com.galgame.portalvr.content.PortalGeometry
import com.galgame.portalvr.content.PortalHudState
import kotlin.math.hypot
import org.junit.Assert.*
import org.junit.Test

class PortalGameplayTest {
    @Test fun coreFitsRoundedApertureAndDepthPaddingClamps() {
        val g = PortalGeometry
        assertEquals(1408, g.OUTER_WIDTH_PX)
        assertEquals(808, g.OUTER_HEIGHT_PX)
        assertEquals(16f / 9f, g.CORE_WIDTH / g.CORE_HEIGHT, .0001f)
        val cornerCenterX = g.OUTER_WIDTH / 2 - g.CORNER_RADIUS
        val cornerCenterY = g.OUTER_HEIGHT / 2 - g.CORNER_RADIUS
        val cornerDistance = hypot(g.CORE_WIDTH / 2 - cornerCenterX, g.CORE_HEIGHT / 2 - cornerCenterY)
        assertTrue(cornerDistance < g.CORNER_RADIUS)
        assertEquals(0f, g.depthU(.01f), 0f)
        assertEquals(0f, g.depthV(.01f), 0f)
        assertEquals(1f, g.depthU(.99f), 0f)
        assertEquals(1f, g.depthV(.99f), 0f)
        assertEquals(.5f, g.depthU(.5f), 0f)
        assertEquals(.5f, g.depthV(.5f), 0f)
    }

    @Test fun initialHideAndShortSweepDoNotOpen() {
        val opening = PortalHudState.enter(100)
        assertTrue(opening.advance(2599).expanded)
        val collapsed = opening.advance(2600)
        assertFalse(collapsed.expanded)
        val sweep = collapsed.hover(true, 2700).advance(2819)
        assertFalse(sweep.expanded)
        assertFalse(sweep.hover(false, 2819).advance(4000).expanded)
    }

    @Test fun dwellPinsAndLeavingStartsFullGrace() {
        val collapsed = PortalHudState.enter(0).advance(2500)
        val hovered = collapsed.hover(true, 3000)
        assertFalse(hovered.advance(3119).expanded)
        val pinned = hovered.advance(3120)
        assertTrue(pinned.expanded)
        assertNull(pinned.deadlineMs)
        assertTrue(pinned.advance(13000).expanded)
        val leaving = pinned.hover(false, 13000)
        assertTrue(leaving.advance(15799).expanded)
        assertFalse(leaving.advance(15800).expanded)
    }

    @Test fun manualOpenHasUsableLeaseAndGearClickAfterHoverDoesNotClose() {
        val collapsed = PortalHudState.enter(0).advance(2500)
        val opened = collapsed.gearClicked(3000)
        assertTrue(opened.expanded)
        assertTrue(opened.manual)
        assertTrue(opened.advance(12999).expanded)
        assertFalse(opened.advance(13000).expanded)
        val action = opened.controlClicked(5000)
        assertTrue(action.advance(14999).expanded)
        assertFalse(action.advance(15000).expanded)

        val auto = collapsed.hover(true, 3000).advance(3120)
        val clicked = auto.gearClicked(3121)
        assertTrue(clicked.expanded)
        assertTrue(clicked.manual)
        val leaving = clicked.hover(false, 4000)
        assertTrue(leaving.advance(13999).expanded)
        assertFalse(leaving.advance(14000).expanded)
    }

    @Test fun manualCloseCannotReopenOnTransientNodeExitAndReentry() {
        val pinned = PortalHudState.enter(0).advance(2500)
            .hover(true, 3000).advance(3120).gearClicked(3121)
        val manual = pinned.gearClicked(4000)
        assertFalse(manual.expanded)
        assertFalse(manual.advance(8000).expanded)
        val jitter = manual.hover(false, 8001).hover(true, 8050)
        assertFalse(jitter.advance(9000).expanded)
        val exit = jitter.hover(false, 9001)
        val fresh = exit.hover(true, 9181)
        assertFalse(fresh.advance(9300).expanded)
        assertTrue(fresh.advance(9301).expanded)
    }

    @Test fun semanticCloseNeverReopensOnLateHoverFromTheSameClick() {
        val collapsed = PortalHudState.enter(0).advance(2500)
        val closed = collapsed.gearClicked(3000).gearClicked(3001)
        assertFalse(closed.expanded)
        val delayedEnter = closed.hover(true, 3050)
        assertFalse(delayedEnter.advance(5000).expanded)
        val fresh = delayedEnter.hover(false, 5100).hover(true, 5280)
        assertTrue(fresh.advance(5400).expanded)
        val unhovered = closed.advance(3181).hover(true, 4000)
        assertTrue(unhovered.advance(4120).expanded)
    }

    @Test fun switchingBetweenControlsCannotCollapseDuringBriefHoverGap() {
        val auto = PortalHudState.enter(0).advance(2500)
            .hover(true, 3000).advance(3120)
        val crossing = auto.hover(false, 3200).hover(true, 3270)
        assertTrue(crossing.advance(100000).expanded)
        val left = crossing.hover(false, 100001)
        assertTrue(left.advance(102800).expanded)
        assertFalse(left.advance(102801).expanded)
    }
}