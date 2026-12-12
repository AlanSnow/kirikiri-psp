package com.galgame.portalvr

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.galgame.portalvr.content.PortalGeometry
import com.galgame.portalvr.krkr.KrkrMovieOverlay
import com.galgame.portalvr.krkr.KrkrNativeBridge
import com.galgame.portalvr.krkr.MoviePicture
import com.galgame.portalvr.krkr.PlayerSessionLock
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

/** Real TJS -> Android MediaCodec -> JNI -> ImageBitmap, using only synthetic inputs. */
@RunWith(AndroidJUnit4::class)
class KrkrMovieOverlayTest {
    @Test fun overlayFramesAdvancePauseResetAndLeaveGameLayersIntact() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "movie-overlay-").toFile()
        val bg = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val fg = Bitmap.createBitmap(PortalGeometry.OUTER_WIDTH_PX, PortalGeometry.OUTER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val ui = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val meta = IntArray(4)
        val observed = mutableListOf<String>()

        fun await(label: String, timeoutMs: Long = 8000, condition: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            do {
                assertTrue("$label: native engine exited", KrkrNativeBridge.isRunningSafe())
                if (condition()) return
                SystemClock.sleep(30)
            } while (SystemClock.elapsedRealtime() < deadline)
            fail("$label timed out; engine=${KrkrNativeBridge.getLayerDebugInfoSafe()}")
        }

        fun stageColor(x: Int, y: Int) =
            fg.getPixel(x + PortalGeometry.PAD_X_PX, y + PortalGeometry.PAD_Y_PX)

        // The engine's 8-bit alpha compositor can round a channel down even at opacity 255.
        fun matchesLayer(actual: Int, expected: Int): Boolean = Color.alpha(actual) == Color.alpha(expected) &&
            kotlin.math.abs(Color.red(actual) - Color.red(expected)) <= 2 &&
            kotlin.math.abs(Color.green(actual) - Color.green(expected)) <= 2 &&
            kotlin.math.abs(Color.blue(actual) - Color.blue(expected)) <= 2

        fun awaitStage(marker: Int) {
            await("game layers marker=${Integer.toHexString(marker)}") {
                KrkrNativeBridge.pollLayersSafe(bg, fg, ui, meta)
                matchesLayer(stageColor(280, 160), marker) &&
                    matchesLayer(stageColor(900, 160), Color.MAGENTA) &&
                    bg.getPixel(640, 400) == Color.rgb(16, 32, 48)
            }
        }

        // Check several pixels and alpha; tolerate lossy H.264/YUV conversion,
        // not channel permutation, black/transparent frames or wrong dimensions.
        fun matches(picture: MoviePicture?, color: Int): Boolean {
            if (picture == null) return false
            assertEquals(1280, picture.image.width)
            assertEquals(720, picture.image.height)
            val bitmap = picture.image.asAndroidBitmap()
            return listOf(160 to 120, 640 to 360, 1100 to 600).all { (x, y) ->
                val pixel = bitmap.getPixel(x, y)
                Color.alpha(pixel) == 255 &&
                    kotlin.math.abs(Color.red(pixel) - Color.red(color)) <= 24 &&
                    kotlin.math.abs(Color.green(pixel) - Color.green(color)) <= 24 &&
                    kotlin.math.abs(Color.blue(pixel) - Color.blue(color)) <= 24
            }
        }

        fun awaitColor(reader: KrkrMovieOverlay, expected: Int): MoviePicture {
            var picture: MoviePicture? = null
            await("movie color=${Integer.toHexString(expected)}") {
                picture = reader.poll()
                matches(picture, expected)
            }
            val frame = requireNotNull(picture)
            val pixel = frame.image.asAndroidBitmap().getPixel(640, 360)
            observed += Integer.toHexString(pixel)
            Log.i("KrkrMovieQA", "movie=${frame.image.width}x${frame.image.height} expected=${Integer.toHexString(expected)} observed=${Integer.toHexString(pixel)}")
            return frame
        }

        fun awaitFirstRed(reader: KrkrMovieOverlay) {
            var first: MoviePicture? = null
            await("first frame after open") {
                first = reader.poll()
                first != null
            }
            assertTrue("reopen exposed a stale or non-red first frame", matches(first, Color.RED))
        }

        fun remainsAbsent(reader: KrkrMovieOverlay, label: String) {
            await("$label: movie disappears") { reader.poll() == null }
            repeat(12) {
                assertNull("$label: movie must not reappear", reader.poll())
                SystemClock.sleep(30)
            }
        }

        fun key(code: Int, marker: Int) {
            KrkrNativeBridge.injectKeySafe(code)
            awaitStage(marker)
        }

        try {
            context.assets.open("DroidSansFallback.ttf").use { source ->
                File(dir, "default.ttf").outputStream().use { source.copyTo(it) }
            }
            instrumentation.context.assets.open("krkr_movie/rgb_720p.mp4").use { source ->
                File(dir, "op720p.mp4").outputStream().use { source.copyTo(it) }
            }
            File(dir, "startup.tjs").writeText(SCRIPT)
            PlayerSessionLock.acquire(context.filesDir).use {
                try {
                    assertTrue(KrkrNativeBridge.startSafe(dir.absolutePath, 1280, 720, 16_666_667L))
                    val reader = KrkrMovieOverlay()
                    awaitStage(Color.WHITE)
                    assertNull("no overlay before opening", reader.poll())

                    // The movie must advance even when the KRKR layers stay static.
                    key(65, Color.YELLOW) // A: open/play
                    val red = awaitColor(reader, Color.RED)
                    val green = awaitColor(reader, Color.GREEN)
                    assertNotSame("new RGB pixels need a new published picture", red, green)
                    assertTrue("publishing later frames must not overwrite an earlier ImageBitmap", matches(red, Color.RED))
                    awaitStage(Color.YELLOW)

                    key(80, Color.CYAN) // P: pause
                    // Let any already decoded frame drain before checking stability.
                    SystemClock.sleep(300)
                    val paused = requireNotNull(reader.poll())
                    assertTrue("pause should retain visible green picture", matches(paused, Color.GREEN))
                    repeat(12) {
                        SystemClock.sleep(75)
                        assertSame("paused picture advanced", paused, reader.poll())
                        assertTrue(matches(paused, Color.GREEN))
                    }

                    key(82, Color.WHITE) // R: resume
                    awaitColor(reader, Color.BLUE)
                    key(83, Color.YELLOW) // S: stop
                    remainsAbsent(reader, "stop")
                    awaitStage(Color.YELLOW)

                    key(67, Color.CYAN) // C: close
                    remainsAbsent(reader, "close")
                    key(65, Color.YELLOW) // reopen same storage using the cached decoder
                    awaitFirstRed(reader)
                    awaitColor(reader, Color.RED)
                    awaitColor(reader, Color.GREEN)
                    key(67, Color.CYAN) // close while playing
                    remainsAbsent(reader, "close while playing")

                    // A normal game interaction after video must still update
                    // the live layer buffers without stale video composited in them.
                    key(78, Color.WHITE) // N: change scene, no new video
                    remainsAbsent(reader, "subsequent scene")
                    awaitStage(Color.WHITE)

                    // Closing while playing differs from Stop: the cached decoder
                    // may still own the old green frame. Reopen must reset it too.
                    KrkrNativeBridge.injectKeySafe(65)
                    awaitFirstRed(reader)
                    awaitStage(Color.YELLOW)
                    awaitColor(reader, Color.RED)
                    KrkrNativeBridge.stopSafe()
                    assertNull("native session shutdown clears displayed movie", reader.poll())

                    // The same Kotlin reader and native engine survive a new session.
                    assertTrue(KrkrNativeBridge.startSafe(dir.absolutePath, 1280, 720, 16_666_667L))
                    awaitStage(Color.WHITE)
                    assertNull("new session begins without previous movie", reader.poll())
                    key(65, Color.YELLOW)
                    awaitColor(reader, Color.RED)
                } finally {
                    KrkrNativeBridge.stopSafe()
                }
            }
        } finally {
            instrumentation.addResults(Bundle().apply {
                putString("krkrMovieCenterPixels", observed.joinToString(","))
            })
            listOf(bg, fg, ui).forEach { it.recycle() }
            dir.deleteRecursively()
        }
    }

    companion object {
        private val SCRIPT = """
            class MovieProbe extends Window {
                var primary, base, marker, sibling, movie;
                function MovieProbe() {
                    super.Window();
                    innerWidth = 1280; innerHeight = 720;
                    primary = new Layer(this, null); primary.name = "primary";
                    primary.type = ltOpaque; primary.setSize(1280,720);
                    primary.imageWidth = 1280; primary.imageHeight = 720;
                    primary.fillRect(0,0,1280,720,0x102030); primary.visible = true;
                    base = new Layer(this, primary); base.name = "base"; base.type = ltOpaque;
                    base.hasImage = true; base.imageWidth = 1280; base.imageHeight = 720;
                    base.setSize(1280,720); base.face = dfOpaque;
                    base.fillRect(0,0,1280,720,0x102030); base.visible = true;
                    marker = new Layer(this, primary); marker.name = "charMarker";
                    marker.type = ltAlpha; marker.hasImage = true;
                    marker.imageWidth = 80; marker.imageHeight = 40;
                    marker.setSize(80,40); marker.setPos(240,140);
                    marker.face = dfAlpha; marker.fillRect(0,0,80,40,0xffffffff);
                    marker.visible = true;
                    sibling = new Layer(this, primary); sibling.name = "charRight";
                    sibling.type = ltAlpha; sibling.hasImage = true;
                    sibling.imageWidth = 80; sibling.imageHeight = 40;
                    sibling.setSize(80,40); sibling.setPos(860,140);
                    sibling.face = dfAlpha; sibling.fillRect(0,0,80,40,0xffff00ff);
                    sibling.visible = true; visible = true; update();
                    movie = new VideoOverlay(this); movie.mode = vomOverlay;
                    movie.setBounds(0,0,1280,720);
                }
                function mark(c) { marker.fillRect(0,0,80,40,c); update(); }
                function onKeyDown(key,shift) {
                    if(key==65) { movie.open("op720p.mp4"); movie.play(); mark(0xffffff00); }
                    if(key==80) { movie.pause(); mark(0xff00ffff); }
                    if(key==82) { movie.play(); mark(0xffffffff); }
                    if(key==83) { movie.stop(); mark(0xffffff00); }
                    if(key==67) { movie.close(); mark(0xff00ffff); }
                    if(key==78) { mark(0xffffffff); }
                }
            }
            var movieProbe = new MovieProbe();
        """.trimIndent()
    }
}
