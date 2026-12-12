package com.galgame.portalvr.content

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Shader
import kotlin.math.max

/**
 * Full-frame blur reference for pixel-exact regression against the optimized production filter.
 * Intentionally preserve the old render path here; do not optimize it in lockstep.
 *
 * Reuse one instance per frame producer, and call [render] on its background thread.
 * Scratch memory is low-resolution and persists across dirty BG frames.
 */
internal class LegacyEdgeOutpaintBlur : AutoCloseable {
    private val w = PortalGeometry.OUTER_WIDTH_PX
    private val h = PortalGeometry.OUTER_HEIGHT_PX
    private val px = PortalGeometry.PAD_X_PX
    private val py = PortalGeometry.PAD_Y_PX
    private val cw = PortalGeometry.CORE_WIDTH_PX
    private val ch = PortalGeometry.CORE_HEIGHT_PX
    private val outer = BlurLevel(w / 8, h / 8)
    private val mid = BlurLevel(w / 4, h / 4)
    private val dst = Rect(0, 0, w, h)
    private val core = Rect(px, py, px + cw, py + ch)
    private val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val shaderPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val copyPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    private val midAlpha = IntArray(mid.width * mid.height) { index ->
        val x = (index % mid.width + .5f) * 4f
        val y = (index / mid.width + .5f) * 4f
        val distance = max(max(px - x, x - (px + cw)), max(py - y, y - (py + ch)))
        ((1f - distance.coerceAtLeast(0f) / 20f).coerceIn(0f, 1f) * 255f).toInt()
    }

    fun render(source: Bitmap, target: Bitmap) {
        require(source.width == cw && source.height == ch)
        require(target.width == w && target.height == h && target.isMutable)

        // MIRROR samples across all four edges including corners, without stretching the core.
        val mirror = BitmapShader(source, Shader.TileMode.MIRROR, Shader.TileMode.MIRROR)
        fun drawLowResolution(level: BlurLevel, scale: Float, radius: Int, passes: Int) {
            mirror.setLocalMatrix(Matrix().apply {
                setScale(scale, scale)
                postTranslate(px * scale, py * scale)
            })
            shaderPaint.shader = mirror
            level.bitmap.eraseColor(0)
            level.canvas.drawRect(0f, 0f, level.width.toFloat(), level.height.toFloat(), shaderPaint)
            shaderPaint.shader = null
            level.blur(radius, passes)
        }
        drawLowResolution(outer, 1f / 8f, radius = 2, passes = 3)
        drawLowResolution(mid, 1f / 4f, radius = 1, passes = 2)
        // Feather the medium blur into the wide blur over the first 20px of padding.
        for (i in mid.pixels.indices) {
            val color = mid.pixels[i]
            val alpha = ((color ushr 24) * midAlpha[i] + 127) / 255
            mid.pixels[i] = (color and 0x00ffffff) or (alpha shl 24)
        }
        mid.flush()

        val canvas = Canvas(target)
        target.eraseColor(0)
        canvas.save()
        canvas.clipOutRect(core)
        canvas.drawBitmap(outer.bitmap, null, dst, filterPaint)
        canvas.drawBitmap(mid.bitmap, null, dst, filterPaint)
        canvas.restore()

        // The last two *outside* pixels transition from exact reflected artwork to mid blur.
        // This removes the seam without softening any text, line art or CG inside the core.
        mirror.setLocalMatrix(Matrix().apply { postTranslate(px.toFloat(), py.toFloat()) })
        fun softEdge(left: Float, top: Float, right: Float, bottom: Float, x0: Float, y0: Float, x1: Float, y1: Float) {
            val fade = LinearGradient(x0, y0, x1, y1, android.graphics.Color.WHITE,
                android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP)
            shaderPaint.shader = ComposeShader(mirror, fade, PorterDuff.Mode.DST_IN)
            canvas.drawRect(left, top, right, bottom, shaderPaint)
            shaderPaint.shader = null
        }
        val l = px.toFloat(); val t = py.toFloat()
        val r = (px + cw).toFloat(); val b = (py + ch).toFloat()
        softEdge(l - 2, t - 2, l, b + 2, l, t, l - 2, t)
        softEdge(r, t - 2, r + 2, b + 2, r, t, r + 2, t)
        softEdge(l, t - 2, r, t, l, t, l, t - 2)
        softEdge(l, b, r, b + 2, l, b, l, b + 2)

        // An exact, unfiltered copy, including all four corner pixels.
        canvas.drawBitmap(source, null, core, copyPaint)
    }

    override fun close() { outer.bitmap.recycle(); mid.bitmap.recycle() }

    private class BlurLevel(val width: Int, val height: Int) {
        val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val pixels = IntArray(width * height)
        private val scratch = IntArray(pixels.size)

        fun blur(radius: Int, passes: Int) {
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            repeat(passes) {
                boxPass(pixels, scratch, width, height, 1, width, radius)
                boxPass(scratch, pixels, height, width, width, 1, radius)
            }
            flush()
        }

        fun flush() { bitmap.setPixels(pixels, 0, width, 0, 0, width, height) }

        // Sliding separable box blur, O(n) per pass, with clamped edges.
        private fun boxPass(input: IntArray, output: IntArray, length: Int, lines: Int, step: Int, lineStep: Int, radius: Int) {
            val count = radius * 2 + 1
            for (line in 0 until lines) {
                val start = line * lineStep
                var a = 0; var r = 0; var g = 0; var b = 0
                for (k in -radius..radius) {
                    val c = input[start + k.coerceIn(0, length - 1) * step]
                    a += c ushr 24; r += c ushr 16 and 255; g += c ushr 8 and 255; b += c and 255
                }
                for (i in 0 until length) {
                    output[start + i * step] = (a / count shl 24) or (r / count shl 16) or
                        (g / count shl 8) or (b / count)
                    val remove = input[start + (i - radius).coerceAtLeast(0) * step]
                    val add = input[start + (i + radius + 1).coerceAtMost(length - 1) * step]
                    a += (add ushr 24) - (remove ushr 24)
                    r += (add ushr 16 and 255) - (remove ushr 16 and 255)
                    g += (add ushr 8 and 255) - (remove ushr 8 and 255)
                    b += (add and 255) - (remove and 255)
                }
            }
        }
    }
}
