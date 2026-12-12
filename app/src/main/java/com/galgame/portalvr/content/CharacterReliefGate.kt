package com.galgame.portalvr.content

/**
 * Character jobs never own the scene/input gate. A request is valid only for
 * the exact character input and stable BG generation it started in.
 * A changed texture may commit flat immediately while the character settles.
 */
internal class CharacterReliefGate {
    data class Target(val generation: Long, val fingerprint: Long)
    data class Request(val serial: Long, val target: Target)

    var target: Target? = null
        private set
    var active: Request? = null
        private set
    private var attempted = false
    private var stableSince = 0L
    private var serial = 0L
    private var lastRequestAt: Long? = null

    fun observe(next: Target?, now: Long) {
        if (target == next) return
        target = next
        active = null
        attempted = false
        stableSince = now
    }

    /** BG jobs take priority; the character can retry after the BG is committed. */
    fun yieldToBackground() {
        if (active == null) return
        active = null
        attempted = false
    }

    fun request(displayedFingerprint: Long?, now: Long): Request? {
        val current = target ?: return null
        if (current.fingerprint == displayedFingerprint || attempted || now - stableSince < STABLE_MS ||
            lastRequestAt?.let { now - it < MIN_REQUEST_INTERVAL_MS } == true) return null
        attempted = true
        lastRequestAt = now
        return Request(++serial, current).also { active = it }
    }

    /** A failed job is attempted once for its current stable input, not on every tick. */
    fun resolve(request: Request): Boolean {
        if (active != request || target != request.target) return false
        active = null
        return true
    }

    companion object {
        const val STABLE_MS = 220L
        const val MIN_REQUEST_INTERVAL_MS = 650L
    }
}
