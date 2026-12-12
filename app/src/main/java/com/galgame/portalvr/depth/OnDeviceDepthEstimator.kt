package com.galgame.portalvr.depth

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.ceil
import kotlin.math.floor

/** Real, offline Depth Anything V2 Small quantized ONNX inference. */
class OnDeviceDepthEstimator(context: Context) : AutoCloseable {
    private val app = context.applicationContext
    private val lock = ReentrantLock()
    private val inferenceMutex = Mutex()
    @Volatile private var closed = false
    private var session: OrtSession? = null
    private var provider = "CPU"
    private data class CachedDepth(val signature: ByteArray?, val result: DepthMapResult)

    private val cacheDir = File(app.cacheDir, "depth_cache_v2")
    private val memory = object : LinkedHashMap<Long, CachedDepth>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, CachedDepth>?) = size > 32
    }

    // The writer never touches the session or memory LRU. Immutable results
    // may outlive the session. Keep only the newest pending disk write.
    private val writes = Channel<Pair<Long, DepthMapResult>>(1, BufferOverflow.DROP_OLDEST)
    init {
        CoroutineScope(Dispatchers.IO).launch {
            for ((key, result) in writes) writeCache(key, result)
        }
    }

    suspend fun estimateAsset(assetPath: String, isCharacterSprite: Boolean = false): DepthMapResult? =
        withContext(Dispatchers.IO) {
            val bitmap = app.assets.open(assetPath).use { BitmapFactory.decodeStream(it) } ?: return@withContext null
            try { estimateDepth(bitmap, isCharacterSprite) } finally { bitmap.recycle() }
        }

    suspend fun estimateDepth(bitmap: Bitmap, isCharacterSprite: Boolean = false): DepthMapResult? =
        withContext(Dispatchers.Default) {
            val signature = if (isCharacterSprite) null else sampleLumaSignature(bitmap)
            val key = fingerprint(bitmap, isCharacterSprite, signature)
            // Cancellable waiting avoids occupying worker threads with stale frame requests.
            inferenceMutex.withLock {
                lock.withLock inference@{
                    try {
                        coroutineContext.ensureActive()
                        if (closed) return@inference null
                        memory[key]?.let { return@inference it.result.copy(fromCache = true, inferenceMs = 0) }
                        if (signature != null) {
                            val near = memory.values.firstOrNull { isSimilarBackground(it.signature, signature) }
                            if (near != null) {
                                // Similarity is not transitive. Only measured signatures
                                // may become anchors for future approximate matches.
                                return@inference near.result.copy(fromCache = true, inferenceMs = 0)
                            }
                        }
                        readCache(key)?.let {
                            memory[key] = CachedDepth(signature, it)
                            return@inference it
                        }
                        val start = SystemClock.elapsedRealtime()
                        // The export is dynamic NCHW, and the ViT patch size is 14.
                        val width = if (bitmap.width < bitmap.height) 182 else 308
                        val height = if (bitmap.width < bitmap.height) 308 else 182
                        val pixels = IntArray(width * height)
                        val scaled = Bitmap.createScaledBitmap(bitmap, width, height, true)
                        try { scaled.getPixels(pixels, 0, width, 0, 0, width, height) }
                        finally { if (scaled !== bitmap) scaled.recycle() }

                        val mask = if (isCharacterSprite) BooleanArray(pixels.size) { (pixels[it] ushr 24) > 63 } else null
                        if (mask != null && !mask.any { it }) return@inference null
                        val data = FloatArray(pixels.size * 3)
                        val means = floatArrayOf(.485f, .456f, .406f)
                        val std = floatArrayOf(.229f, .224f, .225f)
                        for (c in 0..2) {
                            val shift = 16 - c * 8
                            for (i in pixels.indices) {
                                val rgb = (pixels[i] ushr shift) and 255
                                data[c * pixels.size + i] = (rgb / 255f - means[c]) / std[c]
                            }
                        }
                        val env = OrtEnvironment.getEnvironment()
                        if (session == null) session = createSession()
                        val raw = OnnxTensor.createTensor(
                            env, FloatBuffer.wrap(data), longArrayOf(1, 3, height.toLong(), width.toLong())
                        ).use { input ->
                            fun run(): FloatArray = session!!.run(mapOf("pixel_values" to input)).use { out ->
                                val tensor = out[0] as OnnxTensor
                                val info = tensor.info
                                check(info.shape.contentEquals(longArrayOf(1, height.toLong(), width.toLong()))) {
                                    "Unexpected depth shape: ${info.shape.contentToString()}"
                                }
                                val buf = tensor.floatBuffer
                                FloatArray(width * height).also { buf.get(it) }
                            }
                            try { run() } catch (e: Exception) {
                                if (provider == "CPU") throw e
                                Log.w(TAG, "Accelerated inference failed; retrying CPU")
                                session?.close()
                                session = null
                                session = createSession(cpuOnly = true)
                                run()
                            }
                        }
                        coroutineContext.ensureActive()
                        check(raw.indices.any { (mask == null || mask[it]) && raw[it].isFinite() }) {
                            "Depth inference returned no finite foreground values"
                        }
                        val normalized = normalize(raw, mask)
                        val smoothed = smooth(normalized, mask, width, height)
                        val depth = if (mask == null) smoothed else CharacterDepthPixels.extendEdges(smoothed, mask, width, height)
                        val result = DepthMapResult(width, height, depth, SystemClock.elapsedRealtime() - start, false, MODEL_LABEL)
                        if (!closed) {
                            memory[key] = CachedDepth(signature, result)
                            writes.trySend(key to result)
                            result
                        } else null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Depth inference failed; retaining flat geometry")
                        null
                    } finally {
                        if (closed) releaseLocked()
                    }
                }
            }
        }

    private fun createSession(cpuOnly: Boolean = false): OrtSession {
        val model = File(app.filesDir, "models/depth_model.onnx")
        if (model.length() != MODEL_BYTES) {
            model.parentFile?.mkdirs()
            // A closing estimator can overlap the next game session.
            val tmp = File.createTempFile("depth_model_", ".tmp", model.parentFile)
            try {
                app.assets.open("models/depth_model.onnx").use { input -> tmp.outputStream().use { input.copyTo(it) } }
                check(tmp.length() == MODEL_BYTES) { "Incomplete ONNX model" }
                android.system.Os.rename(tmp.absolutePath, model.absolutePath)
            } finally {
                tmp.delete()
            }
        }
        val env = OrtEnvironment.getEnvironment()
        val candidates = if (cpuOnly) listOf("CPU") else listOf("XNNPACK", "NNAPI", "CPU")
        var lastError: Exception? = null
        for (candidate in candidates) {
            try {
                OrtSession.SessionOptions().use { options ->
                    // Keep the render/JNI polling threads responsive during inference.
                    // XNNPACK owns its own pool; do not spin a second ORT worker pool.
                    options.setIntraOpNumThreads(if (candidate == "XNNPACK") 1 else 2)
                    options.setInterOpNumThreads(1)
                    options.addConfigEntry("session.intra_op.allow_spinning", "0")
                    options.addConfigEntry("session.inter_op.allow_spinning", "0")
                    options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    when (candidate) {
                        "XNNPACK" -> options.addXnnpack(mapOf("intra_op_num_threads" to "2"))
                        "NNAPI" -> options.addNnapi()
                    }
                    val created = env.createSession(model.absolutePath, options)
                    provider = candidate
                    return created
                }
            } catch (e: Exception) {
                lastError = e
                Log.w(TAG, "Depth provider initialization failed")
            }
        }
        throw lastError ?: IllegalStateException("No ONNX execution provider")
    }

    private fun normalize(raw: FloatArray, mask: BooleanArray?): FloatArray {
        val sorted = FloatArray(raw.size)
        var count = 0
        for (i in raw.indices) if ((mask == null || mask[i]) && raw[i].isFinite()) sorted[count++] = raw[i]
        java.util.Arrays.sort(sorted, 0, count)
        if (count == 0) return FloatArray(raw.size)
        val lo = sorted[floor((count - 1) * .02).toInt()]
        val hi = sorted[ceil((count - 1) * .98).toInt()]
        val span = (hi - lo).coerceAtLeast(1e-6f)
        return FloatArray(raw.size) {
            if ((mask != null && !mask[it]) || !raw[it].isFinite()) 0f
            else ((raw[it] - lo) / span).coerceIn(0f, 1f)
        }
    }

    private fun smooth(input: FloatArray, mask: BooleanArray?, w: Int, h: Int): FloatArray {
        var source = input
        fun foreground(i: Int) = mask == null || mask[i]
        // Mask-aware 3-tap Gaussian; do not leak relief into transparent pixels.
        repeat(2) {
            for (horizontal in listOf(true, false)) {
                val next = FloatArray(source.size)
                for (y in 0 until h) for (x in 0 until w) {
                    val i = y * w + x
                    if (!foreground(i)) continue
                    var sum = source[i] * 2f
                    var weight = 2f
                    for (direction in -1..1 step 2) {
                        val nx = if (horizontal) (x + direction).coerceIn(0, w - 1) else x
                        val ny = if (horizontal) y else (y + direction).coerceIn(0, h - 1)
                        val j = ny * w + nx
                        if (foreground(j)) { sum += source[j]; weight += 1f }
                    }
                    next[i] = sum / weight
                }
                source = next
            }
        }
        // Limit very sharp neighboring gradients, symmetrically in both scan directions.
        val maxGradient = if (mask == null) .12f else .09f
        fun clampPair(i: Int, j: Int) {
            if (foreground(i) && foreground(j)) source[i] = source[i].coerceIn(source[j] - maxGradient, source[j] + maxGradient)
        }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            if (x > 0) clampPair(i, i - 1)
            if (y > 0) clampPair(i, i - w)
        }
        for (y in h - 1 downTo 0) for (x in w - 1 downTo 0) {
            val i = y * w + x
            if (x < w - 1) clampPair(i, i + 1)
            if (y < h - 1) clampPair(i, i + w)
        }
        return source
    }

    private fun cacheFile(key: Long) = File(cacheDir, java.lang.Long.toUnsignedString(key, 16) + ".bin")

    private fun readCache(key: Long): DepthMapResult? = runCatching {
        val file = cacheFile(key)
        if (!file.isFile) return null
        check(file.length() == 20L + 4L * 308 * 182)
        val buffer = ByteBuffer.wrap(file.readBytes())
        check(buffer.int == CACHE_MAGIC && buffer.long == key)
        val w = buffer.int; val h = buffer.int
        check((w == 308 && h == 182) || (w == 182 && h == 308))
        val depth = FloatArray(w * h)
        buffer.asFloatBuffer().get(depth)
        check(depth.all { it.isFinite() && it in 0f..1f })
        file.setLastModified(System.currentTimeMillis())
        DepthMapResult(w, h, depth, 0, true, MODEL_LABEL)
    }.getOrNull()

    private fun writeCache(key: Long, result: DepthMapResult) {
        runCatching {
            cacheDir.mkdirs()
            val file = cacheFile(key)
            val bytes = ByteBuffer.allocate(20 + result.depth.size * 4)
            bytes.putInt(CACHE_MAGIC).putLong(key).putInt(result.width).putInt(result.height)
            bytes.asFloatBuffer().put(result.depth)
            val tmp = File.createTempFile(file.name, ".tmp", cacheDir)
            try {
                tmp.writeBytes(bytes.array())
                android.system.Os.rename(tmp.absolutePath, file.absolutePath)
            } finally {
                tmp.delete()
            }
            // Keep disk cache bounded, while retaining more entries than the memory LRU.
            val files = cacheDir.listFiles()?.filter { it.extension == "bin" }.orEmpty()
            if (files.size > 96) {
                files.map { it to it.lastModified() }.sortedByDescending { it.second }
                    .drop(96).forEach { it.first.delete() }
            }
        }.onFailure { Log.w(TAG, "Depth cache write failed") }
    }

    override fun close() {
        closed = true
        writes.close()
        // Do not stall the scene thread waiting for a native inference to finish.
        if (lock.tryLock()) {
            try { releaseLocked() } finally { lock.unlock() }
        } else {
            // Cover the race between the worker's final closed check and unlocking.
            Thread({ lock.withLock { releaseLocked() } }, "DepthEstimatorClose").start()
        }
    }

    private fun releaseLocked() {
        session?.close()
        session = null
        memory.clear()
    }

    companion object {
        fun sampleLumaSignature(bitmap: Bitmap): ByteArray {
            val sample = Bitmap.createScaledBitmap(bitmap, 16, 9, true)
            return try {
                val pixels = IntArray(144)
                sample.getPixels(pixels, 0, 16, 0, 0, 16, 9)
                ByteArray(432) { i -> (pixels[i / 3] ushr (16 - (i % 3) * 8)).toByte() }
            } finally { if (sample !== bitmap) sample.recycle() }
        }

        fun isSimilarBackground(a: ByteArray?, b: ByteArray): Boolean {
            if (a == null || a.size != b.size || b.isEmpty()) return false
            // Same mean / 90th-percentile criteria without allocating and sorting
            // hundreds of boxed integers every dirty BG frame.
            var sum = 0
            var small = 0
            for (i in b.indices) {
                val diff = kotlin.math.abs((a[i].toInt() and 255) - (b[i].toInt() and 255))
                sum += diff
                if (diff < 12) small++
            }
            return sum * 2 < b.size * 9 && small > (b.size * 9 - 1) / 10
        }

        private const val TAG = "OnDeviceDepth"
        private const val MODEL_LABEL = "Depth Anything V2 Small INT8"
        private const val MODEL_BYTES = 27258801L
        private const val CACHE_MAGIC = 0x44415632

        private fun scaledCharacterBitmap(bitmap: Bitmap): Bitmap = Bitmap.createScaledBitmap(
            bitmap, if (bitmap.width < bitmap.height) 182 else 308,
            if (bitmap.width < bitmap.height) 308 else 182, true,
        )

        /**
         * Snapshot the complete character canvas at the actual model input size.
         * The caller owns the returned bitmap and can release it independently
         * of the native frame buffers. Fully transparent layers need no model.
         */
        internal fun sampleCharacter(bitmap: Bitmap): CharacterDepthInput? {
            val scaled = scaledCharacterBitmap(bitmap)
            val owned = if (scaled === bitmap) checkNotNull(scaled.copy(Bitmap.Config.ARGB_8888, false)) else scaled
            var transferred = false
            try {
                val pixels = IntArray(owned.width * owned.height)
                owned.getPixels(pixels, 0, owned.width, 0, 0, owned.width, owned.height)
                if (!CharacterDepthPixels.hasForeground(pixels)) return null
                val input = CharacterDepthInput(owned, CharacterDepthPixels.fingerprint(owned.width, owned.height, pixels))
                transferred = true
                return input
            } finally {
                if (!transferred) owned.recycle()
            }
        }

        fun fingerprint(bitmap: Bitmap, isCharacterSprite: Boolean, precomputedSignature: ByteArray? = null): Long {
            if (isCharacterSprite) {
                val scaled = scaledCharacterBitmap(bitmap)
                return try {
                    val pixels = IntArray(scaled.width * scaled.height)
                    scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
                    CharacterDepthPixels.fingerprint(scaled.width, scaled.height, pixels)
                } finally {
                    if (scaled !== bitmap) scaled.recycle()
                }
            }
            var hash = -3750763034362895579L
            fun mixByte(b: Int) {
                hash = (hash xor (b and 255).toLong()) * 1099511628211L
            }
            fun mix(value: Int) {
                for (shift in 0..24 step 8) mixByte(value ushr shift)
            }
            mix(0); mix(CACHE_MAGIC); mix(2)
            // Quantized 16x9 perceptual signature (16-level rounded buckets) so returning to
            // a previously computed background hits RAM/disk cache even with minor noise.
            val sig = precomputedSignature ?: sampleLumaSignature(bitmap)
            for (b in sig) {
                val q = (((b.toInt() and 255) + 8).coerceAtMost(255)) ushr 4
                mixByte(q)
            }
            return hash
        }
    }
}

/** Standalone, immutable model-sized RGBA snapshot. */
internal data class CharacterDepthInput(val bitmap: Bitmap, val fingerprint: Long) : AutoCloseable {
    override fun close() { bitmap.recycle() }
}
