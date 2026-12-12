package com.galgame.portalvr.content

import com.galgame.portalvr.depth.DepthMapResult
import kotlin.math.sqrt

/** Immutable topology; each scene supplies only the height field and its normals. */
internal class DepthGridBuffers(layout: DepthGridLayout) {
    private val cols = layout.gridCols
    private val rows = layout.gridRows
    private val stride = cols + 1
    val vertexCount = stride * (rows + 1)
    private val grid = Array(vertexCount) { i -> layout.vertex(i % stride, i / stride) }
    val indices = IntArray(cols * rows * 6).apply {
        var i = 0
        for (r in 0 until rows) for (c in 0 until cols) {
            val top = r * stride + c
            val bottom = top + stride
            this[i++] = top
            this[i++] = bottom
            this[i++] = top + 1
            this[i++] = top + 1
            this[i++] = bottom
            this[i++] = bottom + 1
        }
    }

    fun vertices(map: DepthMapResult, relief: Float): FloatArray {
        require(map.width > 0 && map.height > 0 && map.depth.size == map.width * map.height)
        require(map.depth.all { it.isFinite() }) { "Non-finite AI depth" }
        val data = FloatArray(vertexCount * FLOATS_PER_VERTEX)
        for ((i, point) in grid.withIndex()) {
            val x = point.depthU * (map.width - 1)
            val y = point.depthV * (map.height - 1)
            val x0 = x.toInt()
            val y0 = y.toInt()
            val x1 = minOf(x0 + 1, map.width - 1)
            val y1 = minOf(y0 + 1, map.height - 1)
            val fx = x - x0
            val fy = y - y0
            val a = map.depth[y0 * map.width + x0] * (1f - fx) + map.depth[y0 * map.width + x1] * fx
            val b = map.depth[y1 * map.width + x0] * (1f - fx) + map.depth[y1 * map.width + x1] * fx
            val offset = i * FLOATS_PER_VERTEX
            data[offset] = point.x
            data[offset + 1] = point.y
            data[offset + 2] = (a * (1f - fy) + b * fy).coerceIn(0f, 1f) * relief
            data[offset + 6] = point.u
            data[offset + 7] = point.v
        }
        for (r in 0..rows) for (c in 0..cols) {
            val i = r * stride + c
            val left = (r * stride + maxOf(0, c - 1)) * FLOATS_PER_VERTEX
            val right = (r * stride + minOf(cols, c + 1)) * FLOATS_PER_VERTEX
            val top = (maxOf(0, r - 1) * stride + c) * FLOATS_PER_VERTEX
            val bottom = (minOf(rows, r + 1) * stride + c) * FLOATS_PER_VERTEX
            val nx = -(data[right + 2] - data[left + 2]) / (data[right] - data[left])
            val ny = -(data[top + 2] - data[bottom + 2]) / (data[top + 1] - data[bottom + 1])
            val length = sqrt(nx * nx + ny * ny + 1f)
            val normal = i * FLOATS_PER_VERTEX + 3
            data[normal] = nx / length
            data[normal + 1] = ny / length
            data[normal + 2] = 1f / length
        }
        return data
    }

    companion object {
        const val FLOATS_PER_VERTEX = 8 // xyz, normal xyz, uv
    }
}
