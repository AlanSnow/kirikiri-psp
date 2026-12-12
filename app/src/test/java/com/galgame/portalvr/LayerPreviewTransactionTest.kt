package com.galgame.portalvr

import com.galgame.portalvr.content.DepthLevel
import com.galgame.portalvr.content.LayerCapabilities
import com.galgame.portalvr.content.LayerKind
import com.galgame.portalvr.content.LayerPreviewResult
import com.galgame.portalvr.content.LayerProfile
import com.galgame.portalvr.content.previewLayerProfile
import com.galgame.portalvr.content.setLayerModel
import com.galgame.portalvr.content.stepLayerDepth
import com.galgame.portalvr.content.stepLayerRelief
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Test

class LayerPreviewTransactionTest {
    @Test fun failedPreviewRepairsPartiallyMutatedSceneAndRejectsDraft() {
        val previous = LayerProfile.DEFAULT
        val requested = LayerProfile.fromPreset(DepthLevel.L4)
        val failure = IllegalStateException("resource already released")
        val calls = mutableListOf<LayerProfile>()
        var background = previous.bgZCm
        var character = previous.charZCm
        var accepted = previous

        val result = previewLayerProfile(accepted, requested) { candidate, restoring ->
            calls += candidate
            background = candidate.bgZCm // The first SDK setter already succeeded.
            if (!restoring) throw failure
            character = candidate.charZCm
        }
        if (result == LayerPreviewResult.Applied) accepted = requested
        assertEquals(listOf(requested, previous), calls)
        assertSame(failure, (result as LayerPreviewResult.Restored).error)
        assertEquals(previous.bgZCm, background, 0f)
        assertEquals(previous.charZCm, character, 0f)
        assertEquals(previous, accepted)
    }

    @Test fun destroyedSceneIsDistinguishedFromSuccessfulRollback() {
        val previous = LayerProfile.DEFAULT
        val requested = previous.customized(uiZCm = 7f)
        val requestError = IllegalStateException("input entity destroyed")
        val restoreError = IllegalStateException("root entity destroyed")
        val result = previewLayerProfile(previous, requested) { _, restoring ->
            throw if (!restoring) requestError else restoreError
        } as LayerPreviewResult.Unrecoverable
        assertSame(requestError, result.error)
        assertSame(restoreError, result.restoreError)
    }

    @Test fun cancellationDoesNotReapplyResourcesDuringTeardown() {
        val previous = LayerProfile.DEFAULT
        val requested = previous.customized(bgZCm = -60f)
        var calls = 0
        try {
            previewLayerProfile(previous, requested) { _, _ -> calls++; throw CancellationException("disposed") }
            fail("Cancellation must propagate")
        } catch (_: CancellationException) {
            assertEquals(1, calls)
        }
    }

    @Test fun repeatedStepsAndBothModelSwitchesKeepOnlyTheAcceptedProfile() {
        var accepted = LayerProfile.DEFAULT
        var rendered = accepted
        val capabilities = LayerCapabilities.DEMO
        for (layer in LayerKind.entries) {
            for (delta in List(25) { -5f } + List(50) { 5f }) {
                val candidate = stepLayerDepth(accepted, capabilities, layer, delta)
                val result = previewLayerProfile(accepted, candidate) { profile, _ -> rendered = profile }
                assertEquals(LayerPreviewResult.Applied, result)
                accepted = candidate
                assertEquals(accepted, rendered)
                assertEquals(accepted.normalized(), accepted)
            }
        }
        for (layer in listOf(LayerKind.BACKGROUND, LayerKind.CHARACTER)) {
            for (enabled in listOf(true, false, true)) {
                val candidate = setLayerModel(accepted, capabilities, layer, enabled)
                assertEquals(LayerPreviewResult.Applied, previewLayerProfile(accepted, candidate) { profile, _ -> rendered = profile })
                accepted = candidate
                val strength = stepLayerRelief(accepted, capabilities, 5f, layer)
                assertEquals(LayerPreviewResult.Applied, previewLayerProfile(accepted, strength) { profile, _ -> rendered = profile })
                accepted = strength
            }
        }
        assertEquals(accepted, rendered)
    }

    @Test fun evenPreflightFailureForIdenticalProfileForcesActualRestore() {
        val previous = LayerProfile.DEFAULT
        val calls = mutableListOf<Boolean>()
        val result = previewLayerProfile(previous, previous) { _, restoring ->
            calls += restoring
            throw IllegalStateException("bound material invalid")
        }
        assertEquals(listOf(false, true), calls)
        assertTrue(result is LayerPreviewResult.Unrecoverable)
    }
}
