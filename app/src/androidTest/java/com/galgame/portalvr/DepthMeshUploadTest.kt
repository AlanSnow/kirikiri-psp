package com.galgame.portalvr

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.galgame.portalvr.content.DepthGridBuffers
import com.galgame.portalvr.content.DepthGridLayout
import com.galgame.portalvr.content.DepthMeshFactory
import com.galgame.portalvr.content.PortalGeometry
import com.galgame.portalvr.depth.DepthMapResult
import org.junit.Assert.assertArrayEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Runs in the PICO spatial app process so both uploads use the installed renderer. */
@RunWith(AndroidJUnit4::class)
class DepthMeshUploadTest {
    @Test fun compareModelAndPackedUploads() {
        val map = DepthMapResult(308, 182, FloatArray(308 * 182) { (it % 257) / 256f }, 0, false, "fixture")
        for (background in listOf(true, false)) {
            val grid = DepthGridBuffers(DepthGridLayout(
                PortalGeometry.OUTER_WIDTH, PortalGeometry.OUTER_HEIGHT,
                if (background) 56 else 84, if (background) 32 else 48, background,
            ))
            val data = grid.vertices(map, 1f)
            val modelTimes = mutableListOf<Long>()
            val packedTimes = mutableListOf<Long>()
            repeat(13) { i ->
                // Alternate first upload to distribute warm-up / GC effects.
                for (packed in listOf(i % 2 == 0, i % 2 != 0)) {
                    val start = SystemClock.elapsedRealtimeNanos()
                    val mesh = if (packed) DepthMeshFactory.createPackedDepthMesh(grid, data, "qa_depth")
                        else DepthMeshFactory.createModelDepthMesh(grid, data, "qa_depth")
                    try {
                        mesh.toGlobal()
                        val elapsed = SystemClock.elapsedRealtimeNanos() - start
                        if (i > 0) (if (packed) packedTimes else modelTimes).add(elapsed)
                        if (i == 0) {
                            assertArrayEquals(grid.indices, mesh.getTriangleIndices())
                            if (packed) {
                                // Without explicit white vertex colors the textured unlit
                                // material can show tinted vertical bands on the emulator.
                                assertArrayEquals(ByteArray(grid.vertexCount * 4) { 0xff.toByte() }, mesh.getColors())
                            }
                            fun attribute(offset: Int, count: Int) = FloatArray(grid.vertexCount * count) { n ->
                                data[n / count * DepthGridBuffers.FLOATS_PER_VERTEX + offset + n % count]
                            }
                            assertArrayEquals(attribute(0, 3), mesh.getPositions(), .0001f)
                            assertArrayEquals(attribute(3, 3), mesh.getNormals(), .002f)
                            assertArrayEquals(attribute(6, 2), mesh.getUv0(), .001f)
                        }
                    } finally {
                        mesh.close()
                    }
                }
            }
            Log.i("DepthUploadQA", "background=$background unit=ns model=$modelTimes packed=$packedTimes")
        }
    }
}
