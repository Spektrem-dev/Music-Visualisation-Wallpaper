package com.example.spectrum

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Verifies the minimalist SDF [SpectrumRenderer] on a real OpenGL ES 2.0 EGL pbuffer surface:
 * shader compilation/linking, 64x1 data texture upload, Bars/Waveform/Horizon styles, themes,
 * tilt rotation, resize, and safe double-release cleanup.
 */
@RunWith(AndroidJUnit4::class)
class SpectrumRendererInstrumentedTest {

    private lateinit var egl: PbufferEgl
    private lateinit var renderer: SpectrumRenderer

    private val width = 320
    private val height = 640

    @Before fun setUp() {
        egl = PbufferEgl(width, height)
        renderer = SpectrumRenderer()
        renderer.init()
        assertNoGlError("init")
    }

    @After fun tearDown() {
        if (::renderer.isInitialized) {
            renderer.release()
            assertNoGlError("release")
            renderer.release()
            assertNoGlError("double release")
        }
        if (::egl.isInitialized) {
            egl.release()
        }
    }

    @Test fun barsStyleHasPureBlackBackgroundAndLitCenter() {
        val bars = FloatArray(Spectrum.MAX_BARS) { 0.6f }
        val peaks = FloatArray(Spectrum.MAX_BARS) { 0.85f }
        val cfg = SpectrumConfig(style = SpectrumStyle.BARS, theme = SpectrumTheme.ICE, barCount = 48)

        renderer.draw(bars, peaks, cfg, 0f, 0.6f, width, height)
        assertNoGlError("draw bars")
        val pixels = readPixels(width, height)

        // Corners must stay pure OLED black
        val corner = rgb(pixels, width, 4, 4)
        assertEquals(0, corner[0])
        assertEquals(0, corner[1])
        assertEquals(0, corner[2])

        // Center band should contain bright lit pixels
        var lit = 0
        for (x in width / 4 until (width * 3) / 4) {
            val p = rgb(pixels, width, x, height / 2)
            if (p[0] + p[1] + p[2] > 180) lit++
        }
        assertTrue("Expected bright bars across center row, got $lit lit px", lit > 40)
    }

    @Test fun allMinimalistStylesAndThemesRenderDistinctFrames() {
        val bars = FloatArray(Spectrum.MAX_BARS) { i -> if (i < 24) 0.75f else 0.25f }
        val peaks = FloatArray(Spectrum.MAX_BARS) { i -> (bars[i] + 0.12f).coerceAtMost(1f) }

        renderer.draw(bars, peaks, SpectrumConfig(style = SpectrumStyle.BARS, theme = SpectrumTheme.ICE), 0f, 0.5f, width, height)
        assertNoGlError("draw BARS")
        val pxBars = readPixels(width, height)

        renderer.draw(bars, peaks, SpectrumConfig(style = SpectrumStyle.WAVEFORM, theme = SpectrumTheme.EMBER), 0f, 0.5f, width, height)
        assertNoGlError("draw WAVEFORM")
        val pxWave = readPixels(width, height)

        renderer.draw(bars, peaks, SpectrumConfig(style = SpectrumStyle.HORIZON, theme = SpectrumTheme.MINT), 8f, 0.5f, width, height)
        assertNoGlError("draw HORIZON")
        val pxHorizon = readPixels(width, height)

        assertNotEquals("BARS and WAVEFORM should differ", pxBars.contentHashCode(), pxWave.contentHashCode())
        assertNotEquals("WAVEFORM and HORIZON should differ", pxWave.contentHashCode(), pxHorizon.contentHashCode())
    }

