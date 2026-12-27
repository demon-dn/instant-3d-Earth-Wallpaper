package com.ecosystem.earthwallpaper.gl

import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class SphereGeometry(
    val vertices: FloatArray,
    val indices: ShortArray,
    val vertexCount: Int,
    val indexCount: Int,
)

fun buildSphereGeometry(
    stacks: Int = SphereMesh.DEFAULT_STACKS,
    slices: Int = SphereMesh.DEFAULT_SLICES,
): SphereGeometry {
    require(stacks >= 2) { "stacks must be >= 2, got $stacks" }
    require(slices >= 3) { "slices must be >= 3, got $slices" }

    val vertexCount = (stacks + 1) * (slices + 1)
    require(vertexCount <= 65_535) {
        "vertexCount ($vertexCount) exceeds GL_UNSIGNED_SHORT index limit (65535)"
    }

    val vertices = FloatArray(vertexCount * SphereMesh.FLOATS_PER_VERTEX)
    var vCursor = 0

    for (stack in 0..stacks) {
        val v = (stack.toDouble() / stacks.toDouble()).coerceIn(0.0, 1.0)
        val phi = Math.PI * v
        val sinPhi = if (stack == 0 || stack == stacks) 0.0 else sin(phi)
        val cosPhi = when (stack) {
            0 -> 1.0
            stacks -> -1.0
            else -> cos(phi)
        }

        for (slice in 0..slices) {
            val u = (slice.toDouble() / slices.toDouble()).coerceIn(0.0, 1.0)
            val lambda = (u - 0.5) * (2.0 * Math.PI)
            val sinLambda = if (slice == 0 || slice == slices) 0.0 else sin(lambda)
            val cosLambda = if (slice == 0 || slice == slices) -1.0 else cos(lambda)

            val rawNx = sinPhi * sinLambda
            val rawNy = cosPhi
            val rawNz = sinPhi * cosLambda
            val nLen = sqrt(rawNx * rawNx + rawNy * rawNy + rawNz * rawNz).coerceAtLeast(1e-12)

            val nx = (rawNx / nLen).toFloat()
            val ny = (rawNy / nLen).toFloat()
            val nz = (rawNz / nLen).toFloat()

            // Eastward (+u) unit tangent: analytic derivative orthogonal to N even at poles
            val rawTx = cosLambda
            val rawTz = -sinLambda
            val tLen = sqrt(rawTx * rawTx + rawTz * rawTz).coerceAtLeast(1e-12)
            val tx = (rawTx / tLen).toFloat()
            val ty = 0.0f
            val tz = (rawTz / tLen).toFloat()

            // Position (unit sphere: pos == outward unit normal)
            vertices[vCursor++] = nx
            vertices[vCursor++] = ny
            vertices[vCursor++] = nz

            // Normal
            vertices[vCursor++] = nx
            vertices[vCursor++] = ny
            vertices[vCursor++] = nz

            // Equirectangular UV (u=0.5 at 0 deg Greenwich, v=0 at North Pole +Y, v=1 at South Pole -Y)
            vertices[vCursor++] = u.toFloat()
            vertices[vCursor++] = v.toFloat()

            // Tangent
            vertices[vCursor++] = tx
            vertices[vCursor++] = ty
            vertices[vCursor++] = tz
        }
    }

    val indexCount = stacks * slices * 6
    val indices = ShortArray(indexCount)
    var iCursor = 0
    val rowStride = slices + 1

    for (stack in 0 until stacks) {
        for (slice in 0 until slices) {
            val v00 = stack * rowStride + slice
            val v01 = v00 + 1
            val v10 = (stack + 1) * rowStride + slice
            val v11 = v10 + 1

            // Counter-clockwise outward winding
            indices[iCursor++] = v00.toShort()
            indices[iCursor++] = v10.toShort()
            indices[iCursor++] = v11.toShort()

            indices[iCursor++] = v00.toShort()
            indices[iCursor++] = v11.toShort()
            indices[iCursor++] = v01.toShort()
        }
    }

    return SphereGeometry(
        vertices = vertices,
        indices = indices,
        vertexCount = vertexCount,
        indexCount = indexCount,
    )
}

