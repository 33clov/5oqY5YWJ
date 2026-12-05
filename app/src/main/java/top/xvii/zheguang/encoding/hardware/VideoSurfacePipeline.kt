package top.xvii.zheguang.encoding.hardware

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/** 同一 IO 线程内维护解码纹理、缩放与编码 Surface。每次提交显式设置微秒时间戳。 */
internal class VideoSurfacePipeline(private val width: Int, private val height: Int) : AutoCloseable {
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var texture: SurfaceTexture? = null
    private var surface: Surface? = null
    private val worker = HandlerThread("encoding-frame")
    private val available = Semaphore(0)
    private val transform = FloatArray(16)
    private var program = 0
    private val quad = ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).also { it.position(0) }

    fun open(target: Surface): Surface {
        check(EGL14.eglInitialize(display, null, 0, null, 0))
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val attrs = intArrayOf(EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
            EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, 0x3142, 1, EGL14.EGL_NONE)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, count, 0) && count[0] > 0)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
        window = EGL14.eglCreateWindowSurface(display, configs[0], target, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, window, window, context))
        program = GLES20.glCreateProgram()
        attach(GLES20.GL_VERTEX_SHADER, "attribute vec2 p; uniform mat4 m; varying vec2 uv;" +
            "void main(){gl_Position=vec4(p,0.,1.);uv=(m*vec4(p*.5+.5,0.,1.)).xy;}")
        attach(GLES20.GL_FRAGMENT_SHADER, "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;uniform samplerExternalOES tex;varying vec2 uv;" +
            "void main(){gl_FragColor=texture2D(tex,uv);}")
        GLES20.glLinkProgram(program)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, count, 0)
        check(count[0] != 0) { GLES20.glGetProgramInfoLog(program) }
        GLES20.glUseProgram(program)
        val pos = GLES20.glGetAttribLocation(program, "p")
        GLES20.glEnableVertexAttribArray(pos)
        GLES20.glVertexAttribPointer(pos, 2, GLES20.GL_FLOAT, false, 0, quad)
        val names = IntArray(1)
        GLES20.glGenTextures(1, names, 0)
        val targetType = GLES11Ext.GL_TEXTURE_EXTERNAL_OES
        GLES20.glBindTexture(targetType, names[0])
        for (param in listOf(GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_TEXTURE_MAG_FILTER)) {
            GLES20.glTexParameteri(targetType, param, GLES20.GL_LINEAR)
        }
        worker.start()
        val source = SurfaceTexture(names[0])
        texture = source
        source.setOnFrameAvailableListener({ available.release() }, Handler(worker.looper))
        return Surface(source).also { surface = it }
    }

    private fun attach(type: Int, code: String) {
        val shader = GLES20.glCreateShader(type)
        GLES20.glShaderSource(shader, code)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { GLES20.glGetShaderInfoLog(shader) }
        GLES20.glAttachShader(program, shader)
        GLES20.glDeleteShader(shader)
    }

    fun acquire() {
        check(available.tryAcquire(5, TimeUnit.SECONDS)) { "等待解码帧超时" }
        requireNotNull(texture).apply { updateTexImage(); getTransformMatrix(transform) }
    }

    fun render(pts: Long) {
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "m"), 1, false, transform, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        check(GLES20.glGetError() == GLES20.GL_NO_ERROR) { "视频帧绘制失败" }
        check(EGLExt.eglPresentationTimeANDROID(display, window, Math.multiplyExact(pts, 1000L)))
        check(EGL14.eglSwapBuffers(display, window))
    }

    override fun close() {
        surface?.release()
        texture?.release()
        if (worker.isAlive) worker.quitSafely()
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
        EGL14.eglTerminate(display)
    }
}
