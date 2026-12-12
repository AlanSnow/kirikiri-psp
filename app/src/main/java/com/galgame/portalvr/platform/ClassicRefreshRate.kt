package com.galgame.portalvr.platform

import android.app.Activity
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Display
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import kotlin.math.abs

/** Display-rate preferences for the ordinary 2D SDL Activity, not the XR renderer. */
internal class ClassicRefreshRate private constructor(
    private val activity: Activity,
    private val view: SurfaceView,
) : View.OnAttachStateChangeListener, SurfaceHolder.Callback, DisplayManager.DisplayListener {
    companion object {
        private const val TAG = "ClassicRefreshRate"
        internal const val TARGET_HZ = 90f
        private const val RATE_TOLERANCE_HZ = 0.5f

        internal data class Mode(val width: Int, val height: Int, val hz: Float)

        // Do not switch display resolution to chase a refresh rate. A 89.9 Hz
        // mode is a valid 90 Hz candidate; otherwise prefer the fastest
        // supported rate below the target. With no candidate defer to Android.
        internal fun chooseRate(current: Mode, supported: List<Mode>): Float {
            val rates = supported.asSequence()
                .filter { it.width == current.width && it.height == current.height }
                .map { it.hz }
                .filter { it.isFinite() && it > 0f && it <= TARGET_HZ + RATE_TOLERANCE_HZ }
                .toList()
            return rates.filter { abs(it - TARGET_HZ) <= RATE_TOLERANCE_HZ }
                .minByOrNull { abs(it - TARGET_HZ) }
                ?: rates.maxOrNull() ?: 0f
        }

        fun attach(activity: Activity, view: SurfaceView) {
            val policy = ClassicRefreshRate(activity, view)
            // Ask WindowManager before SDL's surface starts the native thread.
            policy.updatePreference()
            view.addOnAttachStateChangeListener(policy)
            view.holder.addCallback(policy)
            if (view.isAttachedToWindow) policy.onViewAttachedToWindow(view)
        }
    }

    private val displayManager = activity.getSystemService(DisplayManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var listening = false
    private var appliedSurfaceRate: Float? = null

    private fun Display.Mode.toMode() = Mode(physicalWidth, physicalHeight, refreshRate)

    private fun updatePreference() {
        val display = view.display ?: activity.display ?: return
        val current = display.mode
        val rate = chooseRate(current.toMode(), display.supportedModes.map { it.toMode() })

        // On API 35 a rate-only window preference avoids an explicit mode-ID
        // (which would override preferredRefreshRate and may change resolution).
        val attributes = activity.window.attributes
        if (attributes.preferredRefreshRate != rate || attributes.preferredDisplayModeId != 0) {
            attributes.preferredDisplayModeId = 0
            attributes.preferredRefreshRate = rate
            activity.window.attributes = attributes
        }

        val surface = view.holder.surface
        if (surface.isValid && appliedSurfaceRate != rate) {
            try {
                // Game content: not a fixed-source video; keep ordinary vsync.
                // Request a seamless transition; the OS may reject it.
                surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_DEFAULT,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS)
                appliedSurfaceRate = rate
            } catch (e: RuntimeException) {
                Log.w(TAG, "Surface refresh-rate preference unavailable; using platform pacing")
            }
        }
    }

    override fun onViewAttachedToWindow(v: View) {
        if (!listening && displayManager != null) {
            displayManager.registerDisplayListener(this, handler)
            listening = true
        }
        updatePreference()
    }

    override fun onViewDetachedFromWindow(v: View) {
        if (listening) {
            displayManager?.unregisterDisplayListener(this)
            listening = false
        }
        appliedSurfaceRate = null
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        appliedSurfaceRate = null // A recreated Surface has no previous vote.
        updatePreference()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        updatePreference()
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        appliedSurfaceRate = null
    }

    override fun onDisplayAdded(displayId: Int) = Unit
    override fun onDisplayRemoved(displayId: Int) = Unit
    override fun onDisplayChanged(displayId: Int) {
        if ((view.display ?: activity.display)?.displayId == displayId) updatePreference()
    }
}
