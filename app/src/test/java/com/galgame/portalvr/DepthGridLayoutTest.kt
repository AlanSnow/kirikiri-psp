package com.galgame.portalvr

import com.galgame.portalvr.content.DepthGridLayout
import com.galgame.portalvr.content.PortalGeometry
import org.junit.Assert.*
import org.junit.Test

class DepthGridLayoutTest {
    @Test fun characterMeshSharesTheFullOverscanRectangleAndUprightTextureWithFlatQuad() {
        val layout = DepthGridLayout(PortalGeometry.OUTER_WIDTH, PortalGeometry.OUTER_HEIGHT, 84, 48, false)
        assertEquals(84, layout.gridCols)
        assertEquals(48, layout.gridRows)
        val topLeft = layout.vertex(0, 0)
        val bottomRight = layout.vertex(layout.gridCols, layout.gridRows)
        assertEquals(-PortalGeometry.OUTER_WIDTH / 2f, topLeft.x, 0.00001f)
        assertEquals(PortalGeometry.OUTER_HEIGHT / 2f, topLeft.y, 0.00001f)
        assertEquals(PortalGeometry.OUTER_WIDTH / 2f, bottomRight.x, 0.00001f)
        assertEquals(-PortalGeometry.OUTER_HEIGHT / 2f, bottomRight.y, 0.00001f)
        assertEquals(0f, topLeft.u, 0f)
        assertEquals(1f, topLeft.v, 0f)
        assertEquals(1f, bottomRight.u, 0f)
        assertEquals(0f, bottomRight.v, 0f)
        // Including transparent margin: CHAR must never get BG core remapping.
        for (r in 0..layout.gridRows) for (c in 0..layout.gridCols) {
            val vertex = layout.vertex(c, r)
            assertEquals(vertex.u, vertex.depthU, 0f)
            assertEquals(1f - vertex.v, vertex.depthV, 0.00001f)
        }
    }

    @Test fun backgroundKeepsItsReplicatedBorderAndCoreRemap() {
        val layout = DepthGridLayout(PortalGeometry.OUTER_WIDTH, PortalGeometry.OUTER_HEIGHT, 56, 32, true)
        assertEquals(58, layout.gridCols)
        val outer = layout.vertex(0, 0)
        val edge = layout.vertex(1, 1)
        assertEquals(edge.x - .025f, outer.x, .00001f)
        assertEquals(edge.y + .025f, outer.y, .00001f)
        assertEquals(edge.u, outer.u, 0f)
        assertEquals(edge.v, outer.v, 0f)
        val pad = layout.vertex(2, 2)
        assertTrue(pad.u > 0f)
        assertEquals(0f, pad.depthU, 0f)
        assertEquals(0f, pad.depthV, 0f)
    }
}
