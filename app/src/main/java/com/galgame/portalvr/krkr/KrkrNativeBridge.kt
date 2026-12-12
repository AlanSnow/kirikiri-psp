package com.galgame.portalvr.krkr

import android.graphics.Bitmap

object KrkrNativeBridge {
    val isNativeAvailable = try {
        System.loadLibrary("krkrsdl3_vr")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun nativeStart(gameDir: String, width: Int, height: Int): Boolean
    private external fun nativeSetFramePeriodNanos(periodNanos: Long): Boolean
    external fun nativeStop()
    external fun nativeIsRunning(): Boolean
    // In/out metadata slot 5 is reserved for an explicit opt-in by
    // a single consumer with one persistent, unmodified UI destination.
    internal const val PERSISTENT_UI = 0x55494238

    /**
     * outMeta: [successfully copied layer mask, flags, source width, source height].
     * Flags: 1 native transition, 2 separated BG, 4 wrapper transition, 8 incomplete copy.
     * Optional meta[4] is an 8-bit UI strip mask. Older libraries leave it at zero.
     * Set meta[5] to PERSISTENT_UI only when retaining the same JNI UI
     * bitmap across every poll. This permits writing changed strips only.
     * False means no layer was copied, not necessarily that metadata is missing.
     */
    external fun nativePollLayers(bgBitmap: Bitmap, charBitmap: Bitmap, uiBitmap: Bitmap, outMeta: IntArray): Boolean
    external fun nativeInjectClick(normX: Float, normY: Float)
    external fun nativeInjectHover(normX: Float, normY: Float)
    external fun nativeInjectRightClick(normX: Float, normY: Float)
    external fun nativeInjectKey(vkCode: Int)
    external fun nativeSetKeyHeld(vkCode: Int, held: Boolean)
    external fun nativeInjectWheel(delta: Int, normX: Float, normY: Float)
    external fun nativeGetLayerDebugInfo(): String
    private external fun nativeGetOriginalLayers(): String
    private external fun nativeSetOriginalLayerTransforms(ids: Array<String>, scales: FloatArray, offsets: FloatArray): Boolean

    // Native inputMutex is independent of pollMutex. Session changes still
    // serialize with polling. Close admission before stop/join, and reject
    // callers carrying a previous session token even after a rapid restart.
    private val inputLock = Any()
    @Volatile private var inputSession: Any? = null

    private inline fun input(action: () -> Unit) {
        val session = inputSession ?: return
        synchronized(inputLock) {
            if (session === inputSession) {
                try { action() } catch (_: UnsatisfiedLinkError) { }
            }
        }
    }

    private inline fun <T> safely(fallback: T, action: () -> T): T {
        if (!isNativeAvailable) return fallback
        return synchronized(this) {
            try { action() } catch (_: UnsatisfiedLinkError) { fallback }
        }
    }

    fun startSafe(gameDir: String, width: Int, height: Int, periodNanos: Long) = safely(false) {
        synchronized(inputLock) { inputSession = null }
        val started = nativeSetFramePeriodNanos(periodNanos) && nativeStart(gameDir, width, height)
        if (started) synchronized(inputLock) { inputSession = Any() }
        started
    }
    fun setFramePeriodSafe(periodNanos: Long) = safely(false) { nativeSetFramePeriodNanos(periodNanos) }
    fun stopSafe() = safely(Unit) {
        synchronized(inputLock) { inputSession = null }
        nativeStop()
    }
    fun isRunningSafe() = safely(false) { nativeIsRunning() }
    fun pollLayersSafe(bgBitmap: Bitmap, charBitmap: Bitmap, uiBitmap: Bitmap, outMeta: IntArray) =
        safely(false) { nativePollLayers(bgBitmap, charBitmap, uiBitmap, outMeta) }
    fun injectClickSafe(normX: Float, normY: Float) = input { nativeInjectClick(normX, normY) }
    fun injectHoverSafe(normX: Float, normY: Float) = input { nativeInjectHover(normX, normY) }
    fun injectRightClickSafe(normX: Float, normY: Float) = input { nativeInjectRightClick(normX, normY) }
    fun injectKeySafe(vkCode: Int) = input { nativeInjectKey(vkCode) }
    fun setKeyHeldSafe(vkCode: Int, held: Boolean) = input { nativeSetKeyHeld(vkCode, held) }
    fun injectWheelSafe(delta: Int, normX: Float, normY: Float) = input { nativeInjectWheel(delta, normX, normY) }
    fun getLayerDebugInfoSafe() = safely("KRKR unavailable") { nativeGetLayerDebugInfo() }
    /** Actual native tree, pre-order, including invisible and non-editable nodes. */
    fun getOriginalLayersSafe(): String = safely("[]") { nativeGetOriginalLayers() }
    /** Whole-session replacement. Offset is a fraction of the original stage width. */
    fun setOriginalLayerTransformsSafe(ids: Array<String>, scales: FloatArray, offsets: FloatArray): Boolean {
        if (ids.size != scales.size || ids.size != offsets.size) return false
        return safely(false) { nativeSetOriginalLayerTransforms(ids, scales, offsets) }
    }
}
