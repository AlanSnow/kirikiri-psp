package com.galgame.portalvr.content

/**
 * Shared geometry/texture registration for normalized relief meshes.
 * Native CHAR's bitmap already contains overscan, so its model and color
 * coordinates are the same complete canvas. Only BG extends core depth
 * into mirrored padding and adds a constant-UV safety strip.
 */
internal class DepthGridLayout(
    private val width: Float,
    private val height: Float,
    private val cols: Int,
    private val rows: Int,
    private val paddedBackground: Boolean,
) {
    private val border = if (paddedBackground) 1 else 0
    val gridCols = cols + border * 2
    val gridRows = rows + border * 2

    data class Vertex(val x: Float, val y: Float, val u: Float, val v: Float, val depthU: Float, val depthV: Float)

    fun vertex(c: Int, r: Int): Vertex {
        val u = ((c - border).toFloat() / cols).coerceIn(0f, 1f)
        val v = ((r - border).toFloat() / rows).coerceIn(0f, 1f)
        val bleed = .025f
        val dx = if (c < border) -bleed else if (c > cols + border) bleed else 0f
        val dy = if (r < border) bleed else if (r > rows + border) -bleed else 0f
        return Vertex(
            (u - .5f) * width + dx, (.5f - v) * height + dy,
            u, 1f - v,
            if (paddedBackground) PortalGeometry.depthU(u) else u,
            if (paddedBackground) PortalGeometry.depthV(v) else v,
        )
    }
}
