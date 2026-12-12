package com.galgame.portalvr.krkr

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/** Only the visible SDL video overlay changes here; the underlying KRKR layers can be static. */
internal class KrkrMovieOverlay {
    private val dimensions = IntArray(3)
    private var revision = 0L
    private var displayed: MoviePicture? = null

    private external fun nativeFrameInfo(shown: Long, dimensions: IntArray): Long
    private external fun nativeCopyFrame(revision: Long, target: Bitmap): Boolean

    fun poll(): MoviePicture? {
        val next = nativeFrameInfo(revision, dimensions)
        if (next == revision) return displayed
        if (next == 0L) {
            displayed = null
        } else {
            val bitmap = Bitmap.createBitmap(dimensions[0], dimensions[1], Bitmap.Config.ARGB_8888)
            if (!nativeCopyFrame(next, bitmap)) {
                // The decoder advanced during allocation. Try the latest frame on the next tick.
                bitmap.recycle()
                return displayed
            }
            bitmap.prepareToDraw()
            displayed = MoviePicture(bitmap.asImageBitmap(), dimensions[2] != 0)
        }
        revision = next
        return displayed
    }
}

internal class MoviePicture(val image: ImageBitmap, private val stretch: Boolean) {
    fun draw(scope: DrawScope) = with(scope) {
        val scale = minOf(size.width / image.width, size.height / image.height)
        val width = (if (stretch) size.width else image.width * scale).roundToInt()
        val height = (if (stretch) size.height else image.height * scale).roundToInt()
        drawImage(image, dstSize = IntSize(width, height),
            dstOffset = IntOffset((size.width.roundToInt() - width) / 2, (size.height.roundToInt() - height) / 2))
    }
}
