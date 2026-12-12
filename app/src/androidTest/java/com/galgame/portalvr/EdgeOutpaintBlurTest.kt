package com.galgame.portalvr

import android.graphics.Bitmap
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.galgame.portalvr.content.EdgeOutpaintBlur
import com.galgame.portalvr.content.LegacyEdgeOutpaintBlur
import com.galgame.portalvr.content.PortalGeometry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

@RunWith(AndroidJUnit4::class)
class EdgeOutpaintBlurTest {
    @Test fun entireCoreIsUnchangedIncludingCornersAndEdgesAreFilled() {
        val g = PortalGeometry
        val source = Bitmap.createBitmap(g.CORE_WIDTH_PX, g.CORE_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val target = Bitmap.createBitmap(g.OUTER_WIDTH_PX, g.OUTER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        // Nonuniform artwork and single-pixel checkerboard details reveal any filtering/cropping.
        val original = IntArray(source.width * source.height) { i ->
            val x = i % source.width
            val y = i / source.width
            0xff000000.toInt() or (((x * 17) and 255) shl 16) or (((y * 31) and 255) shl 8) or
                if ((x + y) % 2 == 0) 255 else 0
        }
        source.setPixels(original, 0, source.width, 0, 0, source.width, source.height)
        try {
            EdgeOutpaintBlur().use { filter ->
                filter.render(source, target)
                val restored = IntArray(original.size)
                target.getPixels(restored, 0, source.width, g.PAD_X_PX, g.PAD_Y_PX, source.width, source.height)
                assertTrue("Every core pixel must remain exact", original.contentEquals(restored))
                for ((x, y) in listOf(0 to 0, 0 to target.height - 1, target.width - 1 to 0, target.width - 1 to target.height - 1)) {
                    val pixel = target.getPixel(x, y)
                    assertEquals("Mirror padding must be opaque", 255, pixel ushr 24)
                    assertTrue("Padding should blur the checkerboard", (pixel and 255) in 1..254)
                }
                val timings = LongArray(20) {
                    val start = SystemClock.elapsedRealtimeNanos()
                    filter.render(source, target)
                    SystemClock.elapsedRealtimeNanos() - start
                }.sorted()
                Log.i("EdgeOutpaintBlurTest", "20 warmed samples: medianMs=${timings[timings.size / 2] / 1e6}, maxMs=${timings.last() / 1e6}")
            }
        } finally {
            source.recycle()
            target.recycle()
        }
    }

    @Test fun matchesFullFrameBlurByteForByteAndBenchmarksBothPaths() {
        val g = PortalGeometry
        val source = Bitmap.createBitmap(g.CORE_WIDTH_PX, g.CORE_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val expected = Bitmap.createBitmap(g.OUTER_WIDTH_PX, g.OUTER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val actual = Bitmap.createBitmap(g.OUTER_WIDTH_PX, g.OUTER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val sourcePixels = IntArray(source.width * source.height)
        val expectedBytes = ByteBuffer.allocate(expected.byteCount)
        val actualBytes = ByteBuffer.allocate(actual.byteCount)
        val alphas = intArrayOf(0, 1, 2, 17, 63, 127, 193, 254, 255)
        try {
            LegacyEdgeOutpaintBlur().use { legacy ->
                EdgeOutpaintBlur().use { optimized ->
                    // Alternate patterns and alpha to exercise reused bitmap/array contents,
                    // including low alpha where premultiplication rounding matters.
                    repeat(4) { frame ->
                        val translucent = frame == 1 || frame == 2
                        for (i in sourcePixels.indices) {
                            val x = i % source.width
                            val y = i / source.width
                            val alpha = if (translucent) alphas[(x * 7 + y * 5 + frame) % alphas.size] else 255
                            sourcePixels[i] = (alpha shl 24) or
                                (((x * 17 + y * 13 + frame * 61) and 255) shl 16) or
                                (((x * 3 + y * 31 + frame * 97) and 255) shl 8) or
                                ((x * 127 + y * 128 + frame * 37) and 255)
                        }
                        source.setHasAlpha(true)
                        source.setPixels(sourcePixels, 0, source.width, 0, 0, source.width, source.height)
                        if (frame == 3) source.setHasAlpha(false)
                        legacy.render(source, expected)
                        optimized.render(source, actual)

                        // Compare raw premultiplied ARGB bytes (not getPixels' converted colors)
                        // across the entire padded image, including core, seams and corners.
                        expectedBytes.clear(); actualBytes.clear()
                        expected.copyPixelsToBuffer(expectedBytes)
                        actual.copyPixelsToBuffer(actualBytes)
                        val expectedArray = expectedBytes.array()
                        val actualArray = actualBytes.array()
                        if (!expectedArray.contentEquals(actualArray)) {
                            val mismatch = expectedArray.indices.first { expectedArray[it] != actualArray[it] }
                            fail("Frame $frame, translucent=$translucent: pixel " +
                                "(${(mismatch % expected.rowBytes) / 4}, ${mismatch / expected.rowBytes}) " +
                                "differs at byte ${mismatch % 4}")
                        }
                    }

                    // Measure render only, after warmup, alternating the order to reduce bias.
                    // Timings are diagnostic rather than brittle assertions on device/emulator load.
                    repeat(5) { legacy.render(source, expected); optimized.render(source, actual) }
                    val legacyTimes = LongArray(20)
                    val optimizedTimes = LongArray(20)
                    fun measure(render: () -> Unit): Long {
                        val start = SystemClock.elapsedRealtimeNanos()
                        render()
                        return SystemClock.elapsedRealtimeNanos() - start
                    }
                    repeat(legacyTimes.size) { i ->
                        if (i % 2 == 0) {
                            legacyTimes[i] = measure { legacy.render(source, expected) }
                            optimizedTimes[i] = measure { optimized.render(source, actual) }
                        } else {
                            optimizedTimes[i] = measure { optimized.render(source, actual) }
                            legacyTimes[i] = measure { legacy.render(source, expected) }
                        }
                    }
                    legacyTimes.sort(); optimizedTimes.sort()
                    val legacyMedian = legacyTimes[legacyTimes.size / 2] / 1e6
                    val optimizedMedian = optimizedTimes[optimizedTimes.size / 2] / 1e6
                    Log.i("EdgeOutpaintBlurTest", "20 warmed original-resolution samples: " +
                        "legacy medianMs=$legacyMedian maxMs=${legacyTimes.last() / 1e6}, " +
                        "border-only medianMs=$optimizedMedian maxMs=${optimizedTimes.last() / 1e6}, " +
                        "medianSpeedup=${legacyMedian / optimizedMedian}x")
                }
            }
        } finally {
            source.recycle()
            expected.recycle()
            actual.recycle()
        }
    }
}
