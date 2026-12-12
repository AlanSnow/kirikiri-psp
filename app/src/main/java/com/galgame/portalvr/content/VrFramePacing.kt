package com.galgame.portalvr.content

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import kotlin.math.ceil

/** Only a window-associated, currently active rate authorizes >60 Hz updates. */
internal fun vrFramePeriodNanos(reportedHz: Float?): Long {
    val hz = reportedHz?.takeIf { it.isFinite() && it >= 1f }?.coerceAtMost(90f) ?: 60f
    return ceil(1_000_000_000.0 / hz).toLong()
}

/** Observe the spatial window's Android display, not another/default display or a supported-mode maximum. */
internal class VrWindowRefresh(private val context: Context) : DisplayManager.DisplayListener, AutoCloseable {
    private val manager = context.getSystemService(DisplayManager::class.java)
    var periodNanos = vrFramePeriodNanos(null)
        private set

    fun start() {
        manager?.registerDisplayListener(this, Handler(Looper.getMainLooper()))
        update()
    }

    private fun update() {
        // Spatial LaunchActivity normally provides a visual Context; a non-visual
        // Context can throw here. Do not guess that its default display is the window.
        val display = try { context.display } catch (_: UnsupportedOperationException) { null }
        val hz = display?.takeIf { it.isValid }?.refreshRate
        periodNanos = vrFramePeriodNanos(hz)
    }

    override fun onDisplayChanged(displayId: Int) = update()
    override fun onDisplayAdded(displayId: Int) = update()
    override fun onDisplayRemoved(displayId: Int) = update()
    override fun close() { manager?.unregisterDisplayListener(this) }
}

/** Work-inclusive, monotonic start-to-start cadence; preserve only sub-ms timer rounding, never overdue work. */
internal class VrFramePacer {
    private var deadline: Long? = null
    private var lastPeriod = 0L

    fun delayAfterTick(startNs: Long, endNs: Long, periodNs: Long): Long {
        val anchor = deadline?.takeIf { lastPeriod == periodNs && startNs - it in 0L..1_000_000L } ?: startNs
        val remaining = anchor + periodNs - endNs
        // An overrun drops the missed deadline. Yield once; don't accumulate a
        // backlog of simulation steps or snapshot submissions.
        val waitNs = if (remaining > 0) remaining else 1_000_000L
        deadline = endNs + waitNs
        lastPeriod = periodNs
        return (waitNs + 999_999L) / 1_000_000L
    }
}
