package com.mkm.frame

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Sits between the decoder and the encoder: every decoded frame is drawn once (optionally scaled
 * down, e.g. 8K → 4K, which averages 2×2 pixels into one) through an unsharp-mask shader into the encoder's input surface, with its original timestamp.
 * Must be created and used on one thread (the transcoding thread).
 */
class GlSharpener(encoderSurface: Surface, private val srcWidth: Int, private val srcHeight: Int, private val width: Int, private val height: Int, private val amount: Float, private val color: Float = 0f) {
    private val display: EGLDisplay
    private val context: EGLContext
    private val eglSurface: EGLSurface
    private val texId: Int
    private val program: Int
    private val surfaceTexture: SurfaceTexture
    val decoderSurface: Surface
    private val callbackThread = HandlerThread("mkm-frames").apply { start() }
    private val lock = Object()
    private var frameAvailable = false
    private val stMatrix = FloatArray(16)

    init {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val ver = IntArray(2); check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "EGL init" }
        val attribs = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL_RECORDABLE_ANDROID, 1, EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1); val n = IntArray(1)
        check(EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, n, 0) && n[0] > 0) { "EGL config" }
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], encoderSurface, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) { "EGL current" }

        val t = IntArray(1); GLES20.glGenTextures(1, t, 0); texId = t[0]
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        program = buildProgram()
        surfaceTexture = SurfaceTexture(texId).apply {
            setDefaultBufferSize(srcWidth, srcHeight)
            setOnFrameAvailableListener({ synchronized(lock) { frameAvailable = true; lock.notifyAll() } }, Handler(callbackThread.looper))
        }
        decoderSurface = Surface(surfaceTexture)
    }

    /** Waits for the frame the decoder just rendered, sharpens it and hands it to the encoder. */
    fun drawFrame(ptsUs: Long) {
        synchronized(lock) {
            val deadline = System.currentTimeMillis() + 2500
            while (!frameAvailable) {
                val left = deadline - System.currentTimeMillis()
                if (left <= 0) throw IllegalStateException("انتهت مهلة انتظار الإطار من فك الترميز")
                lock.wait(left)
            }
            frameAvailable = false
        }
        surfaceTexture.updateTexImage()
        surfaceTexture.getTransformMatrix(stMatrix)
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUseProgram(program)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uST"), 1, false, stMatrix, 0)
        // Sharpen at the OUTPUT pixel scale (matters when downscaling 8K → 4K).
        GLES20.glUniform2f(GLES20.glGetUniformLocation(program, "uTexel"), 1f / width, 1f / height)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uAmount"), amount)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(program, "uColor"), color)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTex"), 0)
        val pos = GLES20.glGetAttribLocation(program, "aPos")
        val uv = GLES20.glGetAttribLocation(program, "aUV")
        GLES20.glEnableVertexAttribArray(pos); GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, QUAD_POS)
        GLES20.glEnableVertexAttribArray(uv); GLES20.glVertexAttribPointer(uv, 2, GLES20.GL_FLOAT, false, 0, QUAD_UV)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        EGLExt.eglPresentationTimeANDROID(display, eglSurface, ptsUs * 1000)
        EGL14.eglSwapBuffers(display, eglSurface)
    }

    fun release() {
        runCatching { decoderSurface.release(); surfaceTexture.release() }
        runCatching {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, eglSurface); EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread(); EGL14.eglTerminate(display)
        }
        callbackThread.quitSafely()
    }

    private fun buildProgram(): Int {
        fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src); GLES20.glCompileShader(it)
            val ok = IntArray(1); GLES20.glGetShaderiv(it, GLES20.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: " + GLES20.glGetShaderInfoLog(it) }
        }
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, shader(GLES20.GL_VERTEX_SHADER, VS))
        GLES20.glAttachShader(p, shader(GLES20.GL_FRAGMENT_SHADER, FS))
        GLES20.glLinkProgram(p)
        val ok = IntArray(1); GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "link: " + GLES20.glGetProgramInfoLog(p) }
        return p
    }

    companion object {
        private const val EGL_RECORDABLE_ANDROID = 0x3142
        private fun fb(vararg f: Float) = ByteBuffer.allocateDirect(f.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(f); position(0) }
        private val QUAD_POS = fb(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        private val QUAD_UV = fb(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

        private const val VS = """
            attribute vec4 aPos; attribute vec4 aUV; uniform mat4 uST; varying vec2 vUV;
            void main(){ gl_Position = aPos; vUV = (uST * aUV).xy; }
        """

        /**
         * Unsharp mask on luma only (colours are not shifted): sharp = c + amount * (c - blur),
         * blur = 3x3 Gaussian. The boost is limited so edges don't get white halos.
         */
        private const val FS = """
            #extension GL_OES_EGL_image_external : require
            precision highp float;
            uniform samplerExternalOES uTex; uniform vec2 uTexel; uniform float uAmount; uniform float uColor; varying vec2 vUV;
            void main(){
              vec3 c  = texture2D(uTex, vUV).rgb;
              vec3 n  = texture2D(uTex, vUV + vec2(0.0, -uTexel.y)).rgb;
              vec3 s  = texture2D(uTex, vUV + vec2(0.0,  uTexel.y)).rgb;
              vec3 e  = texture2D(uTex, vUV + vec2( uTexel.x, 0.0)).rgb;
              vec3 w  = texture2D(uTex, vUV + vec2(-uTexel.x, 0.0)).rgb;
              vec3 ne = texture2D(uTex, vUV + vec2( uTexel.x, -uTexel.y)).rgb;
              vec3 nw = texture2D(uTex, vUV + vec2(-uTexel.x, -uTexel.y)).rgb;
              vec3 se = texture2D(uTex, vUV + vec2( uTexel.x,  uTexel.y)).rgb;
              vec3 sw = texture2D(uTex, vUV + vec2(-uTexel.x,  uTexel.y)).rgb;
              vec3 blur = (4.0*c + 2.0*(n+s+e+w) + (ne+nw+se+sw)) / 16.0;
              const vec3 L = vec3(0.2126, 0.7152, 0.0722);
              float d = dot(c - blur, L);
              d = clamp(d * uAmount, -0.12, 0.12);
              vec3 o = clamp(c + d, 0.0, 1.0);
              if (uColor > 0.0) {
                // Vibrance: lift dull colours more than already-strong ones (skin stays natural),
                // plus a very small contrast boost.
                float l = dot(o, L);
                float sat = max(o.r, max(o.g, o.b)) - min(o.r, min(o.g, o.b));
                o = mix(vec3(l), o, 1.0 + uColor * 0.30 * (1.0 - sat));
                o = (o - 0.5) * (1.0 + 0.06 * uColor) + 0.5;
                o = clamp(o, 0.0, 1.0);
              }
              gl_FragColor = vec4(o, 1.0);
            }
        """
    }
}
