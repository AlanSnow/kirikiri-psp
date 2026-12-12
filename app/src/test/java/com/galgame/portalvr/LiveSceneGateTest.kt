package com.galgame.portalvr

import com.galgame.portalvr.content.LiveSceneGate
import com.galgame.portalvr.content.LiveSceneGate.Action
import com.galgame.portalvr.content.LiveSceneGate.Depth
import com.galgame.portalvr.depth.OnDeviceDepthEstimator
import org.junit.Assert.*
import org.junit.Test

class LiveSceneGateTest {
    private val a = ByteArray(432) { 20 }
    private val b = ByteArray(432) { 100 }
    private val c = ByteArray(432) { 200.toByte() }
    private val gate = LiveSceneGate(OnDeviceDepthEstimator::isSimilarBackground)

    private fun presentFlat(now: Long) {
        val action = gate.next(true, now)
        assertEquals(Action.COMMIT, action)
        assertTrue(gate.holdsBefore(action, false))
        gate.committed(false)
        assertFalse(gate.holding)
        assertNull(gate.requestId)
    }

    private fun presentA() {
        gate.observe(7, 2, 1920, 1080, a, 0)
        presentFlat(0)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 100))
        assertTrue(gate.resolve(checkNotNull(gate.requestId), true, 101))
        assertEquals(Action.COMMIT, gate.next(true, 101))
        gate.committed(true)
    }

    @Test fun newBackgroundPublishesBeforeInferenceAndAllowsFurtherUiCommits() {
        presentA()
        val displayed = gate.presentedGeneration
        gate.observe(3, 2, 1920, 1080, b, 200)
        assertEquals(3, gate.dirtyMask)
        presentFlat(200)
        assertNotEquals(displayed, gate.presentedGeneration)
        gate.observe(0, 2, 1920, 1080, b, 299)
        assertEquals(Action.HOLD, gate.next(true, 299))
        assertFalse(gate.holding)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 300))
        val request = checkNotNull(gate.requestId)
        gate.observe(4, 2, 1920, 1080, b, 305)
        assertEquals(4, gate.dirtyMask)
        assertEquals(Action.COMMIT, gate.next(true, 305))
        gate.committed(false)
        assertFalse(gate.holding)
        assertTrue(gate.resolve(request, true, 310))
        assertEquals(0, gate.dirtyMask)
        assertEquals(Action.COMMIT, gate.next(true, 310))
        gate.committed(true)
        assertEquals(Action.HOLD, gate.next(true, 320))
    }

    @Test fun switchingFromDepthBackgroundToCompositedCgCommitsFlatImmediately() {
        presentA()
        assertEquals(Depth.READY, gate.depth)
        gate.observe(7, 0, 1920, 1080, b, 200)
        assertFalse(gate.eligible)
        assertEquals(Action.COMMIT, gate.next(true, 200))
        assertNull(gate.requestId)
        gate.committed(false)
        assertEquals(Depth.UNREQUESTED, gate.depth)
        assertEquals(Action.HOLD, gate.next(true, 5000))
        assertNull(gate.requestId)
    }

    @Test fun wrapperTransitionPreservesDisplayedGenerationAndCoalescesUi() {
        presentA()
        val displayed = gate.presentedGeneration
        gate.observe(4, 5, 1920, 1080, a, 150)
        assertEquals(Action.HOLD, gate.next(true, 200))
        assertTrue(gate.holding)
        gate.observe(3, 2, 1920, 1080, a, 220)
        // Same BG after expression-only wrapper transition, so reuse its mesh.
        assertEquals(displayed, gate.generation)
        assertEquals(Action.COMMIT, gate.next(true, 220))
        assertEquals(7, gate.dirtyMask)
        gate.committed(true)
        assertEquals(displayed, gate.presentedGeneration)
    }

    @Test fun staleDepthCannotReplaceLatestGenerationOrFlatFallback() {
        presentA()
        gate.observe(3, 2, 1920, 1080, b, 200)
        presentFlat(200)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 300))
        val abandoned = checkNotNull(gate.requestId)
        gate.observe(7, 2, 1920, 1080, c, 320)
        presentFlat(320)
        assertFalse(gate.resolve(abandoned, true, 320))
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 420))
        val latest = checkNotNull(gate.requestId)
        assertEquals(Action.HOLD, gate.next(true, 3919))
        assertEquals(Depth.WAITING, gate.depth)
        assertEquals(Action.HOLD, gate.next(true, 3920))
        assertEquals(Depth.FLAT, gate.depth)
        assertFalse(gate.holding)
        assertFalse(gate.resolve(latest, true, 3921))
        gate.observe(2, 2, 1920, 1080, c, 4000)
        assertEquals(Action.COMMIT, gate.next(true, 4000))
        assertEquals(Depth.FLAT, gate.depth)
    }

    @Test fun failureAndNonEligibleNativeFramesNeverRequestLateMesh() {
        presentA()
        gate.observe(7, 2, 1920, 1080, b, 200)
        presentFlat(200)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 300))
        val failedRequest = checkNotNull(gate.requestId)
        assertTrue(gate.resolve(failedRequest, false, 310))
        assertEquals(Action.HOLD, gate.next(true, 310))
        assertFalse(gate.holding)
        assertEquals(Action.HOLD, gate.next(true, 320))
        val previous = gate.generation
        gate.observe(7, 0, 1920, 1080, b, 400)
        assertNotEquals(previous, gate.generation)
        assertFalse(gate.eligible)
        assertEquals(Action.COMMIT, gate.next(true, 400))
        assertFalse(gate.resolve(failedRequest, true, 400))
        gate.committed(false)
        assertEquals(Action.HOLD, gate.next(true, 405))
    }

    @Test fun noDepthModeCommitsImmediatelyAndExistingMeshIsReusableAcrossPresets() {
        presentA()
        assertEquals(Action.HOLD, gate.next(false, 200))
        assertEquals(Action.HOLD, gate.next(true, 201))
        gate.observe(7, 2, 1920, 1080, b, 300)
        assertEquals(Action.COMMIT, gate.next(false, 300))
        gate.committed(false)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 400))
        assertTrue(gate.resolve(checkNotNull(gate.requestId), true, 410))
        assertEquals(Action.COMMIT, gate.next(true, 410))
        gate.committed(true)
        assertEquals(Action.HOLD, gate.next(false, 500))
        assertEquals(Action.HOLD, gate.next(true, 501))
    }

    @Test fun firstIncompleteSnapshotCannotPublishAndMetadataOnlyCanUnlock() {
        gate.observe(4, 5, 1920, 1080, null, 0)
        assertEquals(Action.HOLD, gate.next(false, 0))
        gate.observe(1, 1, 1920, 1080, a, 10)
        assertEquals(Action.HOLD, gate.next(false, 10))
        gate.observe(2, 1, 1920, 1080, a, 20)
        assertEquals(Action.HOLD, gate.next(false, 20))
        gate.observe(0, 2, 1920, 1080, a, 30)
        assertEquals(Action.COMMIT, gate.next(false, 30))
        assertEquals(7, gate.dirtyMask)
    }

    @Test fun slightBackgroundNoiseReusesDepthButMateriallyChangedImageDoesNot() {
        presentA()
        val previous = gate.generation
        val near = ByteArray(432) { 22 }
        gate.observe(1, 2, 1920, 1080, near, 200)
        assertEquals(previous, gate.generation)
        assertEquals(Action.COMMIT, gate.next(true, 200))
        gate.committed(true)
        gate.observe(1, 2, 1920, 1080, c, 300)
        assertNotEquals(previous, gate.generation)
        presentFlat(300)
    }

    @Test fun flatCompositeAnimationDoesNotReconfigureSpatialGeometryEveryFrame() {
        gate.observe(7, 0, 1920, 1080, a, 0)
        assertEquals(Action.COMMIT, gate.next(true, 0))
        gate.committed(false)
        val generation = gate.generation
        gate.observe(1, 0, 1920, 1080, b, 100)
        assertEquals(generation, gate.generation)
        assertEquals(Action.COMMIT, gate.next(true, 100))
        gate.committed(false)
        gate.observe(7, 2, 1920, 1080, c, 200)
        assertNotEquals(generation, gate.generation)
        presentFlat(200)
    }

    @Test fun continuousAnimationStreamsImmediatelyAndRecoversDepthWithoutBlocking() {
        presentA()
        val start = 200L
        val deadline = start + LiveSceneGate.MAX_DEPTH_WAIT_MS
        // No identity stays stable for 100ms; native has already consumed every dirty bit.
        var now = start
        var i = 0
        var last = a
        while (now <= deadline + 7_000) {
            last = listOf(b, c, a)[i++ % 3]
            gate.observe(7, 2, 1920, 1080, last, now)
            presentFlat(now)
            now += 50
        }
        // Animation stops on the very identity that is already displayed flat.
        gate.observe(0, 2, 1920, 1080, last, now + 50)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, now + 50))
        val request = checkNotNull(gate.requestId)
        assertFalse(gate.holding)
        gate.observe(4, 2, 1920, 1080, last, now + 70)
        assertEquals(Action.COMMIT, gate.next(true, now + 70))
        gate.committed(false)
        assertFalse(gate.holding)
        assertTrue(gate.resolve(request, true, now + 80))
        assertEquals(Action.COMMIT, gate.next(true, now + 80))
        gate.committed(true)
        assertFalse(gate.holding)
        assertEquals(Action.HOLD, gate.next(true, now + 90))
    }

    @Test fun lateWorkerCannotWinRaceWithDeadlineCheck() {
        presentA()
        gate.observe(7, 2, 1920, 1080, b, 200)
        presentFlat(200)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 300))
        val request = checkNotNull(gate.requestId)
        // Deliberately resolve BEFORE the first next() at the deadline.
        assertFalse(gate.resolve(request, true, 3800))
        assertEquals(Depth.FLAT, gate.depth)
        assertEquals(Action.HOLD, gate.next(true, 3800))
        assertFalse(gate.holding)
        gate.observe(7, 2, 1920, 1080, c, 3810)
        assertEquals(Action.COMMIT, gate.next(true, 3810))
    }

    @Test fun recoveryDeadlineSurvivesOrdinaryCommitsAndRejectsLateResult() {
        gate.observe(7, 2, 1920, 1080, a, 0)
        assertEquals(Action.COMMIT, gate.next(false, 0))
        gate.committed(false)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 100))
        val request = checkNotNull(gate.requestId)
        gate.observe(4, 2, 1920, 1080, a, 3500)
        assertEquals(Action.COMMIT, gate.next(true, 3500))
        gate.committed(false)
        assertFalse(gate.resolve(request, true, 3600))
        assertEquals(Depth.FLAT, gate.depth)
        assertEquals(Action.HOLD, gate.next(true, 3600))
        assertFalse(gate.holding)
    }

    @Test fun deadlineStillExpiresDuringNativeTransitionButDoesNotPublishTransitionPixels() {
        presentA()
        gate.observe(7, 2, 1920, 1080, b, 200)
        presentFlat(200)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 300))
        val request = checkNotNull(gate.requestId)
        gate.observe(7, 1, 1920, 1080, c, 350)
        assertFalse(gate.resolve(request, true, 360))
        assertEquals(Action.HOLD, gate.next(true, 3800))
        assertEquals(Depth.FLAT, gate.depth)
        assertFalse(gate.resolve(request, true, 3801))
        gate.observe(0, 2, 1920, 1080, b, 3900)
        assertEquals(Action.COMMIT, gate.next(true, 3900))
        assertTrue(gate.holdsBefore(Action.COMMIT, true))
        gate.committed(false)
        assertFalse(gate.holding)
    }

    @Test fun l0CancelsUnpublishedDepthEvenInTransitionAndRequestIdsCannotBeReused() {
        presentA()
        gate.observe(7, 2, 1920, 1080, b, 200)
        presentFlat(200)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 300))
        val abandoned = checkNotNull(gate.requestId)
        gate.observe(4, 4, 1920, 1080, b, 310)
        assertEquals(Action.HOLD, gate.next(false, 310))
        assertEquals(Depth.UNREQUESTED, gate.depth)
        assertNull(gate.requestId)
        gate.observe(0, 2, 1920, 1080, b, 330)
        assertEquals(Action.COMMIT, gate.next(false, 330))
        gate.committed(false)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 430))
        val retry = checkNotNull(gate.requestId)
        assertNotEquals(abandoned, retry)
        assertFalse(gate.resolve(abandoned, true, 440))
        assertTrue(gate.resolve(retry, true, 441))
        // Cross L0 before the new mesh is presented: drop the uncommitted result.
        assertEquals(Action.HOLD, gate.next(false, 442))
        assertEquals(Depth.UNREQUESTED, gate.depth)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 443))
    }

    @Test fun validLayersAreResetOnNativeSizeChangeAndPartialCopiesDoNotPublish() {
        presentA()
        val old = gate.presentedGeneration
        gate.observe(3, 1, 1920, 1080, b, 200)
        assertEquals(Action.HOLD, gate.next(false, 200))
        gate.observe(4, 4, 1280, 720, null, 210)
        assertEquals(4, gate.dirtyMask)
        assertEquals(Action.HOLD, gate.next(false, 210))
        gate.observe(1, 2 or LiveSceneGate.INCOMPLETE_FRAME, 1280, 720, a, 220)
        assertEquals(5, gate.dirtyMask)
        assertEquals(Action.HOLD, gate.next(false, 220))
        gate.observe(0, 2, 1280, 720, a, 225)
        assertEquals(Action.HOLD, gate.next(false, 225))
        gate.observe(2, 2, 1280, 720, a, 230)
        assertEquals(Action.COMMIT, gate.next(false, 230))
        assertNotEquals(old, gate.generation)
        assertEquals(7, gate.dirtyMask)
        gate.committed(false)
        assertFalse(gate.holding)
    }

    @Test fun incompleteOrMissingMetadataHoldsEvenWhenPreviouslyAllLayersWereValid() {
        presentA()
        val previous = gate.generation
        gate.observe(1, 2 or LiveSceneGate.INCOMPLETE_FRAME, 1920, 1080, b, 200)
        assertEquals(Action.HOLD, gate.next(false, 200))
        assertEquals(previous, gate.generation)
        assertTrue(gate.holding)
        gate.observe(0, 0, 0, 0, b, 210)
        assertEquals(Action.HOLD, gate.next(false, 210))
        // Hash consumed for BG earlier; native retries the failed CHAR copy.
        gate.observe(2, 2, 1920, 1080, b, 220)
        assertEquals(Action.COMMIT, gate.next(false, 220))
        assertEquals(3, gate.dirtyMask)
        assertNotEquals(previous, gate.generation)
    }

    @Test fun immediateCommitAndSameGenerationTransitionStillNotifyHoldBeforeUpload() {
        presentA()
        gate.observe(4, 1, 1920, 1080, a, 200)
        assertTrue(gate.holdsBefore(gate.next(true, 200), false))
        gate.observe(0, 2, 1920, 1080, a, 220)
        val resumed = gate.next(true, 220)
        assertEquals(Action.COMMIT, resumed)
        // Gate identity is unchanged, but a previous hold must survive upload.
        assertFalse(gate.holding)
        assertTrue(gate.holdsBefore(resumed, true))
        gate.committed(true)
        assertFalse(gate.holding)
        gate.observe(7, 2, 1920, 1080, b, 240)
        val immediate = gate.next(false, 240)
        assertEquals(Action.COMMIT, immediate)
        assertTrue(gate.holdsBefore(immediate, false))
        gate.committed(false)
        assertFalse(gate.holding)
    }

    @Test fun nextDirtyFrameCanCommitAndStartDepthTogether() {
        presentA()
        gate.observe(7, 2, 1920, 1080, b, 200)
        presentFlat(200)
        gate.observe(4, 2, 1920, 1080, b, 3700)
        val action = gate.next(true, 3700)
        assertEquals(Action.COMMIT_AND_REQUEST_DEPTH, action)
        val request = checkNotNull(gate.requestId)
        assertFalse(gate.holdsBefore(action, false))
        gate.committed(false)
        assertFalse(gate.holding)
        assertEquals(request, gate.requestId)
        assertTrue(gate.resolve(request, true, 7199))
        assertEquals(Action.COMMIT, gate.next(true, 7200))
        gate.committed(true)
        assertFalse(gate.holding)
    }

    @Test fun metadataOnlyClassificationChangeInvalidatesExistingDepth() {
        presentA()
        val previous = gate.generation
        gate.observe(0, 0, 1920, 1080, a, 200)
        assertEquals(Action.COMMIT, gate.next(true, 200))
        assertNotEquals(previous, gate.generation)
        assertEquals(0, gate.dirtyMask)
        assertFalse(gate.eligible)
        gate.committed(false)
        gate.observe(0, 2, 1920, 1080, a, 300)
        assertTrue(gate.eligible)
        presentFlat(300)
        assertEquals(Action.REQUEST_DEPTH, gate.next(true, 400))
    }
}
