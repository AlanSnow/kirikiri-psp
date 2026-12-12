package com.galgame.portalvr.content

/** Single opt-in dwell. Existing users keep their old start timing, never auto-enable. */
internal data class GazeTurnSettings private constructor(val enabled: Boolean, val dwellMs: Int) {
    companion object {
        const val DEFAULT_DWELL_MS = 650
        const val MIN_MS = 250
        const val MAX_MS = 1500
        const val STEP_MS = 50
        const val ENABLED_KEY = "enabled"
        const val DWELL_KEY = "dwell_ms"
        const val LEGACY_START_KEY = "start_ms"

        fun of(enabled: Boolean = false, dwellMs: Int = DEFAULT_DWELL_MS): GazeTurnSettings =
            GazeTurnSettings(enabled,
                MIN_MS + ((dwellMs.coerceIn(MIN_MS, MAX_MS) - MIN_MS + STEP_MS / 2) / STEP_MS) * STEP_MS)
    }
}

internal enum class GazeTurnPhase { IDLE, DWELL, WAIT_EXIT }

/** Short hover dropouts pause the clock and cannot re-arm a fired target. A confirmed
 * exit resets dwell; gating or pressing cannot synthesize a new entry. */
internal data class GazeTurnState(
    val phase: GazeTurnPhase = GazeTurnPhase.IDLE,
    val hovered: Boolean = false,
    val enabled: Boolean = false,
    val dueMs: Long? = null,
    val exitSinceMs: Long? = null,
) {
    companion object { const val EXIT_CONFIRM_MS = 160L }

    val nextDeadlineMs: Long?
        get() = exitSinceMs?.plus(EXIT_CONFIRM_MS) ?: dueMs

    fun available(value: Boolean): GazeTurnState =
        if (enabled == value) this else copy(enabled = value).cancel()

    fun cancel(): GazeTurnState = copy(
        phase = if (hovered || exitSinceMs != null) GazeTurnPhase.WAIT_EXIT else GazeTurnPhase.IDLE,
        dueMs = null,
    )

    fun interrupt(): GazeTurnState = copy(hovered = true, exitSinceMs = null).cancel()

    fun hover(inside: Boolean, now: Long, settings: GazeTurnSettings): GazeTurnState {
        val previous = confirmExit(now)
        if (inside == previous.hovered) return previous
        if (!inside) return previous.copy(hovered = false, exitSinceMs = now)
        val absence = previous.exitSinceMs
        val entered = previous.copy(hovered = true, exitSinceMs = null)
        if (!entered.enabled || !settings.enabled) return entered.cancel()
        return when (entered.phase) {
            GazeTurnPhase.IDLE -> entered.copy(phase = GazeTurnPhase.DWELL, dueMs = now + settings.dwellMs)
            GazeTurnPhase.DWELL -> entered.copy(dueMs = entered.dueMs?.plus(now - (absence ?: now)))
            GazeTurnPhase.WAIT_EXIT -> entered
        }
    }

    private fun confirmExit(now: Long): GazeTurnState =
        if (exitSinceMs?.let { now - it >= EXIT_CONFIRM_MS } == true)
            copy(phase = GazeTurnPhase.IDLE, hovered = false, dueMs = null, exitSinceMs = null)
        else this

    data class Tick(val state: GazeTurnState, val advance: Boolean = false)

    fun tick(now: Long): Tick {
        val current = confirmExit(now)
        if (!current.enabled || !current.hovered || current.exitSinceMs != null ||
            current.phase != GazeTurnPhase.DWELL || current.dueMs?.let { now >= it } != true) return Tick(current)
        return Tick(current.copy(phase = GazeTurnPhase.WAIT_EXIT, dueMs = null), advance = true)
    }
}