class SphereMesh(
    private val stacks: Int = DEFAULT_STACKS,
    private val slices: Int = DEFAULT_SLICES,
) {
    private var vaoId: Int = 0
    private var vboId: Int = 0
    private var iboId: Int = 0
    private var indexCount: Int = 0

    val isUploaded: Boolean
        get() = vaoId != 0 && indexCount > 0

    fun upload() {
        if (isUploaded) return

        val geometry = buildSphereGeometry(stacks = stacks, slices = slices)
        indexCount = geometry.indexCount

        val vertexBuffer = ByteBuffer
            .allocateDirect(geometry.vertices.size * BYTES_PER_FLOAT)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(geometry.vertices)
                position(0)
            }

        val indexBuffer = ByteBuffer
            .allocateDirect(geometry.indices.size * BYTES_PER_SHORT)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .apply {
                put(geometry.indices)
                position(0)
            }

        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        vaoId = vaos[0]

        val buffers = IntArray(2)
        GLES30.glGenBuffers(2, buffers, 0)
        vboId = buffers[0]
        iboId = buffers[1]

        GLES30.glBindVertexArray(vaoId)

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vboId)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            geometry.vertices.size * BYTES_PER_FLOAT,
            vertexBuffer,
            GLES30.GL_STATIC_DRAW,
        )

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, iboId)
        GLES30.glBufferData(
            GLES30.GL_ELEMENT_ARRAY_BUFFER,
            geometry.indices.size * BYTES_PER_SHORT,
            indexBuffer,
            GLES30.GL_STATIC_DRAW,
        )

        // location 0: aPosition (vec3)
        GLES30.glEnableVertexAttribArray(ATTR_POSITION)
        GLES30.glVertexAttribPointer(
            ATTR_POSITION,
            3,
            GLES30.GL_FLOAT,
            false,
            STRIDE_BYTES,
            OFFSET_POSITION_BYTES,
        )

        // location 1: aNormal (vec3)
        GLES30.glEnableVertexAttribArray(ATTR_NORMAL)
        GLES30.glVertexAttribPointer(
            ATTR_NORMAL,
            3,
            GLES30.GL_FLOAT,
            false,
            STRIDE_BYTES,
            OFFSET_NORMAL_BYTES,
        )

        // location 2: aUv (vec2)
        GLES30.glEnableVertexAttribArray(ATTR_UV)
        GLES30.glVertexAttribPointer(
            ATTR_UV,
            2,
            GLES30.GL_FLOAT,
            false,
            STRIDE_BYTES,
            OFFSET_UV_BYTES,
        )

        // location 3: aTangent (vec3)
        GLES30.glEnableVertexAttribArray(ATTR_TANGENT)
        GLES30.glVertexAttribPointer(
            ATTR_TANGENT,
            3,
            GLES30.GL_FLOAT,
            false,
            STRIDE_BYTES,
            OFFSET_TANGENT_BYTES,
        )

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    fun draw() {
        if (!isUploaded) return
        GLES30.glBindVertexArray(vaoId)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, indexCount, GLES30.GL_UNSIGNED_SHORT, 0)
        GLES30.glBindVertexArray(0)
    }

    fun release(contextLost: Boolean) {
        if (!contextLost) {
            if (vaoId != 0) {
                GLES30.glDeleteVertexArrays(1, intArrayOf(vaoId), 0)
            }
            if (vboId != 0 || iboId != 0) {
                GLES30.glDeleteBuffers(2, intArrayOf(vboId, iboId), 0)
            }
        }
        vaoId = 0
        vboId = 0
        iboId = 0
        indexCount = 0
    }

    companion object {
        const val DEFAULT_STACKS: Int = 48
        const val DEFAULT_SLICES: Int = 96
        const val FLOATS_PER_VERTEX: Int = 11

        private const val BYTES_PER_FLOAT: Int = 4
        private const val BYTES_PER_SHORT: Int = 2
        const val STRIDE_BYTES: Int = FLOATS_PER_VERTEX * BYTES_PER_FLOAT

        const val ATTR_POSITION: Int = 0
        const val ATTR_NORMAL: Int = 1
        const val ATTR_UV: Int = 2
        const val ATTR_TANGENT: Int = 3

        private const val OFFSET_POSITION_BYTES: Int = 0
        private const val OFFSET_NORMAL_BYTES: Int = 3 * BYTES_PER_FLOAT
        private const val OFFSET_UV_BYTES: Int = 6 * BYTES_PER_FLOAT
        private const val OFFSET_TANGENT_BYTES: Int = 8 * BYTES_PER_FLOAT
    }
}
