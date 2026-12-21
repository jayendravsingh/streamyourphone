package com.streamyourphone.capture

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * OpenGL ES 2.0 renderer that receives frames from a MediaProjection VirtualDisplay
 * via SurfaceTexture and renders them onto Android Auto's Surface with aspect-ratio
 * FIT/FILL scaling and clockwise 90-degree rotation support.
 */
class FrameRenderer {

    private var thread: HandlerThread? = null
    private var handler: Handler? = null

    private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
    private var eglConfig: EGLConfig? = null
    private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
    private var carSurfaceWidth: Int = 0
    private var carSurfaceHeight: Int = 0

    private var program: Int = 0
    private var oesTextureId: Int = 0
    private var surfaceTexture: SurfaceTexture? = null
    private var inputSurface: Surface? = null

    private var posHandle: Int = 0
    private var texHandle: Int = 0
    private var texMatrixHandle: Int = 0
    private var samplerHandle: Int = 0

    private val texMatrix = FloatArray(16)
    private val quadBuffer: FloatBuffer = createFloatBuffer(QUAD_VERTICES)
    private var uvBuffer: FloatBuffer = createFloatBuffer(ViewportTransform.texCoordsForRotation(0))

    @Volatile
    private var scaleMode: ScaleMode = ScaleMode.FIT

    @Volatile
    private var rotationDegrees: Int = 0

    @Volatile
    private var pausedBySafety: Boolean = false

    private var sourceWidth: Int = 0
    private var sourceHeight: Int = 0
    private var hasFrame: Boolean = false
    private var lastViewportLog: String? = null

    private fun ensureHandler(): Handler {
        handler?.let { return it }
        synchronized(this) {
            handler?.let { return it }
            val ht = HandlerThread("FrameRenderer").apply { start() }
            val h = Handler(ht.looper)
            thread = ht
            handler = h
            return h
        }
    }

    fun attachCarSurface(surface: Surface, width: Int, height: Int) {
        ensureHandler().post {
            if (!surface.isValid) {
                Log.w(TAG, "Ignoring invalid car surface (${width}x$height)")
                return@post
            }
            initEglContextIfNeeded()
            destroyWindowSurface()
            carSurfaceWidth = width
            carSurfaceHeight = height
            val created = EGL14.eglCreateWindowSurface(
                eglDisplay,
                eglConfig,
                surface,
                intArrayOf(EGL14.EGL_NONE),
                0
            )
            if (created == EGL14.EGL_NO_SURFACE) {
                val err = EGL14.eglGetError()
                Log.e(
                    TAG,
                    "Failed to create EGL window surface (${width}x$height, valid=${surface.isValid}): eglError=0x${Integer.toHexString(err)}"
                )
                return@post
            }
            eglSurface = created
            Log.d(TAG, "Attached car EGL surface ${width}x$height")
            if (!makeCurrent()) {
                val err = EGL14.eglGetError()
                Log.e(TAG, "eglMakeCurrent failed: eglError=0x${Integer.toHexString(err)}")
                destroyWindowSurface()
                return@post
            }
            ensureGlResources()
            renderIdleOrLastFrame()
        }
    }

    fun detachCarSurface() {
        handler?.post {
            destroyWindowSurface()
            carSurfaceWidth = 0
            carSurfaceHeight = 0
        }
    }

