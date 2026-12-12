package com.galgame.portalvr.content

import com.galgame.portalvr.depth.DepthMapResult
import com.pico.spatial.core.ecs.BoundingBox
import com.pico.spatial.core.ecs.resource.MeshIndexSizeType
import com.pico.spatial.core.ecs.resource.MeshModel
import com.pico.spatial.core.ecs.resource.MeshResource
import com.pico.spatial.core.ecs.resource.MeshVertexAttribute
import com.pico.spatial.core.ecs.resource.MeshVertexAttributeType
import com.pico.spatial.core.ecs.resource.RawMesh
import com.pico.spatial.core.ecs.resource.RawMeshDescriptorBuilder
import com.pico.spatial.core.ecs.resource.RawMeshStreamAttribute
import com.pico.spatial.core.ecs.resource.RawMeshStreamLayout
import com.pico.spatial.core.math.Vector2
import com.pico.spatial.core.math.Vector3
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/** Textured geometry driven only by real AI depth, or a flat quad. */
object DepthMeshFactory {
    fun createAiDepthMesh(
        width: Float,
        height: Float,
        cols: Int = 56,
        rows: Int = 32,
        maxReliefDepth: Float = 0.80f,
        depthMap: DepthMapResult,
        name: String = "ai_depth_mesh",
        paddedBackground: Boolean = false,
    ): MeshResource {
        require(cols > 0 && rows > 0 && width > 0 && height > 0)
        val layout = when {
            width == PortalGeometry.OUTER_WIDTH && height == PortalGeometry.OUTER_HEIGHT &&
                paddedBackground && cols == 56 && rows == 32 -> backgroundGrid
            width == PortalGeometry.OUTER_WIDTH && height == PortalGeometry.OUTER_HEIGHT &&
                !paddedBackground && cols == 84 && rows == 48 -> characterGrid
            else -> DepthGridBuffers(DepthGridLayout(width, height, cols, rows, paddedBackground))
        }
        val vertices = layout.vertices(depthMap, maxReliefDepth)
        if (rawMeshAvailable) {
            try {
                return createPackedDepthMesh(layout, vertices, name)
            } catch (e: Exception) {
                disableRawMesh(e)
            } catch (e: LinkageError) {
                disableRawMesh(e)
            }
        }
        return createModelDepthMesh(layout, vertices, name)
    }

    private val backgroundGrid by lazy {
        DepthGridBuffers(DepthGridLayout(PortalGeometry.OUTER_WIDTH, PortalGeometry.OUTER_HEIGHT, 56, 32, true))
    }
    private val characterGrid by lazy {
        DepthGridBuffers(DepthGridLayout(PortalGeometry.OUTER_WIDTH, PortalGeometry.OUTER_HEIGHT, 84, 48, false))
    }
    @Volatile private var rawMeshAvailable = true

    private fun disableRawMesh(error: Throwable) {
        rawMeshAvailable = false
        android.util.Log.w("DepthMeshFactory", "Raw mesh upload unavailable; using MeshModel")
    }

