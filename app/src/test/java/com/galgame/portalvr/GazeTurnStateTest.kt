package com.galgame.portalvr

import com.galgame.portalvr.content.GazeTurnPhase
import com.galgame.portalvr.content.GazeTurnSettings
import com.galgame.portalvr.content.GazeTurnState
import org.junit.Assert.*
import org.junit.Test

class GazeTurnStateTest {
    private val settings = GazeTurnSettings.of(enabled = true)
    private fun ready() = GazeTurnState().available(true)

    @Test fun dwellAdvancesExactlyOnceUntilConfirmedExit() {
        val dwell = ready().hover(true, 0, settings)
        assertFalse(dwell.tick(649).advance)
        val fired = dwell.tick(650)
        assertTrue(fired.advance)
        assertEquals(GazeTurnPhase.WAIT_EXIT, fired.state.phase)
        assertFalse(fired.state.tick(99999).advance)
        val exited = fired.state.hover(false, 100000, settings)
        val bounced = exited.hover(true, 100100, settings)
        assertFalse(bounced.tick(101000).advance)
        val fresh = bounced.hover(false, 101001, settings).hover(true, 101161, settings)
        assertFalse(fresh.tick(101810).advance)
        assertTrue(fresh.tick(101811).advance)
    }

    @Test fun shortDropoutPausesDwellAndNeverTriggersDuringAbsence() {
        val dwell = ready().hover(true, 0, settings)
        val exit = dwell.hover(false, 600, settings)
        assertFalse(exit.tick(650).advance)
        val returned = exit.hover(true, 700, settings)
        assertEquals(750L, returned.dueMs)
        assertFalse(returned.tick(749).advance)
        assertTrue(returned.tick(750).advance)
        val reset = dwell.hover(false, 600, settings).tick(760).state
        assertEquals(GazeTurnPhase.IDLE, reset.phase)
        val fresh = reset.hover(true, 800, settings)
        assertFalse(fresh.tick(1449).advance)
        assertTrue(fresh.tick(1450).advance)
    }

    @Test fun hudFocusTransitionSettingsAndPressCancelWithoutRearmingStationaryHover() {
        val dwell = ready().hover(true, 0, settings)
        assertFalse(dwell.available(false).tick(1000).advance)
        val resumed = dwell.available(false).available(true)
        assertEquals(GazeTurnPhase.WAIT_EXIT, resumed.phase)
        assertFalse(resumed.hover(true, 1000, settings).tick(2000).advance)
        assertFalse(dwell.cancel().tick(1000).advance)
        assertFalse(ready().interrupt().hover(true, 100, settings).tick(1000).advance)
        val next = resumed.hover(false, 2000, settings).hover(true, 2160, settings)
        assertTrue(next.tick(2810).advance)
    }

    @Test fun settingsDefaultOffClampsAndRoundsSingleDwell() {
        assertFalse(GazeTurnSettings.of().enabled)
        assertEquals(650, GazeTurnSettings.of().dwellMs)
        assertEquals(250, GazeTurnSettings.of(true, Int.MIN_VALUE).dwellMs)
        assertEquals(1500, GazeTurnSettings.of(true, Int.MAX_VALUE).dwellMs)
        assertEquals(850, GazeTurnSettings.of(true, 824 + 25).dwellMs)
        val disabled = ready().hover(true, 0, GazeTurnSettings.of())
        assertFalse(disabled.tick(10000).advance)
        for (time in listOf(250, 850, 1500)) {
            val dwell = ready().hover(true, 0, GazeTurnSettings.of(true, time))
            assertFalse(dwell.tick(time.toLong() - 1).advance)
            assertTrue(dwell.tick(time.toLong()).advance)
        }
    }
}