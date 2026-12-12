package com.galgame.portalvr.content

/** Monotonic-time state; the gear stays at the same position in both states. */
internal data class PortalHudState(
    val expanded: Boolean,
    val hovered: Boolean,
    val deadlineMs: Long?,
    val manual: Boolean = false,
    val suppressDwellUntilExit: Boolean = false,
) {
    companion object {
        const val INITIAL_VISIBLE_MS = 2500L
        const val DWELL_MS = 120L
        const val GRACE_MS = 2800L
        const val MANUAL_GRACE_MS = 10_000L
        const val REARM_MS = 180L

        fun enter(now: Long) = PortalHudState(true, false, now + INITIAL_VISIBLE_MS)
    }

    fun hover(inside: Boolean, now: Long): PortalHudState {
        if (inside == hovered) return this
        if (inside) {
            // Brief dispatcher Exit/Enter must not reopen an explicitly closed menu.
            val suppressed = suppressDwellUntilExit && (deadlineMs == null || now < deadlineMs)
            return copy(hovered = true, suppressDwellUntilExit = suppressed,
                deadlineMs = if (!expanded && !suppressed) now + DWELL_MS else null)
        }
        return copy(hovered = false, deadlineMs = when {
            expanded -> now + if (manual) MANUAL_GRACE_MS else GRACE_MS
            suppressDwellUntilExit -> now + REARM_MS
            else -> null
        })
    }

    fun gearClicked(now: Long): PortalHudState =
        // Hover may have already opened the gear before a pinch arrives. The first
        // click confirms that opening rather than immediately undoing it.
        if (expanded && manual) copy(expanded = false, manual = false,
            deadlineMs = if (hovered) null else now + REARM_MS, suppressDwellUntilExit = true)
        else copy(expanded = true, manual = true,
            deadlineMs = if (hovered) null else now + MANUAL_GRACE_MS, suppressDwellUntilExit = false)

    fun controlClicked(now: Long): PortalHudState =
        if (expanded) copy(manual = true, deadlineMs = if (hovered) null else now + MANUAL_GRACE_MS) else this

    fun advance(now: Long): PortalHudState {
        val deadline = deadlineMs ?: return this
        if (now < deadline) return this
        return when {
            expanded && !hovered -> copy(expanded = false, manual = false, deadlineMs = null)
            !expanded && hovered && !suppressDwellUntilExit -> copy(expanded = true, manual = false, deadlineMs = null)
            !hovered && suppressDwellUntilExit -> copy(deadlineMs = null, suppressDwellUntilExit = false)
            else -> copy(deadlineMs = null)
        }
    }
}