package com.galgame.portalvr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import com.galgame.portalvr.content.LiveUiBands
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveUiSnapshotTest {
    @Test fun retainsTransparentPixelsAndPreviousPublicationAfterNativeBufferReuse() {
        val source = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val output = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        try {
            val alpha = Color.argb(128, 255, 255, 255)
            source.setPixel(720, 1079, alpha)
            val first = LiveUiBands.snapshot(source, null, LiveUiBands.ALL)
            source.setPixel(720, 134, Color.RED)
            source.setPixel(720, 135, Color.GREEN)
            val second = LiveUiBands.snapshot(source, first, 3)
            source.eraseColor(Color.BLACK)
            first.drawTo(canvas, 1920, 1080)
            assertEquals(Color.TRANSPARENT, output.getPixel(720, 134))
            assertEquals(Color.TRANSPARENT, output.getPixel(719, 1079))
            assertEquals(alpha, output.getPixel(720, 1079))
            output.eraseColor(Color.TRANSPARENT)
            second.drawTo(canvas, 1920, 1080)
            assertEquals(Color.RED, output.getPixel(720, 134))
            assertEquals(Color.GREEN, output.getPixel(720, 135))
            assertEquals(alpha, output.getPixel(720, 1079))
        } finally {
            source.recycle()
            output.recycle()
        }
    }

    @Test fun fractionalScalingHasNoGapsOrDoubleBlends() {
        val source = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val output = Bitmap.createBitmap(933, 527, Bitmap.Config.ARGB_8888)
        try {
            val alpha = Color.argb(128, 255, 255, 255)
            source.eraseColor(alpha)
            LiveUiBands.snapshot(source, null, 0).drawTo(Canvas(output), output.width, output.height)
            for (y in 0 until output.height) assertEquals("row $y", alpha, output.getPixel(50, y))
        } finally {
            source.recycle()
            output.recycle()
        }
    }
}
