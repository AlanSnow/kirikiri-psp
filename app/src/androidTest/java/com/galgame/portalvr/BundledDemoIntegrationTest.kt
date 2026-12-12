package com.galgame.portalvr

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.galgame.portalvr.content.LiveSceneGate
import com.galgame.portalvr.content.PortalGeometry
import com.galgame.portalvr.krkr.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class BundledDemoIntegrationTest {
    @Test fun privateDemoWorksAcrossLibraryReloadsAndStartsSpatialEngine() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(base.cacheDir.toPath(), "demo-library-").toFile()
        val isolated = object : ContextWrapper(base) {
            override fun getFilesDir() = root
            override fun getApplicationContext(): Context = this
        }
        try {
            val store = KrkrLibraryStore(isolated)
            val demo = store.prepareDemo()
            assertEquals("KRKR XR DEMO", demo.title)
            assertTrue(store.isDemo(demo))
            assertEquals(demo, store.prepareDemo())
            store.rename(demo.id, "Example")
            store.markPlayed(demo.id)
            val reopened = KrkrLibraryStore(isolated)
            val entry = checkNotNull(reopened.findEntry(demo.id))
            assertEquals("Example", entry.title)
            val dir = File(entry.path)
            val archive = ClassicStartup.candidates(dir).single()
            assertEquals(File(dir, "data.xp3"), archive)
            assertTrue(reopened.prepareDemo().lastPlayedAt > 0)
            assertEquals(1, reopened.refresh(false).size)
            assertTrue(archive.delete())
            assertFalse(reopened.refresh(false).single().available)
            assertEquals(demo.id, reopened.prepareDemo().id)
            reopened.remove(demo.id)
            assertTrue(reopened.refresh(false).isEmpty())
            assertTrue(archive.isFile)
            assertEquals(entry.path, reopened.prepareDemo().path)
            assertFalse(File(dir, "default.ttf").exists())

            PlayerSessionLock.acquire(base.filesDir).use {
                val bg = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
                val fg = Bitmap.createBitmap(PortalGeometry.OUTER_WIDTH_PX, PortalGeometry.OUTER_HEIGHT_PX,
                    Bitmap.Config.ARGB_8888)
                val ui = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
                val meta = IntArray(4)
                fun uiAt(x: Int, y: Int) = Color.alpha(ui.getPixel(x * 6 / 5, y * 6 / 5)) > 180
                fun fgAt(x: Int, y: Int) = Color.alpha(fg.getPixel(x * 4 / 5 + PortalGeometry.PAD_X_PX,
                    y * 4 / 5 + PortalGeometry.PAD_Y_PX)) > 180
                fun waitFor(label: String, ready: () -> Boolean) {
                    val deadline = SystemClock.elapsedRealtime() + 6000
                    do {
                        assertTrue("$label: engine stopped", KrkrNativeBridge.isRunningSafe())
                        KrkrNativeBridge.pollLayersSafe(bg, fg, ui, meta)
                        if (meta[2] == 1600 && meta[3] == 900 &&
                            meta[1] and LiveSceneGate.HOLD_FLAGS == 0 && ready()) return
                        SystemClock.sleep(32)
                    } while (SystemClock.elapsedRealtime() < deadline)
                    fail("$label timeout: ${meta.toList()}")
                }
                fun start() {
                    ui.eraseColor(0)
                    fg.eraseColor(0)
                    assertTrue("start KRKR XR DEMO", KrkrNativeBridge.startSafe(entry.path, 1600, 900, 16_666_667L))
                    waitFor("menu") { uiAt(260, 425) && !fgAt(650, 310) }
                }
                fun click(x: Int, y: Int) = KrkrNativeBridge.injectClickSafe(x / 1600f, y / 900f)
                fun castVisible() = fgAt(650, 310) && fgAt(1200, 385)
                fun choice() = castVisible() && uiAt(580, 455) && uiAt(580, 549) && !uiAt(845, 265)
                val save = File(dir, "savedata/krkr-xr-1.ksd")
                try {
                    start()
                    click(290, 420)
                    waitFor("both characters and text") {
                        castVisible() && uiAt(242, 755) && !uiAt(550, 464) &&
                            meta[1] and LiveSceneGate.SEPARATED_BACKGROUND != 0
                    }
                    click(770, 300)
                    waitFor("branches") { choice() }
                    click(1020, 840)
                    waitFor("save slots") { uiAt(800, 265) }
                    click(703, 350)
                    waitFor("write slot") { save.isFile && save.length() > 0 }
                    KrkrNativeBridge.stopSafe()
                    start()
                    click(290, 510)
                    waitFor("load slots") { uiAt(800, 265) }
                    click(703, 350)
                    waitFor("restore branch after restart") { choice() }
                    click(800, 552)
                    waitFor("parallax") { castVisible() && !uiAt(580, 549) }
                    repeat(3) {
                        val before = ui.copy(Bitmap.Config.ARGB_8888, false)
                        try {
                            click(800, 720)
                            waitFor("next line $it") { !ui.sameAs(before) }
                        } finally { before.recycle() }
                    }
                    waitFor("high-five option") { uiAt(580, 435) && uiAt(580, 580) }
                    click(760, 430)
                    waitFor("CG") { !castVisible() && !uiAt(580, 435) && uiAt(242, 755) }
                    click(740, 220)
                    waitFor("end choices") { uiAt(535, 585) }
                    click(535, 585)
                    waitFor("title again") { uiAt(260, 425) && !uiAt(242, 755) }
                } finally {
                    KrkrNativeBridge.stopSafe()
                    bg.recycle()
                    fg.recycle()
                    ui.recycle()
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
