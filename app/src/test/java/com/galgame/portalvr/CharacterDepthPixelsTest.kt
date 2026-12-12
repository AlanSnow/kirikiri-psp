package com.galgame.portalvr

import com.galgame.portalvr.depth.CharacterDepthPixels
import org.junit.Assert.*
import org.junit.Test

class CharacterDepthPixelsTest {
    @Test fun fingerprintIncludesExactModelPixelsAndAlphaSilhouette() {
        val width = 308
        val height = 182
        val pixels = IntArray(width * height)
        val transparent = CharacterDepthPixels.fingerprint(width, height, pixels)
        pixels[451] = 0x00ACABCD
        assertEquals(transparent, CharacterDepthPixels.fingerprint(width, height, pixels))
        assertFalse(CharacterDepthPixels.hasForeground(pixels))
        pixels[451] = 0x80ACABCD.toInt()
        val first = CharacterDepthPixels.fingerprint(width, height, pixels)
        assertNotEquals(transparent, first)
        assertTrue(CharacterDepthPixels.hasForeground(pixels))
        pixels[452] = pixels[451]
        pixels[451] = 0
        assertNotEquals(first, CharacterDepthPixels.fingerprint(width, height, pixels))
        pixels[452] = 0x80ACABCE.toInt()
        assertNotEquals(first, CharacterDepthPixels.fingerprint(width, height, pixels))
    }


    @Test fun alphaBoundaryDepthExtendsWithoutPullingTheMeasuredSilhouetteBackwards() {
        val mask = booleanArrayOf(false, true, true, false, false, false, false, false)
        val values = floatArrayOf(0f, .7f, .3f, 0f, 0f, 0f, 0f, 0f)
        val result = CharacterDepthPixels.extendEdges(values, mask, 4, 2)
        assertArrayEquals(floatArrayOf(.7f, .7f, .3f, .3f, .7f, .7f, .3f, .3f), result, .00001f)
        assertEquals(0f, values[0], .00001f)
    }

    @Test(expected = IllegalArgumentException::class)
    fun emptyAlphaCannotInventDepth() {
        CharacterDepthPixels.extendEdges(FloatArray(8), BooleanArray(8), 4, 2)
    }
}
