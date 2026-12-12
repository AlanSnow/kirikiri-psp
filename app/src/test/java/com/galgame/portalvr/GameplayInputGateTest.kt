package com.galgame.portalvr

import com.galgame.portalvr.content.GameplayInputGate
import org.junit.Assert.*
import org.junit.Test

class GameplayInputGateTest {
    private val ctrlWrites = mutableListOf<Boolean>()
    private val input = GameplayInputGate({ ctrlWrites.add(it) })
    private var injected = 0

    @Test fun noGameplayDispatchWhileWaitingForFirstOrNextFrame() {
        assertFalse(input.dispatch { injected++ })
        assertNull(input.beginGesture(1L))
        assertFalse(input.setSkipToggle(true))
        assertTrue(ctrlWrites.isEmpty())

        input.available(true, 10)
        assertTrue(input.dispatch { injected++ })
        input.available(false, 11)
        repeat(5) { assertFalse(input.dispatch { injected++ }) } // click/hover/swipe/menu/debug key
        assertFalse(input.setSkipToggle(true))
        assertNull(input.beginGesture(12L))
        assertEquals(1, injected)
        input.available(true, 20)
        assertTrue(input.dispatch { injected++ })
        assertEquals(2, injected)
    }

    @Test fun blockedThenCommittedWithinSameUiFrameInvalidatesOldPressAndHudCallback() {
        input.available(true, 10)
        val epoch = input.state.epoch
        val press = requireNotNull(input.beginGesture(11))
        input.available(false, 12)
        input.available(true, 13)
        assertNotEquals(epoch, input.state.epoch)
        assertFalse(input.dispatch(gesture = press) { injected++ })
        assertFalse(input.dispatch(epoch = epoch) { injected++ })
        assertFalse(input.startHold(press))
        assertFalse(input.setSkipToggle(true, epoch))
        assertEquals(0, injected)

        // A pointer event queued while blocking is not a fresh press.
        assertNull(input.beginGesture(12L))
        assertFalse(input.dispatch(eventUptimeMs = 12L) { injected++ })
        val newPress = requireNotNull(input.beginGesture(14))
        input.finishGesture(press) // obsolete pointer coroutine's finally
        assertTrue(input.dispatch(gesture = newPress) { injected++ })
        input.finishGesture(newPress)
        assertEquals(1, injected)
        assertNull(input.state.activeGesture)
    }

    @Test fun sceneChangeReleasesBothKindsOfSkipAndStaleFinallyCannotRestoreCtrl() {
        input.available(true, 0)
        assertTrue(input.setSkipToggle(true))
        val press = requireNotNull(input.beginGesture(1))
        assertTrue(input.startHold(press))
        assertTrue(input.state.skipping)
        assertEquals(listOf(true), ctrlWrites)
        input.available(false, 2)
        assertEquals(listOf(true, false), ctrlWrites)
        assertFalse(input.state.skipping)
        assertNull(input.state.activeGesture)
        input.available(true, 3)
        assertFalse(input.isHolding(press))
        assertFalse(input.dispatch(gesture = press) { injected++ }) // repeat tick
        val next = requireNotNull(input.beginGesture(4))
        assertTrue(input.startHold(next))
        input.stopHold(press)
        input.finishGesture(press)
        assertTrue(input.isHolding(next))
        input.finishGesture(next)
        assertEquals(listOf(true, false, true, false), ctrlWrites)
        assertEquals(0, injected)
    }

    @Test fun ordinaryHoldReleaseRespectsToggleButLossNeverRestoresIt() {
        input.available(true, 0)
        val press = requireNotNull(input.beginGesture(1))
        input.startHold(press)
        input.setSkipToggle(true)
        input.finishGesture(press)
        assertTrue(input.state.skipping)
        assertEquals(listOf(true), ctrlWrites)
        input.available(false, 2) // scene change, focus loss, return
        input.available(true, 3)
        assertFalse(input.state.skipping)
        assertEquals(listOf(true, false), ctrlWrites)
        input.available(false, 4)
        assertEquals(listOf(true, false), ctrlWrites)
    }
}
