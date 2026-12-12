package com.galgame.portalvr.depth

data class DepthMapResult(
    val width: Int,
    val height: Int,
    val depth: FloatArray, // [0 = farthest, 1 = closest], row-major, top-to-bottom
    val inferenceMs: Long,
    val fromCache: Boolean,
    val modelLabel: String,
)