    internal fun createPackedDepthMesh(grid: DepthGridBuffers, vertices: FloatArray, name: String): MeshResource {
        val stride = DepthGridBuffers.FLOATS_PER_VERTEX
        var minZ = vertices[2]
        var maxZ = minZ
        for (i in 1 until grid.vertexCount) {
            val z = vertices[i * stride + 2]
            minZ = minOf(minZ, z)
            maxZ = maxOf(maxZ, z)
        }
        // Both grids are centred; vertex zero is the top-left, including BG bleed.
        val bounds = BoundingBox(Vector3(0f, 0f, (minZ + maxZ) * .5f),
            Vector3(-vertices[0], vertices[1], maxOf(.02f, (maxZ - minZ) * .5f)))
        return RawMeshDescriptorBuilder().use { builder ->
            builder.streamLayout(RawMeshStreamLayout(bufferSlot = 0, stride = stride * Float.SIZE_BYTES))
                .streamLayout(RawMeshStreamLayout(bufferSlot = 1, stride = 4))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.POSITION, MeshVertexAttributeType.FLOAT3))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.NORMAL, MeshVertexAttributeType.FLOAT3, recordByteOffset = 12))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.UV0, MeshVertexAttributeType.FLOAT2, recordByteOffset = 24))
                .streamAttribute(RawMeshStreamAttribute(MeshVertexAttribute.COLOR, MeshVertexAttributeType.UBYTE4,
                    isNormalized = true, streamLayoutIndex = 1))
                .vertexCount(grid.vertexCount).indexCount(grid.indices.size)
                .indexType(MeshIndexSizeType.UNSIGNED_INT).boundingBox(bounds)
                .addSubMesh(0, grid.indices.size, 0, name).build().use { descriptor ->
                    RawMesh.create(descriptor).use { raw ->
                        check(raw.populateVertexBuffer(0) { dest ->
                            dest.order(ByteOrder.nativeOrder()).asFloatBuffer().put(vertices)
                            true
                        })
                        // The unlit game material multiplies the texture by vertex color.
                        check(raw.populateVertexBuffer(1) { dest ->
                            val colors = dest.order(ByteOrder.nativeOrder()).asIntBuffer()
                            for (i in 0 until grid.vertexCount) colors.put(i, -1)
                            true
                        })
                        check(raw.populateIndicesBuffer { dest ->
                            dest.order(ByteOrder.nativeOrder()).asIntBuffer().put(grid.indices)
                            true
                        })
                        MeshResource.createWithRawMesh(raw, name)
                    }
                }
        }
    }

    internal fun createModelDepthMesh(grid: DepthGridBuffers, vertices: FloatArray, name: String): MeshResource {
        val positions = ArrayList<Vector3>(grid.vertexCount)
        val normals = ArrayList<Vector3>(grid.vertexCount)
        val uvs = ArrayList<Vector2>(grid.vertexCount)
        for (i in vertices.indices step DepthGridBuffers.FLOATS_PER_VERTEX) {
            positions.add(Vector3(vertices[i], vertices[i + 1], vertices[i + 2]))
            normals.add(Vector3(vertices[i + 3], vertices[i + 4], vertices[i + 5]))
            uvs.add(Vector2(vertices[i + 6], vertices[i + 7]))
        }
        return createMeshResource(positions, uvs, normals, grid.indices.asList(), name)
    }

    /**
     * Builds a flat textured quad facing +Z (used for 2D comparison mode and sakura petals).
     */
    fun createFlatQuad(
        width: Float,
        height: Float,
        name: String = "galgame_flat_quad",
    ): MeshResource {
        val hw = width * 0.5f
        val hh = height * 0.5f
        val positions = listOf(
            Vector3(-hw, hh, 0f),
            Vector3(hw, hh, 0f),
            Vector3(-hw, -hh, 0f),
            Vector3(hw, -hh, 0f),
        )
        val uvs = listOf(
            Vector2(0f, 1f),
            Vector2(1f, 1f),
            Vector2(0f, 0f),
            Vector2(1f, 0f),
        )
        val normals = listOf(
            Vector3(0f, 0f, 1f),
            Vector3(0f, 0f, 1f),
            Vector3(0f, 0f, 1f),
            Vector3(0f, 0f, 1f),
        )
        val indices = listOf(0, 2, 1, 1, 2, 3)
        return createMeshResource(positions, uvs, normals, indices, name, flat = true)
    }

    /**
     * A flat BG with a very small, constant-UV safety strip outside the padded texture.
     * The visible 1.408 x .808 texture mapping is unchanged (no CG magnification).
     * At off-axis viewpoints the portal clips these edge-color strips instead of exposing black.
     */
    fun createFlatBackgroundWithBleed(width: Float, height: Float, bleed: Float, name: String): MeshResource {
        val hw = width / 2f
        val hh = height / 2f
        val x = floatArrayOf(-hw - bleed, -hw, hw, hw + bleed)
        val y = floatArrayOf(hh + bleed, hh, -hh, -hh - bleed)
        val u = floatArrayOf(0f, 0f, 1f, 1f)
        val v = floatArrayOf(1f, 1f, 0f, 0f)
        val positions = ArrayList<Vector3>(16)
        val uvs = ArrayList<Vector2>(16)
        val normals = ArrayList<Vector3>(16)
        for (r in 0..3) for (c in 0..3) {
            positions.add(Vector3(x[c], y[r], 0f))
            uvs.add(Vector2(u[c], v[r]))
            normals.add(Vector3(0f, 0f, 1f))
        }
        val indices = ArrayList<Int>(54)
        buildGridIndices(3, 3, indices)
        return createMeshResource(positions, uvs, normals, indices, name, flat = true)
    }

    private fun buildGridIndices(cols: Int, rows: Int, indices: MutableList<Int>) {
        val stride = cols + 1
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val tl = r * stride + c
                val tr = tl + 1
                val bl = (r + 1) * stride + c
                val br = bl + 1
                // Counter-clockwise winding facing +Z
                indices.add(tl)
                indices.add(bl)
                indices.add(tr)
                indices.add(tr)
                indices.add(bl)
                indices.add(br)
            }
        }
    }

    private fun createMeshResource(
        positions: List<Vector3>,
        uvs: List<Vector2>,
        normals: List<Vector3>,
        indices: List<Int>,
        name: String,
        flat: Boolean = false,
    ): MeshResource {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY
        for (p in positions) {
            minX = min(minX, p.x)
            minY = min(minY, p.y)
            minZ = min(minZ, p.z)
            maxX = max(maxX, p.x)
            maxY = max(maxY, p.y)
            maxZ = max(maxZ, p.z)
        }
        val bounds = BoundingBox(
            center = Vector3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f),
            halfExtent = Vector3(
                (maxX - minX) * 0.5f,
                (maxY - minY) * 0.5f,
                if (flat) 0.02f else max(.02f, (maxZ - minZ) * 0.5f),
            ),
        )
        val model = MeshModel(
            positions = positions,
            triangleIndices = indices,
            normals = normals,
            uv0 = uvs,
        )
        return MeshResource.createWithMeshModel(model = model, bounds = bounds, name = name)
    }
}
