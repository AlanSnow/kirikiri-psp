package com.galgame.portalvr.content

/**
 * Presentation-thread input guard. Closing it revokes every outstanding press
 * immediately, even when a replacement frame commits before Compose recomposes.
 * No old gesture or HUD callback can act on the next presentation epoch.
 */
internal class GameplayInputGate(
    private val setControlHeld: (Boolean) -> Unit,
    private val onChanged: (State) -> Unit = {},
) {
    data class State(
        val available: Boolean = false,
        val epoch: Long = 0L,
        val availableSinceMs: Long = Long.MAX_VALUE,
        val activeGesture: Long? = null,
        val skipToggle: Boolean = false,
        val holdSkip: Boolean = false,
    ) {
        val skipping: Boolean get() = skipToggle || holdSkip

        // BG separation/AI-depth eligibility is deliberately not an input signal.
        fun allowsGaze(enabled: Boolean, live: Boolean, hudBlocking: Boolean,
            nativeMenuRequested: Boolean, hasBadge: Boolean): Boolean =
            available && live && enabled && !hudBlocking && !nativeMenuRequested &&
                !hasBadge && !skipping && activeGesture == null
    }

    var state = State()
        private set
    private var nextGesture = 0L

    private fun update(next: State) {
        val previous = state
        if (previous == next) return
        state = next
        if (previous.skipping != next.skipping) setControlHeld(next.skipping)
        onChanged(next)
    }

    fun available(value: Boolean, now: Long) {
        if (state.available == value) return
        if (value) update(state.copy(available = true, availableSinceMs = now))
        else update(State(epoch = state.epoch + 1))
    }

    fun canDispatch(
        epoch: Long? = null,
        gesture: Long? = null,
        eventUptimeMs: Long? = null,
    ): Boolean = state.available &&
        (epoch == null || state.epoch == epoch) &&
        (gesture == null || state.activeGesture == gesture) &&
        (eventUptimeMs == null || eventUptimeMs >= state.availableSinceMs)

    fun dispatch(
        epoch: Long? = null,
        gesture: Long? = null,
        eventUptimeMs: Long? = null,
        action: () -> Unit,
    ): Boolean {
        if (!canDispatch(epoch, gesture, eventUptimeMs)) return false
        action()
        return true
    }

    fun beginGesture(eventUptimeMs: Long): Long? {
        if (!canDispatch(eventUptimeMs = eventUptimeMs) || state.activeGesture != null) return null
        val token = ++nextGesture
        update(state.copy(activeGesture = token))
        return token
    }

    fun startHold(gesture: Long): Boolean {
        if (!canDispatch(gesture = gesture)) return false
        update(state.copy(holdSkip = true))
        return true
    }

    fun isHolding(gesture: Long): Boolean = canDispatch(gesture = gesture) && state.holdSkip

    fun stopHold(gesture: Long) {
        if (state.activeGesture == gesture) update(state.copy(holdSkip = false))
    }

    fun finishGesture(gesture: Long) {
        if (state.activeGesture == gesture) update(state.copy(activeGesture = null, holdSkip = false))
    }

    fun setSkipToggle(held: Boolean, epoch: Long? = null): Boolean {
        if (!canDispatch(epoch = epoch)) return false
        update(state.copy(skipToggle = held))
        return true
    }
}
