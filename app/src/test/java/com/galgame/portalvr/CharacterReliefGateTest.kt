package com.galgame.portalvr

import com.galgame.portalvr.content.CharacterReliefGate
import com.galgame.portalvr.content.LiveSceneGate
import org.junit.Assert.*
import org.junit.Test

class CharacterReliefGateTest {
    private val a = CharacterReliefGate.Target(1, 101L)
    private val b = CharacterReliefGate.Target(1, 102L)
    private val aNextScene = CharacterReliefGate.Target(2, 101L)

    @Test fun sameDirtyCharacterDoesNotRestartItsRequestOrRegenerateDisplayedMesh() {
        val gate = CharacterReliefGate()
        gate.observe(a, 0)
        gate.observe(a, 100)
        assertNull(gate.request(null, 219))
        val request = checkNotNull(gate.request(null, 220))
        repeat(30) { gate.observe(a, 240L + it) }
        assertEquals(request, gate.active)
        assertTrue(gate.resolve(request))
        assertNull(gate.request(null, 2000)) // one attempt even on failure
        gate.observe(aNextScene, 2100)
        assertNull(gate.request(a.fingerprint, 2400)) // same model input across BG change
    }

    @Test fun replacementAndReturnToOldKeyCannotAcceptAbandonedResult() {
        val gate = CharacterReliefGate()
        gate.observe(a, 0)
        val abandoned = checkNotNull(gate.request(null, 220))
        gate.observe(b, 250)
        assertFalse(gate.resolve(abandoned))
        gate.observe(a, 270)
        assertNull(gate.request(null, 490)) // rate limit across dirty inputs
        val retry = checkNotNull(gate.request(null, 880))
        assertNotEquals(abandoned, retry)
        assertFalse(gate.resolve(abandoned))
        assertTrue(gate.resolve(retry))
    }

    @Test fun disableTransparentAndIneligibleStatesInvalidateWorkAndReenableRetries() {
        val gate = CharacterReliefGate()
        gate.observe(a, 0)
        val old = checkNotNull(gate.request(null, 220))
        gate.observe(null, 300)
        assertFalse(gate.resolve(old))
        assertNull(gate.request(null, 2000))
        gate.observe(a, 2100)
        assertNull(gate.request(null, 2319))
        val afterEnable = checkNotNull(gate.request(null, 2320))
        assertNotEquals(old, afterEnable)
        gate.observe(aNextScene, 2330)
        assertFalse(gate.resolve(afterEnable))
        val inNewScene = checkNotNull(gate.request(null, 3000))
        assertTrue(gate.resolve(inNewScene))
    }

    @Test fun rapidAnimationRemainsFlatRatherThanInferringEachFrame() {
        val gate = CharacterReliefGate()
        for (i in 0..1000) {
            val now = i * 40L
            gate.observe(CharacterReliefGate.Target(1, (i % 5).toLong()), now)
            assertNull(gate.request(null, now))
        }
        assertNotNull(gate.request(null, 40_000 + CharacterReliefGate.STABLE_MS))
    }

    @Test fun characterJobNeverBlocksNativeCharacterAndUiCommitsAndYieldsToBg() {
        val bg = LiveSceneGate { old, next -> old?.contentEquals(next) == true }
        val signature = ByteArray(432)
        bg.observe(7, LiveSceneGate.SEPARATED_BACKGROUND, 1920, 1080, signature, 0)
        assertEquals(LiveSceneGate.Action.COMMIT, bg.next(false, 0))
        bg.committed(false)
        val char = CharacterReliefGate()
        char.observe(a, 0)
        val request = checkNotNull(char.request(null, 220))
        bg.observe(4, LiveSceneGate.SEPARATED_BACKGROUND, 1920, 1080, signature, 240)
        assertEquals(LiveSceneGate.Action.COMMIT, bg.next(false, 240))
        bg.committed(false)
        assertFalse(bg.holding)
        assertEquals(request, char.active)
        char.yieldToBackground()
        assertFalse(char.resolve(request))
        assertNotNull(char.request(null, 1000))
    }
}
