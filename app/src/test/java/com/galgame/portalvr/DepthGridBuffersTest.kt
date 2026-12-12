package com.galgame.portalvr

import com.galgame.portalvr.content.DepthGridBuffers
import com.galgame.portalvr.content.DepthGridLayout
import com.galgame.portalvr.depth.DepthMapResult
import kotlin.math.sqrt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class DepthGridBuffersTest {
    @Test fun slopeKeepsPositionsUvsWindingAndNormalsAtEveryVertex() {
        val grid = DepthGridBuffers(DepthGridLayout(2f, 1f, 2, 2, false))
        val data = grid.vertices(DepthMapResult(2, 2, floatArrayOf(0f, .5f, .5f, 1f), 0, false, ""), 1f)
        val length = sqrt(1f + .25f * .25f + .5f * .5f)
        for (row in 0..2) for (col in 0..2) {
            val start = (row * 3 + col) * 8
            val u = col / 2f
            val v = row / 2f
            assertArrayEquals(floatArrayOf(2f * u - 1f, .5f - v, .5f * (u + v),
                -.25f / length, .5f / length, 1f / length, u, 1f - v), data.copyOfRange(start, start + 8), 1e-6f)
        }
        assertArrayEquals(intArrayOf(0, 3, 1, 1, 3, 4, 1, 4, 2, 2, 4, 5,
            3, 6, 4, 4, 6, 7, 4, 7, 5, 5, 7, 8), grid.indices)
    }

    @Test fun aSecondSceneDoesNotMutatePendingVertices() {
        val grid = DepthGridBuffers(DepthGridLayout(1.408f, .808f, 56, 32, true))
        val map = DepthMapResult(1, 1, floatArrayOf(.5f), 0, false, "")
        val first = grid.vertices(map, 1f)
        val next = grid.vertices(map, .2f)
        for (i in 0 until grid.vertexCount) {
            assertEquals(.5f, first[i * 8 + 2], 0f)
            assertEquals(.1f, next[i * 8 + 2], 0f)
        }
    }
}
