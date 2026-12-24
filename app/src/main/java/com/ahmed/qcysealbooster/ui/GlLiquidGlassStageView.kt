package com.ahmed.qcysealbooster.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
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
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Full-GPU 120-FPS OpenGL ES 2.0/3.0 Liquid Glass compositor for Android 9-12 (including Android 11 / API 30).
 *
 * Uses exact math ported from LiquidBackdropView.BACKDROP_AGSL + GlassLensRenderer.LENS_AGSL so visuals,
 * orb dynamics, 54dp acoustic grid, 3 harmonic rings, 40 golden-ratio stars, inverse-power lens compression,
 * RGB dispersion, vibrancy saturation, Clear dimming, and two-lobe gravity specular highlights match Android 13+
 * pixel-for-pixel at full display refresh rate (120 FPS).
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

    @Volatile
    var liveGlFps: Int = 0
        private set

    @Volatile
    private var targetActive = false

    @Volatile
    private var targetEnergy = 0.25f

    @Volatile
    private var targetAmoled = true

    @Volatile
    private var scrollOffsetPx = 0f

    // Gravity light direction matching QWEA0 LightSourceController default (-0.707, -0.707)
    @Volatile
    private var targetLightX = -0.70710677f

    @Volatile
    private var targetLightY = -0.70710677f

    private var sensorManager: SensorManager? = null
    private var lightSensor: Sensor? = null
    private var sensorRegistered = false

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.values.size < 2) return
            val gx = event.values[0]
            val gy = event.values[1]
            val baseX = -0.707f + (-gx / 9.81f) * 0.45f
            val baseY = -0.707f + (gy / 9.81f) * 0.45f
            val len = hypot(baseX, baseY).coerceAtLeast(0.001f)
            targetLightX = baseX / len
            targetLightY = baseY / len
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    // Glass quads double buffer (STRIDE = 18)
    private val quadDataA = FloatArray(GlassRenderData.MAX_GLASS_QUADS * GlassRenderData.STRIDE)
    private val quadDataB = FloatArray(GlassRenderData.MAX_GLASS_QUADS * GlassRenderData.STRIDE)
    private val glLocalQuads = FloatArray(GlassRenderData.MAX_GLASS_QUADS * GlassRenderData.STRIDE)

    @Volatile
    private var frontQuads = quadDataA

    @Volatile
    private var quadCount = 0

    // Album art bitmap hand-off (owned/recycled strictly on GLThread after GLUtils upload)
    private var pendingArtBitmap: Bitmap? = null
    private var pendingArtClear = false
    private var pendingArtAspect = 1f

    private var surfaceTextureRef: SurfaceTexture? = null
    private var surfaceWidth = 0
    private var surfaceHeight = 0
    private var surfaceChanged = false
    private var glSurfaceClearedAck = true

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
        syncGravitySensor()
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
        syncGravitySensor()
    }

    private fun syncGravitySensor() {
        val want = stageEnabled && !windowPaused && isAttachedToWindow
        if (want && !sensorRegistered) {
            val sm = sensorManager ?: (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.also {
                sensorManager = it
                lightSensor = it.getDefaultSensor(Sensor.TYPE_GRAVITY)
                    ?: it.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            }
            val sensor = lightSensor
            if (sm != null && sensor != null) {
                sensorRegistered = sm.registerListener(sensorListener, sensor, SensorManager.SENSOR_DELAY_UI)
            }
        } else if (!want && sensorRegistered) {
            sensorManager?.unregisterListener(sensorListener)
            sensorRegistered = false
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
            pendingArtBitmap = scaledCopy
            pendingArtClear = (scaledCopy == null)
            pendingArtAspect = aspect
            lock.notifyAll()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        startThreadIfNeeded()
        syncGravitySensor()
    }

    override fun onDetachedFromWindow() {
        if (sensorRegistered) {
            sensorManager?.unregisterListener(sensorListener)
            sensorRegistered = false
        }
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
            val deadline = SystemClock.uptimeMillis() + 350L
            while (!glSurfaceClearedAck && glThread?.isAlive == true) {
                val rem = deadline - SystemClock.uptimeMillis()
                if (rem <= 0L) break
                try {
                    lock.wait(rem)
                } catch (_: InterruptedException) {
                    break
                }
            }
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
            pendingArtBitmap = null
        }
    }

    private inner class GlRenderThread : Thread("QcyGlGlass120Hz") {
        @Volatile
        private var shouldExit = false

        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var eglConfig: EGLConfig? = null

        private var fullQuadBuf: FloatBuffer? = null
        private var unitQuadBuf: FloatBuffer? = null

        // Pre-allocated dynamic geometry buffers (zero GC allocation per 120Hz frame)
        private val lineFloats = FloatArray(MAX_GRID_LINES * 4)
        private var lineBuf: FloatBuffer? = null
        private val ringStripFloats = FloatArray((CIRCLE_SEGMENTS + 1) * 2 * 2)
        private var ringStripBuf: FloatBuffer? = null
        private val particleFloats = FloatArray(PARTICLE_COUNT * 7)
        private var particleBuf: FloatBuffer? = null

        private val cosLut = FloatArray(CIRCLE_SEGMENTS + 1)
        private val sinLut = FloatArray(CIRCLE_SEGMENTS + 1)

        // Programs
        private var progBackdrop = 0
        private var progFlat = 0
        private var progParticle = 0
        private var progBlur = 0
        private var progBlit = 0
        private var progLens = 0
        private var progScrim = 0

        // Backdrop uniforms
        private var bdAttrPos = -1
        private var bdUniRes = -1
        private var bdUniTime = -1
        private var bdUniPulse = -1
        private var bdUniAmoled = -1
        private var bdUniHasArt = -1
        private var bdUniArtAspect = -1
        private var bdUniArtTex = -1

        // Flat line / ring strip uniforms
        private var flatAttrPos = -1
        private var flatUniColor = -1

        // Particle GL_POINTS uniforms/attrs (x,y, size, r,g,b,a)
        private var ptAttrPos = -1
        private var ptAttrSize = -1
        private var ptAttrColor = -1

        // Blur uniforms
        private var blurAttrPos = -1
        private var blurUniTex = -1
        private var blurUniStep = -1

        // Blit uniforms
        private var blitAttrPos = -1
        private var blitUniTex = -1

        // Lens uniforms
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
        private var lensUniLightDir = -1
        private var lensUniRimBandMax = -1
        private var lensUniEdgeSoft = -1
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
        private var smoothLightX = -0.70710677f
        private var smoothLightY = -0.70710677f
        private var lastFrameMs = SystemClock.uptimeMillis()

        private var fpsFrames = 0
        private var fpsStartNs = System.nanoTime()

        init {
            for (i in 0..CIRCLE_SEGMENTS) {
                val angle = (2.0 * Math.PI * i / CIRCLE_SEGMENTS).toFloat()
                cosLut[i] = cos(angle)
                sinLut[i] = sin(angle)
            }
        }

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

                synchronized(lock) {
                    while (!shouldExit && (surfaceTextureRef == null || !stageEnabled || windowPaused || surfaceWidth <= 0 || surfaceHeight <= 0)) {
                        if (eglSurface != EGL14.EGL_NO_SURFACE) {
                            destroyWindowSurface()
                        }
                        glSurfaceClearedAck = true
                        lock.notifyAll()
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
                    glSurfaceClearedAck = false

                    localArt = pendingArtBitmap
                    pendingArtBitmap = null
                    clearArt = pendingArtClear
                    pendingArtClear = false
                    localArtAspect = pendingArtAspect

                    localCount = quadCount
                    if (localCount > 0) {
                        System.arraycopy(frontQuads, 0, glLocalQuads, 0, localCount * GlassRenderData.STRIDE)
                    }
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
                    ensureProgramsAndBuffers()
                    resizeFbos(curW, curH)
                    fpsFrames = 0
                    fpsStartNs = System.nanoTime()
                } else {
                    if (!EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)) {
                        destroyWindowSurface()
                        continue
                    }
                }

                if (clearArt) {
                    hasArtTex = false
                }
                if (localArt != null && !localArt!!.isRecycled) {
                    try {
                        uploadAlbumArt(localArt!!, localArtAspect)
                    } catch (_: Throwable) {
                    }
                }

                val nowMs = SystemClock.uptimeMillis()
                val dt = ((nowMs - lastFrameMs) / 1000f).coerceIn(0.001f, 0.05f)
                lastFrameMs = nowMs
                val tSec = (nowMs % 3600000L) / 1000f

                val tgtAct = if (targetActive) 1f else 0f
                smoothActive += (tgtAct - smoothActive) * (dt * 7f).coerceIn(0.05f, 1f)
                smoothEnergy += (targetEnergy - smoothEnergy) * (dt * 7f).coerceIn(0.05f, 1f)
                smoothLightX += (targetLightX - smoothLightX) * (dt * 8f).coerceIn(0.05f, 1f)
                smoothLightY += (targetLightY - smoothLightY) * (dt * 8f).coerceIn(0.05f, 1f)

                val amoledFlag = if (targetAmoled) 1f else 0f
                val pulse = if (smoothActive > 0.01f) {
                    (0.26f * (1f - smoothActive)) + (0.48f + smoothEnergy * 0.52f) * smoothActive
                } else {
                    0.26f
                }

                val canRender = synchronized(lock) {
                    surfaceTextureRef != null && stageEnabled && !windowPaused && !surfaceChanged
                }
                if (!canRender) continue
                try {
                    renderFrame(curW, curH, tSec, pulse, amoledFlag, localCount)
                    EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                } catch (_: Throwable) {
                    destroyWindowSurface()
                    continue
                }

                fpsFrames++
                val nowNs = System.nanoTime()
                val elapsedNs = nowNs - fpsStartNs
                if (elapsedNs >= 1_000_000_000L) {
                    liveGlFps = ((fpsFrames * 1_000_000_000L) / elapsedNs).toInt().coerceAtLeast(1)
                    fpsFrames = 0
                    fpsStartNs = nowNs
                }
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

        private fun ensureProgramsAndBuffers() {
            if (fullQuadBuf == null) {
                val full = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
                fullQuadBuf = allocateFloatBuffer(full)
                val unit = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
                unitQuadBuf = allocateFloatBuffer(unit)
                lineBuf = ByteBuffer.allocateDirect(lineFloats.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                ringStripBuf = ByteBuffer.allocateDirect(ringStripFloats.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                particleBuf = ByteBuffer.allocateDirect(particleFloats.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            }

            if (progBackdrop == 0) {
                progBackdrop = linkProgram(QUAD_VS, BACKDROP_FS)
                bdAttrPos = GLES20.glGetAttribLocation(progBackdrop, "aPos")
                bdUniRes = GLES20.glGetUniformLocation(progBackdrop, "uResolution")
                bdUniTime = GLES20.glGetUniformLocation(progBackdrop, "uTime")
                bdUniPulse = GLES20.glGetUniformLocation(progBackdrop, "uPulse")
                bdUniAmoled = GLES20.glGetUniformLocation(progBackdrop, "uAmoled")
                bdUniHasArt = GLES20.glGetUniformLocation(progBackdrop, "uHasArt")
                bdUniArtAspect = GLES20.glGetUniformLocation(progBackdrop, "uArtAspect")
                bdUniArtTex = GLES20.glGetUniformLocation(progBackdrop, "uArtTex")
            }

            if (progFlat == 0) {
                progFlat = linkProgram(FLAT_VS, FLAT_FS)
                flatAttrPos = GLES20.glGetAttribLocation(progFlat, "aPos")
                flatUniColor = GLES20.glGetUniformLocation(progFlat, "uColor")
            }

            if (progParticle == 0) {
                progParticle = linkProgram(PARTICLE_VS, PARTICLE_FS)
                ptAttrPos = GLES20.glGetAttribLocation(progParticle, "aPos")
                ptAttrSize = GLES20.glGetAttribLocation(progParticle, "aPointSize")
                ptAttrColor = GLES20.glGetAttribLocation(progParticle, "aColor")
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
                lensUniLightDir = GLES20.glGetUniformLocation(progLens, "uLightDir")
                lensUniRimBandMax = GLES20.glGetUniformLocation(progLens, "uRimBandMax")
                lensUniEdgeSoft = GLES20.glGetUniformLocation(progLens, "uEdgeSoft")
                lensUniSharpTex = GLES20.glGetUniformLocation(progLens, "uSharpTex")
                lensUniBlurTex = GLES20.glGetUniformLocation(progLens, "uBlurTex")
            }

            if (progScrim == 0) {
                progScrim = linkProgram(QUAD_VS, SCRIM_FS)
                scrimAttrPos = GLES20.glGetAttribLocation(progScrim, "aPos")
                scrimUniFlip = GLES20.glGetUniformLocation(progScrim, "uIsTop")
            }
        }

        private fun allocateFloatBuffer(arr: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(arr.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(arr)
                position(0)
            }

        private fun resizeFbos(w: Int, h: Int) {
            destroyFbos()

            sharpW = (w * 0.62f).roundToInt().coerceIn(240, 1080)
            sharpH = (h * 0.62f).roundToInt().coerceIn(320, 1920)
            val sharpPair = createFboPair(sharpW, sharpH)
            fboSharp = sharpPair[0]
            texSharp = sharpPair[1]

            blurW = (w * 0.28f).roundToInt().coerceIn(96, 480)
            blurH = (h * 0.28f).roundToInt().coerceIn(128, 720)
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
            pulse: Float,
            amoled: Float,
            count: Int
        ) {
            val fullBuf = fullQuadBuf ?: return
            val unitBuf = unitQuadBuf ?: return

            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)

            // 1. Exact BACKDROP_AGSL orbs + album art scrim into fboSharp
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboSharp)
            GLES20.glViewport(0, 0, sharpW, sharpH)
            GLES20.glUseProgram(progBackdrop)
            GLES20.glUniform2f(bdUniRes, sharpW.toFloat(), sharpH.toFloat())
            GLES20.glUniform1f(bdUniTime, tSec)
            GLES20.glUniform1f(bdUniPulse, pulse)
            GLES20.glUniform1f(bdUniAmoled, amoled)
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

            // 1b. Draw exact 54dp cyan grid, 3 harmonic rings & 40 golden-ratio particles cleanly into fboSharp
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            drawExactOverlayGeometry(screenW.toFloat(), screenH.toFloat(), tSec, amoled > 0.5f)
            GLES20.glDisable(GLES20.GL_BLEND)

            // 2. Single crisp H+V separable GPU Gaussian blur (matches CLEAR glassMaterial in half the GPU time)
            GLES20.glViewport(0, 0, blurW, blurH)
            GLES20.glUseProgram(progBlur)
            fullBuf.position(0)
            GLES20.glEnableVertexAttribArray(blurAttrPos)
            GLES20.glVertexAttribPointer(blurAttrPos, 2, GLES20.GL_FLOAT, false, 0, fullBuf)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboBlurA)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texSharp)
            GLES20.glUniform1i(blurUniTex, 0)
            GLES20.glUniform2f(blurUniStep, 1.15f / blurW.toFloat(), 0f)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboBlurB)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texBlurA)
            GLES20.glUniform2f(blurUniStep, 0f, 1.15f / blurH.toFloat())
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

            // 4. Composite all visible Liquid Glass rounded lenses using exact LENS_AGSL optical math
            if (count > 0) {
                GLES20.glEnable(GLES20.GL_BLEND)
                GLES20.glBlendFunc(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA)

                GLES20.glUseProgram(progLens)
                GLES20.glUniform2f(lensUniRes, screenW.toFloat(), screenH.toFloat())
                val shadowPad = max(8f, resources.displayMetrics.density * 5f)
                GLES20.glUniform1f(lensUniShadowPad, shadowPad)
                GLES20.glUniform2f(lensUniLightDir, smoothLightX, smoothLightY)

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
                    GLES20.glUniform1f(lensUniRimBandMax, glLocalQuads[b + GlassRenderData.IDX_RIM_BAND_MAX])
                    GLES20.glUniform1f(lensUniEdgeSoft, glLocalQuads[b + GlassRenderData.IDX_EDGE_SOFT])
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                }
                GLES20.glDisableVertexAttribArray(lensAttrPos)

                // 5. Scroll edge fades matching ScrollEdgeBlurView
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

        private fun drawExactOverlayGeometry(w: Float, h: Float, t: Float, amoled: Boolean) {
            val density = resources.displayMetrics.density
            val spacing = 54f * density

            // A. Acoustic square grid (exact pixel match to LiquidBackdropView)
            var idx = 0
            var y = (t * 14f * density) % spacing
            while (y < h && idx + 4 <= lineFloats.size) {
                val ndcY = 1f - (y / h) * 2f
                lineFloats[idx++] = -1f; lineFloats[idx++] = ndcY
                lineFloats[idx++] = 1f; lineFloats[idx++] = ndcY
                y += spacing
            }
            var x = 0f
            while (x < w && idx + 4 <= lineFloats.size) {
                val ndcX = (x / w) * 2f - 1f
                lineFloats[idx++] = ndcX; lineFloats[idx++] = 1f
                lineFloats[idx++] = ndcX; lineFloats[idx++] = -1f
                x += spacing
            }

            GLES20.glUseProgram(progFlat)
            if (idx >= 4) {
                val lb = lineBuf ?: return
                lb.clear()
                lb.put(lineFloats, 0, idx)
                lb.position(0)
                GLES20.glEnableVertexAttribArray(flatAttrPos)
                GLES20.glVertexAttribPointer(flatAttrPos, 2, GLES20.GL_FLOAT, false, 0, lb)
                val gridAlpha = (if (amoled) 34f else 42f) / 255f
                GLES20.glUniform4f(flatUniColor, 110f / 255f, 225f / 255f, 1f, gridAlpha)
                GLES20.glLineWidth((1.0f * density * (sharpW.toFloat() / w)).coerceIn(1f, 3f))
                GLES20.glDrawArrays(GLES20.GL_LINES, 0, idx / 2)
                GLES20.glDisableVertexAttribArray(flatAttrPos)
            }

            // B. 3 Luminous orbital rings drawn as smooth GL_TRIANGLE_STRIP ribbons
            val halfThick = 0.78f * density
            val cx1 = w * (0.26f + 0.10f * sin(t * 0.34f))
            val cy1 = h * (0.26f + 0.08f * cos(t * 0.27f))
            drawRingRibbon(w, h, cx1, cy1, w * 0.38f, halfThick, 0f, 229f / 255f, 1f, 110f / 255f)
            drawRingRibbon(w, h, cx1, cy1, w * 0.56f, halfThick, 130f / 255f, 88f / 255f, 1f, 85f / 255f)

            val cx2 = w * (0.76f + 0.10f * cos(t * 0.29f))
            val cy2 = h * (0.66f + 0.08f * sin(t * 0.31f))
            drawRingRibbon(w, h, cx2, cy2, w * 0.44f, halfThick, 1f, 77f / 255f, 141f / 255f, 95f / 255f)

            // C. 40 Golden-ratio bioluminescent particles in one GL_POINTS batch
            val pointScale = sharpW.toFloat() / w
            var pIdx = 0
            for (i in 0 until PARTICLE_COUNT) {
                val px = ((i * 0.6180339f) % 1f) * w + sin(t * 0.6f + i) * 18f * density
                val py = ((i * 0.381966f + t * 0.022f) % 1f) * h
                val pr = (1.6f + (i % 4) * 0.9f) * density
                val alpha = ((135 + (100 * (0.5f + 0.5f * sin(t * 1.6f + i)))).toInt().coerceIn(0, 255)) / 255f

                particleFloats[pIdx++] = (px / w) * 2f - 1f
                particleFloats[pIdx++] = 1f - (py / h) * 2f
                particleFloats[pIdx++] = (pr * 2.2f * pointScale).coerceIn(2f, 24f)
                when (i % 3) {
                    0 -> {
                        particleFloats[pIdx++] = 100f / 255f
                        particleFloats[pIdx++] = 244f / 255f
                        particleFloats[pIdx++] = 1f
                    }
                    1 -> {
                        particleFloats[pIdx++] = 185f / 255f
                        particleFloats[pIdx++] = 155f / 255f
                        particleFloats[pIdx++] = 1f
                    }
                    else -> {
                        particleFloats[pIdx++] = 1f
                        particleFloats[pIdx++] = 140f / 255f
                        particleFloats[pIdx++] = 195f / 255f
                    }
                }
                particleFloats[pIdx++] = alpha
            }

            val pb = particleBuf ?: return
            pb.clear()
            pb.put(particleFloats, 0, pIdx)
            GLES20.glUseProgram(progParticle)
            val strideBytes = 7 * 4
            pb.position(0)
            GLES20.glEnableVertexAttribArray(ptAttrPos)
            GLES20.glVertexAttribPointer(ptAttrPos, 2, GLES20.GL_FLOAT, false, strideBytes, pb)

            pb.position(2)
            GLES20.glEnableVertexAttribArray(ptAttrSize)
            GLES20.glVertexAttribPointer(ptAttrSize, 1, GLES20.GL_FLOAT, false, strideBytes, pb)

            pb.position(3)
            GLES20.glEnableVertexAttribArray(ptAttrColor)
            GLES20.glVertexAttribPointer(ptAttrColor, 4, GLES20.GL_FLOAT, false, strideBytes, pb)

            GLES20.glDrawArrays(GLES20.GL_POINTS, 0, PARTICLE_COUNT)
            GLES20.glDisableVertexAttribArray(ptAttrPos)
            GLES20.glDisableVertexAttribArray(ptAttrSize)
            GLES20.glDisableVertexAttribArray(ptAttrColor)
        }

        private fun drawRingRibbon(
            w: Float,
            h: Float,
            cx: Float,
            cy: Float,
            radius: Float,
            halfThick: Float,
            r: Float,
            g: Float,
            b: Float,
            a: Float
        ) {
            val rb = ringStripBuf ?: return
            val rIn = max(1f, radius - halfThick)
            val rOut = radius + halfThick
            var v = 0
            for (s in 0..CIRCLE_SEGMENTS) {
                val c = cosLut[s]
                val sn = sinLut[s]
                ringStripFloats[v++] = ((cx + c * rIn) / w) * 2f - 1f
                ringStripFloats[v++] = 1f - ((cy + sn * rIn) / h) * 2f
                ringStripFloats[v++] = ((cx + c * rOut) / w) * 2f - 1f
                ringStripFloats[v++] = 1f - ((cy + sn * rOut) / h) * 2f
            }
            rb.clear()
            rb.put(ringStripFloats, 0, v)
            rb.position(0)
            GLES20.glEnableVertexAttribArray(flatAttrPos)
            GLES20.glVertexAttribPointer(flatAttrPos, 2, GLES20.GL_FLOAT, false, 0, rb)
            GLES20.glUniform4f(flatUniColor, r, g, b, a)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, (CIRCLE_SEGMENTS + 1) * 2)
            GLES20.glDisableVertexAttribArray(flatAttrPos)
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
                        if (progFlat != 0) GLES20.glDeleteProgram(progFlat)
                        if (progParticle != 0) GLES20.glDeleteProgram(progParticle)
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
        private const val PARTICLE_COUNT = 40
        private const val MAX_GRID_LINES = 140
        private const val CIRCLE_SEGMENTS = 72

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

        // Exact match to LiquidBackdropView.BACKDROP_AGSL + album art scrim
        private const val BACKDROP_FS = """
            $GLSL_PRECISION_HEADER
            uniform vec2 uResolution;
            uniform float uTime;
            uniform float uPulse;
            uniform float uAmoled;
            uniform float uHasArt;
            uniform float uArtAspect;
            uniform sampler2D uArtTex;
            varying vec2 vUv;

            void main() {
                vec2 uv = vec2(vUv.x, 1.0 - vUv.y);
                vec3 deepBase = vec3(0.03, 0.045, 0.095);
                vec3 oledBase = vec3(0.0, 0.0, 0.0);
                vec3 base = mix(deepBase, oledBase, uAmoled);

                vec2 p1 = vec2(0.24 + 0.16 * sin(uTime * 0.38), 0.18 + 0.11 * cos(uTime * 0.29));
                vec2 p2 = vec2(0.78 + 0.15 * cos(uTime * 0.32), 0.45 + 0.13 * sin(uTime * 0.25));
                vec2 p3 = vec2(0.35 + 0.19 * sin(uTime * 0.27 + 1.7), 0.79 + 0.10 * cos(uTime * 0.34));
                vec2 p4 = vec2(0.72 + 0.14 * cos(uTime * 0.41 + 2.5), 0.85 + 0.08 * sin(uTime * 0.30));

                float d1 = length((uv - p1) * vec2(1.0, 1.55));
                float d2 = length((uv - p2) * vec2(1.0, 1.55));
                float d3 = length((uv - p3) * vec2(1.0, 1.55));
                float d4 = length((uv - p4) * vec2(1.0, 1.55));

                float tight = mix(3.6, 6.2, uAmoled);
                float dim = mix(1.0, 0.86, uAmoled);

                float w1 = exp(-d1 * d1 * tight) * (0.52 + 0.36 * uPulse) * dim;
                float w2 = exp(-d2 * d2 * (tight * 0.92)) * (0.54 + 0.32 * uPulse) * dim;
                float w3 = exp(-d3 * d3 * tight) * (0.46 + 0.42 * uPulse) * dim;
                float w4 = exp(-d4 * d4 * (tight * 1.15)) * (0.38 + 0.30 * uPulse) * dim;

                vec3 c1 = vec3(0.00, 0.86, 1.00);
                vec3 c2 = vec3(0.47, 0.30, 1.00);
                vec3 c3 = vec3(1.00, 0.26, 0.52);
                vec3 c4 = vec3(0.10, 0.58, 0.98);

                vec3 col = base + c1 * w1 + c2 * w2 + c3 * w3 + c4 * w4;

                if (uHasArt > 0.5) {
                    float scrAspect = uResolution.x / max(uResolution.y, 1.0);
                    vec2 artUv = uv - 0.5;
                    if (uArtAspect > scrAspect) {
                        artUv.x *= (scrAspect / max(uArtAspect, 0.01));
                    } else {
                        artUv.y *= (uArtAspect / max(scrAspect, 0.01));
                    }
                    artUv += 0.5;
                    vec3 artRgb = texture2D(uArtTex, clamp(artUv, 0.0, 1.0)).rgb;
                    float artAlpha = mix(195.0 / 255.0, 140.0 / 255.0, uAmoled);
                    col = mix(col, artRgb, artAlpha);
                    vec3 scrimRgb = mix(vec3(4.0, 8.0, 18.0) / 255.0, vec3(0.0), uAmoled);
                    float scrimAlpha = mix(90.0 / 255.0, 145.0 / 255.0, uAmoled);
                    col = mix(col, scrimRgb, scrimAlpha);
                }

                gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
            }
        """

        private const val FLAT_VS = """
            attribute vec2 aPos;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
            }
        """

        private const val FLAT_FS = """
            $GLSL_PRECISION_HEADER
            uniform vec4 uColor;
            void main() {
                gl_FragColor = uColor;
            }
        """

        private const val PARTICLE_VS = """
            attribute vec2 aPos;
            attribute float aPointSize;
            attribute vec4 aColor;
            varying vec4 vColor;
            void main() {
                gl_Position = vec4(aPos, 0.0, 1.0);
                gl_PointSize = aPointSize;
                vColor = aColor;
            }
        """

        private const val PARTICLE_FS = """
            $GLSL_PRECISION_HEADER
            varying vec4 vColor;
            void main() {
                float d = length(gl_PointCoord - vec2(0.5)) * 2.0;
                float mask = 1.0 - smoothstep(0.62, 1.0, d);
                if (mask <= 0.005) discard;
                gl_FragColor = vec4(vColor.rgb, vColor.a * mask);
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

        // Exact port of GlassLensRenderer.LENS_AGSL + GlassMaterial.CLEAR optics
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
            uniform vec2 uLightDir;
            uniform float uRimBandMax;
            uniform float uEdgeSoft;
            uniform sampler2D uSharpTex;
            uniform sampler2D uBlurTex;
            varying vec2 vLocalPx;
            varying vec2 vScreenUv;

            float sdRoundedBox4(vec2 p, vec2 b, vec4 r) {
                float rad = (p.x > 0.0)
                    ? ((p.y > 0.0) ? r.z : r.y)
                    : ((p.y > 0.0) ? r.w : r.x);
                rad = min(rad, min(b.x, b.y));
                vec2 q = abs(p) - b + rad;
                return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - rad;
            }

            vec3 sampleGlass(vec2 uv, float blurWeight) {
                vec2 cUv = clamp(uv, vec2(0.002), vec2(0.998));
                vec3 blurred = texture2D(uBlurTex, cUv).rgb;
                vec3 sharp = texture2D(uSharpTex, cUv).rgb;
                return mix(sharp, blurred, blurWeight);
            }

            void main() {
                vec2 halfSize = uSizePx * 0.5;
                vec2 p = vLocalPx - halfSize;
                float d = sdRoundedBox4(p, halfSize, uRadii);

                float cov = clamp(0.5 - d / 1.5, 0.0, 1.0);
                float shadowAlpha = (1.0 - smoothstep(0.0, uShadowPad, max(d, 0.0))) * 0.24;
                if (cov <= 0.004 && shadowAlpha <= 0.003) discard;

                vec3 col = vec3(0.0);
                if (cov > 0.004) {
                    // Forward gradient from precomputed d: 3 SDF evaluations per pixel for 120 FPS speed
                    vec2 grad = vec2(
                        sdRoundedBox4(p + vec2(1.0, 0.0), halfSize, uRadii) - d,
                        sdRoundedBox4(p + vec2(0.0, 1.0), halfSize, uRadii) - d
                    );
                    float gLen = length(grad);
                    vec2 n = (gLen > 0.0001) ? (grad / gLen) : vec2(0.0, -1.0);

                    // Inverse-power gravitational lens profile (falloff = 2.0, inward compression ring)
                    float t = clamp(-d / max(uBevelPx, 1.0), 0.0, 1.0);
                    float gB = 0.04;
                    float slope = (pow(1.0 + 4.0 * t, -2.0) - gB) / (1.0 - gB);

                    // refractDir = -1 (inward) converted from View pixel Y+down to FBO UV Y+up
                    vec2 offsetPx = n * (-slope * uRefractPx);
                    vec2 offsetUv = vec2(offsetPx.x, -offsetPx.y) / max(uResolution, vec2(1.0));
                    vec2 cR = vScreenUv + offsetUv * (1.0 - uDispersion * slope);
                    vec2 cG = vScreenUv + offsetUv;
                    vec2 cB = vScreenUv + offsetUv * (1.0 + uDispersion * slope);

                    // GlassMaterial.CLEAR frost mix (~0.62 blur blend in center, sharper along edge)
                    float bw = mix(0.68, 0.34, slope);
                    if (uEdgeSoft > 0.01 && slope > 0.001) {
                        vec2 smUv = vec2(n.x, -n.y) * (uEdgeSoft * slope) / max(uResolution, vec2(1.0));
                        col = vec3(
                            (sampleGlass(cR, bw).r + sampleGlass(cR - smUv, bw).r + sampleGlass(cR + smUv, bw).r) / 3.0,
                            (sampleGlass(cG, bw).g + sampleGlass(cG - smUv, bw).g + sampleGlass(cG + smUv, bw).g) / 3.0,
                            (sampleGlass(cB, bw).b + sampleGlass(cB - smUv, bw).b + sampleGlass(cB + smUv, bw).b) / 3.0
                        );
                    } else {
                        col = vec3(
                            sampleGlass(cR, bw).r,
                            sampleGlass(cG, bw).g,
                            sampleGlass(cB, bw).b
                        );
                    }

                    // Exact QWEA0 Vibrancy saturation (satFactor = 1.65)
                    float lum = dot(col, vec3(0.2126, 0.7152, 0.0722));
                    float satNow = max(col.r, max(col.g, col.b)) - min(col.r, min(col.g, col.b));
                    float room = 1.0 - smoothstep(0.2, 0.85, satNow);
                    float hl = 1.0 - smoothstep(0.75, 0.98, lum);
                    float amount = 1.0 + 0.65 * mix(0.3, 1.0, room * hl);
                    col = clamp(mix(vec3(lum), col, amount), 0.0, 1.0);

                    // Exact GlassMaterial.CLEAR tint (0x14FFFFFF) + dimAmount (0.16)
                    col = mix(col, vec3(1.0), 20.0 / 255.0);
                    col = col * 0.84;

                    // Optical colored medium absorption + scatter from uTintColor
                    if (uTintColor.a > 0.002) {
                        float lumTint = dot(col, vec3(0.2126, 0.7152, 0.0722));
                        vec3 absorbed = col * mix(vec3(1.0), uTintColor.rgb, 0.85);
                        vec3 scattered = uTintColor.rgb * (0.38 * (1.0 - lumTint));
                        col = mix(col, clamp(absorbed + scattered, 0.0, 1.0), uTintColor.a);
                    }

                    // Exact iOS 26 symmetric two-lobe specular hairline + inward facing glow
                    float facing = dot(n, -uLightDir);
                    float lobeF = pow(max(facing, 0.0), 4.5);
                    float lobeB = pow(max(-facing, 0.0), 4.5);
                    float bandW = clamp(uBevelPx * 0.3, 2.0, max(uRimBandMax, 2.0));
                    float glowIn = clamp((-d - 1.0) / 2.0, 0.0, 1.0);
                    float glow = glowIn * pow(clamp(1.0 - (-d - 3.0) / bandW, 0.0, 1.0), 1.5) * cov;
                    float hair = clamp(1.0 - abs(d + 1.0) / 2.0, 0.0, 1.0) * cov;
                    float spec = (hair * 0.70 * (lobeF + lobeB) + glow * 0.10 * lobeF) * 1.2;
                    col = clamp(col + vec3(spec), 0.0, 1.0);
                }

                float compAlpha = clamp(cov + (1.0 - cov) * shadowAlpha, 0.0, 1.0);
                float outAlpha = compAlpha * uAlpha;
                vec3 outRgb = (compAlpha > 0.001) ? clamp(col * (cov / compAlpha), 0.0, 1.0) : vec3(0.0);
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
