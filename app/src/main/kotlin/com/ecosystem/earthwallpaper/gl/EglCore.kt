package com.ecosystem.earthwallpaper.gl

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.view.Surface

enum class SwapResult {
    OK,
    CONTEXT_LOST,
    SKIPPED,
}

class EglCore {
    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var pbufferSurface: EGLSurface = EGL14.EGL_NO_SURFACE

    val isContextReady: Boolean
        get() = eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT

    val hasWindowSurface: Boolean
        get() = windowSurface != EGL14.EGL_NO_SURFACE

    fun initContext(): Boolean {
        if (isContextReady) return true

        val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        if (display == null || display == EGL14.EGL_NO_DISPLAY) {
            return false
        }

        val version = IntArray(2)
        if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
            return false
        }

        val config = chooseConfig(display, includePbuffer = true, strictZeroSamples = true)
            ?: chooseConfig(display, includePbuffer = true, strictZeroSamples = false)
            ?: chooseConfig(display, includePbuffer = false, strictZeroSamples = false)
        if (config == null) {
            EGL14.eglTerminate(display)
            return false
        }

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION,
            3,
            EGL14.EGL_NONE,
        )
        val context = EGL14.eglCreateContext(
            display,
            config,
            EGL14.EGL_NO_CONTEXT,
            contextAttribs,
            0,
        )
        if (context == null || context == EGL14.EGL_NO_CONTEXT) {
            EGL14.eglTerminate(display)
            return false
        }

        eglDisplay = display
        eglConfig = config
        eglContext = context

        val pbufferAttribs = intArrayOf(
            EGL14.EGL_WIDTH,
            1,
            EGL14.EGL_HEIGHT,
            1,
            EGL14.EGL_NONE,
        )
        pbufferSurface = runCatching {
            EGL14.eglCreatePbufferSurface(display, config, pbufferAttribs, 0)
        }.getOrNull() ?: EGL14.EGL_NO_SURFACE

        if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(display, pbufferSurface, pbufferSurface, context)
        }
        return true
    }

    fun createWindowSurface(surface: Surface): Boolean {
        if (!isSurfaceValidSafe(surface)) {
            return false
        }
        releaseSurface()
        if (!isContextReady && !initContext()) {
            return false
        }

        val config = eglConfig ?: return false
        val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
        val created = try {
            EGL14.eglCreateWindowSurface(eglDisplay, config, surface, surfaceAttribs, 0)
        } catch (_: Throwable) {
            null
        }

        if (created == null || created == EGL14.EGL_NO_SURFACE) {
            if (EGL14.eglGetError() == EGL14.EGL_CONTEXT_LOST) {
                dropLostContext()
            }
            return false
        }

        windowSurface = created
        if (!EGL14.eglMakeCurrent(eglDisplay, windowSurface, windowSurface, eglContext)) {
            val err = EGL14.eglGetError()
            if (err == EGL14.EGL_CONTEXT_LOST) {
                dropLostContext()
            } else {
                releaseSurface()
            }
            return false
        }
        return true
    }

    fun makeCurrent(): Boolean {
        if (!isContextReady || windowSurface == EGL14.EGL_NO_SURFACE) {
            return false
        }
        if (!EGL14.eglMakeCurrent(eglDisplay, windowSurface, windowSurface, eglContext)) {
            if (EGL14.eglGetError() == EGL14.EGL_CONTEXT_LOST) {
                dropLostContext()
            }
            return false
        }
        return true
    }

    fun makeFallbackCurrent(): Boolean {
        if (!isContextReady) return false
        if (windowSurface != EGL14.EGL_NO_SURFACE) {
            return makeCurrent()
        }
        if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
            if (EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)) {
                return true
            }
            if (EGL14.eglGetError() == EGL14.EGL_CONTEXT_LOST) {
                dropLostContext()
            }
        }
        return false
    }

    /**
     * Releases ONLY the window [EGLSurface] while keeping [EGLContext] (and loaded 4K KTX textures)
     * resident in VRAM across Samsung One UI 8.0 AOD <-> Lock <-> Home surface transitions.
     */
    fun releaseSurface() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && windowSurface != EGL14.EGL_NO_SURFACE) {
            if (isContextReady && pbufferSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(eglDisplay, pbufferSurface, pbufferSurface, eglContext)
            } else {
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
            }
            runCatching { EGL14.eglDestroySurface(eglDisplay, windowSurface) }
        }
        windowSurface = EGL14.EGL_NO_SURFACE
    }

    fun swapBuffers(presentationTimeNanos: Long): SwapResult {
        if (!isContextReady || windowSurface == EGL14.EGL_NO_SURFACE) {
            return SwapResult.SKIPPED
        }

        EGLExt.eglPresentationTimeANDROID(eglDisplay, windowSurface, presentationTimeNanos)
        if (EGL14.eglSwapBuffers(eglDisplay, windowSurface)) {
            return SwapResult.OK
        }

        return when (EGL14.eglGetError()) {
            EGL14.EGL_CONTEXT_LOST -> {
                dropLostContext()
                SwapResult.CONTEXT_LOST
            }
            EGL14.EGL_BAD_SURFACE,
            EGL14.EGL_BAD_NATIVE_WINDOW,
            EGL14.EGL_BAD_ALLOC -> {
                releaseSurface()
                SwapResult.SKIPPED
            }
            else -> SwapResult.SKIPPED
        }
    }

    /**
     * Drops dead EGL handles after [EGL14.EGL_CONTEXT_LOST] without touching dead GL object IDs.
     */
    fun dropLostContext() {
        val dpy = eglDisplay
        if (dpy != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(
                    dpy,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
            }
            if (windowSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(dpy, windowSurface) }
            }
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(dpy, pbufferSurface) }
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(dpy, eglContext) }
            }
        }
        windowSurface = EGL14.EGL_NO_SURFACE
        pbufferSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglConfig = null
    }

    fun release() {
        val dpy = eglDisplay
        if (dpy != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(
                    dpy,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT,
                )
            }
            if (windowSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(dpy, windowSurface) }
            }
            if (pbufferSurface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(dpy, pbufferSurface) }
            }
            if (eglContext != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(dpy, eglContext) }
            }
            runCatching { EGL14.eglReleaseThread() }
            runCatching { EGL14.eglTerminate(dpy) }
        }
        windowSurface = EGL14.EGL_NO_SURFACE
        pbufferSurface = EGL14.EGL_NO_SURFACE
        eglContext = EGL14.EGL_NO_CONTEXT
        eglConfig = null
        eglDisplay = EGL14.EGL_NO_DISPLAY
    }

    private fun isSurfaceValidSafe(surface: Surface): Boolean =
        try {
            surface.isValid
        } catch (_: Throwable) {
            false
        }

    private fun chooseConfig(
        display: EGLDisplay,
        includePbuffer: Boolean,
        strictZeroSamples: Boolean,
    ): EGLConfig? {
        val surfaceType = if (includePbuffer) {
            EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT
        } else {
            EGL14.EGL_WINDOW_BIT
        }
        val attribs = if (strictZeroSamples) {
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, surfaceType,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 0,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_STENCIL_SIZE, 0,
                EGL14.EGL_SAMPLE_BUFFERS, 0,
                EGL14.EGL_SAMPLES, 0,
                EGL14.EGL_NONE,
            )
        } else {
            intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT_KHR,
                EGL14.EGL_SURFACE_TYPE, surfaceType,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 0,
                EGL14.EGL_DEPTH_SIZE, 16,
                EGL14.EGL_STENCIL_SIZE, 0,
                EGL14.EGL_NONE,
            )
        }
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        val ok = EGL14.eglChooseConfig(display, attribs, 0, configs, 0, configs.size, numConfigs, 0)
        return if (ok && numConfigs[0] > 0) configs[0] else null
    }

    companion object {
        const val EGL_OPENGL_ES3_BIT_KHR: Int = 0x0040
    }
}
