package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import android.opengl.Matrix
import android.util.Log
import com.ecosystem.earthwallpaper.model.DeepSkyObjectDef
import com.ecosystem.earthwallpaper.model.EmptyStarCatalogProvider
import com.ecosystem.earthwallpaper.model.StarCatalogProvider
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.StarCatalogTier
import com.ecosystem.earthwallpaper.settings.WallpaperConfig
import com.ecosystem.earthwallpaper.settings.WowLabelMode
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

enum class SkyRenderSpace {
    HORIZONTAL_PLANETARIUM,
    EQUATORIAL_BACKGROUND,
}

/**
 * Renders the 5-pass pure `#000000` OLED astronomical sky:
 * 1. Inside-out J2000 Milky Way panorama (`milky_way.{vert,frag}`),
 * 2. Real BSC5 / HYG binary star catalog VBO (`starfield_points.{vert,frag}`, 20-byte `STR1` stride),
 * 3. Real-time bright planets + Mode 2 phased Moon disc (`config.planetsEnabled`),
 * 4. Procedural Deep Sky «Wow-Layer» camera-facing billboards (`wow_object.{vert,frag}`, `1.35x` parallax),
 * 5. Localized RU/EN crisp Canvas GL labels (`GlLabelAtlas` + `gl_label.{vert,frag}`).
 */
