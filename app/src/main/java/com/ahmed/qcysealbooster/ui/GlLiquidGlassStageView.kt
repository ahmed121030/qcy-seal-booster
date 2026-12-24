package com.ahmed.qcysealbooster.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.view.TextureView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Full-GPU OpenGL ES 2.0/3.0 Liquid Glass compositor for Android 9-12 (including Android 11 / API 30).
 *
 * Replaces single-core CPU backdrop capture + blur + chromatic dispersion with:
 * - Pass 1 (GPU FBO @ 0.72x): Live plasma waves, perspective grid, orbital rings, 28 particles & album art
 * - Pass 2-3 (GPU ping-pong FBO @ 0.25x): Dual-iteration separable Gaussian GPU blur
 * - Pass 4-5 (Screen EGLSurface): Rounded-box SDF refractive lenses + RGB dispersion + specular rims
 */
class GlLiquidGlassStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : TextureView(context, attrs, defStyleAttr), TextureView.SurfaceTextureListener {

    private val lock = Object()

    @Volatile
    private var stageEnabled = false

    @Volatile
    private var windowPaused = false

    @Volatile
    var glRendererName: String = "GLES20"
        private set

    // Visual state read by GLThread under minimal contention
    @Volatile
    private var targetActive = false

    @Volatile
    private var targetEnergy = 0.25f

    @Volatile
    private var targetAmoled = true

    @Volatile
    private var scrollOffsetPx = 0f

    // Glass quads double buffer
    private val quadDataA = FloatArray(GlassRenderData.MAX_GLASS_QUADS * GlassRenderData.STRIDE)
    private val quadDataB = FloatArray(GlassRenderData.MAX_GLASS_QUADS * GlassRenderData.STRIDE)
    private val glLocalQuads = FloatArray(GlassRenderData.MAX_GLASS_QUADS * GlassRenderData.STRIDE)

    @Volatile
    private var frontQuads = quadDataA

    @Volatile
    private var quadCount = 0

    // Album art bitmap hand-off (owned/recycled strictly after GL upload)
    private var pendingArtBitmap: Bitmap? = null
    private var pendingArtClear = false
    private var pendingArtAspect = 1f

    private var surfaceTextureRef: SurfaceTexture? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var surfaceChanged = false

    private var glThread: GlRenderThread? = null

    init {
        isOpaque = true
        surfaceTextureListener = this
    }

    fun setStageEnabled(enabled: Boolean) {
        synchronized(lock) {
            if (stageEnabled == enabled) return
            stageEnabled = enabled
            lock.notifyAll()
        }
    }

    fun setVisualState(active: Boolean, energyPercent: Int, amoledMode: Boolean) {
        targetActive = active
        targetEnergy = (energyPercent.coerceIn(0, 100) / 100f)
        targetAmoled = amoledMode
    }

    fun setScrollOffsetPx(scrollY: Int) {
        scrollOffsetPx = scrollY.toFloat()
    }

    fun setWindowPaused(paused: Boolean) {
        synchronized(lock) {
            windowPaused = paused
            lock.notifyAll()
        }
    }

    fun updateGlassQuads(sourceBuffer: FloatArray, count: Int) {
        val safeCount = count.coerceIn(0, GlassRenderData.MAX_GLASS_QUADS)
        val back = if (frontQuads === quadDataA) quadDataB else quadDataA
        if (safeCount > 0) {
            System.arraycopy(sourceBuffer, 0, back, 0, safeCount * GlassRenderData.STRIDE)
        }
        synchronized(lock) {
            quadCount = safeCount
            frontQuads = back
        }
    }

    fun setAlbumArt(bitmap: Bitmap?) {
        val scaledCopy: Bitmap?
        val aspect: Float
        if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
            aspect = bitmap.width.toFloat() / bitmap.height.toFloat()
            val maxDim = 320
            val w: Int
            val h: Int
            if (bitmap.width >= bitmap.height) {
                w = maxDim
                h = max(1, (maxDim / aspect).roundToInt())
            } else {
                h = maxDim
                w = max(1, (maxDim * aspect).roundToInt())
            }
            scaledCopy = try {
                Bitmap.createScaledBitmap(bitmap, w, h, true)
            } catch (_: Throwable) {
                null
            }
        } else {
            scaledCopy = null
            aspect = 1f
        }

        synchronized(lock) {
            val prev = pendingArtBitmap
            pendingArtBitmap = scaledCopy
            pendingArtClear = (scaledCopy == null)
            pendingArtAspect = aspect
            if (prev != null && !prev.isRecycled && prev !== bitmap) {
                prev.recycle()
            }
            lock.notifyAll()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startThreadIfNeeded()
    }

