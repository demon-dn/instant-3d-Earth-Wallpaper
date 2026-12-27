package com.ecosystem.earthwallpaper.gl

import android.content.Context
import android.opengl.GLES30
import android.util.Log
import com.ecosystem.earthwallpaper.model.DeepSkyObjectDef
import com.ecosystem.earthwallpaper.model.EmptyStarCatalogProvider
import com.ecosystem.earthwallpaper.model.StarCatalogData
import com.ecosystem.earthwallpaper.model.StarCatalogProvider
import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.StarCatalogTier

/**
 * Phase 2 star background behind the 3D Earth composite. Draws without depth writes so the
 * opaque Earth (drawn afterwards) occludes it. All methods run on the owning GL thread.
 */
interface SkyBackgroundBackdrop {
    fun onSurfaceChanged(width: Int, height: Int)
    fun drawBackground(frame: WallpaperFrameContext, projectionMatrix: FloatArray, viewMatrix: FloatArray)
    fun release(contextLost: Boolean)
}

/**
 * Self-contained procedural fallback: full-screen triangle with `shaders/stars.{vert,frag}`,
 * zero dependency on the `STR1` star catalogs.
 */
class ProceduralStubSkyBackdrop(context: Context) : SkyBackgroundBackdrop {
    private val appContext: Context = context.applicationContext

    private var program: ShaderProgram? = null
    private var programFailed: Boolean = false
    private var emptyVaoId: Int = 0
    private var viewportWidth: Int = 0
    private var viewportHeight: Int = 0

    override fun onSurfaceChanged(width: Int, height: Int) {
        viewportWidth = width.coerceAtLeast(0)
        viewportHeight = height.coerceAtLeast(0)
    }

    override fun drawBackground(frame: WallpaperFrameContext, projectionMatrix: FloatArray, viewMatrix: FloatArray) {
        if (viewportWidth <= 0 || viewportHeight <= 0) return
        val prog = ensureProgram() ?: return

        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthMask(false)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glDisable(GLES30.GL_CULL_FACE)

        prog.use()
        prog.setVec2("uResolution", viewportWidth.toFloat(), viewportHeight.toFloat())
        prog.setVec2("uParallaxOffset", finiteOrZero(frame.parallax.starParallaxX), finiteOrZero(frame.parallax.starParallaxY))
        prog.setFloat("uTimeSec", finiteOrZero(frame.elapsedTimeSec))

        GLES30.glBindVertexArray(emptyVaoId)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
        GLES30.glBindVertexArray(0)

        GLES30.glDepthMask(true)
    }

    override fun release(contextLost: Boolean) {
        program?.release(contextLost)
        program = null
        if (!contextLost && emptyVaoId != 0) {
            GLES30.glDeleteVertexArrays(1, intArrayOf(emptyVaoId), 0)
        }
        emptyVaoId = 0
        programFailed = false
    }

    private fun ensureProgram(): ShaderProgram? {
        program?.let { return it }
        if (programFailed) return null
        return runCatching {
            ShaderProgram.fromAssets(appContext, VERTEX_ASSET, FRAGMENT_ASSET)
        }.onFailure { t ->
            programFailed = true
            Log.w(TAG, "Procedural stub sky shader failed", t)
        }.getOrNull()?.also { created ->
            val vaos = IntArray(1)
            GLES30.glGenVertexArrays(1, vaos, 0)
            emptyVaoId = vaos[0]
            program = created
        }
    }

    private fun finiteOrZero(value: Float): Float = if (value.isFinite()) value else 0f

    private companion object {
        const val TAG = "EarthWallpaper"
        const val VERTEX_ASSET = "shaders/stars.vert"
        const val FRAGMENT_ASSET = "shaders/stars.frag"
    }
}

/**
 * Main backdrop: reuses Phase 2 [StarfieldRenderer] in `EQUATORIAL_BACKGROUND` space
 * (catalog, Milky Way, Wow-layer and labels settings). Falls back to [ProceduralStubSkyBackdrop]
 * when the provider is [EmptyStarCatalogProvider] or the catalog loaded `0` stars / failed.
 */
class StarfieldBackdropAdapter(
    context: Context,
    starCatalogProvider: StarCatalogProvider,
    loadSingleKtxTexture: (Context, String, Int, Int) -> Int,
) : SkyBackgroundBackdrop {

    private val countingProvider: CountingStarCatalogProvider? =
        if (starCatalogProvider === EmptyStarCatalogProvider) null else CountingStarCatalogProvider(starCatalogProvider)

    private val starfield: StarfieldRenderer? = countingProvider?.let { provider ->
        StarfieldRenderer(
            context = context,
            renderSpace = SkyRenderSpace.EQUATORIAL_BACKGROUND,
            starCatalogProvider = provider,
            loadSingleKtxTexture = loadSingleKtxTexture,
        )
    }

    private val fallback = ProceduralStubSkyBackdrop(context)

    /** `true` once the catalog load attempt produced no stars (empty, failed, or `Empty` provider). */
    val isUsingFallback: Boolean
        get() = countingProvider?.hasNoStars ?: true

    override fun onSurfaceChanged(width: Int, height: Int) {
        starfield?.onSurfaceChanged(width, height)
        fallback.onSurfaceChanged(width, height)
    }

    override fun drawBackground(frame: WallpaperFrameContext, projectionMatrix: FloatArray, viewMatrix: FloatArray) {
        val renderer = starfield
        if (renderer != null && !isUsingFallback) {
            // The first call triggers the lazy catalog load inside StarfieldRenderer.
            renderer.drawSkyBackground(frame, projectionMatrix, viewMatrix)
            if (!isUsingFallback) return
        }
        fallback.drawBackground(frame, projectionMatrix, viewMatrix)
    }

    override fun release(contextLost: Boolean) {
        starfield?.release(contextLost)
        fallback.release(contextLost)
        // StarfieldRenderer reloads the catalog after release, so re-evaluate on the next load.
        countingProvider?.reset()
    }
}

/** Counts loaded stars without touching private [StarfieldRenderer] state. GL-thread confined. */
internal class CountingStarCatalogProvider(
    private val delegate: StarCatalogProvider,
) : StarCatalogProvider {
    private var loadAttempted: Boolean = false
    private var lastStarCount: Int = 0
    private var lastLoadFailed: Boolean = false

    val hasNoStars: Boolean
        get() = loadAttempted && (lastLoadFailed || lastStarCount <= 0)

    override fun loadCatalog(context: Context, tier: StarCatalogTier): StarCatalogData {
        loadAttempted = true
        return try {
            delegate.loadCatalog(context, tier).also { catalog ->
                lastStarCount = catalog.starCount
                lastLoadFailed = false
            }
        } catch (t: Throwable) {
            lastStarCount = 0
            lastLoadFailed = true
            throw t
        }
    }

    override fun deepSkyObjects(): List<DeepSkyObjectDef> = delegate.deepSkyObjects()

    fun reset() {
        loadAttempted = false
        lastStarCount = 0
        lastLoadFailed = false
    }
}
