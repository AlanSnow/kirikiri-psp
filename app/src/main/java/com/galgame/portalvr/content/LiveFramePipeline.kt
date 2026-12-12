package com.galgame.portalvr.content

import android.graphics.Bitmap
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import com.galgame.portalvr.depth.CharacterDepthInput
import com.galgame.portalvr.depth.DepthMapResult
import com.galgame.portalvr.depth.OnDeviceDepthEstimator
import com.galgame.portalvr.krkr.KrkrGameEntry
import com.galgame.portalvr.krkr.KrkrLibraryStore
import com.galgame.portalvr.krkr.KrkrNativeBridge
import com.galgame.portalvr.krkr.KrkrMovieOverlay
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.TextureResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Owns the resources not yet published. Cancellation between upload and commit releases them. */
internal class PreparedLiveFrame : AutoCloseable {
    val textures = arrayOfNulls<TextureResource>(2)
    var ui: LiveUiBands? = null
    var bgMesh: MeshResource? = null
    var charMesh: MeshResource? = null
    override fun close() {
        textures.forEach { it?.close() }
        bgMesh?.close()
        charMesh?.close()
    }
}

/**
 * One latest native snapshot, one displayed snapshot, independent BG/CHAR jobs.
 * Both depth jobs upgrade already-viewable snapshots without holding input.
 * Both workers return CPU data only; only the presentation thread may install meshes.
 */
