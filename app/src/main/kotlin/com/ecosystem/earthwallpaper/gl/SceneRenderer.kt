package com.ecosystem.earthwallpaper.gl

import com.ecosystem.earthwallpaper.model.WallpaperFrameContext

interface SceneRenderer {
    fun onSurfaceChanged(width: Int, height: Int)
    fun drawFrame(frame: WallpaperFrameContext)
    fun release(contextLost: Boolean)
}
