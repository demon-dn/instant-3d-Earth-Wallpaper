package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.rovers.RoverCatalogLoader
import com.ecosystem.earthwallpaper.rovers.RoverEntry
import com.ecosystem.earthwallpaper.rovers.RoverFocusMath
import com.ecosystem.earthwallpaper.rovers.RoverKind
import com.ecosystem.earthwallpaper.rovers.RoverStateSource
import com.ecosystem.earthwallpaper.rovers.RoverStatus
import com.ecosystem.earthwallpaper.rovers.RoverSyncCoordinator
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.min
import kotlin.math.sin

/**
 * Renders Mars rover landing sites (and optional Ingenuity helicopter) as depth-tested glowing
 * amber-gold billboard points with smooth focus-triggered 2-line RU/EN captions (`Name` +
 * `dd.MM.yyyy` last contact date when enabled and present).
 */
class RoverMarkersLayer(
    private val context: Context,
    private val roverSource: RoverStateSource = RoverSyncCoordinator.getInstance(context),
) : MarsOverlayLayer {

    private var markerProgram: ShaderProgram? = null
    private var labelProgram: ShaderProgram? = null
    private var quadVaoId: Int = 0
    private var quadVboId: Int = 0
    private val labelAtlas = GlLabelAtlas()

    private var viewportWidth: Int = 1080
    private var viewportHeight: Int = 2400
    private var density: Float = context.resources.displayMetrics.density.coerceAtLeast(1.0f)

    private var lastFrameTimeSec: Float = -1f
    private val focusAlphas = HashMap<String, Float>(8)
    private val scratchLocal = FloatArray(3)
    private val clipTmp = FloatArray(4)

    private var cachedRoversRef: List<RoverEntry> = emptyList()
    private var cachedShowDate: Boolean = true
    private var cachedLabelEntries: List<GlLabelEntry> = emptyList()

    override fun onSurfaceChanged(width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(1)
        viewportHeight = height.coerceAtLeast(1)
        density = context.resources.displayMetrics.density.coerceAtLeast(1.0f)
    }

    override fun drawOnMars(
        frame: WallpaperFrameContext,
        modelMatrix: FloatArray,
        viewMatrix: FloatArray,
        projMatrix: FloatArray,
        viewProjMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        marsCenterX: Float,
        marsCenterY: Float,
        marsCenterZ: Float,
    ) {
        val config = frame.config
        if (!config.marsRoversEnabled) return

        ensureGlResources()
        val mProg = markerProgram ?: return
        if (quadVaoId == 0) return

        val allRovers = roverSource.currentRovers().ifEmpty { RoverCatalogLoader.canonicalDefaults() }
        val filtered = allRovers.filter { rover ->
            val statusOk = config.marsRoverShowInactive || rover.status == RoverStatus.ACTIVE
            val kindOk = config.marsShowIngenuity || rover.kind != RoverKind.HELICOPTER
            statusOk && kindOk
        }
        if (filtered.isEmpty()) return

        val nowSec = if (frame.elapsedTimeSec.isFinite()) frame.elapsedTimeSec else 0f
        val dtSec = if (lastFrameTimeSec >= 0f && nowSec >= lastFrameTimeSec) {
            (nowSec - lastFrameTimeSec).coerceIn(0f, 0.25f)
        } else {
            0.016f
        }
        lastFrameTimeSec = nowSec

        val sizeScale = config.marsRoverMarkerSize.coerceIn(
            WallpaperConfig.MIN_ROVER_MARKER_SIZE,
            WallpaperConfig.MAX_ROVER_MARKER_SIZE,
        )
        val scaleFactor = (config.marsScalePercent.toFloat() / 100.0f).coerceIn(0.3f, 2.0f)
        val baseDp = (MIN_MARKER_DP * scaleFactor).coerceIn(MIN_MARKER_DP, MAX_MARKER_DP)
        val markerHalfPx = (baseDp * density * sizeScale * 0.5f)
            .coerceIn(MIN_MARKER_DP * density * 0.4f, MAX_MARKER_DP * density * 1.15f)
        val halfW = (markerHalfPx / viewportWidth.toFloat()) * 2.0f
        val halfH = (markerHalfPx / viewportHeight.toFloat()) * 2.0f

        // Evaluate markers first so both points and captions share the exact same projection/fade.
        val evaluated = ArrayList<EvaluatedRover>(filtered.size)
        for (i in filtered.indices) {
            val rover = filtered[i]
            val eval = RoverFocusMath.evaluateMarker(
                latDeg = rover.latDeg,
                lonEastDeg = rover.lonEastDeg,
                modelMatrix = modelMatrix,
                camX = camX,
                camY = camY,
                camZ = camZ,
                marsCenterX = marsCenterX,
                marsCenterY = marsCenterY,
                marsCenterZ = marsCenterZ,
                labelsEnabled = config.marsRoverLabelsEnabled,
                scratchLocal = scratchLocal,
            )
            val prevAlpha = focusAlphas[rover.id] ?: 0f
            val nextAlpha = RoverFocusMath.dampAlpha(prevAlpha, eval.targetAlpha, dtSec)
            focusAlphas[rover.id] = nextAlpha
            if (eval.visible) {
                evaluated.add(EvaluatedRover(rover, eval, nextAlpha, phase = i * 1.17f))
            }
        }
        if (evaluated.isEmpty()) return

        // Pass 1: depth-tested premultiplied amber glow billboard quads.
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        mProg.use()
        mProg.setMat4("uViewProjMatrix", viewProjMatrix)
        mProg.setVec2("uHalfSizeNdc", halfW, halfH)

        GLES30.glBindVertexArray(quadVaoId)
        for (item in evaluated) {
            val brightness = if (item.rover.status == RoverStatus.ACTIVE) {
                val pulse = if (frame.isBatterySaver) {
                    1.0f
                } else {
                    1.0f + 0.15f * sin(nowSec * 3.0f + item.phase)
                }
                1.0f * pulse
            } else {
                0.64f
            }

            mProg.setVec3("uWorldPos", item.eval.worldX, item.eval.worldY, item.eval.worldZ)
            mProg.setFloat("uBrightness", brightness)
            mProg.setFloat("uLimbFade", item.eval.limbFade)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)

        // Pass 2: localized 2-line (or 1-line when date disabled/blank) capsules for focused rovers.
        val lProg = labelProgram
        if (config.marsRoverLabelsEnabled && lProg != null) {
            drawFocusedLabels(
                lProg = lProg,
                evaluated = evaluated,
                allRovers = allRovers,
                showDate = config.marsRoverShowLastContactDate,
                viewProjMatrix = viewProjMatrix,
            )
        }

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
    }

    private fun drawFocusedLabels(
        lProg: ShaderProgram,
        evaluated: List<EvaluatedRover>,
        allRovers: List<RoverEntry>,
        showDate: Boolean,
        viewProjMatrix: FloatArray,
    ) {
        val focused = evaluated.filter { it.focusAlpha > 0.01f }
        if (focused.isEmpty()) return

        val entries = ensureLabelEntriesCache(allRovers, showDate)
        val atlasTexId = labelAtlas.ensureEntries(entries, Locale.getDefault())
        if (atlasTexId == 0) return

        val minDim = min(viewportWidth, viewportHeight).coerceAtLeast(1).toFloat()
        val singleHeightPx = 28.0f * (minDim / 1080.0f).coerceIn(0.65f, 1.8f)
        val twoLineHeightPx = 40.0f * (minDim / 1080.0f).coerceIn(0.65f, 1.8f)

        val offsetX = (14.0f * density / viewportWidth.toFloat()) * 2.0f
        val offsetY = (14.0f * density / viewportHeight.toFloat()) * 2.0f

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTexId)

        lProg.use()
        lProg.setMat4("uSkyViewProjMatrix", IDENTITY_MATRIX)
        lProg.setInt("uAtlasTex", 0)
        val uvRectLoc = lProg.uniformLocation("uUvRect")

        GLES30.glBindVertexArray(quadVaoId)
        for (item in focused) {
            val region = labelAtlas.regionFor(item.rover.id) ?: continue
            val wx = item.eval.worldX
            val wy = item.eval.worldY
            val wz = item.eval.worldZ

            clipTmp[0] = viewProjMatrix[0] * wx + viewProjMatrix[4] * wy + viewProjMatrix[8] * wz + viewProjMatrix[12]
            clipTmp[1] = viewProjMatrix[1] * wx + viewProjMatrix[5] * wy + viewProjMatrix[9] * wz + viewProjMatrix[13]
            clipTmp[2] = viewProjMatrix[2] * wx + viewProjMatrix[6] * wy + viewProjMatrix[10] * wz + viewProjMatrix[14]
            clipTmp[3] = viewProjMatrix[3] * wx + viewProjMatrix[7] * wy + viewProjMatrix[11] * wz + viewProjMatrix[15]
            if (clipTmp[3] <= 0.001f) continue

            val ndcX = clipTmp[0] / clipTmp[3]
            val ndcY = clipTmp[1] / clipTmp[3]

            val hasDate = showDate && RoverCatalogLoader.formatLastContactDate(item.rover.lastContactDateIso) != null
            val targetHeightPx = if (hasDate) twoLineHeightPx else singleHeightPx
            val halfHeightNdc = targetHeightPx / viewportHeight.toFloat()
            val halfWidthNdc = (targetHeightPx * region.aspectWidthToHeight) / viewportWidth.toFloat()

            // Anchor capsule slightly up-right from the glowing dot so it never overlaps the marker.
            val anchorNdcX = ndcX + offsetX + halfWidthNdc * 0.5f
            val anchorNdcY = ndcY + offsetY + halfHeightNdc * 0.35f

            lProg.setVec3("uAnchorEq", anchorNdcX, anchorNdcY, 0.0f)
            lProg.setVec2("uHalfSizeNdc", halfWidthNdc, halfHeightNdc)
            if (uvRectLoc >= 0) {
                GLES30.glUniform4f(uvRectLoc, region.u0, region.v0, region.u1, region.v1)
            }
            lProg.setFloat("uAlpha", item.focusAlpha)

            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun ensureLabelEntriesCache(
        rovers: List<RoverEntry>,
        showDate: Boolean,
    ): List<GlLabelEntry> {
        if (cachedRoversRef === rovers && cachedShowDate == showDate && cachedLabelEntries.isNotEmpty()) {
            return cachedLabelEntries
        }
        cachedRoversRef = rovers
        cachedShowDate = showDate
        cachedLabelEntries = rovers.map { rover ->
            val dateText = if (showDate) {
                RoverCatalogLoader.formatLastContactDate(rover.lastContactDateIso)
            } else {
                null
            }
            val isActive = rover.status == RoverStatus.ACTIVE
            GlLabelEntry(
                id = rover.id,
                titleRu = rover.nameRu,
                titleEn = rover.nameEn,
                subtitleRu = dateText,
                subtitleEn = dateText,
                dotR = if (isActive) 1.0f else 0.85f,
                dotG = if (isActive) 0.78f else 0.62f,
                dotB = if (isActive) 0.38f else 0.30f,
            )
        }
        return cachedLabelEntries
    }

    private fun ensureGlResources() {
        if (markerProgram == null) {
            markerProgram = ShaderProgram.fromAssets(
                context,
                "shaders/rover_marker.vert",
                "shaders/rover_marker.frag",
            )
        }
        if (labelProgram == null) {
            labelProgram = ShaderProgram.fromAssets(
                context,
                "shaders/gl_label.vert",
                "shaders/gl_label.frag",
            )
        }
        if (quadVaoId == 0) {
            val vaos = IntArray(1)
            val vbos = IntArray(1)
            GLES30.glGenVertexArrays(1, vaos, 0)
            GLES30.glGenBuffers(1, vbos, 0)
            quadVaoId = vaos[0]
            quadVboId = vbos[0]

            val corners = floatArrayOf(
                -1f, -1f,
                1f, -1f,
                -1f, 1f,
                1f, 1f,
            )
            val buf = ByteBuffer.allocateDirect(corners.size * Float.SIZE_BYTES)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(corners)
                    position(0)
                }

            GLES30.glBindVertexArray(quadVaoId)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVboId)
            GLES30.glBufferData(
                GLES30.GL_ARRAY_BUFFER,
                corners.size * Float.SIZE_BYTES,
                buf,
                GLES30.GL_STATIC_DRAW,
            )
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 2 * Float.SIZE_BYTES, 0)
            GLES30.glBindVertexArray(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        }
    }

    override fun release(contextLost: Boolean) {
        markerProgram?.release(contextLost)
        markerProgram = null
        labelProgram?.release(contextLost)
        labelProgram = null
        labelAtlas.release(contextLost)
        if (!contextLost) {
            if (quadVboId != 0) GLES30.glDeleteBuffers(1, intArrayOf(quadVboId), 0)
            if (quadVaoId != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(quadVaoId), 0)
        }
        quadVboId = 0
        quadVaoId = 0
        lastFrameTimeSec = -1f
        focusAlphas.clear()
        cachedLabelEntries = emptyList()
    }

    private data class EvaluatedRover(
        val rover: RoverEntry,
        val eval: RoverFocusMath.MarkerEval,
        val focusAlpha: Float,
        val phase: Float,
    )

    companion object {
        private const val MIN_MARKER_DP: Float = 3.2f
        private const val MAX_MARKER_DP: Float = 12.0f

        private val IDENTITY_MATRIX = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
    }
}
