package com.example.spectrum

import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * OpenGL ES 2.0 replacement for the original RenderScript scene: one 1024-column triangle strip
 * (top0, bottom0, top1, bottom1, ...) textured with the 64x1 "ice" gradient (white core, blue tips).
 *
 * Uses a static VBO for column x positions and gradient coordinates (uploaded once) and a compact
 * dynamic VBO for column y heights (8 KB/frame via bulk FloatBuffer copy + glBufferSubData instead
 * of 2,048 indexed puts and 32 KB client-side uploads). Single program/texture/attribute state stays
 * bound, and the viewport and transform matrix are updated only when size or rotation changes.
 */
class SpectrumRenderer(private val context: Context) {
    private val vertexCount = Spectrum.COLUMNS * 2
    private val yByteSize = vertexCount * 4
    private val yArray = FloatArray(vertexCount)
    private val yBuffer: FloatBuffer =
        ByteBuffer.allocateDirect(yByteSize).order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val matrix = FloatArray(16)
    private val tmpIds = IntArray(2)

    private var program = 0
    private var uMatrix = 0
    private var texture = 0
    private var staticVbo = 0
    private var yVbo = 0

    private var lastW = -1
    private var lastH = -1
    private var lastRot = Float.NaN

    fun init() {
        program = link(VERTEX_SHADER, FRAGMENT_SHADER)
        val aXS = GLES20.glGetAttribLocation(program, "aXS")
        val aY = GLES20.glGetAttribLocation(program, "aY")
        uMatrix = GLES20.glGetUniformLocation(program, "uMatrix")
        val uTex = GLES20.glGetUniformLocation(program, "uTex")

        // Static attributes (x, s): uploaded once to a GL_STATIC_DRAW VBO. Unused t = 0 is dropped.
        val staticData = FloatArray(vertexCount * 2)
        val half = (Spectrum.COLUMNS - 1) / 2f
        var k = 0
        for (i in 0 until Spectrum.COLUMNS) {
            val x = i - half
            staticData[k++] = x; staticData[k++] = 0f   // top vertex
            staticData[k++] = x; staticData[k++] = 1f   // bottom vertex
        }
        val staticBuf = ByteBuffer.allocateDirect(staticData.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        staticBuf.put(staticData).position(0)

        GLES20.glGenBuffers(2, tmpIds, 0)
        staticVbo = tmpIds[0]
        yVbo = tmpIds[1]

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, staticVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, staticData.size * 4, staticBuf, GLES20.GL_STATIC_DRAW)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, yVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, yByteSize, null, GLES20.GL_DYNAMIC_DRAW)

        GLES20.glGenTextures(1, tmpIds, 0)
        texture = tmpIds[0]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texture)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        val opts = BitmapFactory.Options().apply { inScaled = false }
        val bmp = BitmapFactory.decodeResource(context.resources, R.drawable.ice, opts)
            ?: throw RuntimeException("ice texture missing")
        GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
        bmp.recycle()

        // Bind the single program, texture, and attribute layout once for the lifetime of this context.
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glUseProgram(program)
        GLES20.glUniform1i(uTex, 0)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, staticVbo)
        GLES20.glVertexAttribPointer(aXS, 2, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glEnableVertexAttribArray(aXS)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, yVbo)
        GLES20.glVertexAttribPointer(aY, 1, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glEnableVertexAttribArray(aY)
    }

    fun draw(top: FloatArray, bottom: FloatArray, rotationDeg: Float, width: Int, height: Int) {
        val sizeChanged = width != lastW || height != lastH
        if (sizeChanged) {
            GLES20.glViewport(0, 0, width, height)
            lastW = width
            lastH = height
        }
        if (sizeChanged || rotationDeg != lastRot) {
            Transform.buildMatrix(matrix, width, height, rotationDeg)
            GLES20.glUniformMatrix4fv(uMatrix, 1, false, matrix, 0)
            lastRot = rotationDeg
        }

        // Clear lets tile-based GPUs discard the previous framebuffer instead of loading it from RAM.
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        var j = 0
        for (i in 0 until Spectrum.COLUMNS) {
            yArray[j++] = top[i]
            yArray[j++] = bottom[i]
        }
        yBuffer.position(0)
        yBuffer.put(yArray)
        yBuffer.position(0)
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, yByteSize, yBuffer)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, vertexCount)
    }

    fun release() {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        if (staticVbo != 0 || yVbo != 0) {
            tmpIds[0] = staticVbo
            tmpIds[1] = yVbo
            GLES20.glDeleteBuffers(2, tmpIds, 0)
            staticVbo = 0
            yVbo = 0
        }
        if (texture != 0) {
            tmpIds[0] = texture
            GLES20.glDeleteTextures(1, tmpIds, 0)
            texture = 0
        }
        if (program != 0) {
            GLES20.glDeleteProgram(program)
            program = 0
        }
        lastW = -1
        lastH = -1
        lastRot = Float.NaN
    }

    private fun link(vs: String, fs: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glLinkProgram(p)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(p, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("link failed: " + GLES20.glGetProgramInfoLog(p))
        GLES20.glDeleteShader(v)
        GLES20.glDeleteShader(f)
        return p
    }

    private fun compile(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) throw RuntimeException("shader failed: " + GLES20.glGetShaderInfoLog(s))
        return s
    }

    private companion object {
        const val VERTEX_SHADER = """
            uniform mat4 uMatrix;
            attribute vec2 aXS;
            attribute float aY;
            varying float vTex;
            void main() {
                gl_Position = uMatrix * vec4(aXS.x, aY, 0.0, 1.0);
                vTex = aXS.y;
            }
        """
        const val FRAGMENT_SHADER = """
            precision mediump float;
            uniform sampler2D uTex;
            varying float vTex;
            void main() {
                gl_FragColor = texture2D(uTex, vec2(vTex, 0.5));
            }
        """
    }
}
