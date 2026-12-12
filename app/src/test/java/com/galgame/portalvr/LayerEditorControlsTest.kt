package com.galgame.portalvr

import com.galgame.portalvr.content.DepthLevel
import com.galgame.portalvr.content.LayerCapabilities
import com.galgame.portalvr.content.LayerKind
import com.galgame.portalvr.content.LayerProfile
import com.galgame.portalvr.content.OriginalGameLayer
import com.galgame.portalvr.content.OriginalLayerTransform
import com.galgame.portalvr.content.filterOriginalLayers
import com.galgame.portalvr.content.formatLayerCm
import com.galgame.portalvr.content.resetOriginalLayer
import com.galgame.portalvr.content.selectOriginalLayer
import com.galgame.portalvr.content.stepOriginalLayerTransform
import com.galgame.portalvr.content.stepLayerDepth
import com.galgame.portalvr.content.stepLayerRelief
import com.galgame.portalvr.content.setLayerModel
import org.junit.Assert.*
import org.junit.Test

class LayerEditorControlsTest {
    @Test fun consecutiveCentimeterStepsChangeTheDraftAndClearPreset() {
        val start = LayerProfile.DEFAULT
        val next = stepLayerDepth(start, LayerCapabilities.DEMO, LayerKind.CHARACTER, 1f)
        assertEquals(start.charZCm + 1f, next.charZCm, .0001f)
        assertNull(next.preset)
        val again = stepLayerDepth(next, LayerCapabilities.DEMO, LayerKind.CHARACTER, 1f)
        assertEquals(start.charZCm + 2f, again.charZCm, .0001f)
    }

    @Test fun ineffectiveStepDoesNotClearPresetOrChangeProfile() {
        val start = LayerProfile.fromPreset(DepthLevel.L0)
        val next = stepLayerDepth(start, LayerCapabilities.DEMO, LayerKind.BACKGROUND, 5f)
        assertEquals(start, next)
        assertEquals(DepthLevel.L0, next.preset)
    }

    @Test fun shallowCompositeAdjustmentDoesNotEraseIndependentLayerGeometry() {
        val start = LayerProfile.DEFAULT
        val first = stepLayerDepth(start, LayerCapabilities.FLAT, LayerKind.BACKGROUND, 1f)
        assertEquals(-4.5f, first.resolve(LayerCapabilities.FLAT).bgZCm, .0001f)
        assertEquals(start.bgZCm, first.bgZCm, 0f)
        assertEquals(start.charZCm, first.charZCm, 0f)
        assertEquals(start.uiZCm, first.uiZCm, 0f)
        assertEquals(start.bgReliefCm, first.bgReliefCm, 0f)
        assertEquals(start.resolve(LayerCapabilities.DEMO), first.resolve(LayerCapabilities.DEMO))
        val limit = stepLayerDepth(first, LayerCapabilities.FLAT, LayerKind.BACKGROUND, 5f)
        assertEquals(-1.5f, limit.resolve(LayerCapabilities.FLAT).bgZCm, .0001f)
        assertEquals(limit, stepLayerDepth(limit, LayerCapabilities.FLAT, LayerKind.BACKGROUND, 1f))
    }

    @Test fun unavailableLayerControlsAreNoOps() {
        val start = LayerProfile.DEFAULT
        for (layer in LayerKind.entries) {
            assertEquals(start, stepLayerDepth(start, LayerCapabilities.PENDING, layer, 1f))
        }
        assertEquals(start, stepLayerDepth(start, LayerCapabilities.FLAT, LayerKind.UI, 1f))
        assertEquals(start, stepLayerDepth(start, LayerCapabilities.FLAT, LayerKind.CHARACTER, 1f))
        assertEquals(start, stepLayerRelief(start, LayerCapabilities.FLAT, 5f))
        assertEquals(start, stepLayerRelief(start, LayerCapabilities.PENDING, 5f))
    }

    @Test fun waitingForMeshDoesNotDisableRequestedReliefStep() {
        val start = LayerProfile.DEFAULT
        val after = stepLayerRelief(start, LayerCapabilities.DEMO, -5f)
        assertEquals(start.bgReliefCm - 5f, after.bgReliefCm, .0001f)
        assertEquals(0f, after.resolve(LayerCapabilities.DEMO).bgReliefCm, 0f)
        assertNull(after.preset)
    }

    @Test fun modelSwitchesAndStrengthStepsAreIndependentAndPrepareOffline() {
        val start = LayerProfile.DEFAULT
        val off = setLayerModel(start, LayerCapabilities.DEMO, LayerKind.CHARACTER, false)
        assertFalse(off.wantsCharRelief)
        val checked = setLayerModel(off, LayerCapabilities.DEMO, LayerKind.CHARACTER, true)
        assertTrue(checked.charModelEnabled)
        assertTrue(checked.bgModelEnabled)
        assertNull(checked.preset)
        val strength = stepLayerRelief(checked, LayerCapabilities.DEMO, -1f, LayerKind.CHARACTER)
        assertEquals(checked.charReliefCm - 1f, strength.charReliefCm, .0001f)
        assertEquals(checked.bgReliefCm, strength.bgReliefCm, 0f)
        val disabled = setLayerModel(strength, LayerCapabilities.DEMO, LayerKind.BACKGROUND, false)
        assertFalse(disabled.bgModelEnabled)
        assertTrue(disabled.charModelEnabled)
        assertEquals(start.bgReliefCm, disabled.bgReliefCm, 0f)
        assertEquals(disabled, setLayerModel(disabled, LayerCapabilities.FLAT, LayerKind.CHARACTER, false))
        assertEquals(disabled, stepLayerRelief(disabled, LayerCapabilities.FLAT, 1f, LayerKind.CHARACTER))
        assertEquals(disabled, setLayerModel(disabled, LayerCapabilities.DEMO, LayerKind.UI, true))
        assertEquals(disabled, stepLayerRelief(disabled, LayerCapabilities.DEMO, 1f, LayerKind.UI))
    }

