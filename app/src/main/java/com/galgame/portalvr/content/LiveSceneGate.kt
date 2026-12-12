package com.galgame.portalvr.content

/**
 * Native polling consumes per-layer hashes, including during transitions. Hold their
 * union until an entire stable snapshot can be published. A generation tracks a
 * background identity (and separated/flat classification), not individual dirty frames.
 *
 * This state is confined to the presentation thread. Depth workers never publish it.
 */
internal class LiveSceneGate(private val similar: (ByteArray?, ByteArray) -> Boolean) {
    enum class Action { HOLD, REQUEST_DEPTH, COMMIT, COMMIT_AND_REQUEST_DEPTH }
    enum class Depth { UNREQUESTED, WAITING, READY, FLAT }

    var dirtyMask = 0
        private set
    private var validMask = 0
    private var width = 0
    private var height = 0
    var generation = 0L
        private set
    var presentedGeneration = -1L
        private set
    var eligible = false
        private set
    var transitioning = true
        private set
    var depth = Depth.UNREQUESTED
        private set
    private var presentedDepth = false
    private var identity: ByteArray? = null
    private var stableSince = 0L
    private var requestSerial = 0L
    var requestId: Long? = null
        private set
    private var requestDeadline: Long? = null

    var snapshotReady = false
        private set

    // This is evaluated before *any* suspend upload/request and again after commit.
    // A newly observed generation must notify the input gate even on an immediate commit.
    val holding: Boolean
        get() = !snapshotReady || generation != presentedGeneration

    fun holdsBefore(action: Action, wasHolding: Boolean): Boolean =
        holding || wasHolding && (action == Action.COMMIT || action == Action.COMMIT_AND_REQUEST_DEPTH)

    fun observe(mask: Int, flags: Int, width: Int, height: Int, signature: ByteArray?, now: Long) {
        snapshotReady = false
        if (width <= 0 || height <= 0) {
            transitioning = true
            return
        }
        if (this.width != width || this.height != height) {
            // The native bridge resets its consumed hashes when the source size
            // changes. Do not combine its new partial copies with the old size.
            this.width = width
            this.height = height
            validMask = 0
            dirtyMask = 0
            identity = null
            resetDepth()
        }
        dirtyMask = dirtyMask or (mask and ALL_LAYERS)
        validMask = validMask or (mask and ALL_LAYERS)
        val wasTransitioning = transitioning
        transitioning = flags and HOLD_FLAGS != 0
        if (transitioning || validMask != ALL_LAYERS || signature == null) return
        snapshotReady = true
        val nextEligible = flags and SEPARATED_BACKGROUND != 0
        if (identity == null || eligible != nextEligible ||
            (nextEligible && identity !== signature && !similar(identity, signature))) {
            identity = signature
            eligible = nextEligible
            generation++
            resetDepth()
            stableSince = now
        } else if (wasTransitioning) {
            stableSince = now
        }
    }

    /** Enforce mode changes and timeouts even while native metadata is incomplete/transitioning. */
    fun prepare(useDepth: Boolean, now: Long) {
        if (!useDepth || !eligible) {
            // Retain an already installed mesh in L0 for instant reuse across presets,
            // but cancel unfinished/unpublished work. L0 -> positive can retry flat BGs.
            if (depth != Depth.READY || !presentedDepth || presentedGeneration != generation) resetDepth()
        } else {
            expire(now)
        }
    }

    fun next(useDepth: Boolean, now: Long): Action {
        prepare(useDepth, now)
        if (!snapshotReady) return Action.HOLD
        if (!useDepth || !eligible) return if (needsCommit(useDepth)) Action.COMMIT else Action.HOLD

        // A complete snapshot can be displayed flat right away. Only the
        // background upgrade waits for a stable identity. Its deadline must
        // survive all intervening dialogue and character commits.
        if (depth == Depth.UNREQUESTED && now - stableSince >= STABLE_BG_MS) {
            depth = Depth.WAITING
            requestId = ++requestSerial
            requestDeadline = now + MAX_DEPTH_WAIT_MS
            return if (needsCommit(useDepth)) Action.COMMIT_AND_REQUEST_DEPTH else Action.REQUEST_DEPTH
        }
        return if (needsCommit(useDepth)) Action.COMMIT else Action.HOLD
    }

    private fun needsCommit(useDepth: Boolean) = dirtyMask != 0 || generation != presentedGeneration ||
        (useDepth && depth == Depth.READY && !presentedDepth)

    /** A worker may finish between polls, including after its deadline. Recheck here as well as in next(). */
    fun resolve(id: Long, available: Boolean, now: Long): Boolean {
        expire(now)
        if (!snapshotReady || requestId != id || depth != Depth.WAITING) return false
        clearRequest()
        depth = if (available) Depth.READY else Depth.FLAT
        return true
    }

    private fun expire(now: Long) {
        if (depth == Depth.WAITING && now >= (requestDeadline ?: return)) {
            clearRequest()
            depth = Depth.FLAT
        }
    }

    private fun clearRequest() {
        requestId = null
        requestDeadline = null
    }

    private fun resetDepth() {
        clearRequest()
        depth = Depth.UNREQUESTED
    }

    fun meshFailed() {
        clearRequest()
        depth = Depth.FLAT
    }

    fun committed(hasDepth: Boolean) {
        presentedGeneration = generation
        presentedDepth = hasDepth
        dirtyMask = 0
    }

    companion object {
        const val ALL_LAYERS = 7
        const val NATIVE_TRANSITION = 1
        const val SEPARATED_BACKGROUND = 2
        const val WRAPPER_TRANSITION = 4
        const val INCOMPLETE_FRAME = 8
        const val HOLD_FLAGS = NATIVE_TRANSITION or WRAPPER_TRANSITION or INCOMPLETE_FRAME
        const val STABLE_BG_MS = 100L
        const val MAX_DEPTH_WAIT_MS = 3500L
    }
}