internal class LiveFramePipeline private constructor(
    private val holder: PortalSceneHolder,
    private val estimator: OnDeviceDepthEstimator,
    private val profile: () -> LayerProfile,
) : AutoCloseable {
    private val gate = LiveSceneGate(OnDeviceDepthEstimator::isSimilarBackground)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val buffers = FrameBuffers()
    private val outpaint = EdgeOutpaintBlur()
    private val padded = Bitmap.createBitmap(PortalGeometry.OUTER_WIDTH_PX, PortalGeometry.OUTER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
    private val meta = IntArray(6)
    private var changedUi = 0
    private var uiSnapshot: LiveUiBands? = null
    private val movie = KrkrMovieOverlay()
    private var signature: ByteArray? = null
    private var signatureDirty = false
    private var sourceWidth = 0
    private var sourceHeight = 0
    private data class DepthWork(val id: Long, val generation: Long, val result: Deferred<DepthMapResult?>)
    private var depthWork: DepthWork? = null
    private var depthResult: DepthMapResult? = null
    private var depthResultGeneration = -1L
    private var displayedDepthGeneration = -1L
    private val charGate = CharacterReliefGate()
    private var charSampleDirty = true
    private var charInput: CharacterDepthInput? = null
    private data class CharWork(val request: CharacterReliefGate.Request, val result: Deferred<DepthMapResult?>)
    private var charWork: CharWork? = null
    private var charResult: Pair<CharacterReliefGate.Target, DepthMapResult>? = null
    private var displayedCharFingerprint: Long? = null

    var frameCount = 0
        private set
    var presentedEligible = false
        private set
    var holding = true
        private set

    /** Keep this suspend function small; ART previously rejected the giant Compose coroutine. */
    suspend fun tick(onVisualState: (Boolean, Boolean) -> Unit) {
        poll()
        val useDepth = profile().wantsRelief
        // Mode/timeout changes must take precedence over a completed worker.
        gate.prepare(useDepth, SystemClock.elapsedRealtime())
        discardObsoleteDepth()
        collectDepth()
        val action = gate.next(useDepth, SystemClock.elapsedRealtime())
        discardObsoleteDepth()
        // Notify on the presentation thread before an upload or snapshot copy
        // can suspend. Report both edges even if this tick immediately commits.
        // A transition may finish at the same BG identity, but its pending
        // CHAR/UI pixels still need to bind before unlocking prior input.
        reportVisualState(onVisualState, gate.holdsBefore(action, holding))
        // Do not put character analysis in LiveSceneGate: current textures and
        // dialogue must continue to advance while character inference runs.
        val requestingBg = action == LiveSceneGate.Action.REQUEST_DEPTH ||
            action == LiveSceneGate.Action.COMMIT_AND_REQUEST_DEPTH
        updateCharacter(requestingBg || gate.depth == LiveSceneGate.Depth.WAITING)
        when (action) {
            LiveSceneGate.Action.REQUEST_DEPTH -> requestDepth()
            LiveSceneGate.Action.COMMIT -> {
                if (publish(useDepth)) reportVisualState(onVisualState)
            }
            LiveSceneGate.Action.COMMIT_AND_REQUEST_DEPTH -> {
                if (publish(useDepth)) {
                    reportVisualState(onVisualState)
                    requestDepth()
                }
            }
            LiveSceneGate.Action.HOLD -> {
                // A completed character job may upgrade the already-presented
                // snapshot even if native supplied no dirty texture this tick.
                if (gate.snapshotReady && !gate.holding && needsCharMeshChange()) {
                    if (publish(useDepth)) reportVisualState(onVisualState)
                }
            }
        }
        if (!requestingBg && gate.depth != LiveSceneGate.Depth.WAITING &&
            gate.snapshotReady && !gate.holding && gate.presentedGeneration == gate.generation &&
            profile().wantsCharRelief) requestCharacter()
    }

    private fun reportVisualState(onVisualState: (Boolean, Boolean) -> Unit, blocked: Boolean = gate.holding) {
        holding = blocked
        onVisualState(presentedEligible, holding)
    }

    fun hide(onVisualState: (Boolean, Boolean) -> Unit) {
        reportVisualState(onVisualState, true)
    }

    private suspend fun poll() {
        holder.liveMovie = withContext(Dispatchers.Default) {
            meta.fill(0)
            meta[5] = KrkrNativeBridge.PERSISTENT_UI
            // Return value means dirty, whereas metadata is valid even when false.
            KrkrNativeBridge.pollLayersSafe(buffers.pending(0), buffers.pending(1), buffers.ui, meta)
            val width = meta[2]
            val height = meta[3]
            if (width > 0 && height > 0) {
                if (sourceWidth != width || sourceHeight != height) {
                    changedUi = LiveUiBands.ALL
                    sourceWidth = width
                    sourceHeight = height
                    signature = null
                    signatureDirty = false
                    charSampleDirty = true
                }
                if (meta[0] and 4 != 0) {
                    // Poll consumes the native comparison baseline, even while
                    // a transition is held. Accumulate until successful commit.
                    changedUi = changedUi or (meta[4].takeIf { it != 0 } ?: LiveUiBands.ALL)
                }
                if (meta[0] and 2 != 0) charSampleDirty = true
                if (meta[0] and 1 != 0) signatureDirty = true
                val stable = meta[1] and LiveSceneGate.HOLD_FLAGS == 0
                val needsIdentity = signature == null || meta[1] and LiveSceneGate.SEPARATED_BACKGROUND != 0
                // A BG copy may be coalesced during a transition/incomplete poll.
                // Sample it only when native confirms the entire snapshot.
                if (stable && needsIdentity && signatureDirty) {
                    signature = OnDeviceDepthEstimator.sampleLumaSignature(buffers.latest(0, gate.dirtyMask or meta[0]))
                    signatureDirty = false
                }
            }
            movie.poll()
        }
        gate.observe(meta[0], meta[1], meta[2], meta[3], signature, SystemClock.elapsedRealtime())
    }

    private fun discardObsoleteDepth() {
        depthWork?.let { work ->
            if (work.id != gate.requestId || work.generation != gate.generation || gate.depth != LiveSceneGate.Depth.WAITING) {
                work.result.cancel()
                depthWork = null
            }
        }
        if (depthResultGeneration != gate.generation || gate.depth != LiveSceneGate.Depth.READY) {
            depthResult = null
            depthResultGeneration = -1L
        }
    }

    private suspend fun collectDepth() {
        val work = depthWork ?: return
        // Do not accept an old identity's result while native is transitioning.
        // The deadline still runs and the worker is discarded if it expires.
        if (!gate.snapshotReady || !work.result.isCompleted) return
        depthWork = null
        val result = work.result.await()
        if (gate.resolve(work.id, result != null, SystemClock.elapsedRealtime())) {
            depthResult = result
            depthResultGeneration = work.generation
        }
    }

    private suspend fun requestDepth() {
        // Character sampling may have suspended since gate.next(). Respect
        // a model switch that changed while we were preparing the frame.
        if (!profile().wantsRelief) {
            gate.prepare(false, SystemClock.elapsedRealtime())
            discardObsoleteDepth()
            return
        }
        val generation = gate.generation
        val id = checkNotNull(gate.requestId)
        var snapshot: Bitmap? = null
        try {
            withContext(Dispatchers.Default) {
                snapshot = Bitmap.createScaledBitmap(buffers.latest(0, gate.dirtyMask), 640, 360, true)
            }
            if (!profile().wantsRelief) {
                gate.prepare(false, SystemClock.elapsedRealtime())
                discardObsoleteDepth()
                return
            }
            val image = checkNotNull(snapshot)
            val result = scope.async {
                try {
                    estimator.estimateDepth(image)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Background depth failed")
                    null
                }
            }
            // Also runs when the coroutine is cancelled before it begins.
            result.invokeOnCompletion { image.recycle() }
            depthWork = DepthWork(id, generation, result)
            snapshot = null
        } finally {
            snapshot?.recycle()
        }
    }

    /**
     * Re-sample only when native copied CHAR pixels (or enabling the option).
     * An exact match at model-input resolution reuses the displayed mesh even
     * across a BG scene change; stale worker tokens are generation-scoped.
     */
    private suspend fun updateCharacter(bgBusy: Boolean) {
        val enabled = profile().wantsCharRelief && gate.eligible
        if (!enabled) {
            charInput?.close()
            charInput = null
            charSampleDirty = true
        } else if (gate.snapshotReady && charSampleDirty) {
            var sampled: CharacterDepthInput? = null
            try {
                withContext(Dispatchers.Default) {
                    sampled = OnDeviceDepthEstimator.sampleCharacter(buffers.latest(1, gate.dirtyMask))
                }
                if (sampled?.fingerprint != charInput?.fingerprint) {
                    charInput?.close()
                    charInput = sampled
                    sampled = null
                }
                charSampleDirty = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Character depth input unavailable")
                charInput?.close()
                charInput = null
                charSampleDirty = false
            } finally {
                sampled?.close()
            }
        }
        val target = charInput?.let {
            if (enabled && profile().wantsCharRelief && gate.snapshotReady) CharacterReliefGate.Target(gate.generation, it.fingerprint)
            else null
        }
        charGate.observe(target, SystemClock.elapsedRealtime())
        if (bgBusy) charGate.yieldToBackground()
        charWork?.let { work ->
            if (work.request != charGate.active) {
                work.result.cancel()
                charWork = null
            }
        }
        if (charResult?.first != target) charResult = null
        val work = charWork ?: return
        if (!work.result.isCompleted) return
        charWork = null
        val result = work.result.await()
        if (charGate.resolve(work.request) && result != null) {
            charResult = work.request.target to result
        }
    }

    private fun needsCharMeshChange(): Boolean =
        charResult != null || displayedCharFingerprint != null &&
            displayedCharFingerprint != charGate.target?.fingerprint

    private fun requestCharacter() {
        val input = charInput ?: return
        val request = charGate.request(displayedCharFingerprint, SystemClock.elapsedRealtime()) ?: return
        // Job owns a copy independent of native and the latest sample, which
        // may be recycled while ONNX is still consuming this image.
        val image = try {
            checkNotNull(input.bitmap.copy(Bitmap.Config.ARGB_8888, false))
        } catch (e: Exception) {
            charGate.resolve(request)
            Log.w(TAG, "Could not snapshot character depth input")
            return
        }
        val result = scope.async {
            try {
                estimator.estimateDepth(image, isCharacterSprite = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Character depth failed")
                null
            }
        }
        result.invokeOnCompletion { image.recycle() }
        charWork = CharWork(request, result)
    }

    private suspend fun publish(useDepth: Boolean): Boolean {
        val generation = gate.generation
        val mask = gate.dirtyMask
        val newDepth = useDepth && gate.depth == LiveSceneGate.Depth.READY && displayedDepthGeneration != generation
        val generationChanged = gate.presentedGeneration != generation
        val replaceMesh = newDepth || generationChanged && holder.aiBgMesh != null
        val result = depthResult.takeIf { depthResultGeneration == generation && newDepth }
        val replaceCharMesh = needsCharMeshChange()
        val charDepth = charResult?.takeIf { it.first == charGate.target && profile().wantsCharRelief }?.second
        val charFingerprint = charGate.target?.fingerprint
        val prepared = PreparedLiveFrame()
        try {
            upload(prepared, mask, result, charDepth)
            if (holder.disposed) return false
            if (newDepth && prepared.bgMesh == null) {
                gate.meshFailed()
                Log.w(TAG, "Depth mesh unavailable; committing flat snapshot")
            }
            // No suspension between installing the BG resource pair, the other
            // layers, and the transform/eligibility of this exact snapshot.
            // The edit may have changed while upload suspended. Resolve the latest
            // profile with the snapshot's committed capabilities, not the old preset.
            holder.commitLiveFrame(prepared, replaceMesh, replaceCharMesh, gate.eligible, profile())
            if (replaceCharMesh) {
                displayedCharFingerprint = if (holder.aiCharMesh != null) charFingerprint else null
                charResult = null
            }
            if (newDepth && holder.aiBgMesh == null) gate.meshFailed()
            if (generationChanged || replaceMesh) displayedDepthGeneration = if (holder.aiBgMesh != null) generation else -1L
            prepared.ui?.let { uiSnapshot = it; changedUi = 0 }
            buffers.commit(mask)
            gate.committed(displayedDepthGeneration == generation)
            presentedEligible = gate.eligible
            if (newDepth) {
                // The mesh is now owned by the holder (or failed flat), not the depth result.
                depthResult = null
                depthResultGeneration = -1L
            }
            if (mask != 0) frameCount++
            return true
        } finally {
            prepared.close()
        }
    }

    private suspend fun upload(
        prepared: PreparedLiveFrame, mask: Int, depth: DepthMapResult?, charDepth: DepthMapResult?,
    ) =
        withContext(Dispatchers.Default) {
            if (mask and 1 != 0) {
                outpaint.render(buffers.pending(0), padded)
                prepared.textures[0] = holder.createLiveTexture(padded)
            }
            if (mask and 2 != 0) prepared.textures[1] = holder.createLiveTexture(buffers.pending(1))
            if (mask and 4 != 0) {
                prepared.ui = LiveUiBands.snapshot(buffers.ui, uiSnapshot, changedUi)
            }
            if (depth != null && !holder.disposed) {
                try {
                    prepared.bgMesh = createNormalizedBgMesh(depth)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not prepare BG mesh")
                }
            }
            if (charDepth != null && !holder.disposed) {
                try {
                    prepared.charMesh = createNormalizedCharMesh(charDepth)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Could not prepare character mesh")
                }
            }
        }

    /** Covers use the displayed snapshot, never a mixture of pending and committed bitmaps. */
    private var coverJob: Job? = null
    @Volatile private var savedFrame = 0

    private fun captureCover(): Bitmap {
        val frame = Bitmap.createBitmap(480, 270, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(frame)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val dst = Rect(0, 0, frame.width, frame.height)
            val core = Rect(PortalGeometry.PAD_X_PX, PortalGeometry.PAD_Y_PX,
                PortalGeometry.PAD_X_PX + PortalGeometry.CORE_WIDTH_PX,
                PortalGeometry.PAD_Y_PX + PortalGeometry.CORE_HEIGHT_PX)
            canvas.drawColor(Color.BLACK)
            canvas.drawBitmap(buffers.displayed(0), null, dst, paint)
            canvas.drawBitmap(buffers.displayed(1), core, dst, paint)
            uiSnapshot?.drawTo(canvas, frame.width, frame.height)
            return frame
        } catch (error: Throwable) {
            frame.recycle()
            throw error
        }
    }

    suspend fun saveCover(store: KrkrLibraryStore, id: String, final: Boolean) {
        if (final) coverJob?.join()
        val revision = frameCount
        if (revision == savedFrame) return
        // The pump only waits for downsampling while it owns displayed().
        // The writer owns a detached 480x270 image, even during shutdown.
        var pending: Bitmap? = null
        try {
            withContext(Dispatchers.Default) { pending = captureCover() }
            val frame = checkNotNull(pending)
            val job = scope.launch(Dispatchers.IO) {
                try {
                    store.saveCover(id, frame)
                    savedFrame = revision
                } catch (e: Exception) {
                    Log.w(TAG, "Cover write failed")
                }
            }
            job.invokeOnCompletion { frame.recycle() }
            pending = null
            coverJob = job
            if (final) job.join()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Cover capture failed")
        } finally {
            pending?.recycle()
        }
    }

    override fun close() {
        scope.cancel()
        charInput?.close()
        charInput = null
        buffers.close()
        outpaint.close()
        padded.recycle()
    }

    private class FrameBuffers : AutoCloseable {
        // BG/CHAR use a pending/displayed pair. Only immutable UI strips
        // are presented or captured, so JNI can update one staging image.
        val ui = Bitmap.createBitmap(PortalGeometry.UI_WIDTH_PX, PortalGeometry.UI_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        private val bitmaps = Array(2) { layer ->
            val width = if (layer == 0) PortalGeometry.CORE_WIDTH_PX else PortalGeometry.OUTER_WIDTH_PX
            val height = if (layer == 0) PortalGeometry.CORE_HEIGHT_PX else PortalGeometry.OUTER_HEIGHT_PX
            Array(2) { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888) }
        }
        private val indexes = IntArray(bitmaps.size)
        fun pending(layer: Int) = bitmaps[layer][1 - indexes[layer]]
        fun displayed(layer: Int) = bitmaps[layer][indexes[layer]]
        fun latest(layer: Int, mask: Int) = if (mask and (1 shl layer) != 0) pending(layer) else displayed(layer)
        fun commit(mask: Int) {
            for (layer in bitmaps.indices) if (mask and (1 shl layer) != 0) indexes[layer] = 1 - indexes[layer]
        }
        override fun close() {
            ui.recycle()
            bitmaps.forEach { pair -> pair.forEach { it.recycle() } }
        }
    }

    companion object {
        private const val TAG = "LiveFramePipeline"

        suspend fun create(
            holder: PortalSceneHolder, estimator: OnDeviceDepthEstimator, profile: () -> LayerProfile,
        ): LiveFramePipeline {
            // Allocate the CPU bitmaps off the spatial UI thread. Own the
            // instance even if cancellation wins while dispatching back.
            var pending: LiveFramePipeline? = null
            try {
                withContext(Dispatchers.Default) { pending = LiveFramePipeline(holder, estimator, profile) }
                return checkNotNull(pending).also { pending = null }
            } finally {
                pending?.close()
            }
        }
    }
}

/** All positive depth presets scale one normalized, globally retained mesh. */
internal fun createNormalizedBgMesh(result: DepthMapResult): MeshResource {
    val mesh = DepthMeshFactory.createAiDepthMesh(
        PortalGeometry.OUTER_WIDTH, PortalGeometry.OUTER_HEIGHT, cols = 56, rows = 32,
        maxReliefDepth = 1f, depthMap = result, name = "ai_bg_mesh", paddedBackground = true,
    )
    try {
        mesh.toGlobal()
        return mesh
    } catch (e: Exception) {
        mesh.close()
        throw e
    }
}

/**
 * Native CHAR already includes true transparent overscan. Do not use BG's
 * core remapping/bleed; depth UVs and color UVs address that exact full image.
 */
private fun createNormalizedCharMesh(result: DepthMapResult): MeshResource {
    val mesh = DepthMeshFactory.createAiDepthMesh(
        PortalGeometry.OUTER_WIDTH, PortalGeometry.OUTER_HEIGHT, cols = 84, rows = 48, maxReliefDepth = 1f,
        depthMap = result, name = "ai_character_mesh", paddedBackground = false,
    )
    try {
        mesh.toGlobal()
        return mesh
    } catch (e: Exception) {
        mesh.close()
        throw e
    }
}

/** Session lifecycle and polling are not part of the Compose-generated suspend method. */
internal suspend fun runLiveSession(
    context: Context,
    game: KrkrGameEntry,
    store: KrkrLibraryStore,
    pipeline: LiveFramePipeline,
    shouldContinue: () -> Boolean,
    isVisible: () -> Boolean,
    onStarted: () -> Unit,
    onVisualState: (Boolean, Boolean) -> Unit,
): Boolean {
    val refresh = VrWindowRefresh(context)
    try {
        refresh.start()
        var period = refresh.periodNanos
        if (!withContext(Dispatchers.IO) { KrkrNativeBridge.startSafe(game.path, 1920, 1080, period) }) return false
        onStarted()
        val start = SystemClock.elapsedRealtime()
        withContext(Dispatchers.IO) { runCatching { store.markPlayed(game.id) }.onFailure { Log.w("HomeStage", "Could not record last play") } }
        val pacer = VrFramePacer()
        var lastRunningCheck = start
        var saved = false
        while (shouldContinue()) {
            val tickStart = SystemClock.elapsedRealtimeNanos()
            val actualPeriod = refresh.periodNanos
            if (period != actualPeriod) {
                period = actualPeriod
                if (!withContext(Dispatchers.Default) { KrkrNativeBridge.setFramePeriodSafe(period) }) break
            }
            // Do not consume pending native revisions while hidden. The
            // engine and audio clocks continue independently.
            val visible = isVisible()
            if (visible) pipeline.tick(onVisualState)
            else pipeline.hide(onVisualState)
            if (!saved && pipeline.frameCount > 0 && SystemClock.elapsedRealtime() - start >= 5000L) {
                saved = true
                pipeline.saveCover(store, game.id, final = false)
            }
            val now = SystemClock.elapsedRealtime()
            if (now - lastRunningCheck >= 160L) {
                lastRunningCheck = now
                if (!withContext(Dispatchers.Default) { KrkrNativeBridge.isRunningSafe() }) break
            }
            delay(if (visible) pacer.delayAfterTick(tickStart, SystemClock.elapsedRealtimeNanos(), period) else 100L)
        }
        return true
    } finally {
        try {
            // Lock input synchronously before session teardown can suspend on IO.
            try {
                onVisualState(pipeline.presentedEligible, true)
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    try {
                        KrkrNativeBridge.setKeyHeldSafe(0x11, false)
                        KrkrNativeBridge.stopSafe()
                    } finally {
                        pipeline.saveCover(store, game.id, final = true)
                    }
                }
            }
        } finally {
            try { pipeline.close() } finally { refresh.close() }
        }
    }
}
