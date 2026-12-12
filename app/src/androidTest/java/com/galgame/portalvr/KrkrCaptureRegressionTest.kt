package com.galgame.portalvr

import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.galgame.portalvr.content.PortalGeometry
import com.galgame.portalvr.krkr.KrkrNativeBridge
import com.galgame.portalvr.krkr.PlayerSessionLock
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Real software KRKR + JNI + Android Bitmap. Uses a private synthetic fixture
 * only; works without a headset, PICO scene, activity or any game/save data.
 * Identical test works with both before and after native libraries.
 */
@RunWith(AndroidJUnit4::class)
class KrkrCaptureRegressionTest {
    @Test fun rolePixelsDirtyMasksAndFixedUiBurst() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "krkr-capture-").toFile()
        val bg = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val fg = Bitmap.createBitmap(PortalGeometry.OUTER_WIDTH_PX, PortalGeometry.OUTER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val ui = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val bitmaps = listOf(bg, fg, ui)
        val meta = IntArray(6).apply { this[5] = KrkrNativeBridge.PERSISTENT_UI }

        fun poll(): Int {
            assertTrue("native engine must stay running", KrkrNativeBridge.isRunningSafe())
            KrkrNativeBridge.pollLayersSafe(bg, fg, ui, meta)
            assertEquals("incomplete bitmap copy", 0, meta[1] and 8)
            return meta[0]
        }
        fun stageFg(x: Int, y: Int) = fg.getPixel(x + PortalGeometry.PAD_X_PX, y + PortalGeometry.PAD_Y_PX)
        // KRKR alpha-on-alpha uses fixed-point RGB math; fully opaque sources
        // can round an RGB channel down by one. Alpha and restoration bytes
        // remain exact, and every phase is independently fingerprinted.
        fun near(actual: Int, expected: Int) = Color.alpha(actual) == Color.alpha(expected) &&
            kotlin.math.abs(Color.red(actual) - Color.red(expected)) <= 2 &&
            kotlin.math.abs(Color.green(actual) - Color.green(expected)) <= 2 &&
            kotlin.math.abs(Color.blue(actual) - Color.blue(expected)) <= 2
        fun bits(start: Int, count: Int): Int {
            var value = 0
            for (i in 0 until count) if (Color.red(ui.getPixel(start + i, 540)) > 128) value = value or (1 shl i)
            return value
        }
        fun digest(bitmap: Bitmap, excludeTime: Boolean = false): String {
            val bytes = ByteBuffer.allocate(bitmap.rowBytes * bitmap.height)
            bitmap.copyPixelsToBuffer(bytes)
            // Normalized burst hashes exclude only the 24 time-bit pixels,
            // not the glyph animation or the two sequence marker bits.
            if (excludeTime) {
                val offset = 540 * bitmap.rowBytes + 50 * 4
                bytes.array().fill(0, offset, offset + 24 * 4)
            }
            return MessageDigest.getInstance("SHA-256").digest(bytes.array()).joinToString("") {
                "%02x".format(it.toInt() and 255)
            }
        }
        fun hashes(excludeTime: Boolean = false) = bitmaps.map { digest(it, excludeTime && it === ui) }
        fun logPhase(label: String, dirty: Int, hashes: List<String>) {
            Log.i("KrkrCaptureQA", "$label dirty=$dirty sha256=$hashes")
        }
        fun await(label: String, expectedDirty: Int, key: Int? = null, timeoutMs: Long = 10000, sourceWidth: Int = 1280, sourceHeight: Int = 720, predicate: () -> Boolean): List<String> {
            if (key != null) KrkrNativeBridge.injectKeySafe(key)
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            var dirty = 0
            var bands = 0
            var found = false
            do {
                dirty = dirty or poll()
                bands = bands or meta[4]
                if (predicate()) {
                    found = true
                    break
                }
                SystemClock.sleep(12)
            } while (SystemClock.elapsedRealtime() < deadline)
            assertTrue("$label pixels bg=%08x ui=%08x edge=%08x core=%08x meta=%s ".format(bg.getPixel(101,101),ui.getPixel(61,511),stageFg(1291,111),stageFg(1220,111),meta.toList()) + "$label timeout: ${KrkrNativeBridge.getLayerDebugInfoSafe()}", found)
            // Drain any repeated same-content completion before the next phase.
            repeat(5) {
                SystemClock.sleep(25)
                dirty = dirty or poll()
                bands = bands or meta[4]
            }
            assertEquals("$label dirty roles", expectedDirty, dirty)
            when (label) {
                "base", "restart", "resize", "sizeRestore" -> assertEquals(255, bands)
                "uiOnly", "uiRestore" -> {
                    assertEquals("isolated dialogue edit should update one strip", 1, Integer.bitCount(bands))
                    assertTrue(bands and (1 shl (511 * 8 / 720)) != 0)
                }
            }
            if (dirty and 4 == 0) assertEquals(0, bands)
            assertEquals(sourceWidth, meta[2])
            assertEquals(sourceHeight, meta[3])
            val bytes = hashes(label.startsWith("burst"))
            logPhase(label, dirty, bytes)
            return bytes
        }
        fun unchanged(before: List<String>, after: List<String>, mask: Int) {
            for (role in 0..2) {
                if ((mask and (1 shl role)) == 0) assertEquals("unchanged role $role", before[role], after[role])
                else assertNotEquals("changed role $role", before[role], after[role])
            }
        }
        fun staticCheck(label: String, before: List<String>) {
            KrkrNativeBridge.injectKeySafe(90) // explicit full invalidation, no pixels changed
            repeat(15) {
                SystemClock.sleep(25)
                assertEquals("static invalidation must not dirty any role", 0, poll())
            }
            val bytes = hashes()
            assertEquals(before, bytes)
            logPhase(label, 0, bytes)
        }
        try {
            context.assets.open("DroidSansFallback.ttf").use { source ->
                File(dir, "default.ttf").outputStream().use { source.copyTo(it) }
            }
            instrumentation.context.assets.open("krkr_capture/startup.tjs").use { source ->
                File(dir, "startup.tjs").outputStream().use { source.copyTo(it) }
            }
            PlayerSessionLock.acquire(context.filesDir).use {
                var initial: List<String>? = null
                try {
                    assertTrue(KrkrNativeBridge.startSafe(dir.absolutePath, 1280, 720, 16_666_667L))
                    val base = await("base", 7) {
                        bg.getPixel(101, 101) == 0xff203040.toInt() &&
                            near(ui.getPixel(61, 511), Color.RED) && Color.alpha(stageFg(1291, 111)) in 127..128
                    }
                    initial = base
                    staticCheck("staticBase", base)
                    val text = await("uiOnly", 4, 65) { near(ui.getPixel(61, 511), Color.GREEN) }
                    unchanged(base, text, 4)
                    staticCheck("staticText", text)
                    assertEquals(base, await("uiRestore", 4, 66) { near(ui.getPixel(61, 511), Color.RED) })
                    val spill = await("overscanOnly", 2, 67) { near(stageFg(1291, 111), Color.BLUE) }
                    unchanged(base, spill, 2)
                    assertEquals(base, await("overscanRestore", 2, 68) { Color.alpha(stageFg(1291, 111)) in 127..128 })
                    val flat = await("painterFallback", 7, 69) {
                        near(bg.getPixel(61, 511), 0xff38a060.toInt()) &&
                            Color.alpha(ui.getPixel(61, 511)) == 0 && Color.alpha(stageFg(1291, 111)) == 0
                    }
                    unchanged(base, flat, 7)
                    assertEquals(base, await("painterRestore", 7, 69) {
                        near(ui.getPixel(61, 511), Color.RED) && Color.alpha(stageFg(1291, 111)) in 127..128
                    })
                    val renamed = await("dynamicName", 6, 70) {
                        Color.alpha(ui.getPixel(61, 511)) == 0 && near(stageFg(61, 511), Color.RED)
                    }
                    unchanged(base, renamed, 6)
                    assertTrue(KrkrNativeBridge.getOriginalLayersSafe().contains("charRenamed"))
                    assertEquals(base, await("nameRestore", 6, 71) { near(ui.getPixel(61, 511), Color.RED) })
                    val recolored = await("bgSameImageRect", 1, 72) { bg.getPixel(101, 101) == 0xff607080.toInt() }
                    unchanged(base, recolored, 1)
                    assertEquals(base, await("bgRestore", 1, 73) { bg.getPixel(101, 101) == 0xff203040.toInt() })
                    val moved = await("authoredMove", 2, 74) {
                        Color.alpha(stageFg(1180, 111)) > 0 && Color.alpha(stageFg(1291, 111)) == 0
                    }
                    unchanged(base, moved, 2)
                    assertEquals(base, await("moveRestore", 2, 75) { Color.alpha(stageFg(1291, 111)) in 127..128 })
                    val opacity = await("opacity", 4, 76) { Color.alpha(ui.getPixel(61, 511)) in 126..128 }
                    unchanged(base, opacity, 4)
                    assertEquals(base, await("opacityRestore", 4, 77) { near(ui.getPixel(61, 511), Color.RED) })

                    val replacement = await("identitySwap", 2, 79) { near(stageFg(1291, 111), Color.GREEN) }
                    unchanged(base, replacement, 2)
                    assertEquals(base, await("identityRestore", 2, 80) { Color.alpha(stageFg(1291, 111)) in 127..128 })
                    val resized = await("resize", 7, 81, sourceWidth = 960, sourceHeight = 540) {
                        meta[2] == 960 && meta[3] == 540 && Color.alpha(stageFg(1291, 111)) == 0
                    }
                    assertNotEquals(base[1], resized[1])
                    assertEquals(base, await("sizeRestore", 7, 82) { meta[2] == 1280 && meta[3] == 720 &&
                        Color.alpha(stageFg(1291, 111)) in 127..128 })

                    // Three deterministic real TJS UI bursts, 60 synchronous
                    // completions each. Server-side elapsed is encoded into an
                    // opaque UI pixel; excludes polling/snapshot JNI overhead.
                    // Same fixture and ABI support before/after APK comparison.
                    val elapsed = mutableListOf<Int>()
                    for (burst in 1..3) {
                        val after = await("burst$burst", 4, 78, 30000) {
                            bits(74, 2) == burst
                        }
                        assertEquals(base[0], after[0])
                        assertEquals(base[1], after[1])
                        elapsed += bits(50, 24)
                    }
                    Log.i("KrkrCaptureQA", "UI_BURST frames=60 engineMs=$elapsed medianMs=${elapsed.sorted()[1]}")
                } finally {
                    KrkrNativeBridge.stopSafe()
                }
                meta.fill(-1)
                assertFalse(KrkrNativeBridge.pollLayersSafe(bg, fg, ui, meta))
                assertArrayEquals(IntArray(5), meta.copyOf(5))
                meta[5] = KrkrNativeBridge.PERSISTENT_UI
                // A new manager/session must reproduce the same dimensions and
                // consume all bitmap roles, irrespective of old role evidence.
                try {
                    bitmaps.forEach { it.eraseColor(Color.TRANSPARENT) }
                    assertTrue(KrkrNativeBridge.startSafe(dir.absolutePath, 1280, 720, 16_666_667L))
                    val restarted = await("restart", 7) {
                        near(ui.getPixel(61, 511), Color.RED) && Color.alpha(stageFg(1291, 111)) in 127..128
                    }
                    assertEquals(initial, restarted)

                    // Reproduce the 720p -> 1080p live UI scaling. Compare the
                    // full and persistent paths byte for byte, including all
                    // unchanged pixels. Time only the poll that copied the UI.
                    val scaled = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
                    try {
                        val full = mutableListOf<Long>()
                        val partial = mutableListOf<Long>()
                        fun change(key: Int, persistent: Boolean) {
                            meta[5] = if (persistent) KrkrNativeBridge.PERSISTENT_UI else 0
                            KrkrNativeBridge.injectKeySafe(key)
                            val deadline = SystemClock.elapsedRealtime() + 5000
                            while (true) {
                                val start = SystemClock.elapsedRealtimeNanos()
                                KrkrNativeBridge.pollLayersSafe(bg, fg, scaled, meta)
                                val micros = (SystemClock.elapsedRealtimeNanos() - start) / 1000L
                                if (meta[0] and 4 != 0) {
                                    assertEquals(4, meta[0])
                                    assertEquals(1, Integer.bitCount(meta[4]))
                                    assertTrue(near(scaled.getPixel(92, 767), if (key == 65) Color.GREEN else Color.RED))
                                    (if (persistent) partial else full).add(micros)
                                    return
                                }
                                assertTrue("scaled UI timeout", SystemClock.elapsedRealtime() < deadline)
                                SystemClock.sleep(8)
                            }
                        }
                        change(65, false)
                        val green = digest(scaled)
                        change(66, false)
                        val red = digest(scaled)
                        assertNotEquals(green, red)
                        change(65, true)
                        assertEquals(green, digest(scaled))
                        change(66, true)
                        assertEquals(red, digest(scaled))
                        full.clear()
                        partial.clear()
                        repeat(12) { i ->
                            change(65, i % 2 == 0)
                            change(66, i % 2 != 0)
                        }
                        assertEquals(red, digest(scaled))
                        Log.i("KrkrCaptureQA", "UI_COPY_1080P fullUs=$full partialUs=$partial")
                    } finally {
                        scaled.recycle()
                    }
                } finally {
                    KrkrNativeBridge.stopSafe()
                }
            }
        } finally {
            bitmaps.forEach { it.recycle() }
            dir.deleteRecursively()
        }
    }
}
