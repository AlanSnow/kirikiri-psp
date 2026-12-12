package com.galgame.portalvr

import com.galgame.portalvr.platform.ClassicRefreshRate.Companion.Mode
import com.galgame.portalvr.platform.ClassicRefreshRate.Companion.chooseRate
import org.junit.Assert.assertEquals
import org.junit.Test

class ClassicRefreshRateTest {
    private fun mode(hz: Float, width: Int = 1920, height: Int = 1080) = Mode(width, height, hz)

    @Test fun prefers90Over60And120() {
        assertEquals(90f, chooseRate(mode(60f), listOf(mode(60f), mode(120f), mode(90f))), 0f)
    }

    @Test fun acceptsReportedFractional90Hz() {
        assertEquals(89.91f, chooseRate(mode(60f), listOf(mode(60f), mode(89.91f))), 0f)
    }

    @Test fun fallsBackToHighestSupportedRateBelow90() {
        assertEquals(72f, chooseRate(mode(60f), listOf(mode(60f), mode(72f), mode(120f))), 0f)
        assertEquals(60f, chooseRate(mode(60f), listOf(mode(60f))), 0f)
    }

    @Test fun doesNotRequestResolutionChange() {
        assertEquals(60f, chooseRate(mode(60f), listOf(mode(60f), mode(90f, 1280, 720))), 0f)
    }

    @Test fun defersToPlatformIfNoSuitableAdvertisedMode() {
        assertEquals(0f, chooseRate(mode(120f), listOf(mode(120f), mode(Float.NaN), mode(0f))), 0f)
        assertEquals(0f, chooseRate(mode(60f), emptyList()), 0f)
    }
}
