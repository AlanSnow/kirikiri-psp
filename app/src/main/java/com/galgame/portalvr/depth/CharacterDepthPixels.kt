package com.galgame.portalvr.depth

/**
 * The cache key represents the entire resampled ONNX character input, including
 * its alpha silhouette and position in the original overscan canvas.
 */
internal object CharacterDepthPixels {
    fun hasForeground(pixels: IntArray): Boolean = pixels.any { (it ushr 24) > 63 }

    fun fingerprint(width: Int, height: Int, pixels: IntArray): Long {
        require(pixels.size == width * height)
        var hash = -3750763034362895579L
        fun mix(value: Int) {
            for (shift in 0..24 step 8) hash = (hash xor ((value ushr shift) and 255).toLong()) * 1099511628211L
        }
        // Different namespace from sparse, unextended v2 character cache entries.
        mix(0x43485233)
        mix(width)
        mix(height)
        for (pixel in pixels) mix(if (pixel ushr 24 == 0) 0 else pixel)
        return hash
    }

    /**
     * Extend measured foreground depth into the invisible texels, preserving
     * every measured foreground value. If transparent neighbors were zero,
     * bilinear sampling on the coarse mesh would pull visible silhouette
     * edges backwards. The original RGBA texture (not this mask) still
     * controls visibility, including antialiased/translucent edge pixels.
     */
    fun extendEdges(depth: FloatArray, foreground: BooleanArray, width: Int, height: Int): FloatArray {
        require(depth.size == width * height && foreground.size == depth.size)
        val out = depth.copyOf()
        val visited = foreground.copyOf()
        val queue = IntArray(depth.size)
        var head = 0
        var tail = 0
        for (i in foreground.indices) if (foreground[i]) queue[tail++] = i
        require(tail > 0) { "Cannot extend a transparent character" }
        fun visit(from: Int, to: Int) {
            if (visited[to]) return
            visited[to] = true
            out[to] = out[from]
            queue[tail++] = to
        }
        while (head < tail) {
            val i = queue[head++]
            val x = i % width
            val y = i / width
            if (x > 0) visit(i, i - 1)
            if (x + 1 < width) visit(i, i + 1)
            if (y > 0) visit(i, i - width)
            if (y + 1 < height) visit(i, i + width)
        }
        return out
    }
}
