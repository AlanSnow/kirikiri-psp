package com.galgame.portalvr

import com.galgame.portalvr.content.DepthLevel
import com.galgame.portalvr.content.LayerCapabilities
import com.galgame.portalvr.content.LayerMode
import com.galgame.portalvr.content.LayerProfile
import com.galgame.portalvr.content.LayerProfileCodec
import com.galgame.portalvr.content.OriginalLayerTransform
import com.galgame.portalvr.content.PortalGeometry
import com.galgame.portalvr.content.ResolvedLayerProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LayerProfileTest {
    private val separated = LayerCapabilities(LayerMode.SEPARATED, reliefAvailable = true)
    private val waiting = LayerCapabilities(LayerMode.SEPARATED, reliefAvailable = false)
    private val bothModels = LayerCapabilities(LayerMode.SEPARATED, reliefAvailable = true, charReliefAvailable = true)

    @Test fun presetsKeepTheirIdentityAndWorldUnits() {
        assertEquals(DepthLevel.L2, LayerProfile.DEFAULT.preset)
        for (level in DepthLevel.entries) {
            val profile = LayerProfile.fromPreset(level)
            val result = profile.resolve(separated)
            assertEquals(level, profile.preset)
            assertEquals(profile, profile.normalized())
            assertEquals(level.bgZ, result.bgZ, EPS)
            assertEquals(level.bgRelief, result.bgRelief, EPS)
            if (level != DepthLevel.L0) assertEquals(level.charZ, result.charZ, EPS)
            assertEquals(level.allowCrossing, result.allowCrossing)
            assertEquals(level != DepthLevel.L0, profile.wantsRelief)
            assertEquals(level != DepthLevel.L0, profile.bgModelEnabled)
            assertFalse(profile.charModelEnabled)
            assertFalse(profile.wantsCharRelief)
            val ready = profile.resolve(bothModels)
            assertEquals(0f, ready.charReliefCm, EPS)
            assertSafeGeometry(ready)
            assertSafeGeometry(result)
        }
        val custom = LayerProfile.DEFAULT.customized(uiZCm = 6f)
        assertNull(custom.preset)
        assertEquals(6f, custom.uiZCm, EPS)
    }

    @Test fun extremeValuesAreFiniteBoundedAndDoNotInvertLayers() {
        val random = Random(42)
        repeat(1000) {
            fun cm() = random.nextFloat() * 400f - 200f
            val profile = LayerProfile(cm(), cm(), cm(), cm(), flatBgZCm = cm(),
                bgModelEnabled = random.nextBoolean(), charModelEnabled = random.nextBoolean(), charReliefCm = cm()).normalized()
            assertEquals(profile, profile.normalized())
            assertTrue(profile.bgZCm in LayerProfile.BG_Z_RANGE)
            assertTrue(profile.bgReliefCm in LayerProfile.BG_RELIEF_RANGE)
            assertTrue(profile.charZCm in LayerProfile.CHAR_Z_RANGE)
            assertTrue(profile.charReliefCm in LayerProfile.CHAR_RELIEF_RANGE)
            assertTrue(profile.uiZCm in LayerProfile.UI_Z_RANGE)
            assertTrue(profile.flatBgZCm!! in LayerProfile.FLAT_BG_Z_RANGE)
            for (capability in listOf(bothModels, separated, waiting, LayerCapabilities.FLAT, LayerCapabilities.PENDING)) {
                assertSafeGeometry(profile.resolve(capability))
            }
        }
        val invalid = LayerProfile(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NaN, flatBgZCm = Float.NaN)
        assertEquals(LayerProfile.DEFAULT.copy(preset = null), invalid.normalized())
        assertSafeGeometry(invalid.resolve(separated))
    }

    @Test fun characterReliefDoesNotInvadeUiOrInputAndCrossingUsesNearestVertex() {
        val profile = LayerProfile.DEFAULT.customized(charModelEnabled = true,
            charZCm = -2f, uiZCm = 6f, charReliefCm = 20f)
        assertEquals(6.8f, profile.charReliefCm, EPS)
        assertEquals(6f, profile.uiZCm, EPS)
        val result = profile.resolve(bothModels)
        assertEquals(.068f, result.charRelief, EPS)
        assertTrue(result.allowCrossing)
        assertFalse(profile.resolve(separated).allowCrossing)
        assertSafeGeometry(result)
        assertSafeGeometry(profile.customized(uiZCm = 15f).resolve(bothModels))
        val forwardLimit = profile.customized(uiZCm = 15f, charReliefCm = 20f).resolve(bothModels)
        assertEquals(8f, forwardLimit.charZCm + forwardLimit.charReliefCm, EPS)
    }

    @Test fun modelChecksAndReadinessAreIndependentAndTurningOffKeepsStrength() {
        val both = LayerProfile.DEFAULT.customized(charModelEnabled = true)
        assertTrue(both.wantsRelief)
        assertTrue(both.wantsCharRelief)
        val foregroundOnly = both.customized(bgModelEnabled = false)
        assertFalse(foregroundOnly.wantsRelief)
        assertTrue(foregroundOnly.wantsCharRelief)
        assertEquals(both.bgReliefCm, foregroundOnly.bgReliefCm, EPS)
        assertEquals(0f, foregroundOnly.resolve(bothModels).bgReliefCm, EPS)
        assertEquals(both.charReliefCm, foregroundOnly.resolve(bothModels).charReliefCm, EPS)
        val characterReady = LayerCapabilities(LayerMode.SEPARATED, charReliefAvailable = true)
        assertEquals(0f, both.resolve(characterReady).bgReliefCm, EPS)
        assertEquals(both.charReliefCm, both.resolve(characterReady).charReliefCm, EPS)
        assertEquals(both.bgReliefCm, both.resolve(separated).bgReliefCm, EPS)
        assertEquals(0f, both.resolve(separated).charReliefCm, EPS)
        val disabled = foregroundOnly.customized(charModelEnabled = false)
        assertEquals(both.charReliefCm, disabled.charReliefCm, EPS)
        assertEquals(0f, disabled.resolve(bothModels).charReliefCm, EPS)
        assertEquals(foregroundOnly, disabled.customized(charModelEnabled = true))
        val flat = both.customized(flatBgZCm = -2f)
        assertEquals(0f, flat.resolve(LayerCapabilities(LayerMode.FLAT, true, true)).charReliefCm, EPS)
        assertEquals(both.resolve(bothModels), flat.resolve(bothModels))
    }

    @Test fun requestedReliefDoesNotPushForegroundOrCrossThePortal() {
        val profile = LayerProfile.DEFAULT.customized(bgZCm = -18f, charZCm = -10f, bgReliefCm = 60f)
        assertEquals(-10f, profile.charZCm, EPS)
        assertEquals(6.8f, profile.bgReliefCm, EPS)
        val nearest = profile.bgZCm + profile.bgReliefCm
        assertEquals(profile.charZCm - LayerProfile.LAYER_GAP_CM, nearest, EPS)
        val popOut = LayerProfile.DEFAULT.customized(charZCm = 8f, uiZCm = .8f).resolve(separated)
        assertTrue(popOut.allowCrossing)
        assertEquals(9.2f, popOut.uiZCm, EPS)
        assertSafeGeometry(popOut)
    }

    @Test fun flatCompositionDoesNotClaimUnsupportedLayersOrDestroySavedTuning() {
        val original = LayerProfile.fromPreset(DepthLevel.L4)
        val flat = original.resolve(LayerCapabilities.FLAT)
        assertEquals(-5.5f, flat.bgZCm, EPS)
        assertEquals(0f, flat.bgReliefCm, EPS)
        assertEquals(.8f, flat.uiZCm, EPS)
        assertFalse(flat.allowCrossing)
        assertTrue(LayerCapabilities.FLAT.canEditBackgroundDepth)
        assertFalse(LayerCapabilities.FLAT.canEditRelief)
        assertFalse(LayerCapabilities.FLAT.canEditCharacter)
        assertFalse(LayerCapabilities.FLAT.canEditUi)
        assertFalse(LayerCapabilities.PENDING.canEditBackgroundDepth)
        val edited = original.customized(flatBgZCm = -2f)
        assertEquals(-2f, edited.resolve(LayerCapabilities.FLAT).bgZCm, EPS)
        assertEquals(original.resolve(separated), edited.resolve(separated))
        assertEquals(original.bgReliefCm, edited.bgReliefCm, EPS)
        assertEquals(original.charZCm, edited.charZCm, EPS)
        assertEquals(original.uiZCm, edited.uiZCm, EPS)
        assertNull(edited.preset)
        assertSafeGeometry(flat)
    }

    @Test fun separatedSceneWithoutAiMeshStillAcceptsStrengthAndKeepsPlanes() {
        val requested = LayerProfile.DEFAULT.customized(bgReliefCm = 15f, uiZCm = 6f)
        val unavailable = requested.resolve(waiting)
        val available = requested.resolve(separated)
        assertTrue(waiting.canEditRelief)
        assertTrue(waiting.canEditCharacter)
        assertTrue(waiting.canEditUi)
        assertFalse(waiting.reliefAvailable)
        assertEquals(0f, unavailable.bgReliefCm, EPS)
        assertEquals(15f, available.bgReliefCm, EPS)
        assertEquals(available.bgZ, unavailable.bgZ, EPS)
        assertEquals(available.charZ, unavailable.charZ, EPS)
        assertEquals(available.uiZ, unavailable.uiZ, EPS)
        assertEquals(available.inputZ, unavailable.inputZ, EPS)
        assertEquals(available.bgScale, unavailable.bgScale, EPS)
    }

    @Test fun inputPlaneTracksUiAndPreservesNominalProjection() {
        val distance = PortalGeometry.NOMINAL_VIEW_DISTANCE
        fun viewScale(z: Float, worldScale: Float) = worldScale * distance / (distance - z)
        for (profile in DepthLevel.entries.map(LayerProfile::fromPreset) + LayerProfile.DEFAULT.customized(uiZCm = 15f)) {
            val effective = profile.resolve(separated)
            val flat = profile.resolve(LayerCapabilities.FLAT)
            assertEquals(1f, viewScale(effective.charZ, effective.charScale), EPS)
            assertEquals(1f, viewScale(effective.uiZ, effective.uiScale), EPS)
            assertEquals(1f, viewScale(effective.inputZ, effective.inputScale), EPS)
            assertEquals(1f, viewScale(flat.bgZ, flat.bgScale), EPS)
            assertEquals(if (profile.wantsRelief) 1.18f else 1f, viewScale(effective.bgZ, effective.bgScale), EPS)
            assertEquals(effective.uiZ, effective.inputZ, EPS)
        }
    }

    @Test fun persistenceCodecRoundTripsPresetsAndCustomFlatOverride() {
        val profiles = DepthLevel.entries.map(LayerProfile::fromPreset) +
            listOf(
                LayerProfile.DEFAULT.customized(bgZCm = -73f, bgReliefCm = 24f, charZCm = 4f, uiZCm = 7f, flatBgZCm = -2f,
                    bgModelEnabled = false, charModelEnabled = true, charReliefCm = 1.5f),
                LayerProfile.DEFAULT.customized(bgModelEnabled = true, charModelEnabled = true, charReliefCm = 4f),
            )
        profiles.forEach { assertEquals(it, LayerProfileCodec.decode(LayerProfileCodec.encode(it))) }
        assertEquals(LayerProfile.DEFAULT, LayerProfileCodec.decode("1|L2|-44.0|28.0|-10.0|0.8"))
        val legacy = LayerProfileCodec.decode("2|custom|-73|24|-10|7|-2")
        assertEquals(-2f, legacy.flatBgZCm!!, EPS)
        assertTrue(legacy.bgModelEnabled)
        assertFalse(legacy.charModelEnabled)
        assertEquals(0f, legacy.resolve(bothModels).charReliefCm, EPS)
        val flatPreset = LayerProfile.fromPreset(DepthLevel.L0)
        val legacyFlat = "1|L0|${flatPreset.bgZCm}|${flatPreset.bgReliefCm}|${flatPreset.charZCm}|${flatPreset.uiZCm}"
        assertEquals(flatPreset, LayerProfileCodec.decode(legacyFlat))
        for (bad in listOf(null, "", "5|L2|-44|28|-10|.8|auto|true|false|8", "3|L2|-44|28|-10|.8|auto",
            "3|custom|-44|28|-10|.8|auto|true|xyz|8", "3|custom|-44|28|-10|.8|auto|true|true|Infinity",
            "2|L99|-44|28|-10|.8|auto", "2|custom|NaN|28|-10|.8|auto", "2|custom|-44|28|-10|.8|Infinity")) {
            assertEquals(LayerProfile.DEFAULT, LayerProfileCodec.decode(bad))
        }
    }

    @Test fun oldUntouchedPresetsUseFlatCharactersAndManualSettingsSurviveUpgrade() {
        assertEquals(LayerProfile.DEFAULT, LayerProfileCodec.decode("3|L2|-44|28|-10|0.8|auto|true|false|8"))
        assertEquals(LayerProfile.DEFAULT, LayerProfileCodec.decode("4|L2|-44|28|-10|0.8|auto|true|true|2"))
        assertEquals(LayerProfile.fromPreset(DepthLevel.L4),
            LayerProfileCodec.decode("3|L4|-96|60|2.5|3.7|auto|true|false|0"))
        for (version in listOf("3", "4")) for (enabled in listOf(false, true)) {
            val manual = LayerProfileCodec.decode("$version|custom|-44|28|-10|0.8|auto|true|$enabled|6")
            assertNull(manual.preset)
            assertEquals(enabled, manual.charModelEnabled)
            assertEquals(6f, manual.charReliefCm, EPS)
            assertEquals(manual, LayerProfileCodec.decode(LayerProfileCodec.encode(manual)))
        }
    }

    @Test fun nativeTransformsAreSparseBoundedAndDoNotInvalidateDepthPresets() {
        val base = LayerProfile.fromPreset(DepthLevel.L3)
        val first = base.withOriginalTransform("bg", OriginalLayerTransform(9f, -8f))
        assertEquals(DepthLevel.L3, first.preset)
        assertEquals(OriginalLayerTransform(2f, -1f), first.originalTransform("bg"))
        assertEquals(base, first.copy(originalTransforms = emptyMap()))
        val second = first.withOriginalTransform("actor", OriginalLayerTransform(-9f, 8f))
        assertEquals(OriginalLayerTransform(.5f, 1f), second.originalTransform("actor"))
        val reset = second.withOriginalTransform("bg", OriginalLayerTransform())
        assertEquals(mapOf("actor" to OriginalLayerTransform(.5f, 1f)), reset.originalTransforms)
        assertEquals(DepthLevel.L3, reset.preset)
        val invalid = second.copy(originalTransforms = mapOf(
            "bad-scale" to OriginalLayerTransform(Float.NaN, .5f),
            "bad-offset" to OriginalLayerTransform(1.25f, Float.POSITIVE_INFINITY),
            "no-op" to OriginalLayerTransform(Float.NEGATIVE_INFINITY, -0f),
        )).normalized()
        assertEquals(
            mapOf("bad-scale" to OriginalLayerTransform(1f, .5f), "bad-offset" to OriginalLayerTransform(1.25f, 0f)),
            invalid.originalTransforms,
        )
        assertSame(invalid.originalTransforms, invalid.normalized().originalTransforms)
        assertSame(invalid.originalTransforms.getValue("bad-scale"), invalid.originalTransform("bad-scale"))
        assertEquals(base.resolve(bothModels), invalid.resolve(bothModels))
    }

    @Test fun nativeTransformsSurviveGroupEditsAndExplicitPresetChanges() {
        val custom = LayerProfile.DEFAULT.customized(
            bgZCm = -65f, uiZCm = 6f, flatBgZCm = -2f, bgModelEnabled = false,
            charModelEnabled = true, charReliefCm = 4f,
        )
        val layered = custom.withOriginalTransform("actor", OriginalLayerTransform(1.2f, -.15f))
        assertEquals(custom, layered.copy(originalTransforms = emptyMap()))
        assertEquals(layered.originalTransforms, layered.customized(charReliefCm = 3f).originalTransforms)
        for (preset in DepthLevel.entries) {
            val switched = layered.withPreset(preset)
            assertSame(layered.originalTransforms, switched.originalTransforms)
            assertEquals(preset, switched.preset)
            assertEquals(LayerProfile.fromPreset(preset), switched.copy(originalTransforms = emptyMap()))
        }
    }

    @Test fun versionFiveRoundTripsComplexTreeIdsAndPresetsWithoutLosingOtherSettings() {
        val transforms = linkedMapOf(
            "根/背景|昼,夜;空格 + % = 🌸" to OriginalLayerTransform(1.35f, -.2f),
            "ルート/立ち絵[0]\n同名：人物" to OriginalLayerTransform(.5f, 1f),
            "ルート/立ち絵[1]" to OriginalLayerTransform(2f, -1f),
        )
        val preset = LayerProfile.fromPreset(DepthLevel.L4).copy(originalTransforms = transforms)
        val custom = LayerProfile.DEFAULT.customized(bgModelEnabled = false, charModelEnabled = true,
            charReliefCm = 3f, uiZCm = 4f, flatBgZCm = -2f).copy(originalTransforms = transforms)
        for (profile in listOf(preset, custom)) {
            val encoded = LayerProfileCodec.encode(profile)
            assertTrue(encoded.startsWith("5|"))
            assertEquals(profile, LayerProfileCodec.decode(encoded))
            assertEquals(profile, LayerProfileCodec.decode(encoded + ";bad-entry"))
        }
        for (legacy in listOf(
            "1|L2|-44|28|-10|.8",
            "2|custom|-44|28|-10|.8|-2",
            "3|custom|-44|28|-10|.8|auto|false|true|2",
            "4|L2|-44|28|-10|.8|auto|true|false|2",
        )) {
            assertTrue(LayerProfileCodec.decode(legacy).originalTransforms.isEmpty())
        }
    }

    private fun assertSafeGeometry(value: ResolvedLayerProfile) {
        assertTrue(value.bgZCm + value.bgReliefCm <= -LayerProfile.LAYER_GAP_CM + EPS)
        assertTrue(value.charZCm + EPS >= value.bgZCm + value.bgReliefCm + LayerProfile.LAYER_GAP_CM)
        assertTrue(value.uiZCm + EPS >= value.charZCm + value.charReliefCm + LayerProfile.LAYER_GAP_CM)
        assertTrue(value.charZCm + value.charReliefCm <= LayerProfile.CHAR_Z_RANGE.endInclusive + EPS)
        assertEquals(value.uiZCm, value.inputZCm, EPS)
        assertEquals(value.charZCm + value.charReliefCm > 0f, value.allowCrossing)
        assertTrue(listOf(value.bgScale, value.charScale, value.uiScale, value.inputScale).all { it.isFinite() && it > 0f })
    }

    private companion object { const val EPS = .0001f }
}