    /**
     * Ensures the internal SurfaceTexture / input Surface exists with the given
     * capture dimensions, then delivers it on the renderer thread.
     */
    fun acquireInputSurface(
        captureWidth: Int,
        captureHeight: Int,
        onReady: (Surface) -> Unit
    ) {
        ensureHandler().post {
            sourceWidth = captureWidth
            sourceHeight = captureHeight
            hasFrame = false
            initEglContextIfNeeded()
            if (eglSurface == EGL14.EGL_NO_SURFACE) {
                // Create a tiny offscreen pbuffer so GL objects can be created before car connects.
                val pbuffer = EGL14.eglCreatePbufferSurface(
                    eglDisplay,
                    eglConfig,
                    intArrayOf(
                        EGL14.EGL_WIDTH, 1,
                        EGL14.EGL_HEIGHT, 1,
                        EGL14.EGL_NONE
                    ),
                    0
                )
                EGL14.eglMakeCurrent(eglDisplay, pbuffer, pbuffer, eglContext)
                ensureGlResources()
                EGL14.eglMakeCurrent(
                    eglDisplay,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_SURFACE,
                    EGL14.EGL_NO_CONTEXT
                )
                EGL14.eglDestroySurface(eglDisplay, pbuffer)
            } else {
                makeCurrent()
                ensureGlResources()
            }
            surfaceTexture?.setDefaultBufferSize(captureWidth, captureHeight)
            inputSurface?.let(onReady)
        }
    }

    fun setScaleMode(mode: ScaleMode) {
        scaleMode = mode
        handler?.post { renderIdleOrLastFrame() }
    }

    fun setRotationDegrees(degrees: Int) {
        val normalized = ViewportTransform.normalizeRotation(degrees)
        rotationDegrees = normalized
        handler?.post {
            uvBuffer = createFloatBuffer(ViewportTransform.texCoordsForRotation(normalized))
            renderIdleOrLastFrame()
        }
    }

    fun setSourceSize(width: Int, height: Int) {
        handler?.post {
            sourceWidth = width
            sourceHeight = height
            surfaceTexture?.setDefaultBufferSize(width, height)
            renderIdleOrLastFrame()
        }
    }

    fun setPausedBySafety(paused: Boolean) {
        if (pausedBySafety == paused) return
        pausedBySafety = paused
        handler?.post { renderIdleOrLastFrame() }
    }

    fun clearToIdle() {
        handler?.post {
            hasFrame = false
            renderIdleOrLastFrame()
        }
    }

    fun releaseInputSurface() {
        handler?.post {
            hasFrame = false
            surfaceTexture?.setOnFrameAvailableListener(null)
            inputSurface?.release()
            inputSurface = null
            surfaceTexture?.release()
            surfaceTexture = null
            if (oesTextureId != 0 && eglSurface != EGL14.EGL_NO_SURFACE && makeCurrent()) {
                GLES20.glDeleteTextures(1, intArrayOf(oesTextureId), 0)
                oesTextureId = 0
            }
            renderIdleOrLastFrame()
        }
    }