    @Test fun coordinatesExposeFractionalCmAndDirection() {
        assertEquals("+0.8 cm", formatLayerCm(.8f))
        assertEquals("−44 cm", formatLayerCm(-44f))
        assertEquals("0 cm", formatLayerCm(0f))
        assertEquals("28 cm", formatLayerCm(28f, signed = false))
    }

    @Test fun originalControlsEditOnlyTheSelectedDimensionAndKeepGroupModelSettings() {
        val a = OriginalGameLayer("actor-1", "人物", 1, true)
        val b = OriginalGameLayer("actor-2", "人物", 1, true)
        val group = LayerProfile.DEFAULT.customized(bgModelEnabled = false,
            charModelEnabled = true, charReliefCm = 3f, flatBgZCm = -2f)
        val start = group.withOriginalTransform(a.id, OriginalLayerTransform(1.15f, .000005f))
            .withOriginalTransform(b.id, OriginalLayerTransform(.75f, .4f))
        val scaled = stepOriginalLayerTransform(start, a, scaleDelta = .05f)
        assertEquals(1.2f, scaled.originalTransform(a.id).scale, .0001f)
        assertEquals(start.originalTransform(a.id).offsetX, scaled.originalTransform(a.id).offsetX, 0f)
        assertEquals(start.originalTransform(b.id), scaled.originalTransform(b.id))
        assertEquals(group, scaled.copy(originalTransforms = emptyMap()))
        val translated = stepOriginalLayerTransform(scaled, a, offsetDelta = -.05f)
        assertEquals(scaled.originalTransform(a.id).scale, translated.originalTransform(a.id).scale, 0f)
        assertEquals(-.049995f, translated.originalTransform(a.id).offsetX, .000001f)
        val reset = resetOriginalLayer(translated, a)
        assertFalse(reset.originalTransforms.containsKey(a.id))
        assertEquals(mapOf(b.id to start.originalTransform(b.id)), reset.originalTransforms)
        assertEquals(group, reset.copy(originalTransforms = emptyMap()))
    }

    @Test fun originalControlsRespectBoundsAndReadOnlyNodesAndKeepPreset() {
        val layer = OriginalGameLayer("actor", "立ち絵", 2, true)
        val preset = LayerProfile.fromPreset(DepthLevel.L4)
        val maximum = stepOriginalLayerTransform(preset, layer, 5f, 5f)
        assertEquals(OriginalLayerTransform(2f, 1f), maximum.originalTransform(layer.id))
        assertEquals(DepthLevel.L4, maximum.preset)
        assertEquals(maximum, stepOriginalLayerTransform(maximum, layer, .05f, .05f))
        val minimum = stepOriginalLayerTransform(maximum, layer, -5f, -5f)
        assertEquals(OriginalLayerTransform(.5f, -1f), minimum.originalTransform(layer.id))
        assertEquals(minimum, stepOriginalLayerTransform(minimum, layer, -.05f, -.05f))
        assertEquals(minimum, stepOriginalLayerTransform(minimum, layer, Float.NaN))
        assertEquals(minimum, stepOriginalLayerTransform(minimum, layer.copy(editable = false), .05f))
        assertEquals(minimum, resetOriginalLayer(minimum, layer.copy(editable = false)))
        assertEquals(preset, resetOriginalLayer(minimum, layer))
        val away = stepOriginalLayerTransform(preset, layer, .05f, -.05f)
        assertEquals(preset, stepOriginalLayerTransform(away, layer, -.05f, .05f))
    }

    @Test fun originalListPreservesTreeOrderAndSelectionByIdDespiteDuplicateNamesOrMissingNodes() {
        val root = OriginalGameLayer("root", "ルート", 0, false)
        val first = OriginalGameLayer("root/actor[1]", "人物", 2, true)
        val second = OriginalGameLayer("root/actor[0]", "人物", 1, true)
        val list = listOf(root, first, second)
        val all = filterOriginalLayers(list, "")
        assertEquals(list, all.map { it.layer })
        assertEquals(listOf(1, 2, 3), all.map { it.ordinal })
        assertEquals(first, selectOriginalLayer(all, null)?.layer)
        assertEquals(root, selectOriginalLayer(all, root.id)?.layer)
        val matches = filterOriginalLayers(list, " 人物 ")
        assertEquals(listOf(first, second), matches.map { it.layer })
        assertEquals(listOf(2, 3), matches.map { it.ordinal })
        assertEquals(second, selectOriginalLayer(matches, second.id)?.layer)
        assertEquals(first, selectOriginalLayer(matches, root.id)?.layer)
        assertEquals(second, filterOriginalLayers(list, "#3").single().layer)
        assertEquals(first, filterOriginalLayers(list, "ACTOR[1]").single().layer)
        assertNull(selectOriginalLayer(filterOriginalLayers(list, "不存在"), first.id))
        assertEquals(second, selectOriginalLayer(filterOriginalLayers(listOf(second), ""), first.id)?.layer)
    }
}
