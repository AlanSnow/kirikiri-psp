package com.galgame.portalvr

import com.galgame.portalvr.content.DepthLevel
import com.galgame.portalvr.content.PortalGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundGeometryTest {
    @Test fun paddedForegroundPreservesCoreAndFourMargins() {
        val g = PortalGeometry
        assertEquals(g.CORE_WIDTH, g.OUTER_WIDTH * g.CORE_WIDTH_PX / g.OUTER_WIDTH_PX, .00001f)
        assertEquals(g.CORE_HEIGHT, g.OUTER_HEIGHT * g.CORE_HEIGHT_PX / g.OUTER_HEIGHT_PX, .00001f)
        assertEquals(.064f, (g.OUTER_WIDTH - g.CORE_WIDTH) / 2, .00001f)
        assertEquals(.044f, (g.OUTER_HEIGHT - g.CORE_HEIGHT) / 2, .00001f)
    }

    @Test fun foregroundNeverBehindNearestBackgroundInAnyPresetOrFlatCg() {
        val g = PortalGeometry
        for (preset in DepthLevel.entries) for (flat in listOf(false, true)) {
            val bgZ = if (flat && preset.level > 0) maxOf(preset.bgZ, -.055f) else preset.bgZ
            val relief = if (flat) 0f else preset.bgRelief
            val charZ = g.foregroundZ(preset.charZ, bgZ, relief, flat)
            val uiZ = maxOf(.008f, charZ + .012f)
            assertTrue("$preset flat=$flat", charZ > bgZ + relief)
            assertTrue(uiZ > charZ)
            if (!preset.allowCrossing || flat) assertTrue(charZ < 0f)
            assertEquals(
                g.CORE_WIDTH,
                g.CORE_WIDTH * g.projectionScale(charZ) * g.NOMINAL_VIEW_DISTANCE /
                    (g.NOMINAL_VIEW_DISTANCE - charZ),
                .00001f,
            )
        }
    }
}