    private fun initEglContextIfNeeded() {
        if (eglContext != EGL14.EGL_NO_CONTEXT) return

        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

        val attribList = intArrayOf(
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT or EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8,
            EGL14.EGL_GREEN_SIZE, 8,
            EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL14.EGL_NONE
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val numConfigs = IntArray(1)
        EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
        eglConfig = configs[0] ?: error("No suitable EGL config found")

        val contextAttribs = intArrayOf(
            EGL14.EGL_CONTEXT_CLIENT_VERSION, 2,
            EGL14.EGL_NONE
        )
        eglContext = EGL14.eglCreateContext(
            eglDisplay,
            eglConfig,
            EGL14.EGL_NO_CONTEXT,
            contextAttribs,
            0
        )
    }

    private fun ensureGlResources() {
        if (program == 0) {
            program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            posHandle = GLES20.glGetAttribLocation(program, "aPosition")
            texHandle = GLES20.glGetAttribLocation(program, "aTexCoord")
            texMatrixHandle = GLES20.glGetUniformLocation(program, "uTexMatrix")
            samplerHandle = GLES20.glGetUniformLocation(program, "sTexture")
        }
        if (oesTextureId == 0) {
            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            oesTextureId = textures[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_LINEAR
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S,
                GLES20.GL_CLAMP_TO_EDGE
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T,
                GLES20.GL_CLAMP_TO_EDGE
            )
        }
        if (surfaceTexture == null) {
            val st = SurfaceTexture(oesTextureId)
            st.setOnFrameAvailableListener(
                { onFrameAvailable() },
                handler
            )
            if (sourceWidth > 0 && sourceHeight > 0) {
                st.setDefaultBufferSize(sourceWidth, sourceHeight)
            }
            surfaceTexture = st
            inputSurface = Surface(st)
        }
    }

    private fun onFrameAvailable() {
        val st = surfaceTexture ?: return
        if (eglSurface == EGL14.EGL_NO_SURFACE) return
        if (!makeCurrent()) return
        try {
            st.updateTexImage()
            st.getTransformMatrix(texMatrix)
            hasFrame = true
            if (pausedBySafety) {
                renderIdleBackground()
            } else {
                drawFrame()
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Error updating frame texture", e)
        }
    }

    private fun renderIdleOrLastFrame() {
        if (eglSurface == EGL14.EGL_NO_SURFACE) return
        if (!makeCurrent()) return
        if (hasFrame && surfaceTexture != null && !pausedBySafety) {
            drawFrame()
        } else {
            renderIdleBackground()
        }
    }

    private fun renderIdleBackground() {
        GLES20.glViewport(0, 0, carSurfaceWidth, carSurfaceHeight)
        // Dark slate background (#0F172A) while idle or paused by safety guard
        GLES20.glClearColor(0.059f, 0.090f, 0.165f, 1.0f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun drawFrame() {
        GLES20.glViewport(0, 0, carSurfaceWidth, carSurfaceHeight)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        val vp = ViewportTransform.computeViewport(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            targetWidth = carSurfaceWidth,
            targetHeight = carSurfaceHeight,
            rotationDegrees = rotationDegrees,
            scaleMode = scaleMode
        )
        val vpKey = "src=${sourceWidth}x$sourceHeight dst=${carSurfaceWidth}x$carSurfaceHeight rot=$rotationDegrees mode=$scaleMode vp=(${vp.x},${vp.y},${vp.width},${vp.height})"
        if (vpKey != lastViewportLog) {
            lastViewportLog = vpKey
            Log.d(TAG, vpKey)
        }
        GLES20.glViewport(vp.x, vp.y, vp.width, vp.height)

        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, oesTextureId)
        GLES20.glUniform1i(samplerHandle, 0)
        GLES20.glUniformMatrix4fv(texMatrixHandle, 1, false, texMatrix, 0)

        quadBuffer.position(0)
        GLES20.glEnableVertexAttribArray(posHandle)
        GLES20.glVertexAttribPointer(posHandle, 2, GLES20.GL_FLOAT, false, 0, quadBuffer)

        uvBuffer.position(0)
        GLES20.glEnableVertexAttribArray(texHandle)
        GLES20.glVertexAttribPointer(texHandle, 2, GLES20.GL_FLOAT, false, 0, uvBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posHandle)
        GLES20.glDisableVertexAttribArray(texHandle)

        EGL14.eglSwapBuffers(eglDisplay, eglSurface)
    }

    private fun makeCurrent(): Boolean {
        if (eglDisplay == EGL14.EGL_NO_DISPLAY || eglSurface == EGL14.EGL_NO_SURFACE) {
            return false
        }
        return EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)
    }

    private fun destroyWindowSurface() {
        if (eglDisplay != EGL14.EGL_NO_DISPLAY && eglSurface != EGL14.EGL_NO_SURFACE) {
            EGL14.eglMakeCurrent(
                eglDisplay,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_SURFACE,
                EGL14.EGL_NO_CONTEXT
            )
            EGL14.eglDestroySurface(eglDisplay, eglSurface)
            eglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        return shader
    }

    private fun createFloatBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }

    companion object {
        private const val TAG = "FrameRenderer"

        private val QUAD_VERTICES = floatArrayOf(
            -1f, -1f,
            1f, -1f,
            -1f, 1f,
            1f, 1f
        )

        private const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """
    }
}
