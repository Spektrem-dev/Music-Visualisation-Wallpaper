package com.example.spectrum

import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.SurfaceHolder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies [TuningStore] v3 migration & persistence on real SharedPreferences and runs
 * [RenderThread] end-to-end on a real EGL-backed [Surface] (backed by [SurfaceTexture]).
 * Restores the device's original preferences after every test.
 */
@RunWith(AndroidJUnit4::class)
class SpectrumPipelineInstrumentedTest {

    private lateinit var context: Context
    private var savedPrefs: Map<String, *>? = null

    @Before fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences(TuningStore.FILE, Context.MODE_PRIVATE)
        savedPrefs = HashMap(prefs.all)
    }

    @Suppress("UNCHECKED_CAST")
    @After fun tearDown() {
        val prefs = context.getSharedPreferences(TuningStore.FILE, Context.MODE_PRIVATE)
        val editor = prefs.edit().clear()
        savedPrefs?.forEach { (k, v) ->
            when (v) {
                is Boolean -> editor.putBoolean(k, v)
                is Int -> editor.putInt(k, v)
                is Long -> editor.putLong(k, v)
                is Float -> editor.putFloat(k, v)
                is String -> editor.putString(k, v)
                is Set<*> -> editor.putStringSet(k, v as Set<String>)
            }
        }
        editor.commit()
    }

    @Test fun tuningStoreMigratesLegacyAndRoundTripsV3Config() {
        val prefs = context.getSharedPreferences(TuningStore.FILE, Context.MODE_PRIVATE)
        // Simulate pre-v3 prefs
        prefs.edit().clear()
            .putBoolean("v2_defaults", true)
            .putBoolean("auto", false)
            .putInt("bass_pct", 99)
            .commit()

        val migrated = TuningStore.read(context)
        assertEquals(TuningStore.DEFAULTS, migrated)

        val custom = SpectrumConfig(
            style = SpectrumStyle.WAVEFORM,
            theme = SpectrumTheme.EMBER,
            barCount = 64,
            heightPct = 85,
            smoothnessPct = 40,
            glowPct = 55,
            showPeaks = false,
            scrollTilt = false,
            bassPct = 70,
            vocalPct = 130,
            treblePct = 95,
        )
        TuningStore.write(context, custom)
        assertEquals(custom, TuningStore.read(context))
    }

    @Test fun renderThreadHandlesSurfaceLifecycleAndLiveStyleReload() {
        val texture = SurfaceTexture(0).apply { setDefaultBufferSize(320, 640) }
        val surface = Surface(texture)
        val holder = StubSurfaceHolder(surface, 320, 640)
        val thread = RenderThread(context, holder)

        try {
            thread.start()
            thread.setSurfaceSize(320, 640)
            thread.setVisible(true)
            Thread.sleep(250)
            assertTrue("RenderThread should remain alive while visible", thread.isAlive)

            // Trigger live scroll tilt and style/theme reload
            thread.setScrollOffset(0.8f)
            val current = TuningStore.read(context)
            TuningStore.write(context, current.copy(style = SpectrumStyle.HORIZON, theme = SpectrumTheme.MINT))
            Thread.sleep(200)
            TuningStore.write(context, current)
            Thread.sleep(200)
            assertTrue("RenderThread should survive live style reload", thread.isAlive)

            thread.setVisible(false)
            Thread.sleep(100)
            thread.shutdown()
            assertFalse("RenderThread should exit promptly on shutdown", thread.isAlive)
        } finally {
            if (thread.isAlive) thread.shutdown()
            surface.release()
            texture.release()
        }
    }

    private class StubSurfaceHolder(
        private val surface: Surface,
        private val width: Int,
        private val height: Int,
    ) : SurfaceHolder {
        override fun addCallback(callback: SurfaceHolder.Callback?) {}
        override fun removeCallback(callback: SurfaceHolder.Callback?) {}
        override fun isCreating(): Boolean = false
        @Deprecated("Deprecated in Android framework")
        override fun setType(type: Int) {}
        override fun setFixedSize(width: Int, height: Int) {}
        override fun setSizeFromLayout() {}
        override fun setFormat(format: Int) {}
        override fun setKeepScreenOn(screenOn: Boolean) {}
        override fun lockCanvas(): Canvas? = null
        override fun lockCanvas(dirty: Rect?): Canvas? = null
        override fun unlockCanvasAndPost(canvas: Canvas?) {}
        override fun getSurfaceFrame(): Rect = Rect(0, 0, width, height)
        override fun getSurface(): Surface = surface
    }
}
