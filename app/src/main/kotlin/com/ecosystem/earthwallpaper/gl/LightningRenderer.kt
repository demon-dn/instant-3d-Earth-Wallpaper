package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Renders active discrete night-side lightning strokes as additive camera-facing world-space
 * billboards (`shaders/lightning_flash.{vert,frag}`) with hardware depth testing against Earth
 * and the Moon (`GL_DEPTH_TEST` ON, `glDepthMask(false)`, `GL_ONE/GL_ONE`).
 *
 * Strictly zero per-frame heap allocations on the hot GL draw path.
 */
class LightningRenderer(context: Context) {

    private val appContext: Context = context.applicationContext

    private var program: ShaderProgram? = null
    private var quadVboId: Int = 0

    private val strokeScratch = LightningStrokeDrawItem()
    private var activeProgram: ShaderProgram? = null

    private val drawStrokeVisitor: (LightningStrokeDrawItem) -> Unit = { item ->
        val prog = activeProgram
        if (prog != null) {
            prog.setVec3("uWorldPos", item.worldPosX, item.worldPosY, item.worldPosZ)
            prog.setFloat("uHalfSizeWorld", item.halfSizeWorld)
            prog.setFloat("uTime", item.eventProgress)
            prog.setFloat("uStrokePhase", item.strokeProgress)
            prog.setFloat("uIntensity", item.intensity)
            prog.setFloat("uSeed", item.branchSeed)
            prog.setFloat("uAspect", item.aspect)
            prog.setFloat("uAngleRad", item.angleRad)
            prog.setFloat("uBranching", if (item.branchingEnabled) 1.0f else 0.0f)
            prog.setFloat("uNightLimbMask", item.nightLimbMask)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, QUAD_VERTEX_COUNT)
        }
    }

    fun draw(
        viewProjMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        simulation: LightningSimulation,
    ) {
        if (simulation.activeEventCount <= 0) return

        val prog = program ?: ShaderProgram.fromAssets(
            context = appContext,
            vertexAssetPath = VERTEX_ASSET,
            fragmentAssetPath = FRAGMENT_ASSET,
        ).also { program = it }

        if (quadVboId == 0) {
            quadVboId = uploadQuadVbo()
        }
        if (quadVboId == 0) return

        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)

        prog.use()
        prog.setMat4("uViewProjMatrix", viewProjMatrix)
        prog.setVec3("uCameraPos", camX, camY, camZ)

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVboId)
        GLES30.glEnableVertexAttribArray(ATTR_QUAD_CORNER)
        GLES30.glVertexAttribPointer(
            ATTR_QUAD_CORNER,
            2,
            GLES30.GL_FLOAT,
            false,
            STRIDE_BYTES,
            0,
        )

        activeProgram = prog
        try {
            simulation.forEachActiveStroke(strokeScratch, drawStrokeVisitor)
        } finally {
            activeProgram = null
            GLES30.glDisableVertexAttribArray(ATTR_QUAD_CORNER)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        }
    }

    fun release(contextLost: Boolean) {
        if (!contextLost && quadVboId != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(quadVboId), 0)
        }
        quadVboId = 0
        program?.release(contextLost)
        program = null
        activeProgram = null
    }

    private fun uploadQuadVbo(): Int {
        val ids = IntArray(1)
        GLES30.glGenBuffers(1, ids, 0)
        val vbo = ids[0]
        if (vbo == 0) return 0

        val quadBuffer = ByteBuffer
            .allocateDirect(QUAD_CORNERS.size * BYTES_PER_FLOAT)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(QUAD_CORNERS)
                position(0)
            }

        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            QUAD_CORNERS.size * BYTES_PER_FLOAT,
            quadBuffer,
            GLES30.GL_STATIC_DRAW,
        )
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        return vbo
    }

    private companion object {
        const val VERTEX_ASSET = "shaders/lightning_flash.vert"
        const val FRAGMENT_ASSET = "shaders/lightning_flash.frag"

        const val ATTR_QUAD_CORNER = 0
        const val QUAD_VERTEX_COUNT = 4
        const val BYTES_PER_FLOAT = 4
        const val STRIDE_BYTES = 2 * BYTES_PER_FLOAT

        val QUAD_CORNERS = floatArrayOf(
            -1.0f, -1.0f,
            1.0f, -1.0f,
            -1.0f, 1.0f,
            1.0f, 1.0f,
        )
    }
}
