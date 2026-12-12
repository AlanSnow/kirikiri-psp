package com.galgame.portalvr

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.galgame.portalvr.content.LayerProfile
import com.galgame.portalvr.content.LayerProfileStore
import com.galgame.portalvr.content.OriginalLayerTransform
import com.galgame.portalvr.content.PortalGeometry
import com.galgame.portalvr.content.applyOriginalLayerTransforms
import com.galgame.portalvr.content.originalLayerTree
import com.galgame.portalvr.krkr.KrkrNativeBridge
import com.galgame.portalvr.krkr.PlayerSessionLock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class OriginalLayerSessionTest {
    @Test fun editorChangesAndRestoresPixelsInAStaticKrkrScene() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "original-layer-").toFile()
        val store = LayerProfileStore(context)
        val gameId = dir.name
        val bg = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val fg = Bitmap.createBitmap(PortalGeometry.OUTER_WIDTH_PX, PortalGeometry.OUTER_HEIGHT_PX, Bitmap.Config.ARGB_8888)
        val ui = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val meta = IntArray(4)
        fun pixel(x: Int) = fg.getPixel(x + PortalGeometry.PAD_X_PX, 160 + PortalGeometry.PAD_Y_PX)
        fun red(x: Int) = Color.red(pixel(x)) > 220
        suspend fun awaitPixels(moved: Boolean) = withTimeout(8000) {
            // After a 1.5x scale and a quarter-stage shift, x=546 is inside
            // the enlarged left edge but outside the translated, unscaled rect.
            while (true) {
                KrkrNativeBridge.pollLayersSafe(bg, fg, ui, meta)
                if (red(280) == !moved && red(546) == moved && red(600) == moved &&
                    Color.green(pixel(900)) > 220) break
                delay(32)
            }
        }
        try {
            context.assets.open("DroidSansFallback.ttf").use { source ->
                File(dir, "default.ttf").outputStream().use { source.copyTo(it) }
            }
            File(dir, "startup.tjs").writeText("""
                class Probe extends Window {
                    var primary, base, character, sibling;
                    function Probe() {
                        super.Window();
                        innerWidth = 1280; innerHeight = 720;
                        primary = new Layer(this, null); primary.name = "primary";
                        primary.type = ltOpaque; primary.setSize(1280,720);
                        primary.imageWidth = 1280; primary.imageHeight = 720;
                        primary.fillRect(0,0,1280,720,0x101010); primary.visible = true;
                        base = new Layer(this, primary); base.name = "base"; base.type = ltOpaque;
                        base.hasImage = true; base.imageWidth = 1280; base.imageHeight = 720;
                        base.setSize(1280,720); base.face = dfOpaque;
                        base.fillRect(0,0,1280,720,0x101010); base.visible = true;
                        character = new Layer(this, primary); character.name = "charCenter";
                        character.type = ltAlpha; character.hasImage = true;
                        character.imageWidth = 80; character.imageHeight = 40;
                        character.setSize(80,40); character.setPos(240,140);
                        character.face = dfAlpha; character.fillRect(0,0,80,40,0xffff0000);
                        character.visible = true;
                        sibling = new Layer(this, primary); sibling.name = "charRight";
                        sibling.type = ltAlpha; sibling.hasImage = true;
                        sibling.imageWidth = 80; sibling.imageHeight = 40;
                        sibling.setSize(80,40); sibling.setPos(860,140);
                        sibling.face = dfAlpha; sibling.fillRect(0,0,80,40,0xff00ff00);
                        sibling.visible = true; visible = true; update();
                    }
                }
                var originalLayerProbe = new Probe();
            """.trimIndent())
            PlayerSessionLock.acquire(context.filesDir).use {
                try {
                    assertTrue(KrkrNativeBridge.startSafe(dir.absolutePath, 1280, 720, 16_666_667L))
                    runBlocking {
                        val tree = withTimeout(8000) {
                            originalLayerTree().first { rows -> rows.any { it.name == "charCenter" && it.editable } }
                        }
                        val id = tree.single { it.name == "charCenter" }.id
                        awaitPixels(moved = false)
                        val draft = LayerProfile.DEFAULT.withOriginalTransform(id, OriginalLayerTransform(1.5f, .25f))
                        applyOriginalLayerTransforms(draft.originalTransforms)
                        awaitPixels(moved = true)
                        val info = org.json.JSONObject(KrkrNativeBridge.getLayerDebugInfoSafe())
                        val reused = info.getInt("captureReusedMask")
                        assertTrue("stable BG should be reused: $info", reused and 1 != 0)
                        assertTrue("transformed CHAR must redraw: $info", reused and 2 == 0)
                        assertTrue(store.save(gameId, draft))
                        applyOriginalLayerTransforms(emptyMap())
                        awaitPixels(moved = false)
                    }
                } finally {
                    KrkrNativeBridge.stopSafe()
                }
                try {
                    assertTrue(KrkrNativeBridge.startSafe(dir.absolutePath, 1280, 720, 16_666_667L))
                    applyOriginalLayerTransforms(LayerProfileStore(context).load(gameId).originalTransforms)
                    runBlocking { awaitPixels(moved = true) }
                } finally {
                    KrkrNativeBridge.stopSafe()
                }
            }
        } finally {
            store.clear(gameId)
            listOf(bg, fg, ui).forEach { it.recycle() }
            dir.deleteRecursively()
        }
    }
}
