package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import com.ecosystem.earthwallpaper.model.CelestialFrameState
import com.ecosystem.earthwallpaper.model.PlanetRenderItem
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WallpaperMode
import com.ecosystem.earthwallpaper.settings.WowLabelMode
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure selection result for [SolarSystemPlanetsLayer] across Mars and non-Mars wallpaper modes.
 */
data class SolarPlanetSelection(
    val planets: List<PlanetRenderItem>,
    val scaleMultiplier: Float,
    val labelsEnabled: Boolean,
    val labelMode: WowLabelMode,
)

/**
 * Renders Solar System planets as anti-aliased `GL_TRIANGLE_STRIP` billboard mini-discs
 * (no `gl_PointSize` hardware cap) with limb darkening, subtle atmospheric halo, Saturn ring
 * silhouette, logarithmic `vmag` brightness modulation, and optional RU/EN [GlLabelAtlas] labels.
 */
class SolarSystemPlanetsLayer(
    private val appContext: Context,
) {
    private var planetProgram: ShaderProgram? = null
    private var shadersLoaded: Boolean = false
    private val labelAtlas = GlLabelAtlas()

    fun draw(
        frame: WallpaperFrameContext,
        skyViewProjMatrix: FloatArray,
        skyModelMatrix: FloatArray,
        viewportWidth: Int,
        viewportHeight: Int,
        horizonFade: Float,
        quadVaoId: Int,
        camUpEqX: Float,
        camUpEqY: Float,
        camUpEqZ: Float,
        camForwardEqX: Float,
        camForwardEqY: Float,
        camForwardEqZ: Float,
        glLabelProgram: ShaderProgram?,
        fovDeg: Float = DEFAULT_FOV_DEG,
    ) {
        if (quadVaoId == 0 || viewportWidth <= 0 || viewportHeight <= 0) return

        val selection = selectPlanets(frame.config, frame.celestial)
        if (selection.planets.isEmpty()) return

        ensureProgramLoaded()
        val prog = planetProgram ?: return

        val minScreenDim = min(viewportWidth, viewportHeight).coerceAtLeast(1).toFloat()
        val scaleMult = sanitizeFinite(
            selection.scaleMultiplier,
            WallpaperConfig.DEFAULT_SOLAR_PLANETS_SCALE,
        ).coerceIn(WallpaperConfig.MIN_SOLAR_PLANETS_SCALE, WallpaperConfig.MAX_SOLAR_PLANETS_SCALE)
        val bloomEnabled = if (frame.config.starBloomEnabled) 1 else 0

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)

        prog.use()
        prog.setMat4("uSkyViewProjMatrix", skyViewProjMatrix)
        prog.setMat4("uSkyModelMatrix", skyModelMatrix)
        prog.setFloat("uHorizonFade", horizonFade)
        prog.setInt("uBloomEnabled", bloomEnabled)

        GLES30.glBindVertexArray(quadVaoId)
        for (i in selection.planets.indices) {
            val planet = selection.planets[i]
            val eqX = sanitizeFinite(planet.eqX)
            val eqY = sanitizeFinite(planet.eqY)
            val eqZ = sanitizeFinite(planet.eqZ, 1.0f)

            val cosView = eqX * camForwardEqX + eqY * camForwardEqY + eqZ * camForwardEqZ
            if (cosView < -0.15f) continue

            val discSizePx = computeDiscSizePx(
                angularDiameterRad = planet.angularDiameterRad,
                minScreenDim = minScreenDim,
                scaleMultiplier = scaleMult,
                fovDeg = fovDeg,
            )
            val discRadiusUv = if (planet.hasRings) RINGED_DISC_RADIUS_UV else PLAIN_DISC_RADIUS_UV
            // Half-extent of the billboard quad in pixels (disc radius / discRadiusUv)
            val quadHalfPx = (discSizePx * 0.5f) / discRadiusUv
            val halfWidthNdc = quadHalfPx / (viewportWidth * 0.5f)
            val halfHeightNdc = quadHalfPx / (viewportHeight * 0.5f)

            val fluxFactor = computeFluxFactor(planet.vmag)

            prog.setVec3("uPlanetEqPos", eqX, eqY, eqZ)
            prog.setVec2("uHalfSizeNdc", halfWidthNdc, halfHeightNdc)
            prog.setVec3(
                "uPlanetColor",
                sanitizeFinite(planet.r, 1.0f),
                sanitizeFinite(planet.g, 0.95f),
                sanitizeFinite(planet.b, 0.88f),
            )
            prog.setFloat("uFluxFactor", fluxFactor)
            prog.setFloat("uDiscRadiusUv", discRadiusUv)
            prog.setInt("uHasRings", if (planet.hasRings) 1 else 0)

            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)

        if (selection.labelsEnabled && glLabelProgram != null) {
            drawPlanetLabels(
                planets = selection.planets,
                labelMode = selection.labelMode,
                elapsedTimeSec = sanitizeFinite(frame.elapsedTimeSec),
                skyViewProjMatrix = skyViewProjMatrix,
                skyModelMatrix = skyModelMatrix,
                viewportWidth = viewportWidth,
                viewportHeight = viewportHeight,
                horizonFade = horizonFade,
                quadVaoId = quadVaoId,
                camUpEqX = camUpEqX,
                camUpEqY = camUpEqY,
                camUpEqZ = camUpEqZ,
                camForwardEqX = camForwardEqX,
                camForwardEqY = camForwardEqY,
                camForwardEqZ = camForwardEqZ,
                labelProg = glLabelProgram,
            )
        }
    }

    private fun drawPlanetLabels(
        planets: List<PlanetRenderItem>,
        labelMode: WowLabelMode,
        elapsedTimeSec: Float,
        skyViewProjMatrix: FloatArray,
        skyModelMatrix: FloatArray,
        viewportWidth: Int,
        viewportHeight: Int,
        horizonFade: Float,
        quadVaoId: Int,
        camUpEqX: Float,
        camUpEqY: Float,
        camUpEqZ: Float,
        camForwardEqX: Float,
        camForwardEqY: Float,
        camForwardEqZ: Float,
        labelProg: ShaderProgram,
    ) {
        val entries = planets.map { planet ->
            GlLabelEntry(
                id = planet.id,
                titleRu = planet.defaultNameRu.ifBlank { localizedFallbackName(planet.id, isRussian = true) },
                titleEn = planet.defaultNameEn.ifBlank { localizedFallbackName(planet.id, isRussian = false) },
                dotR = sanitizeFinite(planet.r, 0.90f),
                dotG = sanitizeFinite(planet.g, 0.85f),
                dotB = sanitizeFinite(planet.b, 0.72f),
            )
        }
        val atlasTexId = labelAtlas.ensureEntries(entries, Locale.getDefault())
        if (atlasTexId == 0) return

        val minDim = min(viewportWidth, viewportHeight).coerceAtLeast(1).toFloat()
        val targetLabelHeightPx = 24.0f * (minDim / 1080.0f).coerceIn(0.65f, 1.8f)
        val halfHeightNdc = targetLabelHeightPx / viewportHeight.coerceAtLeast(1).toFloat()

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTexId)

        labelProg.use()
        labelProg.setMat4("uSkyViewProjMatrix", skyViewProjMatrix)
        labelProg.setInt("uAtlasTex", 0)
        val uvRectLoc = labelProg.uniformLocation("uUvRect")

        GLES30.glBindVertexArray(quadVaoId)
        for (i in planets.indices) {
            val planet = planets[i]
            val region = labelAtlas.regionFor(planet.id) ?: continue
            val eqX = sanitizeFinite(planet.eqX)
            val eqY = sanitizeFinite(planet.eqY)
            val eqZ = sanitizeFinite(planet.eqZ, 1.0f)

            val cosView = eqX * camForwardEqX + eqY * camForwardEqY + eqZ * camForwardEqZ
            if (cosView <= 0.12f) continue

            val horY = skyModelMatrix[1] * eqX + skyModelMatrix[5] * eqY + skyModelMatrix[9] * eqZ
            if (horizonFade > 0.5f && horY < -0.16f) continue
            val horVis = if (horizonFade > 0.5f) smoothstep(-0.16f, 0.04f, horY) else 1.0f

            val modeAlpha = computeLabelAlpha(
                mode = labelMode,
                cosViewAngle = cosView,
                elapsedTimeSec = elapsedTimeSec,
                objectIndex = i,
            ) * horVis
            if (modeAlpha <= 0.01f) continue

            val angularOffset = LABEL_OFFSET_RAD
            val anchorX = eqX - camUpEqX * angularOffset
            val anchorY = eqY - camUpEqY * angularOffset
            val anchorZ = eqZ - camUpEqZ * angularOffset

            val halfWidthNdc = (targetLabelHeightPx * region.aspectWidthToHeight) /
                viewportWidth.coerceAtLeast(1).toFloat()

            labelProg.setVec3("uAnchorEq", anchorX, anchorY, anchorZ)
            labelProg.setVec2("uHalfSizeNdc", halfWidthNdc, halfHeightNdc)
            if (uvRectLoc >= 0) {
                GLES30.glUniform4f(uvRectLoc, region.u0, region.v0, region.u1, region.v1)
            }
            labelProg.setFloat("uAlpha", modeAlpha)

            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)
    }

    private fun ensureProgramLoaded() {
        if (shadersLoaded) return
        planetProgram = ShaderProgram.fromAssets(
            context = appContext,
            vertexAssetPath = "shaders/solar_planet.vert",
            fragmentAssetPath = "shaders/solar_planet.frag",
        )
        shadersLoaded = true
    }

    fun release(contextLost: Boolean) {
        labelAtlas.release(contextLost)
        planetProgram?.release(contextLost)
        planetProgram = null
        shadersLoaded = false
    }

    private fun computeLabelAlpha(
        mode: WowLabelMode,
        cosViewAngle: Float,
        elapsedTimeSec: Float,
        objectIndex: Int,
    ): Float = when (mode) {
        WowLabelMode.ON_AIM -> smoothstep(COS_AIM_OUTER_20_DEG, COS_AIM_INNER_10_DEG, cosViewAngle) * 0.94f
        WowLabelMode.ALWAYS -> smoothstep(0.16f, 0.48f, cosViewAngle) * 0.84f
        WowLabelMode.TIMED_PULSE -> {
            val cyclePos = ((elapsedTimeSec + objectIndex * 0.65f) % TIMED_PULSE_CYCLE_SEC)
                .let { if (it < 0f) it + TIMED_PULSE_CYCLE_SEC else it }
            val fadeIn = smoothstep(0.0f, 1.3f, cyclePos)
            val fadeOut = 1.0f - smoothstep(4.2f, 5.6f, cyclePos)
            fadeIn * fadeOut * smoothstep(0.16f, 0.48f, cosViewAngle) * 0.90f
        }
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val denom = (edge1 - edge0).takeIf { abs(it) > 1e-6f } ?: 1e-6f
        val t = ((x - edge0) / denom).coerceIn(0.0f, 1.0f)
        return t * t * (3.0f - 2.0f * t)
    }

    companion object {
        const val MIN_SIZE_PX: Float = 2.2f
        const val MAX_SIZE_PX: Float = 26.0f
        const val VISUAL_DISC_FACTOR: Float = 20.0f
        const val DEFAULT_FOV_DEG: Float = 58.0f

        private const val PLAIN_DISC_RADIUS_UV: Float = 0.48f
        private const val RINGED_DISC_RADIUS_UV: Float = 0.36f
        private const val LABEL_OFFSET_RAD: Float = 0.024f
        private const val TIMED_PULSE_CYCLE_SEC: Float = 8.0f
        private const val COS_AIM_OUTER_20_DEG: Float = 0.9396926f
        private const val COS_AIM_INNER_10_DEG: Float = 0.9848077f

        fun computePixelScale(minScreenDim: Float): Float =
            (sanitizeFinite(minScreenDim, 1080.0f) / 1080.0f).coerceIn(0.55f, 2.4f)

        /**
         * Converts physical angular diameter in radians to exaggerated mini-disc screen pixels,
         * clamped to `[MIN_SIZE_PX * pixelScale, MAX_SIZE_PX * pixelScale]`.
         */
        fun computeDiscSizePx(
            angularDiameterRad: Float,
            minScreenDim: Float,
            scaleMultiplier: Float,
            fovDeg: Float = DEFAULT_FOV_DEG,
        ): Float {
            val safeDim = max(sanitizeFinite(minScreenDim, 1080.0f), 1.0f)
            val pixelScale = computePixelScale(safeDim)
            val safeFovRad = Math.toRadians(sanitizeFinite(fovDeg, DEFAULT_FOV_DEG).toDouble())
                .toFloat()
                .coerceAtLeast(0.2f)
            val safeScale = sanitizeFinite(scaleMultiplier, WallpaperConfig.DEFAULT_SOLAR_PLANETS_SCALE)
                .coerceIn(WallpaperConfig.MIN_SOLAR_PLANETS_SCALE, WallpaperConfig.MAX_SOLAR_PLANETS_SCALE)
            val safeAngular = max(sanitizeFinite(angularDiameterRad, 0.0f), 0.0f)

            val physicalDiameterPx = safeAngular * (safeDim / safeFovRad)
            val minPx = MIN_SIZE_PX * pixelScale
            val maxPx = MAX_SIZE_PX * pixelScale
            val scaled = max(physicalDiameterPx * VISUAL_DISC_FACTOR * safeScale, minPx)
            return scaled.coerceIn(minPx, maxPx)
        }

        /**
         * Logarithmic brightness modulation by apparent visual magnitude `vmag`:
         * `clamp(1.0 - (vmag + 4.5) * 0.075, 0.42, 1.0)`.
         */
        fun computeFluxFactor(vmag: Float): Float {
            val safeMag = sanitizeFinite(vmag, 0.0f)
            return (1.0f - (safeMag + 4.5f) * 0.075f).coerceIn(0.42f, 1.0f)
        }

        /**
         * Selects areocentric planets in [WallpaperMode.MARS] and geocentric planets in all
         * other modes without altering non-Mars settings.
         */
        fun selectPlanets(
            config: WallpaperConfig,
            celestial: CelestialFrameState,
        ): SolarPlanetSelection {
            if (config.wallpaperMode == WallpaperMode.MARS) {
                if (!config.marsSolarPlanetsEnabled) {
                    return SolarPlanetSelection(
                        planets = emptyList(),
                        scaleMultiplier = config.marsSolarPlanetsScaleMultiplier,
                        labelsEnabled = false,
                        labelMode = config.marsWowLabelMode,
                    )
                }
                val list = celestial.areocentricPlanets.ifEmpty {
                    celestial.planets.filter { it.id != "mars" }
                }
                return SolarPlanetSelection(
                    planets = list,
                    scaleMultiplier = config.marsSolarPlanetsScaleMultiplier,
                    labelsEnabled = config.marsSolarPlanetLabelsEnabled,
                    labelMode = config.marsWowLabelMode,
                )
            }

            if (!config.planetsEnabled) {
                return SolarPlanetSelection(
                    planets = emptyList(),
                    scaleMultiplier = WallpaperConfig.DEFAULT_SOLAR_PLANETS_SCALE,
                    labelsEnabled = false,
                    labelMode = config.wowLabelMode,
                )
            }
            return SolarPlanetSelection(
                planets = celestial.planets,
                scaleMultiplier = WallpaperConfig.DEFAULT_SOLAR_PLANETS_SCALE,
                labelsEnabled = false,
                labelMode = config.wowLabelMode,
            )
        }

        private fun localizedFallbackName(id: String, isRussian: Boolean): String =
            when (id.lowercase(Locale.ROOT)) {
                "mercury" -> if (isRussian) "Меркурий" else "Mercury"
                "venus" -> if (isRussian) "Венера" else "Venus"
                "earth" -> if (isRussian) "Земля" else "Earth"
                "mars" -> if (isRussian) "Марс" else "Mars"
                "jupiter" -> if (isRussian) "Юпитер" else "Jupiter"
                "saturn" -> if (isRussian) "Сатурн" else "Saturn"
                "uranus" -> if (isRussian) "Уран" else "Uranus"
                "neptune" -> if (isRussian) "Нептун" else "Neptune"
                else -> id
            }

        private fun sanitizeFinite(value: Float, default: Float = 0.0f): Float =
            if (value.isFinite()) value else default
    }
}
