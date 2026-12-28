package com.ecosystem.earthwallpaper.gl

import com.ecosystem.earthwallpaper.model.WallpaperFrameContext
import com.ecosystem.earthwallpaper.settings.WallpaperConfig

/**
 * GL overlay drawn by `EarthRenderer` after clouds and atmosphere, in the local Earth frame
 * (`R_earth = 1.0f`). Mirrors `MarsOverlayLayer`.
 */
interface OrbitalOverlayLayer {
    fun onSurfaceChanged(width: Int, height: Int)

    fun drawOnEarth(
        frame: WallpaperFrameContext,
        earthModelMatrix: FloatArray,
        viewProjMatrix: FloatArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        sunX: Float,
        sunY: Float,
        sunZ: Float,
    )

    fun release(contextLost: Boolean)

    /** Called on the GL thread when settings change. */
    fun onConfigChangedOnGlThread(newConfig: WallpaperConfig) {}
}
