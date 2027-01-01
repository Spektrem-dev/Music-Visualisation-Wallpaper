package com.example.spectrum.aurora

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.spectrum.aurora.audio.AuroraScenarioSynthesizer
import com.example.spectrum.aurora.engine.AuroraEngine
import com.example.spectrum.aurora.gl.AuroraGlRenderer
import com.example.spectrum.aurora.model.AURORA_FFT_SIZE
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraOrganId
import com.example.spectrum.aurora.model.SyntheticScenario
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Verifies [AuroraGlRenderer] + [AuroraEngine] on a real offscreen EGL OpenGL ES 3.0 / 2.0 pbuffer:
 * shader compilation, RGBA16F/RGBA8 FBO completeness, 5-pass Royal 197 rendering, portrait-fitted ribbons,
 * organ soloing, and zero GL errors.
 */
@RunWith(AndroidJUnit4::class)
class AuroraRendererInstrumentedTest {

    private lateinit var egl: OffscreenEgl
    private lateinit var renderer: AuroraGlRenderer
    private val width = 360
    private val height = 800

    @Before
    fun setUp() {
        AuroraDirectorBus.resetAll()
        egl = OffscreenEgl(width, height)
        renderer = AuroraGlRenderer(isGles3Context = egl.isGles3)
        renderer.init()
        assertNoGlError("init")
    }

    @After
    fun tearDown() {
        AuroraDirectorBus.resetAll()
        if (::renderer.isInitialized) {
            renderer.release()
            assertNoGlError("release")
        }
        if (::egl.isInitialized) {
            egl.release()
        }
    }

    @Test
    fun fivePassPipelineRendersLitAuroraRibbonsWithoutGlErrors() {
        val engine = AuroraEngine()
        val config = AuroraConfig()
        val pcm = FloatArray(AURORA_FFT_SIZE)
        val rng = Random(7)

        renderer.ensureSize(width, height, renderScale = 0.75f, preferHalfFloat = true)
        assertNoGlError("ensureSize")

        repeat(8) { frame ->
            AuroraScenarioSynthesizer.fillWindow(SyntheticScenario.HARD_DROP, frame * (1.0 / 60.0), 44100, rng, pcm)
            engine.spectrum.updateFloats(pcm, 44100, 60.0)
            engine.step(
                dt = 1.0 / 60.0,
                activeFps = 60,
                aspectX = renderer.aspectX,
                aspectY = renderer.aspectY,
                config = config
            )
            renderer.renderFrame(engine)
            assertNoGlError("renderFrame #$frame")
        }

        val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        assertNoGlError("glReadPixels")

        var litPixels = 0
        for (i in 0 until width * height) {
            val r = pixels.get(i * 4).toInt() and 0xFF
            val g = pixels.get(i * 4 + 1).toInt() and 0xFF
            val b = pixels.get(i * 4 + 2).toInt() and 0xFF
            if (r + g + b > 40) litPixels++
        }
        assertTrue("Expected glowing Aurora ribbons on screen, got $litPixels lit pixels", litPixels > 200)

        // Verify BloomHalo solo mode executes cleanly without GL errors
        AuroraDirectorBus.toggleSolo(AuroraOrganId.BLOOM_HALO)
        engine.step(1.0 / 60.0, 60, renderer.aspectX, renderer.aspectY, config)
        renderer.renderFrame(engine, respectDirectorSolo = true)
        assertNoGlError("renderFrame solo BloomHalo")
    }

    private fun assertNoGlError(where: String) {
        val err = GLES20.glGetError()
        assertEquals("GL error at $where: 0x${Integer.toHexString(err)}", GLES20.GL_NO_ERROR, err)
    }

    private class OffscreenEgl(w: Int, h: Int) {
        private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private val context: EGLContext
        private val surface: EGLSurface
        val isGles3: Boolean

        init {
            val ver = IntArray(2)
            check(EGL14.eglInitialize(display, ver, 0, ver, 1))
            var cfg = choose(0x0040)
            var ctx: EGLContext? = null
            var es3 = false
            if (cfg != null) {
                val c3 = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0)
                if (c3 != null && c3 != EGL14.EGL_NO_CONTEXT) {
                    ctx = c3; es3 = true
                }
            }
            if (ctx == null) {
                cfg = choose(EGL14.EGL_OPENGL_ES2_BIT)!!
                ctx = EGL14.eglCreateContext(display, cfg, EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0)
            }
            context = ctx!!
            isGles3 = es3
            surface = EGL14.eglCreatePbufferSurface(display, cfg, intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context))
        }

        private fun choose(bit: Int): EGLConfig? {
            val attribs = intArrayOf(
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE, bit,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val num = IntArray(1)
            return if (EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) && num[0] > 0) configs[0] else null
        }

        fun release() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }
}
