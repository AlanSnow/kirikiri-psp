package com.galgame.portalvr

import com.galgame.portalvr.content.VrFramePacer
import com.galgame.portalvr.content.vrFramePeriodNanos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VrFramePacingTest {
    @Test fun usesObservedRateNot90OnSlowerWindows() {
        assertEquals(33_333_334L, vrFramePeriodNanos(30f))
        assertEquals(16_666_667L, vrFramePeriodNanos(60f))
        assertEquals(13_888_889L, vrFramePeriodNanos(72f))
        assertEquals(11_111_112L, vrFramePeriodNanos(90f))
        assertEquals(11_111_112L, vrFramePeriodNanos(120f))
        assertTrue(vrFramePeriodNanos(89.9f) > vrFramePeriodNanos(90f))
    }

    @Test fun unknownAndInvalidRateDoNotAuthorize90() {
        for (rate in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, 0f, -1f)) {
            assertEquals(16_666_667L, vrFramePeriodNanos(rate))
        }
    }

    @Test fun workCountsAgainstBudgetAndMillisecondRoundingDoesNotAccumulate() {
        val pacer = VrFramePacer()
        val period = vrFramePeriodNanos(90f)
        var now = 0L
        repeat(90) {
            val end = now + 2_000_000L
            now = end + pacer.delayAfterTick(now, end, period) * 1_000_000L
        }
        assertTrue("90 intervals: $now ns", now in 1_000_000_000L..1_002_000_000L)
    }

    @Test fun overrunDropsDebtAndSchedulerStallReanchors() {
        val pacer = VrFramePacer()
        val period = vrFramePeriodNanos(90f)
        assertEquals(1L, pacer.delayAfterTick(0, 100_000_000, period))
        assertEquals(12L, pacer.delayAfterTick(101_000_000, 101_000_000, period))
        assertEquals(12L, pacer.delayAfterTick(500_000_000, 500_000_000, period))
    }

    @Test fun changeToSlowerWindowReanchorsImmediately() {
        val pacer = VrFramePacer()
        assertEquals(12L, pacer.delayAfterTick(0, 0, vrFramePeriodNanos(90f)))
        assertEquals(17L, pacer.delayAfterTick(12_000_000, 12_000_000, vrFramePeriodNanos(60f)))
    }
}