    override fun onDetachedFromWindow() {
        stopThread()
        super.onDetachedFromWindow()
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        synchronized(lock) {
            surfaceTextureRef = surface
            surfaceWidth = width
            surfaceHeight = height
            surfaceChanged = true
            lock.notifyAll()
        }
        startThreadIfNeeded()
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        synchronized(lock) {
            surfaceTextureRef = surface
            surfaceWidth = width
            surfaceHeight = height
            surfaceChanged = true
            lock.notifyAll()
        }
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        synchronized(lock) {
            surfaceTextureRef = null
            surfaceWidth = 0
            surfaceHeight = 0
            surfaceChanged = true
            lock.notifyAll()
        }
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun startThreadIfNeeded() {
        if (glThread != null) return
        val thread = GlRenderThread()
        glThread = thread
        thread.start()
    }

    private fun stopThread() {
        val thread = glThread ?: return
        thread.requestExit()
        try {
            thread.join(700L)
        } catch (_: InterruptedException) {
        }
        glThread = null
        synchronized(lock) {
            pendingArtBitmap?.let { if (!it.isRecycled) it.recycle() }
            pendingArtBitmap = null
        }
    }

    private inner class GlRenderThread : Thread("QcyGlGlassThread") {
        @Volatile
        private var shouldExit = false

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var eglConfig: EGLConfig? = null

        private var fullQuadBuf: FloatBuffer? = null
        private var unitQuadBuf: FloatBuffer? = null

        // Programs
        private var progBackdrop = 0
        private var progBlur = 0
        private var progBlit = 0
        private var progLens = 0
        private var progScrim = 0

        // Uniform & Attr handles (cached at init)
        private var bdAttrPos = -1
        private var bdUniRes = -1
        private var bdUniTime = -1
        private var bdUniEnergy = -1
        private var bdUniActive = -1
        private var bdUniAmoled = -1
        private var bdUniScrollY = -1
        private var bdUniHasArt = -1
        private var bdUniArtAspect = -1
        private var bdUniArtTex = -1

        private var blurAttrPos = -1
        private var blurUniTex = -1
        private var blurUniStep = -1

        private var blitAttrPos = -1
        private var blitUniTex = -1

        private var lensAttrPos = -1
        private var lensUniRes = -1
        private var lensUniRect = -1
        private var lensUniSize = -1
        private var lensUniRadii = -1
        private var lensUniTint = -1
        private var lensUniBevel = -1
        private var lensUniRefract = -1
        private var lensUniDispersion = -1
        private var lensUniShadowPad = -1
        private var lensUniAlpha = -1
        private var lensUniSharpTex = -1
        private var lensUniBlurTex = -1

        private var scrimAttrPos = -1
        private var scrimUniFlip = -1

        // FBOs & Textures
        private var fboSharp = 0
        private var texSharp = 0
        private var sharpW = 0
        private var sharpH = 0

        private var fboBlurA = 0
        private var texBlurA = 0
        private var fboBlurB = 0
        private var texBlurB = 0
        private var blurW = 0
        private var blurH = 0

        private var texArt = 0
        private var hasArtTex = false
        private var currentArtAspect = 1f

        private var smoothActive = 0f
        private var smoothEnergy = 0.25f
        private var lastFrameMs = SystemClock.uptimeMillis()

        fun requestExit() {
            shouldExit = true
            synchronized(lock) { lock.notifyAll() }
        }

        override fun run() {
            try {
                guardedRun()
            } catch (t: Throwable) {
                Log.w(TAG, "GL render loop exited: ${t.message}")
            } finally {
                releaseGlResources()
            }
        }

        private fun guardedRun() {
            var currentSurface: SurfaceTexture? = null
            var curW = 0
            var curH = 0

            while (!shouldExit) {
                var needsSurfaceRecreate = false
                var localArt: Bitmap? = null
                var clearArt = false
                var localArtAspect = currentArtAspect
                var localCount: Int
                var enabledNow: Boolean
                var localScrollY: Float

                synchronized(lock) {
                    while (!shouldExit && (surfaceTextureRef == null || !stageEnabled || windowPaused || surfaceWidth <= 0 || surfaceHeight <= 0)) {
                        lock.wait()
                    }
                    if (shouldExit) return

                    enabledNow = stageEnabled
                    val st = surfaceTextureRef
                    if (surfaceChanged || st !== currentSurface || curW != surfaceWidth || curH != surfaceHeight) {
                        currentSurface = st
                        curW = surfaceWidth
                        curH = surfaceHeight
                        surfaceChanged = false
                        needsSurfaceRecreate = true
                    }

                    localArt = pendingArtBitmap
                    pendingArtBitmap = null
                    clearArt = pendingArtClear
                    pendingArtClear = false
                    localArtAspect = pendingArtAspect

                    localCount = quadCount
                    if (localCount > 0) {
                        System.arraycopy(frontQuads, 0, glLocalQuads, 0, localCount * GlassRenderData.STRIDE)
                    }
                    localScrollY = scrollOffsetPx
                }

                if (!enabledNow || currentSurface == null || curW <= 0 || curH <= 0) continue

                if (eglDisplay == EGL14.EGL_NO_DISPLAY) {
                    if (!initEgl()) {
                        Thread.sleep(250)
                        continue
                    }
                }

                if (needsSurfaceRecreate || eglSurface == EGL14.EGL_NO_SURFACE) {
                    if (!createWindowSurface(currentSurface!!)) {
                        Thread.sleep(60)
                        continue
                    }
                    ensurePrograms()
                    resizeFbos(curW, curH)
                } else {
                    if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                        destroyWindowSurface()
                        continue
                    }
                }

                // Upload updated album art on GL thread, then immediately release temporary bitmap.
                if (clearArt) {
                    hasArtTex = false
                }
                if (localArt != null) {
                    uploadAlbumArt(localArt!!, localArtAspect)
                    if (!localArt!!.isRecycled) localArt!!.recycle()
                }

                val nowMs = SystemClock.uptimeMillis()
                val dt = ((nowMs - lastFrameMs) / 1000f).coerceIn(0.001f, 0.05f)
                lastFrameMs = nowMs
                val tSec = (nowMs % 3600000L) / 1000f

                val tgtAct = if (targetActive) 1f else 0f
                smoothActive += (tgtAct - smoothActive) * (dt * 6f).coerceIn(0.05f, 1f)
                smoothEnergy += (targetEnergy - smoothEnergy) * (dt * 6f).coerceIn(0.05f, 1f)
                val amoledFlag = if (targetAmoled) 1f else 0f

                renderFrame(curW, curH, tSec, smoothActive, smoothEnergy, amoledFlag, localScrollY, localCount)
                EGL14.eglSwapBuffers(eglDisplay, eglSurface)
            }
        }

        private fun initEgl(): Boolean {
            val dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (dpy == EGL14.EGL_NO_DISPLAY) return false
            val version = IntArray(2)
            if (!EGL14.eglInitialize(dpy, version, 0, version, 1)) return false

            val configSpec = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 0,
                EGL14.EGL_STENCIL_SIZE, 0,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfig = IntArray(1)
            if (!EGL14.eglChooseConfig(dpy, configSpec, 0, configs, 0, 1, numConfig, 0) || numConfig[0] <= 0) {
                return false
            }
            val cfg = configs[0] ?: return false
            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            val ctx = EGL14.eglCreateContext(dpy, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (ctx == null || ctx == EGL14.EGL_NO_CONTEXT) return false

            eglDisplay = dpy
            eglConfig = cfg
            eglContext = ctx
            return true
        }

        private fun createWindowSurface(surface: SurfaceTexture): Boolean {
            destroyWindowSurface()
            val cfg = eglConfig ?: return false
            val surfAttribs = intArrayOf(EGL14.EGL_NONE)
            val surf = EGL14.eglCreateWindowSurface(eglDisplay, cfg, surface, surfAttribs, 0)
            if (surf == null || surf == EGL14.EGL_NO_SURFACE) return false
            if (!EGL14.eglMakeCurrent(eglDisplay, surf, surf, eglContext)) {
                EGL14.eglDestroySurface(eglDisplay, surf)
                return false
            }
            EGL14.eglSwapInterval(eglDisplay, 1)
            eglSurface = surf

            val renderer = GLES20.glGetString(GLES20.GL_RENDERER)?.trim().orEmpty()
            if (renderer.isNotEmpty()) {
                glRendererName = renderer
            }
            return true
        }

        private fun ensurePrograms() {
            if (fullQuadBuf == null) {
                val full = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
                fullQuadBuf = ByteBuffer.allocateDirect(full.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                    put(full)
                    position(0)
                }
                val unit = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
                unitQuadBuf = ByteBuffer.allocateDirect(unit.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                    put(unit)
                    position(0)
                }
            }

            if (progBackdrop == 0) {
                progBackdrop = linkProgram(QUAD_VS, BACKDROP_FS)
                bdAttrPos = GLES20.glGetAttribLocation(progBackdrop, "aPos")
                bdUniRes = GLES20.glGetUniformLocation(progBackdrop, "uResolution")
                bdUniTime = GLES20.glGetUniformLocation(progBackdrop, "uTime")
                bdUniEnergy = GLES20.glGetUniformLocation(progBackdrop, "uEnergy")
                bdUniActive = GLES20.glGetUniformLocation(progBackdrop, "uActive")
                bdUniAmoled = GLES20.glGetUniformLocation(progBackdrop, "uAmoled")
                bdUniScrollY = GLES20.glGetUniformLocation(progBackdrop, "uScrollY")
                bdUniHasArt = GLES20.glGetUniformLocation(progBackdrop, "uHasArt")
                bdUniArtAspect = GLES20.glGetUniformLocation(progBackdrop, "uArtAspect")
                bdUniArtTex = GLES20.glGetUniformLocation(progBackdrop, "uArtTex")
            }

            if (progBlur == 0) {
                progBlur = linkProgram(QUAD_VS, BLUR_FS)
                blurAttrPos = GLES20.glGetAttribLocation(progBlur, "aPos")
                blurUniTex = GLES20.glGetUniformLocation(progBlur, "uTex")
                blurUniStep = GLES20.glGetUniformLocation(progBlur, "uTexelStep")
            }

            if (progBlit == 0) {
                progBlit = linkProgram(QUAD_VS, BLIT_FS)
                blitAttrPos = GLES20.glGetAttribLocation(progBlit, "aPos")
                blitUniTex = GLES20.glGetUniformLocation(progBlit, "uTex")
            }

            if (progLens == 0) {
                progLens = linkProgram(LENS_VS, LENS_FS)
                lensAttrPos = GLES20.glGetAttribLocation(progLens, "aUnitPos")
                lensUniRes = GLES20.glGetUniformLocation(progLens, "uResolution")
                lensUniRect = GLES20.glGetUniformLocation(progLens, "uRect")
                lensUniSize = GLES20.glGetUniformLocation(progLens, "uSizePx")
                lensUniRadii = GLES20.glGetUniformLocation(progLens, "uRadii")
                lensUniTint = GLES20.glGetUniformLocation(progLens, "uTintColor")
                lensUniBevel = GLES20.glGetUniformLocation(progLens, "uBevelPx")
                lensUniRefract = GLES20.glGetUniformLocation(progLens, "uRefractPx")
                lensUniDispersion = GLES20.glGetUniformLocation(progLens, "uDispersion")
                lensUniShadowPad = GLES20.glGetUniformLocation(progLens, "uShadowPad")
                lensUniAlpha = GLES20.glGetUniformLocation(progLens, "uAlpha")
                lensUniSharpTex = GLES20.glGetUniformLocation(progLens, "uSharpTex")
                lensUniBlurTex = GLES20.glGetUniformLocation(progLens, "uBlurTex")
            }

            if (progScrim == 0) {
                progScrim = linkProgram(QUAD_VS, SCRIM_FS)
                scrimAttrPos = GLES20.glGetAttribLocation(progScrim, "aPos")
                scrimUniFlip = GLES20.glGetUniformLocation(progScrim, "uIsTop")
            }
        }

        private fun resizeFbos(w: Int, h: Int) {
            destroyFbos()

            sharpW = (w * 0.72f).roundToInt().coerceIn(240, 1280)
            sharpH = (h * 0.72f).roundToInt().coerceIn(320, 2200)
            val sharpPair = createFboPair(sharpW, sharpH)
            fboSharp = sharpPair[0]
            texSharp = sharpPair[1]

            blurW = (w * 0.25f).roundToInt().coerceIn(96, 480)
            blurH = (h * 0.25f).roundToInt().coerceIn(128, 720)
            val pairA = createFboPair(blurW, blurH)
            fboBlurA = pairA[0]
            texBlurA = pairA[1]

            val pairB = createFboPair(blurW, blurH)
            fboBlurB = pairB[0]
            texBlurB = pairB[1]
        }

        private fun createFboPair(w: Int, h: Int): IntArray {
            val fbos = IntArray(1)
            val texs = IntArray(1)
            GLES20.glGenFramebuffers(1, fbos, 0)
            GLES20.glGenTextures(1, texs, 0)

            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texs[0])
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbos[0])
            GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, texs[0], 0)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            return intArrayOf(fbos[0], texs[0])
        }

        private fun uploadAlbumArt(bmp: Bitmap, aspect: Float) {
            if (texArt == 0) {
                val ids = IntArray(1)
                GLES20.glGenTextures(1, ids, 0)
                texArt = ids[0]
            }
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texArt)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
            currentArtAspect = aspect
            hasArtTex = true
        }

        private fun renderFrame(
            screenW: Int,
            screenH: Int,
            tSec: Float,
            act: Float,
            energy: Float,
            amoled: Float,
            scrollY: Float,
            count: Int
        ) {
            val fullBuf = fullQuadBuf ?: return
            val unitBuf = unitQuadBuf ?: return

            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)

            // 1. Render sharp animated backdrop (waves, grid, stars, rings, album art) into sharpFbo
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboSharp)
            GLES20.glViewport(0, 0, sharpW, sharpH)
            GLES20.glUseProgram(progBackdrop)
            GLES20.glUniform2f(bdUniRes, sharpW.toFloat(), sharpH.toFloat())
            GLES20.glUniform1f(bdUniTime, tSec)
            GLES20.glUniform1f(bdUniEnergy, energy)
            GLES20.glUniform1f(bdUniActive, act)
            GLES20.glUniform1f(bdUniAmoled, amoled)
            GLES20.glUniform1f(bdUniScrollY, scrollY)
            GLES20.glUniform1f(bdUniHasArt, if (hasArtTex && texArt != 0) 1f else 0f)
            GLES20.glUniform1f(bdUniArtAspect, currentArtAspect)
            if (hasArtTex && texArt != 0) {
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texArt)
                GLES20.glUniform1i(bdUniArtTex, 0)
            }
            fullBuf.position(0)
            GLES20.glEnableVertexAttribArray(bdAttrPos)
            GLES20.glVertexAttribPointer(bdAttrPos, 2, GLES20.GL_FLOAT, false, 0, fullBuf)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(bdAttrPos)

            // 2. Dual-pass Separable GPU Gaussian Blur (sharp -> blurA -> blurB -> blurA -> blurB)
            GLES20.glViewport(0, 0, blurW, blurH)
            GLES20.glUseProgram(progBlur)
            fullBuf.position(0)
            GLES20.glEnableVertexAttribArray(blurAttrPos)
            GLES20.glVertexAttribPointer(blurAttrPos, 2, GLES20.GL_FLOAT, false, 0, fullBuf)

            // Iter 1 H: sharp -> blurA
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboBlurA)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texSharp)
            GLES20.glUniform1i(blurUniTex, 0)
            GLES20.glUniform2f(blurUniStep, 1.35f / blurW.toFloat(), 0f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // Iter 1 V: blurA -> blurB
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboBlurB)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texBlurA)
            GLES20.glUniform2f(blurUniStep, 0f, 1.35f / blurH.toFloat())
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // Iter 2 H: blurB -> blurA (creamy iOS frosted diffusion)
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboBlurA)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texBlurB)
            GLES20.glUniform2f(blurUniStep, 1.85f / blurW.toFloat(), 0f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            // Iter 2 V: blurA -> blurB
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboBlurB)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texBlurA)
            GLES20.glUniform2f(blurUniStep, 0f, 1.85f / blurH.toFloat())
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(blurAttrPos)

            // 3. Blit sharp backdrop to Window FBO 0
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glViewport(0, 0, screenW, screenH)
            GLES20.glUseProgram(progBlit)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texSharp)
            GLES20.glUniform1i(blitUniTex, 0)
            fullBuf.position(0)
            GLES20.glEnableVertexAttribArray(blitAttrPos)
            GLES20.glVertexAttribPointer(blitAttrPos, 2, GLES20.GL_FLOAT, false, 0, fullBuf)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(blitAttrPos)

            // 4. Composite all visible Liquid Glass rounded lenses with bevel refraction + RGB chromatic dispersion
            if (count > 0) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

                GLES20.glUseProgram(progLens)
                GLES20.glUniform2f(lensUniRes, screenW.toFloat(), screenH.toFloat())
                val shadowPad = max(8f, resources.displayMetrics.density * 5f)
                GLES20.glUniform1f(lensUniShadowPad, shadowPad)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texSharp)
                GLES20.glUniform1i(lensUniSharpTex, 0)

                GLES20.glActiveTexture(GLES20.GL_TEXTURE1)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texBlurB)
                GLES20.glUniform1i(lensUniBlurTex, 1)

                unitBuf.position(0)
                GLES20.glEnableVertexAttribArray(lensAttrPos)
                GLES20.glVertexAttribPointer(lensAttrPos, 2, GLES20.GL_FLOAT, false, 0, unitBuf)

                for (i in 0 until count) {
                    val b = i * GlassRenderData.STRIDE
                    val left = glLocalQuads[b + GlassRenderData.IDX_LEFT]
                    val top = glLocalQuads[b + GlassRenderData.IDX_TOP]
                    val right = glLocalQuads[b + GlassRenderData.IDX_RIGHT]
                    val bottom = glLocalQuads[b + GlassRenderData.IDX_BOTTOM]
                    val w = right - left
                    val h = bottom - top
                    if (w <= 1f || h <= 1f) continue

                    GLES20.glUniform4f(lensUniRect, left, top, right, bottom)
                    GLES20.glUniform2f(lensUniSize, w, h)
                    GLES20.glUniform4f(
                        lensUniRadii,
                        glLocalQuads[b + GlassRenderData.IDX_RAD_TL],
                        glLocalQuads[b + GlassRenderData.IDX_RAD_TR],
                        glLocalQuads[b + GlassRenderData.IDX_RAD_BR],
                        glLocalQuads[b + GlassRenderData.IDX_RAD_BL]
                    )
                    GLES20.glUniform4f(
                        lensUniTint,
                        glLocalQuads[b + GlassRenderData.IDX_TINT_R],
                        glLocalQuads[b + GlassRenderData.IDX_TINT_G],
                        glLocalQuads[b + GlassRenderData.IDX_TINT_B],
                        glLocalQuads[b + GlassRenderData.IDX_TINT_A]
                    )
                    GLES20.glUniform1f(lensUniBevel, glLocalQuads[b + GlassRenderData.IDX_BEVEL])
                    GLES20.glUniform1f(lensUniRefract, glLocalQuads[b + GlassRenderData.IDX_REFRACT])
                    GLES20.glUniform1f(lensUniDispersion, glLocalQuads[b + GlassRenderData.IDX_DISPERSION])
                    GLES20.glUniform1f(lensUniAlpha, glLocalQuads[b + GlassRenderData.IDX_ALPHA])
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                }
                GLES20.glDisableVertexAttribArray(lensAttrPos)

                // 5. Subtle top & bottom frosted edge gradient scrims matching ScrollEdgeBlurView
                GLES20.glUseProgram(progScrim)
                fullBuf.position(0)
                GLES20.glEnableVertexAttribArray(scrimAttrPos)
                GLES20.glVertexAttribPointer(scrimAttrPos, 2, GLES20.GL_FLOAT, false, 0, fullBuf)
                val edgeH = (resources.displayMetrics.density * 26f).roundToInt().coerceIn(24, screenH / 8)
                GLES20.glViewport(0, screenH - edgeH, screenW, edgeH)
                GLES20.glUniform1f(scrimUniFlip, 1f)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glViewport(0, 0, screenW, edgeH)
                GLES20.glUniform1f(scrimUniFlip, 0f)
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GLES20.glDisableVertexAttribArray(scrimAttrPos)
                GLES20.glViewport(0, 0, screenW, screenH)

                GLES20.glDisable(GLES20.GL_BLEND)
            }
        }

        private fun destroyFbos() {
            val fbos = intArrayOf(fboSharp, fboBlurA, fboBlurB)
            GLES20.glDeleteFramebuffers(fbos.size, fbos, 0)
            val texs = intArrayOf(texSharp, texBlurA, texBlurB)
            GLES20.glDeleteTextures(texs.size, texs, 0)
            fboSharp = 0; fboBlurA = 0; fboBlurB = 0
            texSharp = 0; texBlurA = 0; texBlurB = 0
        }

        private fun destroyWindowSurface() {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(eglDisplay, eglSurface)
                eglSurface = EGL14.EGL_NO_SURFACE
            }
        }

        private fun releaseGlResources() {
            try {
                if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglContext != EGL14.EGL_NO_CONTEXT) {
                    if (eglSurface != EGL14.EGL_NO_SURFACE) {
                        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
                        destroyFbos()
                        if (texArt != 0) {
                            GLES20.glDeleteTextures(1, intArrayOf(texArt), 0)
                            texArt = 0
                        }
                        if (progBackdrop != 0) GLES20.glDeleteProgram(progBackdrop)
                        if (progBlur != 0) GLES20.glDeleteProgram(progBlur)
                        if (progBlit != 0) GLES20.glDeleteProgram(progBlit)
                        if (progLens != 0) GLES20.glDeleteProgram(progLens)
                        if (progScrim != 0) GLES20.glDeleteProgram(progScrim)
                    }
                    destroyWindowSurface()
                    EGL14.eglDestroyContext(eglDisplay, eglContext)
                    EGL14.eglTerminate(eglDisplay)
                }
            } catch (_: Throwable) {
            }
            eglContext = EGL14.EGL_NO_CONTEXT
            eglDisplay = EGL14.EGL_NO_DISPLAY
        }

        private fun compileShader(type: Int, src: String): Int {
            val s = GLES20.glCreateShader(type)
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
            val status = IntArray(1)
            GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                Log.w(TAG, "Shader compile error: ${GLES20.glGetShaderInfoLog(s)}")
                GLES20.glDeleteShader(s)
                return 0
            }
            return s
        }

        private fun linkProgram(vsSrc: String, fsSrc: String): Int {
            val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
            if (vs == 0 || fs == 0) return 0
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, vs)
            GLES20.glAttachShader(p, fs)
            GLES20.glLinkProgram(p)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            val status = IntArray(1)
            GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                Log.w(TAG, "Program link error: ${GLES20.glGetProgramInfoLog(p)}")
                GLES20.glDeleteProgram(p)
                return 0
            }
            return p
        }
    }

    companion object {
        private const val TAG = "GlLiquidGlassStage"

        private const val GLSL_PRECISION_HEADER = """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
        """

        private const val QUAD_VS = """
            attribute vec2 aPos;
            varying vec2 vUv;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                vUv = aPos * 0.5 + 0.5;
            }
        """

        private const val BACKDROP_FS = """
            $GLSL_PRECISION_HEADER
            uniform vec2 uResolution;
            uniform float uTime;
            uniform float uEnergy;
            uniform float uActive;
            uniform float uAmoled;
            uniform float uScrollY;
            uniform float uHasArt;
            uniform float uArtAspect;
            uniform sampler2D uArtTex;
            varying vec2 vUv;

            float hash1(float n) {
                return fract(sin(n * 127.1) * 43758.5453123);
            }

            void main() {
                vec2 uvTop = vec2(vUv.x, 1.0 - vUv.y);
                float scrAspect = uResolution.x / max(uResolution.y, 1.0);
                vec2 p = (uvTop - 0.5) * vec2(scrAspect, 1.0);

                vec3 col = mix(vec3(0.008, 0.015, 0.038), vec3(0.0, 0.0, 0.0), uAmoled);

                if (uHasArt > 0.5) {
                    vec2 artUv = uvTop - 0.5;
                    if (uArtAspect > scrAspect) {
                        artUv.x *= (scrAspect / max(uArtAspect, 0.01));
                    } else {
                        artUv.y *= (uArtAspect / max(scrAspect, 0.01));
                    }
                    artUv += 0.5;
                    vec3 artRgb = texture2D(uArtTex, clamp(artUv, 0.0, 1.0)).rgb;
                    float artWeight = mix(0.28, 0.42, uActive) * mix(0.85, 0.65, uAmoled);
                    col += artRgb * artWeight;
                }

                float sy = uScrollY * 0.00028;
                float t = uTime * (0.45 + 0.55 * uEnergy);

                vec2 o1 = vec2(sin(t * 0.72) * 0.24, -0.18 + cos(t * 0.61) * 0.14 - sy);
                vec2 o2 = vec2(cos(t * 0.53) * 0.26, 0.22 + sin(t * 0.48) * 0.18 - sy * 0.7);
                vec2 o3 = vec2(sin(t * 0.89 + 2.0) * 0.20, 0.02 + cos(t * 0.74) * 0.24 - sy * 0.45);
                vec2 o4 = vec2(cos(t * 0.41 + 4.1) * 0.22, -0.05 + sin(t * 0.66) * 0.20 - sy * 0.55);

                float w1 = exp(-dot(p - o1, p - o1) * (2.6 - 0.6 * uEnergy));
                float w2 = exp(-dot(p - o2, p - o2) * 2.4);
                float w3 = exp(-dot(p - o3, p - o3) * 3.1);
                float w4 = exp(-dot(p - o4, p - o4) * 2.2);

                float amp = mix(0.70, 1.38, uEnergy) * mix(0.65, 1.15, uActive);
                col += vec3(0.0, 0.90, 1.0) * w1 * 0.36 * amp;
                col += vec3(0.43, 0.29, 1.0) * w2 * 0.34 * amp;
                col += vec3(1.0, 0.30, 0.55) * w3 * 0.26 * amp;
                col += vec3(0.08, 0.34, 1.0) * w4 * 0.28 * amp;

                // Acoustic perspective grid lines that highlight rounded glass refraction
                vec2 gridUv = p * 9.5 + vec2(sin(t * 0.35 + p.y * 3.2) * 0.28, -uTime * 0.42 + sy * 12.0);
                float gx = abs(sin(gridUv.x * 3.14159));
                float gy = abs(sin(gridUv.y * 3.14159));
                float grid = pow(max(gx, gy), 9.0);
                col += vec3(0.10, 0.62, 0.85) * grid * (0.045 + 0.055 * uEnergy);

                // Triple concentric harmonic orbital rings
                vec2 ringCenter = vec2(0.0, -0.04 - sy * 0.5);
                float rd = length(p - ringCenter);
                float ringPhase = fract(uTime * 0.19);
                for (int r = 0; r < 3; r++) {
                    float rf = fract(ringPhase + float(r) * 0.3333);
                    float radius = 0.08 + rf * 0.52;
                    float ring = exp(-abs(rd - radius) * 95.0) * (1.0 - rf);
                    col += vec3(0.22, 0.85, 1.0) * ring * (0.12 + 0.18 * uActive);
                }

                // 28 floating bioluminescent particles
                float starGlow = 0.0;
                for (int i = 0; i < 28; i++) {
                    float fi = float(i);
                    vec2 sp = vec2(
                        (hash1(fi + 1.3) - 0.5) * scrAspect * 0.96,
                        fract(hash1(fi + 7.9) - uTime * (0.018 + 0.025 * hash1(fi + 15.0)) - sy * 0.35) - 0.5
                    );
                    sp.x += sin(uTime * 0.8 + fi) * 0.025;
                    float distSq = dot(p - sp, p - sp);
                    float twinkle = 0.45 + 0.55 * sin(uTime * (2.2 + hash1(fi + 3.1) * 3.0) + fi);
                    starGlow += exp(-distSq * (1500.0 + 900.0 * hash1(fi + 9.2))) * twinkle;
                }
                col += vec3(0.60, 0.94, 1.0) * starGlow * (0.40 + 0.38 * uActive);

                gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
            }
        """

        private const val BLUR_FS = """
            $GLSL_PRECISION_HEADER
            uniform sampler2D uTex;
            uniform vec2 uTexelStep;
            varying vec2 vUv;
            void main() {
                vec3 sum = texture2D(uTex, vUv).rgb * 0.1477;
                sum += (texture2D(uTex, clamp(vUv + uTexelStep * 1.4, 0.002, 0.998)).rgb
                      + texture2D(uTex, clamp(vUv - uTexelStep * 1.4, 0.002, 0.998)).rgb) * 0.1415;
                sum += (texture2D(uTex, clamp(vUv + uTexelStep * 3.1, 0.002, 0.998)).rgb
                      + texture2D(uTex, clamp(vUv - uTexelStep * 3.1, 0.002, 0.998)).rgb) * 0.1188;
                sum += (texture2D(uTex, clamp(vUv + uTexelStep * 5.0, 0.002, 0.998)).rgb
                      + texture2D(uTex, clamp(vUv - uTexelStep * 5.0, 0.002, 0.998)).rgb) * 0.0908;
                sum += (texture2D(uTex, clamp(vUv + uTexelStep * 7.2, 0.002, 0.998)).rgb
                      + texture2D(uTex, clamp(vUv - uTexelStep * 7.2, 0.002, 0.998)).rgb) * 0.0750;
                gl_FragColor = vec4(sum, 1.0);
            }
        """

        private const val BLIT_FS = """
            $GLSL_PRECISION_HEADER
            uniform sampler2D uTex;
            varying vec2 vUv;
            void main() {
                gl_FragColor = texture2D(uTex, vUv);
            }
        """

        private const val LENS_VS = """
            attribute vec2 aUnitPos;
            uniform vec2 uResolution;
            uniform vec4 uRect;
            uniform float uShadowPad;
            varying vec2 vLocalPx;
            varying vec2 vScreenUv;
            void main() {
                vec2 paddedMin = uRect.xy - vec2(uShadowPad);
                vec2 paddedMax = uRect.zw + vec2(uShadowPad);
                vec2 px = mix(paddedMin, paddedMax, aUnitPos);
                vec2 ndc = vec2(
                    (px.x / max(uResolution.x, 1.0)) * 2.0 - 1.0,
                    1.0 - (px.y / max(uResolution.y, 1.0)) * 2.0
                );
                gl_Position = vec4(ndc, 0.0, 1.0);
                vLocalPx = px - uRect.xy;
                vScreenUv = ndc * 0.5 + 0.5;
            }
        """

        private const val LENS_FS = """
            $GLSL_PRECISION_HEADER
            uniform vec2 uResolution;
            uniform vec2 uSizePx;
            uniform vec4 uRadii;
            uniform vec4 uTintColor;
            uniform float uBevelPx;
            uniform float uRefractPx;
            uniform float uDispersion;
            uniform float uShadowPad;
            uniform float uAlpha;
            uniform sampler2D uSharpTex;
            uniform sampler2D uBlurTex;
            varying vec2 vLocalPx;
            varying vec2 vScreenUv;

            float sdRoundedBox(vec2 p, vec2 b, vec4 r) {
                float rad = (p.x > 0.0)
                    ? ((p.y > 0.0) ? r.z : r.y)
                    : ((p.y > 0.0) ? r.w : r.x);
                rad = min(rad, min(b.x, b.y));
                vec2 q = abs(p) - b + rad;
                return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rad;
            }

            vec3 sampleRefracted(vec2 uv, float crispBlend) {
                vec2 cUv = clamp(uv, vec2(0.003), vec2(0.997));
                vec3 blurred = texture2D(uBlurTex, cUv).rgb;
                vec3 sharp = texture2D(uSharpTex, cUv).rgb;
                return mix(blurred, sharp, crispBlend);
            }

            void main() {
                vec2 halfSize = uSizePx * 0.5;
                vec2 p = vLocalPx - halfSize;
                float sdf = sdRoundedBox(p, halfSize, uRadii);

                float fillMask = 1.0 - smoothstep(-0.9, 0.85, sdf);
                float shadowAlpha = (1.0 - smoothstep(0.0, uShadowPad, max(sdf, 0.0))) * 0.30;
                if (fillMask <= 0.001 && shadowAlpha <= 0.001) discard;

                vec3 glassRgb = vec3(0.0);
                if (fillMask > 0.001) {
                    vec2 eps = vec2(1.5, 0.0);
                    float gx = sdRoundedBox(p + eps.xy, halfSize, uRadii) - sdRoundedBox(p - eps.xy, halfSize, uRadii);
                    float gy = sdRoundedBox(p + eps.yx, halfSize, uRadii) - sdRoundedBox(p - eps.yx, halfSize, uRadii);
                    vec2 grad = vec2(gx, gy);
                    float gLen = length(grad);
                    vec2 normal = (gLen > 0.0001) ? (grad / gLen) : vec2(0.0);
                    vec2 normalUv = vec2(normal.x, -normal.y);

                    float distIn = max(0.0, -sdf);
                    float bevel = 1.0 - smoothstep(0.0, max(uBevelPx, 4.0), distIn);
                    float lensCurve = pow(bevel, 1.55);

                    vec2 refractOffset = normalUv * lensCurve * (uRefractPx / max(uResolution, vec2(1.0)));
                    vec2 baseUv = vScreenUv - refractOffset;
                    float crisp = mix(0.14, 0.52, bevel);

                    // RGB Chromatic Dispersion along the refractive bevel
                    vec2 dispShift = normalUv * bevel * (uDispersion * 0.014);
                    float r = sampleRefracted(baseUv + dispShift, crisp).r;
                    float g = sampleRefracted(baseUv, crisp).g;
                    float b = sampleRefracted(baseUv - dispShift, crisp).b;
                    glassRgb = vec3(r, g, b);

                    // 165% Saturation boost matching v4.5 Liquid Glass profile
                    float luma = dot(glassRgb, vec3(0.299, 0.587, 0.114));
                    glassRgb = clamp(mix(vec3(luma), glassRgb, 1.58), 0.0, 1.0);

                    // Subtle dark frosted readability veil + glassTint blend
                    glassRgb = mix(glassRgb, glassRgb * 0.84 + vec3(0.025, 0.042, 0.072), 0.22);
                    glassRgb = mix(glassRgb, uTintColor.rgb, clamp(uTintColor.a * 0.85, 0.0, 0.92));

                    // Directional top-left & opposite bottom-right specular rim bevel highlights
                    float topLeft = max(0.0, dot(normal, normalize(vec2(-0.72, -0.69))));
                    float bottomRight = max(0.0, dot(normal, normalize(vec2(0.72, 0.69)))) * 0.48;
                    float rimMask = 1.0 - smoothstep(0.0, 2.3, distIn);
                    float innerBevelGlow = bevel * 0.11 * (0.4 + topLeft + bottomRight);
                    float rimStrength = rimMask * (0.16 + 0.54 * topLeft + 0.30 * bottomRight);
                    glassRgb += vec3(0.76, 0.94, 1.0) * (rimStrength + innerBevelGlow);

                    // Subtle liquid dome gloss near top edge of container
                    float topFrac = clamp(vLocalPx.y / max(uSizePx.y, 1.0), 0.0, 1.0);
                    float domeGloss = (1.0 - smoothstep(0.0, 0.38, topFrac)) * 0.055;
                    glassRgb += vec3(1.0) * domeGloss;
                }

                float compAlpha = clamp(fillMask + (1.0 - fillMask) * shadowAlpha, 0.0, 1.0);
                float outAlpha = compAlpha * uAlpha;
                vec3 outRgb = (compAlpha > 0.001) ? clamp(glassRgb * (fillMask / compAlpha), 0.0, 1.0) : vec3(0.0);
                gl_FragColor = vec4(outRgb, outAlpha);
            }
        """

        private const val SCRIM_FS = """
            $GLSL_PRECISION_HEADER
            uniform float uIsTop;
            varying vec2 vUv;
            void main() {
                float grad = (uIsTop > 0.5) ? vUv.y : (1.0 - vUv.y);
                float a = smoothstep(0.0, 1.0, grad) * 0.42;
                gl_FragColor = vec4(0.0, 0.0, 0.0, a);
            }
        """
    }
}
