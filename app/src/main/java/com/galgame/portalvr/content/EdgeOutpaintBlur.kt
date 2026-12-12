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
 * Ambient padding for a 1280 x 720 BG. Only the padding can contain blurred pixels;
 * the core is copied last with SRC and no filtering. CHAR/UI must never pass through this.
 *
 * Reuse one instance per frame producer, and call [render] on its background thread.
 * Scratch memory is low-resolution and persists across dirty BG frames.
 */
internal class EdgeOutpaintBlur : AutoCloseable {
    private val w = PortalGeometry.OUTER_WIDTH_PX
    private val h = PortalGeometry.OUTER_HEIGHT_PX
    private val px = PortalGeometry.PAD_X_PX
    private val py = PortalGeometry.PAD_Y_PX
    private val cw = PortalGeometry.CORE_WIDTH_PX
    private val ch = PortalGeometry.CORE_HEIGHT_PX
    private val dst = Rect(0, 0, w, h)
    private val core = Rect(px, py, px + cw, py + ch)
    private val outer = BlurLevel(w / 8, h / 8, core, 8)
    private val mid = BlurLevel(w / 4, h / 4, core, 4)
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
        outer.flush()
        drawLowResolution(mid, 1f / 4f, radius = 1, passes = 2)
        // Feather the medium blur into the wide blur over the first 20px of padding.
        mid.feather(midAlpha)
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

    private class BlurLevel(val width: Int, val height: Int, core: Rect, scale: Int) {
        val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        private val pixels = IntArray(width * height)
        private val scratch = IntArray(pixels.size)
        // The upsampled bitmap is clipped to the padding. Round its core inward and keep
        // one extra low-res texel at each edge for bilinear sampling. The remaining
        // interior cannot contribute to any visible pixel, even at the core corners.
        private val hidden = Rect(
            (core.left + scale - 1) / scale + 1,
            (core.top + scale - 1) / scale + 1,
            core.right / scale - 1,
            core.bottom / scale - 1
        )

        fun blur(radius: Int, passes: Int) {
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
            repeat(passes) { pass ->
                // Work backwards from the final visible ring: each remaining box pass
                // needs radius more texels on its axis. Shrink the omitted rectangle
                // accordingly so every sample required by the next pass is available.
                val remaining = (passes - pass - 1) * radius
                boxPass(pixels, scratch, width, height, 1, width, radius,
                    hidden.left + remaining, hidden.right - remaining,
                    hidden.top + remaining + radius, hidden.bottom - remaining - radius)
                boxPass(scratch, pixels, height, width, width, 1, radius,
                    hidden.top + remaining, hidden.bottom - remaining,
                    hidden.left + remaining, hidden.right - remaining)
            }
        }

        fun flush() { bitmap.setPixels(pixels, 0, width, 0, 0, width, height) }

        fun feather(alphas: IntArray) {
            for (y in 0 until height) {
                val start = y * width
                if (y < hidden.top || y >= hidden.bottom || hidden.left >= hidden.right) {
                    featherSpan(alphas, start, start + width)
                } else {
                    featherSpan(alphas, start, start + hidden.left)
                    featherSpan(alphas, start + hidden.right, start + width)
                }
            }
        }

        private fun featherSpan(alphas: IntArray, from: Int, to: Int) {
            for (i in from until to) {
                val color = pixels[i]
                val alpha = ((color ushr 24) * alphas[i] + 127) / 255
                pixels[i] = (color and 0x00ffffff) or (alpha shl 24)
            }
        }

        // Sliding separable box blur, O(n) per pass, with clamped edges.
        // The same code works for columns by swapping dimensions/strides and the skip
        // rectangle's axes. Reinitialize the running sums for each disjoint span.
        private fun boxPass(input: IntArray, output: IntArray, length: Int, lines: Int,
            step: Int, lineStep: Int, radius: Int, skipFrom: Int, skipTo: Int,
            skipLineFrom: Int, skipLineTo: Int) {
            for (line in 0 until lines) {
                val start = line * lineStep
                if (line < skipLineFrom || line >= skipLineTo || skipFrom >= skipTo) {
                    boxSpan(input, output, start, length, step, radius, 0, length)
                } else {
                    boxSpan(input, output, start, length, step, radius, 0, skipFrom)
                    boxSpan(input, output, start, length, step, radius, skipTo, length)
                }
            }
        }

        private fun boxSpan(input: IntArray, output: IntArray, start: Int, length: Int,
            step: Int, radius: Int, from: Int, to: Int) {
            val count = radius * 2 + 1
            var a = 0; var r = 0; var g = 0; var b = 0
            for (k in -radius..radius) {
                val c = input[start + (from + k).coerceIn(0, length - 1) * step]
                a += c ushr 24; r += c ushr 16 and 255; g += c ushr 8 and 255; b += c and 255
            }
            for (i in from until to) {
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
