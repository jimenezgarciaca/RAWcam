package com.jimenezgarciaca.rawcam.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * Visor con OpenGL. La cámara escribe en una SurfaceTexture y el visor la
 * dibuja con un shader, que en la release 2 añadirá cebras y focus peaking.
 *
 * El contenedor debe tener la misma proporción que el buffer (3:4 en vertical)
 * para que no haya deformación.
 */
@SuppressLint("ViewConstructor")
class PreviewView(
    context: Context,
    onSurfaceTexture: (SurfaceTexture) -> Unit,
) : GLSurfaceView(context) {

    private val renderer = PreviewRenderer(this, onSurfaceTexture)

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    // El giro del sensor y el espejo de la frontal no se aplican aquí: Camera2
    // los marca en cada buffer y ya vienen en la matriz de getTransformMatrix().

    /** Activa el focus peaking: resalta en verde los bordes nítidos. */
    fun setPeaking(enabled: Boolean) {
        renderer.peaking = enabled
        requestRender()
    }

    /**
     * Giro de la pantalla en grados. La matriz de la SurfaceTexture deja la
     * imagen derecha para el móvil en vertical; con la pantalla girada hay que
     * girarla en sentido contrario.
     */
    fun setDisplayRotation(degrees: Int) {
        renderer.displayRotation = degrees
        requestRender()
    }

    /**
     * Captura lo que muestra el visor (sin peaking), reducido a unos [maxSide]
     * píxeles, para la miniatura de la última foto. [onReady] se llama en el
     * hilo principal.
     */
    fun snapshot(maxSide: Int = 192, onReady: (Bitmap) -> Unit) {
        renderer.snapshotSide = maxSide
        renderer.snapshotRequest = onReady
        requestRender()
    }

    /** Modo nocturno: el visor en rojo atenuado. */
    fun setNight(on: Boolean) {
        renderer.night = on
        requestRender()
    }

    /**
     * Lupa sin recorte en el sensor: amplía la imagen del visor [zoom] veces
     * alrededor de (u, v), en coordenadas 0-1 del visor tal como se ve.
     */
    fun setViewZoom(zoom: Float, u: Float, v: Float) {
        // El centro se limita para que la zona ampliada no se salga de la imagen.
        val margin = if (zoom > 1f) 0.5f / zoom else 0.5f
        val cu = u.coerceIn(margin, 1f - margin)
        val cv = v.coerceIn(margin, 1f - margin)
        renderer.zoom = zoom
        renderer.zoomCx = cu * 2f - 1f
        renderer.zoomCy = 1f - cv * 2f
        requestRender()
    }

    /** Tamaño del buffer de la cámara, para que el peaking compare píxeles vecinos. */
    fun setBufferSize(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            renderer.texelX = 1f / width
            renderer.texelY = 1f / height
        }
    }

    private class PreviewRenderer(
        private val view: GLSurfaceView,
        private val onSurfaceTexture: (SurfaceTexture) -> Unit,
    ) : GLSurfaceView.Renderer {

        @Volatile var peaking = false
        @Volatile var displayRotation = 0
        @Volatile var texelX = 1f / 1440
        @Volatile var texelY = 1f / 1080
        @Volatile var zoom = 1f
        @Volatile var zoomCx = 0f
        @Volatile var zoomCy = 0f
        @Volatile var snapshotRequest: ((Bitmap) -> Unit)? = null
        @Volatile var snapshotSide = 192
        private var viewWidth = 0
        private var viewHeight = 0

        private var program = 0

        // Posiciones de atributos y uniformes: se buscan una vez, no en cada fotograma.
        private var aPosition = 0
        private var aTexCoord = 0
        private var uMvp = 0
        private var uZoom = 0
        private var uTexMatrix = 0
        private var uTexture = 0
        private var uPeaking = 0
        private var uNight = 0
        @Volatile var night = false
        private var uTexel = 0
        private var textureId = 0
        private var surfaceTexture: SurfaceTexture? = null
        private val texMatrix = FloatArray(16)
        private val mvpMatrix = FloatArray(16)

        private val vertices = floatBuffer(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        private val texCoords = floatBuffer(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)

        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            textureId = ids[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
            program = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            aPosition = GLES20.glGetAttribLocation(program, "aPosition")
            aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
            uMvp = GLES20.glGetUniformLocation(program, "uMvp")
            uZoom = GLES20.glGetUniformLocation(program, "uZoom")
            uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
            uTexture = GLES20.glGetUniformLocation(program, "uTexture")
            uPeaking = GLES20.glGetUniformLocation(program, "uPeaking")
            uNight = GLES20.glGetUniformLocation(program, "uNight")
            uTexel = GLES20.glGetUniformLocation(program, "uTexel")

            val texture = SurfaceTexture(textureId)
            texture.setOnFrameAvailableListener { view.requestRender() }
            surfaceTexture = texture
            view.post { onSurfaceTexture(texture) }
        }

        override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
            GLES20.glViewport(0, 0, width, height)
            viewWidth = width
            viewHeight = height
        }

        override fun onDrawFrame(gl: GL10?) {
            val texture = surfaceTexture ?: return
            try {
                texture.updateTexImage()
            } catch (e: RuntimeException) {
                return
            }
            texture.getTransformMatrix(texMatrix)

            val request = snapshotRequest
            if (request != null && viewWidth > 0 && viewHeight > 0) {
                snapshotRequest = null
                // La miniatura, sin los bordes del peaking.
                draw(peak = false)
                val bitmap = readSnapshot()
                view.post { request(bitmap) }
            }
            draw(peaking)
        }

        private fun readSnapshot(): Bitmap {
            val w = viewWidth
            val h = viewHeight
            val buffer = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buffer)
            val full = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            buffer.rewind()
            full.copyPixelsFromBuffer(buffer)
            // OpenGL lee de abajo arriba: se voltea y se reduce a la vez.
            val scale = snapshotSide.toFloat() / maxOf(w, h)
            val m = android.graphics.Matrix().apply { setScale(scale, -scale) }
            val small = Bitmap.createBitmap(full, 0, 0, w, h, m, true)
            full.recycle()
            return small
        }

        private fun draw(peak: Boolean) {
            Matrix.setIdentityM(mvpMatrix, 0)
            if (displayRotation != 0) Matrix.rotateM(mvpMatrix, 0, displayRotation.toFloat(), 0f, 0f, 1f)

            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)

            GLES20.glEnableVertexAttribArray(aPosition)
            GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, vertices)
            GLES20.glEnableVertexAttribArray(aTexCoord)
            GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, texCoords)
            GLES20.glUniformMatrix4fv(uMvp, 1, false, mvpMatrix, 0)
            GLES20.glUniform3f(uZoom, zoomCx, zoomCy, zoom)
            GLES20.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glUniform1i(uTexture, 0)
            GLES20.glUniform1f(uPeaking, if (peak) 1f else 0f)
            GLES20.glUniform1f(uNight, if (night) 1f else 0f)
            GLES20.glUniform2f(uTexel, texelX, texelY)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPosition)
            GLES20.glDisableVertexAttribArray(aTexCoord)
        }

        private fun floatBuffer(vararg values: Float): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(values)
                position(0)
            }

        private fun compile(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                val log = GLES20.glGetShaderInfoLog(shader)
                GLES20.glDeleteShader(shader)
                throw IllegalStateException("shader: $log")
            }
            return shader
        }

        private fun buildProgram(vertex: String, fragment: String): Int {
            val p = GLES20.glCreateProgram()
            GLES20.glAttachShader(p, compile(GLES20.GL_VERTEX_SHADER, vertex))
            GLES20.glAttachShader(p, compile(GLES20.GL_FRAGMENT_SHADER, fragment))
            GLES20.glLinkProgram(p)
            val status = IntArray(1)
            GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) throw IllegalStateException("programa: ${GLES20.glGetProgramInfoLog(p)}")
            return p
        }
    }

    private companion object {
        const val VERTEX_SHADER = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uMvp;
            uniform mat4 uTexMatrix;
            uniform vec3 uZoom;
            varying vec2 vTexCoord;
            void main() {
                vec4 p = uMvp * aPosition;
                // Lupa: el punto (uZoom.x, uZoom.y) pasa al centro, ampliado uZoom.z veces.
                p.xy = (p.xy - uZoom.xy) * uZoom.z;
                gl_Position = p;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """

        const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            uniform float uPeaking;
            uniform float uNight;
            uniform vec2 uTexel;
            float luma(vec2 p) {
                return dot(texture2D(uTexture, p).rgb, vec3(0.299, 0.587, 0.114));
            }
            void main() {
                vec4 c = texture2D(uTexture, vTexCoord);
                if (uPeaking > 0.5) {
                    float gx = luma(vTexCoord + vec2(uTexel.x, 0.0)) - luma(vTexCoord - vec2(uTexel.x, 0.0));
                    float gy = luma(vTexCoord + vec2(0.0, uTexel.y)) - luma(vTexCoord - vec2(0.0, uTexel.y));
                    if (abs(gx) + abs(gy) > 0.22) {
                        c = vec4(0.2, 1.0, 0.3, 1.0);
                    }
                }
                if (uNight > 0.5) {
                    // Modo nocturno: solo rojo, atenuado, para no perder la visión nocturna.
                    float y = dot(c.rgb, vec3(0.299, 0.587, 0.114));
                    c = vec4(y * 0.7, 0.0, 0.0, 1.0);
                }
                gl_FragColor = c;
            }
        """
    }
}
