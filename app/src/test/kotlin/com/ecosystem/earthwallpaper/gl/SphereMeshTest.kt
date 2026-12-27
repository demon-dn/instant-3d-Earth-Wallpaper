package com.ecosystem.earthwallpaper.gl

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class SphereMeshTest {

    @Test
    fun `default 48x96 sphere produces expected vertex and index counts`() {
        val geometry = buildSphereGeometry()

        assertEquals(49 * 97, geometry.vertexCount)
        assertEquals(49 * 97 * SphereMesh.FLOATS_PER_VERTEX, geometry.vertices.size)
        assertEquals(48 * 96 * 6, geometry.indexCount)
        assertEquals(48 * 96 * 6, geometry.indices.size)
    }

    @Test
    fun `all vertices have finite values unit normals unit tangents and valid UVs including poles`() {
        val geometry = buildSphereGeometry(stacks = 48, slices = 96)
        val verts = geometry.vertices
        val stride = SphereMesh.FLOATS_PER_VERTEX

        for (value in verts) {
            assertTrue("Found non-finite float: $value", value.isFinite())
        }

        for (i in 0 until geometry.vertexCount) {
            val base = i * stride
            val px = verts[base]
            val py = verts[base + 1]
            val pz = verts[base + 2]

            val nx = verts[base + 3]
            val ny = verts[base + 4]
            val nz = verts[base + 5]

            val u = verts[base + 6]
            val v = verts[base + 7]

            val tx = verts[base + 8]
            val ty = verts[base + 9]
            val tz = verts[base + 10]

            val pLen = sqrt(px * px + py * py + pz * pz)
            val nLen = sqrt(nx * nx + ny * ny + nz * nz)
            val tLen = sqrt(tx * tx + ty * ty + tz * tz)
            val nDotT = nx * tx + ny * ty + nz * tz

            assertEquals("Vertex $i position must lie on unit sphere", 1.0f, pLen, 1e-5f)
            assertEquals("Vertex $i normal must be unit length", 1.0f, nLen, 1e-5f)
            assertEquals("Vertex $i tangent must be unit length", 1.0f, tLen, 1e-5f)
            assertTrue("Vertex $i tangent must be orthogonal to normal (got $nDotT)", abs(nDotT) <= 1e-5f)

            assertTrue("Vertex $i u ($u) out of [0, 1]", u in 0.0f..1.0f)
            assertTrue("Vertex $i v ($v) out of [0, 1]", v in 0.0f..1.0f)
        }
    }

    @Test
    fun `poles and date-line seam are watertight`() {
        val stacks = 48
        val slices = 96
        val geometry = buildSphereGeometry(stacks = stacks, slices = slices)
        val verts = geometry.vertices
        val stride = SphereMesh.FLOATS_PER_VERTEX
        val rowStride = slices + 1

        // North Pole (stack = 0) -> (0, +1, 0), v = 0
        for (slice in 0..slices) {
            val base = slice * stride
            assertEquals(0.0f, verts[base], 1e-6f)
            assertEquals(1.0f, verts[base + 1], 1e-6f)
            assertEquals(0.0f, verts[base + 2], 1e-6f)
            assertEquals(0.0f, verts[base + 7], 1e-6f)
        }

        // South Pole (stack = stacks) -> (0, -1, 0), v = 1
        for (slice in 0..slices) {
            val base = (stacks * rowStride + slice) * stride
            assertEquals(0.0f, verts[base], 1e-6f)
            assertEquals(-1.0f, verts[base + 1], 1e-6f)
            assertEquals(0.0f, verts[base + 2], 1e-6f)
            assertEquals(1.0f, verts[base + 7], 1e-6f)
        }

        // Seam u=0 and u=1 share identical 3D coordinates and normals
        for (stack in 0..stacks) {
            val left = (stack * rowStride) * stride
            val right = (stack * rowStride + slices) * stride
            assertEquals(0.0f, verts[left + 6], 1e-6f)
            assertEquals(1.0f, verts[right + 6], 1e-6f)
            assertEquals(verts[left], verts[right], 1e-6f)
            assertEquals(verts[left + 1], verts[right + 1], 1e-6f)
            assertEquals(verts[left + 2], verts[right + 2], 1e-6f)
        }
    }

    @Test
    fun `all unsigned short indices are within range and triangles face outward`() {
        val geometry = buildSphereGeometry(stacks = 48, slices = 96)
        val verts = geometry.vertices
        val indices = geometry.indices
        val stride = SphereMesh.FLOATS_PER_VERTEX

        for (i in indices.indices) {
            val unsignedIdx = indices[i].toInt() and 0xFFFF
            assertTrue(
                "Index[$i]=$unsignedIdx out of bounds 0 until ${geometry.vertexCount}",
                unsignedIdx in 0 until geometry.vertexCount,
            )
        }

        var nonDegenerateTriangles = 0
        for (tri in 0 until geometry.indexCount step 3) {
            val i0 = (indices[tri].toInt() and 0xFFFF) * stride
            val i1 = (indices[tri + 1].toInt() and 0xFFFF) * stride
            val i2 = (indices[tri + 2].toInt() and 0xFFFF) * stride

            val p0x = verts[i0]
            val p0y = verts[i0 + 1]
            val p0z = verts[i0 + 2]

            val e1x = verts[i1] - p0x
            val e1y = verts[i1 + 1] - p0y
            val e1z = verts[i1 + 2] - p0z

            val e2x = verts[i2] - p0x
            val e2y = verts[i2 + 1] - p0y
            val e2z = verts[i2 + 2] - p0z

            val cx = e1y * e2z - e1z * e2y
            val cy = e1z * e2x - e1x * e2z
            val cz = e1x * e2y - e1y * e2x
            val area2 = sqrt(cx * cx + cy * cy + cz * cz)

            if (area2 > 1e-6f) {
                nonDegenerateTriangles++
                val centroidX = (p0x + verts[i1] + verts[i2]) / 3.0f
                val centroidY = (p0y + verts[i1 + 1] + verts[i2 + 1]) / 3.0f
                val centroidZ = (p0z + verts[i2 + 2] + verts[i1 + 2]) / 3.0f
                val outwardDot = cx * centroidX + cy * centroidY + cz * centroidZ
                assertTrue("Triangle at $tri has inward winding (dot=$outwardDot)", outwardDot > 0.0f)
            }
        }
        assertTrue("Expected positive count of non-degenerate triangles", nonDegenerateTriangles > 4_000)
    }
}
