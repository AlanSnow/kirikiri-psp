package com.galgame.portalvr

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.galgame.portalvr.content.DepthLevel
import com.galgame.portalvr.content.LayerProfile
import com.galgame.portalvr.content.LayerProfileStore
import com.galgame.portalvr.content.OriginalLayerTransform
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LayerProfileStoreTest {
    @Test fun changesBelongToTheSelectedLibraryRecord() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = LayerProfileStore(context)
        val first = UUID.randomUUID().toString()
        val second = UUID.randomUUID().toString()
        val custom = LayerProfile.DEFAULT.customized(bgZCm = -65f, uiZCm = 4f,
            bgModelEnabled = false, charModelEnabled = true, charReliefCm = 3f)
            .withOriginalTransform("ルート/人物 | 昼;夜", OriginalLayerTransform(1.4f, -.25f))
        val preset = LayerProfile.fromPreset(DepthLevel.L4)
            .withOriginalTransform("背景,夜景", OriginalLayerTransform(.75f, .2f))
        try {
            assertTrue(store.save(first, custom))
            assertEquals(LayerProfile.DEFAULT, store.load(second))
            assertTrue(store.save(second, preset))
            val reopened = LayerProfileStore(context)
            assertEquals(custom, reopened.load(first))
            assertEquals(preset, reopened.load(second))
            assertTrue(reopened.clear(first))
            assertEquals(LayerProfile.DEFAULT, reopened.load(first))
            assertEquals(preset, reopened.load(second))
        } finally {
            store.clear(first)
            store.clear(second)
        }
    }
}