class StarfieldRenderer(
    context: Context,
    private val renderSpace: SkyRenderSpace = SkyRenderSpace.HORIZONTAL_PLANETARIUM,
    private val starCatalogProvider: StarCatalogProvider = EmptyStarCatalogProvider,
    private val loadSingleKtxTexture: (Context, String, Int, Int) -> Int,
) : SceneRenderer {

    private val appContext: Context = context.applicationContext

    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0

    private var shadersInitialized: Boolean = false
    private var milkyWayProgram: ShaderProgram? = null
    private var starPointsProgram: ShaderProgram? = null
    private var wowObjectProgram: ShaderProgram? = null
    private var glLabelProgram: ShaderProgram? = null

    private var skyDomeMesh: SphereMesh? = null
    private var quadVaoId: Int = 0
    private var quadVboId: Int = 0

    private var starVaoId: Int = 0
    private var starVboId: Int = 0
    private var loadedStarCount: Int = 0
    private var loadedCatalogTier: StarCatalogTier? = null

    private var planetVaoId: Int = 0
    private var planetVboId: Int = 0
    private val planetDirectBuffer: FloatBuffer = ByteBuffer
        .allocateDirect(MAX_DYNAMIC_BODIES * PLANET_FLOATS_PER_VERTEX * BYTES_PER_FLOAT)
        .order(ByteOrder.nativeOrder())
        .asFloatBuffer()

    private var milkyWayTexId: Int = 0
    private var loadedMilkyWayMipSkip: Int = -1

    private val labelAtlas = GlLabelAtlas()
    private var cachedDeepSkyObjects: List<DeepSkyObjectDef>? = null

    // Pre-allocated matrices (zero per-frame heap allocations at 60 FPS)
    private val projectionMatrix = FloatArray(16)
    private val viewMatrix = FloatArray(16)
    private val rotOnlyViewMatrix = FloatArray(16)
    private val skyModelMatrix = FloatArray(16)
    private val skyViewMatrix = FloatArray(16)
    private val skyViewProjMatrix = FloatArray(16)

    override fun onSurfaceChanged(width: Int, height: Int) {
        if (width <= 0 || height <= 0) {
            viewportWidth = 0
            viewportHeight = 0
            return
        }
        viewportWidth = width
        viewportHeight = height
        updatePlanetariumProjection(width, height, zoomFactor = 1.0f)
    }

    override fun drawFrame(frame: WallpaperFrameContext) {
        if (viewportWidth <= 0 || viewportHeight <= 0) return

        if (renderSpace == SkyRenderSpace.HORIZONTAL_PLANETARIUM) {
            GLES30.glViewport(0, 0, viewportWidth, viewportHeight)
            GLES30.glDepthMask(true)
            GLES30.glClearColor(0.0f, 0.0f, 0.0f, 1.0f)
            GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

            val safeZoom = frame.parallax.zoomFactor
                .takeIf { it.isFinite() && it > 0.1f }
                ?.coerceIn(0.82f, 1.35f)
                ?: 1.0f
            updatePlanetariumProjection(viewportWidth, viewportHeight, safeZoom)

            val elevDeg = (BASE_PLANETARIUM_ELEVATION_DEG + sanitizeFinite(frame.parallax.skyPitchDeg))
                .coerceIn(-78.0f, 82.0f)
            val baseAzimuthDeg = if (frame.celestial.observer.latDeg < -18.0f) 0.0f else 180.0f
            val azDeg = baseAzimuthDeg +
                sanitizeFinite(frame.parallax.skyYawDeg) +
                sanitizeFinite(frame.parallax.swipeOffsetLonDeg) * SWIPE_TO_SKY_YAW_SCALE

            val elevRad = Math.toRadians(elevDeg.toDouble())
            val azRad = Math.toRadians(azDeg.toDouble())
            val cosElev = cos(elevRad)

            // Horizontal frame: +X = East (Az 90°), +Y = Zenith, -Z = North (Az 0°), +Z = South (Az 180°)
            val lookX = (cosElev * sin(azRad)).toFloat()
            val lookY = sin(elevRad).toFloat()
            val lookZ = (-cosElev * cos(azRad)).toFloat()

            Matrix.setLookAtM(
                viewMatrix,
                0,
                0.0f,
                0.0f,
                0.0f,
                lookX,
                lookY,
                lookZ,
                0.0f,
                1.0f,
                0.0f,
            )

            copyValidMat4OrIdentity(frame.celestial.eqToHorizontalMatrix, skyModelMatrix)
            Matrix.multiplyMM(skyViewMatrix, 0, viewMatrix, 0, skyModelMatrix, 0)
            Matrix.multiplyMM(skyViewProjMatrix, 0, projectionMatrix, 0, skyViewMatrix, 0)

            renderSkyPasses(
                frame = frame,
                horizonFade = 1.0f,
                milkyWayIntensity = MILKY_WAY_INTENSITY_PLANETARIUM,
            )
        } else {
            Matrix.setLookAtM(viewMatrix, 0, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f)
            drawSkyBackground(frame, projectionMatrix, viewMatrix)
        }
    }

    /**
     * Renders the J2000 equatorial background dome behind 3D Earth & Moon in Mode 3
     * (`EARTH_MOON_SPACE`), rotated by `celestialYawDeg = -toDegrees(gmstRad - earthYawRad)`.
     */
    fun drawSkyBackground(
        frame: WallpaperFrameContext,
        externalProjectionMatrix: FloatArray,
        externalViewMatrix: FloatArray,
    ) {
        if (viewportWidth <= 0 || viewportHeight <= 0) return

        // Strip camera translation so the unit celestial dome remains infinitely distant
        System.arraycopy(externalViewMatrix, 0, rotOnlyViewMatrix, 0, 16)
        rotOnlyViewMatrix[12] = 0.0f
        rotOnlyViewMatrix[13] = 0.0f
        rotOnlyViewMatrix[14] = 0.0f
        rotOnlyViewMatrix[15] = 1.0f

        val gmstRad = sanitizeFinite(frame.celestial.gmstRad)
        val earthYawRad = sanitizeFinite(frame.solar.earthYawRad)
        val celestialYawDeg = -Math.toDegrees((gmstRad - earthYawRad).toDouble()).toFloat()

        Matrix.setIdentityM(skyModelMatrix, 0)
        Matrix.rotateM(skyModelMatrix, 0, celestialYawDeg, 0.0f, 1.0f, 0.0f)

        Matrix.multiplyMM(skyViewMatrix, 0, rotOnlyViewMatrix, 0, skyModelMatrix, 0)
        Matrix.multiplyMM(skyViewProjMatrix, 0, externalProjectionMatrix, 0, skyViewMatrix, 0)

        renderSkyPasses(
            frame = frame,
            horizonFade = 0.0f,
            milkyWayIntensity = MILKY_WAY_INTENSITY_BACKGROUND,
        )
    }

    private fun renderSkyPasses(
        frame: WallpaperFrameContext,
        horizonFade: Float,
        milkyWayIntensity: Float,
    ) {
        val config = frame.config
        ensureCoreProgramsLoaded()

        val minScreenDim = min(viewportWidth, viewportHeight).coerceAtLeast(1).toFloat()
        val pixelScale = (minScreenDim / 1080.0f).coerceIn(0.45f, 2.5f)

        // Extract camera basis vectors in J2000 equatorial space from orthogonal skyViewMatrix
        val camRightEqX = skyViewMatrix[0]
        val camRightEqY = skyViewMatrix[4]
        val camRightEqZ = skyViewMatrix[8]

        val camUpEqX = skyViewMatrix[1]
        val camUpEqY = skyViewMatrix[5]
        val camUpEqZ = skyViewMatrix[9]

        val camForwardEqX = -skyViewMatrix[2]
        val camForwardEqY = -skyViewMatrix[6]
        val camForwardEqZ = -skyViewMatrix[10]

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)

        // Pass 1: Milky Way panorama (inside-out SphereMesh, GL_FRONT culling, depth write OFF)
        if (config.milkyWayEnabled) {
            ensureMilkyWayTextureLoaded(config)
            val mwProg = milkyWayProgram
            val dome = skyDomeMesh
            if (mwProg != null && dome != null && milkyWayTexId != 0) {
                GLES30.glEnable(GLES30.GL_CULL_FACE)
                GLES30.glCullFace(GLES30.GL_FRONT)
                GLES30.glEnable(GLES30.GL_BLEND)
                GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)

                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, milkyWayTexId)

                mwProg.use()
                mwProg.setMat4("uSkyViewProjMatrix", skyViewProjMatrix)
                mwProg.setMat4("uSkyModelMatrix", skyModelMatrix)
                mwProg.setInt("uMilkyWayTex", 0)
                mwProg.setFloat("uIntensity", milkyWayIntensity)
                mwProg.setFloat("uHorizonFade", horizonFade)
                dome.draw()
            }
        }

        // Pass 2: Real BSC5 / HYG Star Catalog VBO (20-byte STR1 stride, additive GL_ONE, GL_ONE)
        ensureStarCatalogUploaded(config)
        val starProg = starPointsProgram
        if (starProg != null && loadedStarCount > 0 && starVaoId != 0) {
            GLES30.glDisable(GLES30.GL_CULL_FACE)
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)

            starProg.use()
            starProg.setMat4("uSkyViewProjMatrix", skyViewProjMatrix)
            starProg.setMat4("uSkyModelMatrix", skyModelMatrix)
            starProg.setFloat("uPixelScale", pixelScale)
            starProg.setFloat("uTimeSec", sanitizeFinite(frame.elapsedTimeSec))
            starProg.setFloat("uTwinkleAmount", STAR_TWINKLE_AMOUNT)
            starProg.setFloat("uPointScaleBoost", 1.0f)
            starProg.setFloat("uHorizonFade", horizonFade)
            starProg.setInt("uBloomEnabled", if (config.starBloomEnabled) 1 else 0)
            starProg.setInt("uUseExplicitColor", 0)
            starProg.setInt("uIsMoonDisc", 0)

            GLES30.glBindVertexArray(starVaoId)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, loadedStarCount)
            GLES30.glBindVertexArray(0)
        }

        // Pass 3: Bright planets (+ phased Moon disc in Mode 2 planetarium)
        if (config.planetsEnabled && starProg != null && planetVaoId != 0 && planetVboId != 0) {
            drawPlanetsAndPlanetariumMoon(
                frame = frame,
                starProg = starProg,
                pixelScale = pixelScale,
                horizonFade = horizonFade,
                camRightEqX = camRightEqX,
                camRightEqY = camRightEqY,
                camRightEqZ = camRightEqZ,
                camUpEqX = camUpEqX,
                camUpEqY = camUpEqY,
                camUpEqZ = camUpEqZ,
            )
        }

        // Pass 4: Procedural «Wow-Layer» Deep Sky Object billboards (1.35x parallax depth)
        if (config.wowLayerEnabled) {
            val dsoList = getDeepSkyObjects()
            if (dsoList.isNotEmpty()) {
                drawWowDeepSkyObjects(
                    frame = frame,
                    objects = dsoList,
                    horizonFade = horizonFade,
                    camRightEqX = camRightEqX,
                    camRightEqY = camRightEqY,
                    camRightEqZ = camRightEqZ,
                    camUpEqX = camUpEqX,
                    camUpEqY = camUpEqY,
                    camUpEqZ = camUpEqZ,
                    camForwardEqX = camForwardEqX,
                    camForwardEqY = camForwardEqY,
                    camForwardEqZ = camForwardEqZ,
                )

                // Pass 5: Crisp localized RU/EN GL labels
                if (config.wowLabelsEnabled) {
                    drawWowLabels(
                        frame = frame,
                        objects = dsoList,
                        horizonFade = horizonFade,
                        camUpEqX = camUpEqX,
                        camUpEqY = camUpEqY,
                        camUpEqZ = camUpEqZ,
                        camForwardEqX = camForwardEqX,
                        camForwardEqY = camForwardEqY,
                        camForwardEqZ = camForwardEqZ,
                    )
                }
            }
        }

        // Restore clean pipeline state for subsequent 3D passes
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
    }

    private fun drawPlanetsAndPlanetariumMoon(
        frame: WallpaperFrameContext,
        starProg: ShaderProgram,
        pixelScale: Float,
        horizonFade: Float,
        camRightEqX: Float,
        camRightEqY: Float,
        camRightEqZ: Float,
        camUpEqX: Float,
        camUpEqY: Float,
        camUpEqZ: Float,
    ) {
        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)

        val planets = frame.celestial.planets
        if (planets.isNotEmpty()) {
            val count = min(planets.size, MAX_DYNAMIC_BODIES - 1)
            planetDirectBuffer.clear()
            for (i in 0 until count) {
                val p = planets[i]
                planetDirectBuffer.put(sanitizeFinite(p.eqX))
                planetDirectBuffer.put(sanitizeFinite(p.eqY))
                planetDirectBuffer.put(sanitizeFinite(p.eqZ, 1.0f))
                planetDirectBuffer.put(sanitizeFinite(p.vmag, 1.0f))
                planetDirectBuffer.put(0.0f)
                planetDirectBuffer.put(sanitizeFinite(p.r, 1.0f))
                planetDirectBuffer.put(sanitizeFinite(p.g, 0.95f))
                planetDirectBuffer.put(sanitizeFinite(p.b, 0.88f))
            }
            planetDirectBuffer.flip()

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, planetVboId)
            GLES30.glBufferSubData(
                GLES30.GL_ARRAY_BUFFER,
                0,
                count * PLANET_STRIDE_BYTES,
                planetDirectBuffer,
            )
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

            starProg.use()
            starProg.setMat4("uSkyViewProjMatrix", skyViewProjMatrix)
            starProg.setMat4("uSkyModelMatrix", skyModelMatrix)
            starProg.setFloat("uPixelScale", pixelScale)
            starProg.setFloat("uTimeSec", sanitizeFinite(frame.elapsedTimeSec))
            starProg.setFloat("uTwinkleAmount", 0.0f)
            starProg.setFloat("uPointScaleBoost", PLANET_POINT_SCALE_BOOST)
            starProg.setFloat("uHorizonFade", horizonFade)
            starProg.setInt("uBloomEnabled", if (frame.config.starBloomEnabled) 1 else 0)
            starProg.setInt("uUseExplicitColor", 1)
            starProg.setInt("uIsMoonDisc", 0)

            GLES30.glBindVertexArray(planetVaoId)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, count)
            GLES30.glBindVertexArray(0)
        }

        // In Mode 2 (HORIZONTAL_PLANETARIUM), also render the Moon disc at its real J2000 coords
        if (renderSpace == SkyRenderSpace.HORIZONTAL_PLANETARIUM) {
            val moon = frame.celestial.moon
            planetDirectBuffer.clear()
            planetDirectBuffer.put(sanitizeFinite(moon.eqX))
            planetDirectBuffer.put(sanitizeFinite(moon.eqY))
            planetDirectBuffer.put(sanitizeFinite(moon.eqZ, 1.0f))
            planetDirectBuffer.put(-4.0f)
            planetDirectBuffer.put(0.0f)
            planetDirectBuffer.put(0.96f)
            planetDirectBuffer.put(0.95f)
            planetDirectBuffer.put(0.92f)
            planetDirectBuffer.flip()

            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, planetVboId)
            GLES30.glBufferSubData(
                GLES30.GL_ARRAY_BUFFER,
                0,
                PLANET_STRIDE_BYTES,
                planetDirectBuffer,
            )
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

            // Compute J2000 Sun direction projected onto screen plane for authentic crescent horn tilt
            val raSunRad = sanitizeFinite(frame.celestial.gmstRad).toDouble() +
                Math.toRadians(sanitizeFinite(frame.solar.subsolarLonDeg).toDouble())
            val decSunRad = Math.toRadians(sanitizeFinite(frame.solar.declinationDeg).toDouble())
            val cosDecSun = cos(decSunRad)
            val sunEqX = (cosDecSun * sin(raSunRad)).toFloat()
            val sunEqY = sin(decSunRad).toFloat()
            val sunEqZ = (cosDecSun * cos(raSunRad)).toFloat()

            val sun2dX = sunEqX * camRightEqX + sunEqY * camRightEqY + sunEqZ * camRightEqZ
            val sun2dY = sunEqX * camUpEqX + sunEqY * camUpEqY + sunEqZ * camUpEqZ
            val sun2dLen = sqrt(sun2dX * sun2dX + sun2dY * sun2dY)
            val (normSun2dX, normSun2dY) = if (sun2dLen > 1e-4f) {
                (sun2dX / sun2dLen) to (sun2dY / sun2dLen)
            } else {
                1.0f to 0.0f
            }

            starProg.use()
            starProg.setMat4("uSkyViewProjMatrix", skyViewProjMatrix)
            starProg.setMat4("uSkyModelMatrix", skyModelMatrix)
            starProg.setFloat("uPixelScale", pixelScale)
            starProg.setFloat("uHorizonFade", horizonFade)
            starProg.setInt("uBloomEnabled", if (frame.config.starBloomEnabled) 1 else 0)
            starProg.setInt("uUseExplicitColor", 1)
            starProg.setInt("uIsMoonDisc", 1)
            starProg.setFloat(
                "uMoonIllumFraction",
                sanitizeFinite(moon.illuminatedFraction, 0.5f).coerceIn(0.0f, 1.0f),
            )
            starProg.setVec2("uMoonSunDir2D", normSun2dX, normSun2dY)

            GLES30.glBindVertexArray(planetVaoId)
            GLES30.glDrawArrays(GLES30.GL_POINTS, 0, 1)
            GLES30.glBindVertexArray(0)
        }
    }

    private fun drawWowDeepSkyObjects(
        frame: WallpaperFrameContext,
        objects: List<DeepSkyObjectDef>,
        horizonFade: Float,
        camRightEqX: Float,
        camRightEqY: Float,
        camRightEqZ: Float,
        camUpEqX: Float,
        camUpEqY: Float,
        camUpEqZ: Float,
        camForwardEqX: Float,
        camForwardEqY: Float,
        camForwardEqZ: Float,
    ) {
        val wowProg = wowObjectProgram ?: return
        if (quadVaoId == 0) return

        val scaleMult = sanitizeFinite(
            frame.config.wowScaleMultiplier,
            WallpaperConfig.DEFAULT_WOW_SCALE,
        ).coerceIn(WallpaperConfig.MIN_WOW_SCALE, WallpaperConfig.MAX_WOW_SCALE)

        // 1.35x parallax depth shift relative to background star dome
        val rawPx = sanitizeFinite(frame.parallax.starParallaxX)
        val rawPy = sanitizeFinite(frame.parallax.starParallaxY)
        val parallaxShiftX = (rawPx * WOW_PARALLAX_DEPTH_MULTIPLIER * 0.018f).coerceIn(-0.045f, 0.045f)
        val parallaxShiftY = (rawPy * WOW_PARALLAX_DEPTH_MULTIPLIER * 0.018f).coerceIn(-0.045f, 0.045f)
        val internalLayerPx = (rawPx * WOW_PARALLAX_DEPTH_MULTIPLIER * 0.14f).coerceIn(-0.18f, 0.18f)
        val internalLayerPy = (rawPy * WOW_PARALLAX_DEPTH_MULTIPLIER * 0.14f).coerceIn(-0.18f, 0.18f)

        val modeOpacityScale = if (renderSpace == SkyRenderSpace.EQUATORIAL_BACKGROUND) 0.78f else 1.0f

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE)

        wowProg.use()
        wowProg.setMat4("uSkyViewProjMatrix", skyViewProjMatrix)
        wowProg.setVec3("uCamRightEq", camRightEqX, camRightEqY, camRightEqZ)
        wowProg.setVec3("uCamUpEq", camUpEqX, camUpEqY, camUpEqZ)
        wowProg.setVec2("uParallaxShift", parallaxShiftX, parallaxShiftY)
        wowProg.setVec2("uLayerParallax", internalLayerPx, internalLayerPy)

        GLES30.glBindVertexArray(quadVaoId)
        for (i in objects.indices) {
            val obj = objects[i]
            val cosView = obj.eqX * camForwardEqX + obj.eqY * camForwardEqY + obj.eqZ * camForwardEqZ
            if (cosView < -0.35f) continue

            val horY = skyModelMatrix[1] * obj.eqX + skyModelMatrix[5] * obj.eqY + skyModelMatrix[9] * obj.eqZ
            val horAtten = if (horizonFade > 0.5f) {
                0.25f + 0.75f * smoothstep(-0.26f, 0.06f, horY)
            } else {
                1.0f
            }

            val baseRad = sanitizeFinite(obj.baseAngularRadiusRad, 0.035f).coerceIn(0.014f, 0.18f)
            val angularRadius = (baseRad * scaleMult).coerceIn(0.018f, 0.42f)
            val seed = ((abs(obj.id.hashCode()) % 997) / 997.0f)
            val rotationRad = seed * 6.2831855f

            wowProg.setVec3("uCenterEq", obj.eqX, obj.eqY, obj.eqZ)
            wowProg.setFloat("uAngularRadius", angularRadius)
            wowProg.setFloat("uRotationRad", rotationRad)
            wowProg.setInt("uKind", obj.kind.coerceIn(0, 2))
            wowProg.setVec3(
                "uTintColor",
                obj.r.coerceIn(0.1f, 1.2f),
                obj.g.coerceIn(0.1f, 1.2f),
                obj.b.coerceIn(0.1f, 1.2f),
            )
            wowProg.setFloat("uSeed", seed)
            wowProg.setFloat("uOpacity", modeOpacityScale * horAtten)

            GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
        }
        GLES30.glBindVertexArray(0)
    }

    private fun drawWowLabels(
        frame: WallpaperFrameContext,
        objects: List<DeepSkyObjectDef>,
        horizonFade: Float,
        camUpEqX: Float,
        camUpEqY: Float,
        camUpEqZ: Float,
        camForwardEqX: Float,
        camForwardEqY: Float,
        camForwardEqZ: Float,
    ) {
        val labelProg = glLabelProgram ?: return
        if (quadVaoId == 0) return

        val atlasTexId = labelAtlas.ensureAtlas(objects, Locale.getDefault())
        if (atlasTexId == 0) return

        val scaleMult = sanitizeFinite(
            frame.config.wowScaleMultiplier,
            WallpaperConfig.DEFAULT_WOW_SCALE,
        ).coerceIn(WallpaperConfig.MIN_WOW_SCALE, WallpaperConfig.MAX_WOW_SCALE)

        val minDim = min(viewportWidth, viewportHeight).coerceAtLeast(1).toFloat()
        val targetLabelHeightPx = (28.0f * (minDim / 1080.0f).coerceIn(0.65f, 1.8f))
        val halfHeightNdc = targetLabelHeightPx / viewportHeight.coerceAtLeast(1).toFloat()

        GLES30.glDisable(GLES30.GL_CULL_FACE)
        GLES30.glEnable(GLES30.GL_BLEND)
        // Premultiplied alpha Canvas bitmap blending
        GLES30.glBlendFunc(GLES30.GL_ONE, GLES30.GL_ONE_MINUS_SRC_ALPHA)

        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, atlasTexId)

        labelProg.use()
        labelProg.setMat4("uSkyViewProjMatrix", skyViewProjMatrix)
        labelProg.setInt("uAtlasTex", 0)
        val uvRectLoc = labelProg.uniformLocation("uUvRect")

        GLES30.glBindVertexArray(quadVaoId)
        for (i in objects.indices) {
            val obj = objects[i]
            val region = labelAtlas.regionFor(obj.id) ?: continue
            val cosView = obj.eqX * camForwardEqX + obj.eqY * camForwardEqY + obj.eqZ * camForwardEqZ
            if (cosView <= 0.12f) continue

            val horY = skyModelMatrix[1] * obj.eqX + skyModelMatrix[5] * obj.eqY + skyModelMatrix[9] * obj.eqZ
            if (horizonFade > 0.5f && horY < -0.16f) continue
            val horVis = if (horizonFade > 0.5f) smoothstep(-0.16f, 0.04f, horY) else 1.0f

            val modeAlpha = computeLabelAlpha(
                mode = frame.config.wowLabelMode,
                cosViewAngle = cosView,
                elapsedTimeSec = sanitizeFinite(frame.elapsedTimeSec),
                objectIndex = i,
            ) * horVis
            if (modeAlpha <= 0.01f) continue

            val baseRad = sanitizeFinite(obj.baseAngularRadiusRad, 0.035f).coerceIn(0.014f, 0.18f)
            val angularOffset = (baseRad * scaleMult * 0.78f).coerceIn(0.022f, 0.28f)
            val anchorX = obj.eqX - camUpEqX * angularOffset
            val anchorY = obj.eqY - camUpEqY * angularOffset
            val anchorZ = obj.eqZ - camUpEqZ * angularOffset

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

    private fun computeLabelAlpha(
        mode: WowLabelMode,
        cosViewAngle: Float,
        elapsedTimeSec: Float,
        objectIndex: Int,
    ): Float = when (mode) {
        // ON_AIM: smooth cone fade within 20° of view center (cos(20°) = 0.9397)
        WowLabelMode.ON_AIM -> {
            smoothstep(COS_AIM_OUTER_20_DEG, COS_AIM_INNER_10_DEG, cosViewAngle) * 0.94f
        }
        WowLabelMode.ALWAYS -> {
            smoothstep(0.16f, 0.48f, cosViewAngle) * 0.84f
        }
        // TIMED_PULSE: gentle 8s cycle with staggered per-object phase
        WowLabelMode.TIMED_PULSE -> {
            val cyclePos = ((elapsedTimeSec + objectIndex * 0.65f) % TIMED_PULSE_CYCLE_SEC)
                .let { if (it < 0f) it + TIMED_PULSE_CYCLE_SEC else it }
            val fadeIn = smoothstep(0.0f, 1.3f, cyclePos)
            val fadeOut = 1.0f - smoothstep(4.2f, 5.6f, cyclePos)
            fadeIn * fadeOut * smoothstep(0.16f, 0.48f, cosViewAngle) * 0.90f
        }
    }

    private fun ensureCoreProgramsLoaded() {
        if (shadersInitialized) return

        milkyWayProgram = ShaderProgram.fromAssets(
            context = appContext,
            vertexAssetPath = "shaders/milky_way.vert",
            fragmentAssetPath = "shaders/milky_way.frag",
        )
        starPointsProgram = ShaderProgram.fromAssets(
            context = appContext,
            vertexAssetPath = "shaders/starfield_points.vert",
            fragmentAssetPath = "shaders/starfield_points.frag",
        )
        wowObjectProgram = ShaderProgram.fromAssets(
            context = appContext,
            vertexAssetPath = "shaders/wow_object.vert",
            fragmentAssetPath = "shaders/wow_object.frag",
        )
        glLabelProgram = ShaderProgram.fromAssets(
            context = appContext,
            vertexAssetPath = "shaders/gl_label.vert",
            fragmentAssetPath = "shaders/gl_label.frag",
        )

        skyDomeMesh = SphereMesh(stacks = 32, slices = 64).also { it.upload() }
        createBillboardQuadBuffers()
        createDynamicPlanetBuffers()

        shadersInitialized = true
    }

    private fun createBillboardQuadBuffers() {
        val quadCoords = floatArrayOf(
            -1.0f, -1.0f,
            1.0f, -1.0f,
            -1.0f, 1.0f,
            1.0f, 1.0f,
        )
        val quadBuf = ByteBuffer
            .allocateDirect(quadCoords.size * BYTES_PER_FLOAT)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(quadCoords)
                position(0)
            }

        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        quadVaoId = vaos[0]

        val vbos = IntArray(1)
        GLES30.glGenBuffers(1, vbos, 0)
        quadVboId = vbos[0]

        GLES30.glBindVertexArray(quadVaoId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVboId)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            quadCoords.size * BYTES_PER_FLOAT,
            quadBuf,
            GLES30.GL_STATIC_DRAW,
        )
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 2, GLES30.GL_FLOAT, false, 2 * BYTES_PER_FLOAT, 0)
        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun createDynamicPlanetBuffers() {
        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        planetVaoId = vaos[0]

        val vbos = IntArray(1)
        GLES30.glGenBuffers(1, vbos, 0)
        planetVboId = vbos[0]

        GLES30.glBindVertexArray(planetVaoId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, planetVboId)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            MAX_DYNAMIC_BODIES * PLANET_STRIDE_BYTES,
            null,
            GLES30.GL_DYNAMIC_DRAW,
        )
        // location 0: vec3 aEqPos
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, PLANET_STRIDE_BYTES, 0)
        // location 1: float aVmag
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 1, GLES30.GL_FLOAT, false, PLANET_STRIDE_BYTES, 3 * BYTES_PER_FLOAT)
        // location 2: float aBvIndex
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, PLANET_STRIDE_BYTES, 4 * BYTES_PER_FLOAT)
        // location 3: vec3 aExplicitColor
        GLES30.glEnableVertexAttribArray(3)
        GLES30.glVertexAttribPointer(3, 3, GLES30.GL_FLOAT, false, PLANET_STRIDE_BYTES, 5 * BYTES_PER_FLOAT)

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
    }

    private fun ensureMilkyWayTextureLoaded(config: WallpaperConfig) {
        val targetMipSkip = max(0, config.textureQuality.mipSkip - 1)
        if (milkyWayTexId != 0 && loadedMilkyWayMipSkip == targetMipSkip) return

        if (milkyWayTexId != 0) {
            GLES30.glDeleteTextures(1, intArrayOf(milkyWayTexId), 0)
            milkyWayTexId = 0
        }

        milkyWayTexId = runCatching {
            loadSingleKtxTexture(appContext, ASSET_MILKY_WAY, 0, targetMipSkip)
        }.onFailure { t ->
            Log.w(TAG, "Milky Way KTX unavailable, continuing with #000000 backdrop", t)
        }.getOrDefault(0)
        loadedMilkyWayMipSkip = targetMipSkip
    }

    private fun ensureStarCatalogUploaded(config: WallpaperConfig) {
        val effectiveTier = if (config.isPreviewOverride) {
            StarCatalogTier.BSC5_STANDARD
        } else {
            config.starCatalogTier
        }
        if (loadedCatalogTier == effectiveTier) return

        // Release old VBO before uploading new catalog tier
        if (starVaoId != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(starVaoId), 0)
            starVaoId = 0
        }
        if (starVboId != 0) {
            GLES30.glDeleteBuffers(1, intArrayOf(starVboId), 0)
            starVboId = 0
        }
        loadedStarCount = 0
        loadedCatalogTier = effectiveTier

        val catalog = runCatching {
            starCatalogProvider.loadCatalog(appContext, effectiveTier)
        }.onFailure { t ->
            Log.w(TAG, "Star catalog load failed for $effectiveTier", t)
        }.getOrNull() ?: return

        val rawBuf = catalog.vertexFloatBuffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val availableStars = rawBuf.remaining() / STAR_STRIDE_BYTES
        val starCount = min(catalog.starCount, availableStars)
        if (starCount <= 0) return

        val uploadBytes = starCount * STAR_STRIDE_BYTES
        rawBuf.limit(rawBuf.position() + uploadBytes)
        val uploadSlice = rawBuf.slice().order(ByteOrder.LITTLE_ENDIAN)

        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        starVaoId = vaos[0]

        val vbos = IntArray(1)
        GLES30.glGenBuffers(1, vbos, 0)
        starVboId = vbos[0]

        GLES30.glBindVertexArray(starVaoId)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, starVboId)
        GLES30.glBufferData(
            GLES30.GL_ARRAY_BUFFER,
            uploadBytes,
            uploadSlice,
            GLES30.GL_STATIC_DRAW,
        )

        // 20-byte STR1 format: [eqX: f32, eqY: f32, eqZ: f32, vmag: f32, bvIndex: f32]
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, STAR_STRIDE_BYTES, 0)

        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 1, GLES30.GL_FLOAT, false, STAR_STRIDE_BYTES, 12)

        GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(2, 1, GLES30.GL_FLOAT, false, STAR_STRIDE_BYTES, 16)

        GLES30.glDisableVertexAttribArray(3)
        GLES30.glVertexAttrib3f(3, 1.0f, 1.0f, 1.0f)

        GLES30.glBindVertexArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)

        loadedStarCount = starCount
    }

    private fun getDeepSkyObjects(): List<DeepSkyObjectDef> {
        val existing = cachedDeepSkyObjects
        if (existing != null) return existing
        val loaded = runCatching { starCatalogProvider.deepSkyObjects() }.getOrDefault(emptyList())
        cachedDeepSkyObjects = loaded
        return loaded
    }

    private fun updatePlanetariumProjection(width: Int, height: Int, zoomFactor: Float) {
        val fovDeg = (PLANETARIUM_MIN_AXIS_FOV_DEG / zoomFactor.toDouble()).coerceIn(40.0, 74.0)
        EarthRenderer.computeAdaptivePerspective(
            outProjection = projectionMatrix,
            width = width,
            height = height,
            minAxisFovDeg = fovDeg,
            nearPlane = 0.05f,
            farPlane = 10.0f,
        )
    }

    private fun copyValidMat4OrIdentity(src: FloatArray, dst: FloatArray) {
        if (src.size < 16) {
            Matrix.setIdentityM(dst, 0)
            return
        }
        for (i in 0 until 16) {
            if (!src[i].isFinite()) {
                Matrix.setIdentityM(dst, 0)
                return
            }
            dst[i] = src[i]
        }
    }

    override fun release(contextLost: Boolean) {
        if (!contextLost) {
            if (milkyWayTexId != 0) {
                GLES30.glDeleteTextures(1, intArrayOf(milkyWayTexId), 0)
            }
            if (starVaoId != 0) {
                GLES30.glDeleteVertexArrays(1, intArrayOf(starVaoId), 0)
            }
            if (starVboId != 0) {
                GLES30.glDeleteBuffers(1, intArrayOf(starVboId), 0)
            }
            if (planetVaoId != 0) {
                GLES30.glDeleteVertexArrays(1, intArrayOf(planetVaoId), 0)
            }
            if (planetVboId != 0) {
                GLES30.glDeleteBuffers(1, intArrayOf(planetVboId), 0)
            }
            if (quadVaoId != 0) {
                GLES30.glDeleteVertexArrays(1, intArrayOf(quadVaoId), 0)
            }
            if (quadVboId != 0) {
                GLES30.glDeleteBuffers(1, intArrayOf(quadVboId), 0)
            }
        }

        milkyWayTexId = 0
        loadedMilkyWayMipSkip = -1

        starVaoId = 0
        starVboId = 0
        loadedStarCount = 0
        loadedCatalogTier = null

        planetVaoId = 0
        planetVboId = 0
        quadVaoId = 0
        quadVboId = 0

        labelAtlas.release(contextLost)

        skyDomeMesh?.release(contextLost)
        skyDomeMesh = null

        milkyWayProgram?.release(contextLost)
        milkyWayProgram = null

        starPointsProgram?.release(contextLost)
        starPointsProgram = null

        wowObjectProgram?.release(contextLost)
        wowObjectProgram = null

        glLabelProgram?.release(contextLost)
        glLabelProgram = null

        shadersInitialized = false
    }

    private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        val denom = (edge1 - edge0).takeIf { abs(it) > 1e-6f } ?: 1e-6f
        val t = ((x - edge0) / denom).coerceIn(0.0f, 1.0f)
        return t * t * (3.0f - 2.0f * t)
    }

    private fun sanitizeFinite(value: Float, default: Float = 0.0f): Float =
        if (value.isFinite()) value else default

    companion object {
        private const val TAG = "EarthWallpaper"
        const val ASSET_MILKY_WAY: String = "textures/milky_way.ktx"

        private const val BYTES_PER_FLOAT: Int = 4
        // Compact STR1 record stride: 5 floats * 4 bytes = 20 bytes
        const val STAR_STRIDE_BYTES: Int = 20

        private const val PLANET_FLOATS_PER_VERTEX: Int = 8
        private const val PLANET_STRIDE_BYTES: Int = PLANET_FLOATS_PER_VERTEX * BYTES_PER_FLOAT
        private const val MAX_DYNAMIC_BODIES: Int = 16

        private const val BASE_PLANETARIUM_ELEVATION_DEG: Float = 40.0f
        private const val PLANETARIUM_MIN_AXIS_FOV_DEG: Double = 58.0
        private const val SWIPE_TO_SKY_YAW_SCALE: Float = 1.6f

        private const val MILKY_WAY_INTENSITY_PLANETARIUM: Float = 0.82f
        private const val MILKY_WAY_INTENSITY_BACKGROUND: Float = 0.62f

        private const val STAR_TWINKLE_AMOUNT: Float = 0.11f
        private const val PLANET_POINT_SCALE_BOOST: Float = 1.45f

        const val WOW_PARALLAX_DEPTH_MULTIPLIER: Float = 1.35f
        private const val TIMED_PULSE_CYCLE_SEC: Float = 8.0f

        // cos(20°) = 0.9396926, cos(10°) = 0.9848077
        private const val COS_AIM_OUTER_20_DEG: Float = 0.9396926f
        private const val COS_AIM_INNER_10_DEG: Float = 0.9848077f
    }
}