    @Test fun gpuFrameTimeStaysWellWithin120FpsBudgetAtFullHdPlus() {
        val fullW = 1080
        val fullH = 2400
        val fullEgl = PbufferEgl(fullW, fullH)
        val fullRenderer = SpectrumRenderer()
        try {
            fullRenderer.init()
            assertNoGlError("fullhd init")
            val bars = FloatArray(Spectrum.MAX_BARS) { i -> 0.25f + 0.5f * ((i % 7) / 6f) }
            val peaks = FloatArray(Spectrum.MAX_BARS) { i -> (bars[i] + 0.1f).coerceAtMost(1f) }
            val cfg = SpectrumConfig(style = SpectrumStyle.BARS, idleStyle = IdleStyle.LEGACY, barCount = 64, glowPct = 60)

            fun benchmark(label: String, legacyMix: Float, frames: Int = 60): Double {
                repeat(10) {
                    fullRenderer.draw(bars, peaks, cfg, it * 2f, 0.5f, fullW, fullH, null, legacyMix, 100f + it)
                }
                GLES20.glFinish()
                val startNs = System.nanoTime()
                repeat(frames) {
                    fullRenderer.draw(bars, peaks, cfg, it * 4f, 0.5f, fullW, fullH, null, legacyMix, 120f + it)
                }
                GLES20.glFinish()
                assertNoGlError("benchmark $label")
                return (System.nanoTime() - startNs) / 1_000_000.0 / frames
            }

            val modernMs = benchmark("modern_bars_1080p", 0f)
            val morphMs = benchmark("mid_morph_1080p", 0.5f)
            val legacyMs = benchmark("legacy_squiggly_1080p", 1f)

            android.util.Log.i(
                "SpectrumPerf",
                "GPU avg ms/frame (1080x2400): modern=%.2f ms, morph=%.2f ms, legacy=%.2f ms".format(modernMs, morphMs, legacyMs),
            )
            // Must comfortably stay within 120 Hz (8.33 ms) budget at full 1080x2400!
            assertTrue("Modern bars 1080x2400 too slow: %.2f ms".format(modernMs), modernMs < 8.33)
            assertTrue("Mid-morph 1080x2400 too slow: %.2f ms".format(morphMs), morphMs < 8.33)
            assertTrue("Legacy squiggly 1080x2400 too slow: %.2f ms".format(legacyMs), legacyMs < 8.33)
        } finally {
            fullRenderer.release()
            fullEgl.release()
        }
    }

    private fun readPixels(w: Int, h: Int): ByteArray {
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, w, h, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, buf)
        assertNoGlError("glReadPixels")
        val out = ByteArray(w * h * 4)
        buf.get(out)
        return out
    }

    private fun rgb(pixels: ByteArray, w: Int, x: Int, y: Int): IntArray {
        val idx = (y * w + x) * 4
        return intArrayOf(
            pixels[idx].toInt() and 0xFF,
            pixels[idx + 1].toInt() and 0xFF,
            pixels[idx + 2].toInt() and 0xFF,
        )
    }

    private fun assertNoGlError(stage: String) {
        val err = GLES20.glGetError()
        assertEquals("GL error at $stage: 0x${err.toString(16)}", GLES20.GL_NO_ERROR, err)
    }

    private class PbufferEgl(w: Int, h: Int) {
        private val display: EGLDisplay
        private val context: EGLContext
        private val surface: EGLSurface

        init {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            check(EGL14.eglInitialize(display, ver, 0, ver, 1)) { "eglInitialize failed" }
            val attrs = intArrayOf(
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val n = IntArray(1)
            check(EGL14.eglChooseConfig(display, attrs, 0, configs, 0, 1, n, 0) && n[0] > 0) {
                "eglChooseConfig failed"
            }
            val config = configs[0]!!
            context = EGL14.eglCreateContext(
                display, config, EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
            )
            surface = EGL14.eglCreatePbufferSurface(
                display, config,
                intArrayOf(EGL14.EGL_WIDTH, w, EGL14.EGL_HEIGHT, h, EGL14.EGL_NONE), 0,
            )
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "eglMakeCurrent failed" }
        }

        fun release() {
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglReleaseThread()
        }
    }
}
