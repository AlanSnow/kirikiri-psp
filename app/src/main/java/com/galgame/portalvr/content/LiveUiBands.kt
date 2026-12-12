package com.galgame.portalvr.content

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import kotlin.math.roundToInt

/**
 * A published strip is never mutated or recycled. HWUI can hold it after
 * the writable JNI bitmap has been reused. One extra texel on either
 * side preserves bilinear sampling at shared boundaries.
 */
internal class LiveUiBands private constructor(private val bands: Array<Bitmap>) {
    companion object {
        private const val COUNT = 8
        const val ALL = (1 shl COUNT) - 1
        private const val WIDTH = PortalGeometry.UI_WIDTH_PX
        private const val HEIGHT = PortalGeometry.UI_HEIGHT_PX
        private const val STEP = HEIGHT / COUNT

        fun snapshot(source: Bitmap, previous: LiveUiBands?, changed: Int): LiveUiBands {
            require(source.width == WIDTH && source.height == HEIGHT)
            val mask = (changed and ALL).takeIf { it != 0 } ?: ALL
            return LiveUiBands(Array(COUNT) { i ->
                if (previous != null && mask and (1 shl i) == 0) previous.bands[i]
                else {
                    val start = (i * STEP - 1).coerceAtLeast(0)
                    val end = ((i + 1) * STEP + 1).coerceAtMost(HEIGHT)
                    Bitmap.createBitmap(source, 0, start, WIDTH, end - start).also { it.prepareToDraw() }
                }
            })
        }
    }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val destinations = Array(COUNT) { i ->
        val top = (i * STEP - 1).coerceAtLeast(0)
        RectF(0f, top.toFloat(), WIDTH.toFloat(), (top + bands[i].height).toFloat())
    }

    fun draw(scope: DrawScope) = with(scope) {
        drawIntoCanvas { drawTo(it.nativeCanvas, size.width.roundToInt(), size.height.roundToInt()) }
    }

    internal fun drawTo(canvas: Canvas, width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val sx = width.toFloat() / WIDTH
        val sy = height.toFloat() / HEIGHT
        for (i in bands.indices) {
            val mark = canvas.save()
            try {
                // Snap adjacent clips to the same physical pixel. All strips
                // use the same full-image transform, even at fractional scale.
                val top = (i * STEP * sy).roundToInt()
                val bottom = ((i + 1) * STEP * sy).roundToInt()
                if (!canvas.clipRect(0, top, width, bottom)) continue
                canvas.scale(sx, sy)
                canvas.drawBitmap(bands[i], null, destinations[i], paint)
            } finally {
                canvas.restoreToCount(mark)
            }
        }
    }
}
