package com.galgame.portalvr.content

/** One coordinate system for the sharp game core, the padding and the physical aperture. */
internal object PortalGeometry {
    const val CORE_WIDTH_PX = 1280
    const val CORE_HEIGHT_PX = 720
    const val UI_WIDTH_PX = 1920
    const val UI_HEIGHT_PX = 1080
    const val PAD_X_PX = 64
    const val PAD_Y_PX = 44
    const val OUTER_WIDTH_PX = CORE_WIDTH_PX + PAD_X_PX * 2
    const val OUTER_HEIGHT_PX = CORE_HEIGHT_PX + PAD_Y_PX * 2
    const val CORE_WIDTH = 1.280f
    const val CORE_HEIGHT = .720f
    const val OUTER_WIDTH = 1.408f
    const val OUTER_HEIGHT = .808f
    const val CORNER_RADIUS = .068f

    // The foreground is a true, transparent overscan texture with the same core
    // registration as the padded BG. Its geometry must never stretch the game.
    const val NOMINAL_VIEW_DISTANCE = 1.35f
    const val LAYER_GAP = .012f

    fun foregroundZ(requestedZ: Float, backgroundZ: Float, backgroundRelief: Float, flat: Boolean): Float {
        val desired = if (flat) minOf(requestedZ, -LAYER_GAP) else requestedZ
        return maxOf(desired, backgroundZ + backgroundRelief + LAYER_GAP)
    }

    fun projectionScale(z: Float): Float = (NOMINAL_VIEW_DISTANCE - z) / NOMINAL_VIEW_DISTANCE

    // The depth map is inferred from the original BG, not from the mirrored texture.
    // Extend the nearest depth at its edges rather than inventing depth for the padding.
    fun depthU(u: Float): Float = ((u * OUTER_WIDTH_PX - PAD_X_PX) / CORE_WIDTH_PX).coerceIn(0f, 1f)
    fun depthV(v: Float): Float = ((v * OUTER_HEIGHT_PX - PAD_Y_PX) / CORE_HEIGHT_PX).coerceIn(0f, 1f)
}
