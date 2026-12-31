package com.example.spectrum

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * OpenGL ES 2.0 port of the MilkDrop pipeline for ONE preset ("$$$ Royal - Mashup (197)"), following
 * butterchurn 2.6.7 step by step:
 *   1. warp pass: previous frame through a 32x24 mesh with the per-pixel equations + the preset's
 *      warp shader  -> target texture
 *   2. three blur levels of that result (horizontal + vertical pass each)
 *   3. custom shape (a black overlay), three custom waves and the center darkening drawn on top
 *   4. comp pass: preset comp shader (mirror + blur3) to the screen
 *   5. the target becomes the next frame's "previous" texture
 * Not ported because they are invisible in this preset: motion vectors (only on loudness spikes),
 * the main waveform (alpha .001), the borders (alpha 0).
 */
class RoyalRenderer {

    companion object {
        const val MESH_W = 32
        const val MESH_H = 24
        /** Number of first frames whose passes are written to the breadcrumb file (crash locator). */
        private const val TRACE_FRAMES = 6
        private const val POS = 0
        private const val COLOR = 1
        private const val UV = 2

        private const val PRECISION = "#ifdef GL_FRAGMENT_PRECISION_HIGH\nprecision highp float;\n#else\nprecision mediump float;\n#endif\n"
    }

    private class Tex(val w: Int, val h: Int) {
        var tex = 0
        var fbo = 0
    }

    /** Band levels fed to the preset (already adjusted by the sensitivity sliders and the idle state). */
    class Levels(var bass: Double = 1.0, var mid: Double = 1.0, var treb: Double = 1.0, var bassAtt: Double = 1.0)

    private val preset = RoyalPreset()

    // ---- tuning from the settings screen (defaults = the original preset) ----
    /** Constant subtracted by the warp shader every frame: bigger = shorter trails. Original: 0.4 */
    @Volatile var trailSub = 0.4f
    /** Strength of the blurred halo. Original: 1 */
    @Volatile var glow = 1f
    /** Point mirror amount (kaleidoscope). Original: 1 */
    @Volatile var mirror = 1f
    /** Final brightness (also used for the dim idle look). */
    @Volatile var bright = 1f
    /**
     * Render size relative to the surface. 1 when the service already shrinks the surface (setFixedSize);
     * below 1 only in the fallback where that call is switched off after a crash.
     */
    @Volatile var internalScale = 1f

    /** The beat pulse the preset is using right now (for the sound check and the recording). */
    val beatPulse: Double get() = preset.q3

    /** Line speed for a smoothed bass level, after the loud-music limit (x normal), before the speed setting. */
    fun lineSpeed(bassAtt: Double): Double = preset.limitedLevel(bassAtt)

    fun setPresetTuning(punch: Double, flow: Double, waveSpeed: Double, loudCap: Double) {
        preset.punch = punch; preset.flow = flow; preset.waveSpeed = waveSpeed; preset.loudCap = loudCap
    }

    /** Phase B CPU instrument multipliers (1.0 = exact original preset). */
    fun setInstrumentMultipliers(warpMul: Double, waveSizeMul: Double, waveAmountMul: Double) {
        preset.warpMul = warpMul
        preset.waveSizeMul = waveSizeMul
        preset.waveAmountMul = waveAmountMul
    }

    private var lastScale = 0f
    private var traced = 0
    private fun mark(stage: String) { if (traced < TRACE_FRAMES) RoyalLog.stage(stage, traced) }

    private var surfaceW = 0
    private var surfaceH = 0
    private var texX = 0
    private var texY = 0
    private var aspectX = 1.0
    private var aspectY = 1.0

    private lateinit var prev: Tex
    private lateinit var target: Tex
    private val blurH = arrayOfNulls<Tex>(3)
    private val blurV = arrayOfNulls<Tex>(3)

    private var warpProg = 0
    private var blurHProg = 0
    private var blurVProg = 0
    private var colorProg = 0
    private var compProg = 0
    private var compFxProg = 0
    private var compFxFailed = false
    private var uFxMain = -1
    private var uFxBlur3 = -1
    private var uFxMirror = -1
    private var uFxGlow = -1
    private var uFxBright = -1
    private var uFxXf = -1
    private var uFxWide = -1
    private var uFxCol = -1
    private var uFxAdd = -1
    private var compPhaseDProg = 0
    private var compPhaseDFailed = false
    private var uDMain = -1
    private var uDBlur3 = -1
    private var uDMirror = -1
    private var uDGlow = -1
    private var uDBright = -1
    private var uDXf = -1
    private var uDWide = -1
    private var uDCol = -1
    private var uDAdd = -1
    private var uDParams1 = -1
    private var uDParams2 = -1

    private fun fb(n: Int) = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    private val quad: FloatBuffer = fb(8).apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)); position(0) }
    private val meshPos: FloatBuffer = fb((MESH_W + 1) * (MESH_H + 1) * 2)
    private val meshUv: FloatBuffer = fb((MESH_W + 1) * (MESH_H + 1) * 2)
    private val meshUvArr = FloatArray((MESH_W + 1) * (MESH_H + 1) * 2)
    private val meshIdx: ShortBuffer = ByteBuffer.allocateDirect(MESH_W * MESH_H * 6 * 2).order(ByteOrder.nativeOrder()).asShortBuffer()

    private val wPos = FloatArray(512 * 2)
    private val wCol = FloatArray(512 * 4)
    private val sPosArr = FloatArray(1023 * 2)
    private val sColArr = FloatArray(1023 * 4)
    private val sPos: FloatBuffer = fb(1023 * 2)
    private val sCol: FloatBuffer = fb(1023 * 4)

    private val shapePos: FloatBuffer = fb(8 * 2)
    private val shapeCol: FloatBuffer = fb(8 * 4)
    private val dcPos: FloatBuffer = fb(6 * 2)
    private val dcCol: FloatBuffer = fb(6 * 4)

    // ------------------------------------------------------------------------------------------
    fun init() {
        warpProg = link(
            "attribute vec2 aPos; attribute vec2 aUv; varying vec2 vUv;\n" +
                "void main(){ gl_Position = vec4(aPos, 0.0, 1.0); vUv = aUv; }",
            PRECISION + "uniform sampler2D uMain; uniform vec4 uTexSize; uniform float uSub; varying vec2 vUv;\n" +
                "void main(){\n" +
                "  vec2 o1 = vec2(1.0, 0.0) * uTexSize.z;\n" +
                "  vec2 o2 = vec2(0.0, 1.0) * uTexSize.z;\n" +
                "  vec3 ret = texture2D(uMain, vUv + o1).xyz + texture2D(uMain, vUv + o2).xyz\n" +
                "           - texture2D(uMain, (vUv - 0.5) * 0.9 + 0.5).xyz;\n" +
                "  ret -= uSub;\n" +
                "  gl_FragColor = vec4(ret, 1.0);\n" +
                "}"
        )

        val quadVs = "attribute vec2 aPos; varying vec2 vUv; void main(){ gl_Position = vec4(aPos, 0.0, 1.0); vUv = aPos * 0.5 + 0.5; }"

        // Butterchurn blur weights (MilkDrop): horizontal pass
        val s = doubleArrayOf(4.0, 3.8, 3.5, 2.9, 1.9, 1.2, 0.7, 0.3)
        val hw = doubleArrayOf(s[0] + s[1], s[2] + s[3], s[4] + s[5], s[6] + s[7])
        val hd = doubleArrayOf(2 * s[1] / hw[0], 2 + 2 * s[3] / hw[1], 4 + 2 * s[5] / hw[2], 6 + 2 * s[7] / hw[3])
        val hDiv = 0.5 / (hw[0] + hw[1] + hw[2] + hw[3])
        fun f(d: Double) = String.format(Locale.US, "%.7f", d)
        var hBody = "vec3 blur = vec3(0.0);\n"
        for (i in 0 until 4) {
            hBody += "blur += (texture2D(uTex, vUv + vec2(${f(hd[i])} * uTexSize.z, 0.0)).xyz + " +
                "texture2D(uTex, vUv - vec2(${f(hd[i])} * uTexSize.z, 0.0)).xyz) * ${f(hw[i])};\n"
        }
        blurHProg = link(
            quadVs,
            PRECISION + "uniform sampler2D uTex; uniform vec4 uTexSize; varying vec2 vUv;\n" +
                "void main(){\n$hBody  gl_FragColor = vec4(blur * ${f(hDiv)}, 1.0);\n}"
        )

        // vertical pass (with the edge darkening of the first level)
        val vw1 = s[0] + s[1] + s[2] + s[3]
        val vw2 = s[4] + s[5] + s[6] + s[7]
        val vd1 = (s[2] + s[3]) / vw1 * 2
        val vd2 = 2 + (s[6] + s[7]) / vw2 * 2
        val vDiv = 1.0 / (2 * (vw1 + vw2))
        blurVProg = link(
            quadVs,
            PRECISION + "uniform sampler2D uTex; uniform vec4 uTexSize; uniform float uEd1; uniform float uEd2; varying vec2 vUv;\n" +
                "void main(){\n" +
                "  vec3 blur = (texture2D(uTex, vUv + vec2(0.0, ${f(vd1)} * uTexSize.w)).xyz + texture2D(uTex, vUv - vec2(0.0, ${f(vd1)} * uTexSize.w)).xyz) * ${f(vw1)}\n" +
                "            + (texture2D(uTex, vUv + vec2(0.0, ${f(vd2)} * uTexSize.w)).xyz + texture2D(uTex, vUv - vec2(0.0, ${f(vd2)} * uTexSize.w)).xyz) * ${f(vw2)};\n" +
                "  blur *= ${f(vDiv)};\n" +
                "  float t = min(min(vUv.x, vUv.y), 1.0 - max(vUv.x, vUv.y));\n" +
                "  t = sqrt(max(t, 0.0));\n" +
                "  t = uEd1 + uEd2 * clamp(t * 5.0, 0.0, 1.0);\n" +
                "  gl_FragColor = vec4(blur * t, 1.0);\n" +
                "}"
        )

        colorProg = link(
            "attribute vec2 aPos; attribute vec4 aColor; uniform vec2 uOffset; varying vec4 vColor;\n" +
                "void main(){ gl_Position = vec4(aPos + uOffset, 0.0, 1.0); vColor = aColor; }",
            PRECISION + "varying vec4 vColor; void main(){ gl_FragColor = vColor; }"
        )

        // preset comp shader: mirror the image through the centre, add the blurred layer (scale3 = 1, bias3 = 0).
        // uMirror = 1, uGlow = 1, uBright = 1 give exactly the original: (a + b) + 2 * (blur(uv) + blur(1 - uv)).
        compProg = link(
            quadVs,
            PRECISION + "uniform sampler2D uMain; uniform sampler2D uBlur3; uniform float uMirror; uniform float uGlow; uniform float uBright; varying vec2 vUv;\n" +
                "void main(){\n" +
                "  vec2 uv = vec2(vUv.x, 1.0 - vUv.y);\n" +
                "  vec2 m = (0.5 - uv) + 0.5;\n" +
                "  float k = 0.5 * uMirror;\n" +
                "  vec3 ret = (texture2D(uMain, uv).xyz * (1.0 - k) + texture2D(uMain, m).xyz * k) * 2.0;\n" +
                "  ret += (texture2D(uBlur3, uv).xyz * (1.0 - k) + texture2D(uBlur3, m).xyz * k) * (4.0 * uGlow);\n" +
                "  gl_FragColor = vec4(ret * uBright, 1.0);\n" +
                "}"
        )

        // static mesh: row 0 = top of the screen (y = +1), like butterchurn
        var k = 0
        for (r in 0..MESH_H) {
            val y = -(r.toFloat() / MESH_H * 2f - 1f)
            for (c in 0..MESH_W) {
                meshPos.put(k++, c.toFloat() / MESH_W * 2f - 1f)
                meshPos.put(k++, y)
            }
        }
        val stride = MESH_W + 1
        for (r in 0 until MESH_H) for (c in 0 until MESH_W) {
            val a = (c + stride * r).toShort()
            val b = (c + stride * (r + 1)).toShort()
            val d = (c + 1 + stride * (r + 1)).toShort()
            val e = (c + 1 + stride * r).toShort()
            meshIdx.put(a).put(b).put(e).put(b).put(d).put(e)
        }
        meshIdx.position(0)
    }

    /**
     * (Re)creates all render targets for a new surface size. The wallpaper surface itself is already
     * set to a reduced size by the service (setFixedSize), so everything here runs at that size.
     */
    fun resize(width: Int, height: Int) {
        val sc = internalScale
        if (width == surfaceW && height == surfaceH && sc == lastScale && texX > 0) return
        surfaceW = width
        surfaceH = height
        lastScale = sc
        texX = max(16, (width * sc).toInt() and 1.inv())
        texY = max(16, (height * sc).toInt() and 1.inv())
        aspectX = if (texY > texX) texX.toDouble() / texY else 1.0
        aspectY = if (texX > texY) texY.toDouble() / texX else 1.0
        releaseTargets()
        prev = makeTarget(texX, texY)
        target = makeTarget(texX, texY)
        val ratios = arrayOf(floatArrayOf(0.5f, 0.25f), floatArrayOf(0.125f, 0.125f), floatArrayOf(0.0625f, 0.0625f))
        for (i in 0 until 3) {
            blurH[i] = makeTarget(blurSizeX(ratios[i][0]), blurSizeY(ratios[i][0]))
            blurV[i] = makeTarget(blurSizeX(ratios[i][1]), blurSizeY(ratios[i][1]))
        }
        for (t in arrayOf(prev, target)) clearTarget(t)
        for (i in 0 until 3) { clearTarget(blurH[i]!!); clearTarget(blurV[i]!!) }
        traced = 0
    }

    private fun blurSizeX(ratio: Float) = 16 * floor((max(texX * ratio, 16f) + 3f) / 16f).toInt()
    private fun blurSizeY(ratio: Float) = 4 * floor((max(texY * ratio, 16f) + 3f) / 4f).toInt()

    // ------------------------------------------------------------------------------------------
    private var audioRef: MilkAudio = MilkAudio()

    fun draw(audio: MilkAudio, lv: Levels, time: Double, fx: EffectMixer.Output? = null) {
        if (texX == 0) return
        audioRef = audio
        mark("frame")
        preset.frame(time, lv.bass, lv.mid, lv.treb, lv.bassAtt)
        preset.warpMesh(meshUvArr, MESH_W, MESH_H, aspectX, aspectY, time)
        meshUv.position(0); meshUv.put(meshUvArr); meshUv.position(0)

        // 1. warp pass: prev -> target
        mark("warp")
        GLES20.glDisable(GLES20.GL_BLEND)
        bind(target)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glUseProgram(warpProg)
        useTexture(0, prev.tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(warpProg, "uMain"), 0)
        GLES20.glUniform4f(GLES20.glGetUniformLocation(warpProg, "uTexSize"), texX.toFloat(), texY.toFloat(), 1f / texX, 1f / texY)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(warpProg, "uSub"), trailSub)
        attrib(POS, 2, meshPos)
        attrib(UV, 2, meshUv)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, MESH_W * MESH_H * 6, GLES20.GL_UNSIGNED_SHORT, meshIdx)
        GLES20.glDisableVertexAttribArray(UV)

        // 2. blur levels (from the warp result)
        mark("blur")
        if (!RoyalLog.isDisabled("blur")) {
            blurLevel(0, target, texX, texY)
            blurLevel(1, blurV[0]!!, blurV[0]!!.w, blurV[0]!!.h)
            blurLevel(2, blurV[1]!!, blurV[1]!!.w, blurV[1]!!.h)
        }

        // 3. shape, waves, centre darkening on top of the warp result
        bind(target)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA, GLES20.GL_ZERO, GLES20.GL_ONE)
        mark("shape")
        if (!RoyalLog.isDisabled("shape")) drawShape()
        mark("waves")
        if (!RoyalLog.isDisabled("waves")) drawWaves(lv, time)
        mark("darken")
        if (!RoyalLog.isDisabled("darken")) drawDarkenCenter()

        // 4. comp pass to the screen (use compFxProg only when an effect is active and healthy)
        mark("comp")
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, surfaceW, surfaceH)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        useTexture(0, target.tex)
        useTexture(1, blurV[2]!!.tex)
        if (fx != null && fx.phaseDActive && ensureCompPhaseDProg()) {
            mark("compd")
            GLES20.glUseProgram(compPhaseDProg)
            GLES20.glUniform1i(uDMain, 0)
            GLES20.glUniform1i(uDBlur3, 1)
            GLES20.glUniform1f(uDMirror, mirror)
            GLES20.glUniform1f(uDGlow, glow * fx.glowMul)
            val outBright = if (fx.brightMul > 1f) {
                (bright * fx.brightMul).coerceAtMost(EffectMixer.MAX_BRIGHT.toFloat())
            } else {
                bright * fx.brightMul
            }
            GLES20.glUniform1f(uDBright, outBright)
            GLES20.glUniform4f(uDXf, fx.scale, fx.rotRad, fx.offX, fx.offY)
            GLES20.glUniform1f(uDWide, fx.wide)
            GLES20.glUniformMatrix3fv(uDCol, 1, false, fx.col, 0)
            GLES20.glUniform3f(uDAdd, fx.add[0], fx.add[1], fx.add[2])
            val aspect = if (surfaceH > 0) surfaceW.toFloat() / surfaceH.toFloat() else 1f
            GLES20.glUniform4f(uDParams1, fx.ringAlpha, fx.sparkle, fx.scatter, fx.ringRadius)
            GLES20.glUniform4f(uDParams2, fx.fog, fx.rays, fx.timeSec, aspect)
        } else if (fx != null && fx.active && ensureCompFxProg()) {
            mark("compfx")
            GLES20.glUseProgram(compFxProg)
            GLES20.glUniform1i(uFxMain, 0)
            GLES20.glUniform1i(uFxBlur3, 1)
            GLES20.glUniform1f(uFxMirror, mirror)
            GLES20.glUniform1f(uFxGlow, glow * fx.glowMul)
            val outBright = if (fx.brightMul > 1f) {
                (bright * fx.brightMul).coerceAtMost(EffectMixer.MAX_BRIGHT.toFloat())
            } else {
                bright * fx.brightMul
            }
            GLES20.glUniform1f(uFxBright, outBright)
            GLES20.glUniform4f(uFxXf, fx.scale, fx.rotRad, fx.offX, fx.offY)
            GLES20.glUniform1f(uFxWide, fx.wide)
            GLES20.glUniformMatrix3fv(uFxCol, 1, false, fx.col, 0)
            GLES20.glUniform3f(uFxAdd, fx.add[0], fx.add[1], fx.add[2])
        } else {
            GLES20.glUseProgram(compProg)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compProg, "uMain"), 0)
            GLES20.glUniform1i(GLES20.glGetUniformLocation(compProg, "uBlur3"), 1)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compProg, "uMirror"), mirror)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compProg, "uGlow"), glow)
            GLES20.glUniform1f(GLES20.glGetUniformLocation(compProg, "uBright"), bright)
        }
        attrib(POS, 2, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        // 5. this frame becomes the next "previous" frame
        val t = prev; prev = target; target = t
        if (traced < TRACE_FRAMES) { traced++; if (traced == TRACE_FRAMES) RoyalLog.stageOk() }
    }

    private fun blurLevel(level: Int, src: Tex, srcW: Int, srcH: Int) {
        val h = blurH[level]!!
        val v = blurV[level]!!
        GLES20.glDisable(GLES20.GL_BLEND)
        bind(h)
        GLES20.glUseProgram(blurHProg)
        useTexture(0, src.tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(blurHProg, "uTex"), 0)
        GLES20.glUniform4f(GLES20.glGetUniformLocation(blurHProg, "uTexSize"), srcW.toFloat(), srcH.toFloat(), 1f / srcW, 1f / srcH)
        attrib(POS, 2, quad)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        bind(v)
        GLES20.glUseProgram(blurVProg)
        useTexture(0, h.tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(blurVProg, "uTex"), 0)
        GLES20.glUniform4f(GLES20.glGetUniformLocation(blurVProg, "uTexSize"), h.w.toFloat(), h.h.toFloat(), 1f / h.w, 1f / h.h)
        val ed = if (level == 0) 0.25f else 0f
        GLES20.glUniform1f(GLES20.glGetUniformLocation(blurVProg, "uEd1"), 1f - ed)
        GLES20.glUniform1f(GLES20.glGetUniformLocation(blurVProg, "uEd2"), ed)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /**
     * Custom shape 1 of the preset: a huge rotating black square, alpha .1 at its centre to .2 at the
     * corners, that darkens the frame. The original is textured, but texture * black = black and the
     * texture alpha is always 1, so a plain colored fan gives the same result without a texture read.
     */
    private fun drawShape() {
        val sides = 4
        val ax = aspectX
        val ay = aspectY
        val cx = 2 * 0.25 - 1
        val cy = -2 * 0.75 + 1
        val rad = 4.44708
        val ang = preset.shapeAngle()
        shapePos.position(0); shapeCol.position(0)
        shapePos.put(cx.toFloat()).put(cy.toFloat())
        shapeCol.put(0f).put(0f).put(0f).put(0.1f)
        for (j in 0..sides) {
            val a = ang + j * 2.0 * PI / sides + PI / 4
            shapePos.put((cx + rad * cos(a) * ay).toFloat()).put((cy + rad * sin(a) * ax).toFloat())
            shapeCol.put(0f).put(0f).put(0f).put(0.2f)
        }
        shapePos.position(0); shapeCol.position(0)
        GLES20.glUseProgram(colorProg)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(colorProg, "uOffset"), 0f, 0f)
        attrib(POS, 2, shapePos)
        attrib(COLOR, 4, shapeCol)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, sides + 2)
        GLES20.glDisableVertexAttribArray(COLOR)
    }

    private fun drawWaves(lv: Levels, time: Double) {
        GLES20.glUseProgram(colorProg)
        val uOff = GLES20.glGetUniformLocation(colorProg, "uOffset")
        GLES20.glLineWidth(1f)
        val invAx = 1.0 / aspectX
        val invAy = 1.0 / aspectY
        val ox = 2f / texX
        val oy = 2f / texY
        for (w in preset.waves) {
            val n = preset.wavePoints(w, audioRef, time, lv.bassAtt, lv.bass, invAx, invAy, wPos, wCol)
            val m = RoyalPreset.smooth(wPos, wCol, n, sPosArr, sColArr)
            sPos.position(0); sPos.put(sPosArr, 0, m * 2); sPos.position(0)
            sCol.position(0); sCol.put(sColArr, 0, m * 4); sCol.position(0)
            attrib(POS, 2, sPos)
            attrib(COLOR, 4, sCol)
            // thick = 1: the line is drawn four times, one pixel apart
            for (pass in 0 until 4) {
                val offX = if (pass == 1 || pass == 3) ox else 0f
                val offY = if (pass == 2 || pass == 3) oy else 0f
                GLES20.glUniform2f(uOff, offX, offY)
                GLES20.glDrawArrays(GLES20.GL_LINE_STRIP, 0, m)
            }
        }
        GLES20.glDisableVertexAttribArray(COLOR)
    }

    private fun drawDarkenCenter() {
        val ay = aspectY.toFloat()
        dcPos.position(0)
        dcPos.put(floatArrayOf(0f, 0f, -0.05f * ay, 0f, 0f, -0.05f, 0.05f * ay, 0f, 0f, 0.05f, -0.05f * ay, 0f))
        dcPos.position(0)
        dcCol.position(0)
        dcCol.put(floatArrayOf(0f, 0f, 0f, 3f / 32f))
        for (i in 0 until 5) dcCol.put(floatArrayOf(0f, 0f, 0f, 0f))
        dcCol.position(0)
        GLES20.glUseProgram(colorProg)
        GLES20.glUniform2f(GLES20.glGetUniformLocation(colorProg, "uOffset"), 0f, 0f)
        attrib(POS, 2, dcPos)
        attrib(COLOR, 4, dcCol)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, 6)
        GLES20.glDisableVertexAttribArray(COLOR)
    }

    // ------------------------------------------------------------------------------------------
    private fun attrib(index: Int, size: Int, buf: FloatBuffer) {
        GLES20.glEnableVertexAttribArray(index)
        GLES20.glVertexAttribPointer(index, size, GLES20.GL_FLOAT, false, 0, buf)
    }

    private fun useTexture(unit: Int, tex: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
    }

    private fun bind(t: Tex) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, t.fbo)
        GLES20.glViewport(0, 0, t.w, t.h)
    }

    private fun clearTarget(t: Tex) {
        bind(t)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
    }

    private fun makeTarget(w: Int, h: Int): Tex {
        val t = Tex(w, h)
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        t.tex = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, t.tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, w, h, 0, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null)
        GLES20.glGenFramebuffers(1, ids, 0)
        t.fbo = ids[0]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, t.fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, t.tex, 0)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) throw RuntimeException("framebuffer incomplete: 0x" + Integer.toHexString(status))
        return t
    }

    private fun releaseTargets() {
        val list = ArrayList<Tex>()
        if (::prev.isInitialized) list.add(prev)
        if (::target.isInitialized) list.add(target)
        for (t in blurH) if (t != null) list.add(t)
        for (t in blurV) if (t != null) list.add(t)
        for (t in list) {
            GLES20.glDeleteTextures(1, intArrayOf(t.tex), 0)
            GLES20.glDeleteFramebuffers(1, intArrayOf(t.fbo), 0)
        }
    }

    private fun ensureCompFxProg(): Boolean {
        if (compFxProg != 0) return true
        if (compFxFailed || RoyalLog.isDisabled("compfx")) return false
        return try {
            RoyalLog.stage("compfx")
            val quadVs = "attribute vec2 aPos; varying vec2 vUv; void main(){ gl_Position = vec4(aPos, 0.0, 1.0); vUv = aPos * 0.5 + 0.5; }"
            val fxFs = PRECISION +
                "uniform sampler2D uMain; uniform sampler2D uBlur3;\n" +
                "uniform float uMirror; uniform float uGlow; uniform float uBright;\n" +
                "uniform vec4 uXf; uniform float uWide; uniform mat3 uCol; uniform vec3 uAdd;\n" +
                "varying vec2 vUv;\n" +
                "void main(){\n" +
                "  vec2 uv = vec2(vUv.x, 1.0 - vUv.y);\n" +
                "  vec2 p = uv - 0.5;\n" +
                "  p *= 1.0 + uWide * dot(p, p);\n" +
                "  float c = cos(uXf.y);\n" +
                "  float s = sin(uXf.y);\n" +
                "  p = vec2(c * p.x - s * p.y, s * p.x + c * p.y) * uXf.x + uXf.zw;\n" +
                "  uv = p + 0.5;\n" +
                "  vec2 m = (0.5 - uv) + 0.5;\n" +
                "  float k = 0.5 * uMirror;\n" +
                "  vec3 ret = (texture2D(uMain, uv).xyz * (1.0 - k) + texture2D(uMain, m).xyz * k) * 2.0;\n" +
                "  ret += (texture2D(uBlur3, uv).xyz * (1.0 - k) + texture2D(uBlur3, m).xyz * k) * (4.0 * uGlow);\n" +
                "  ret = ret * uBright;\n" +
                "  ret = uCol * ret + uAdd;\n" +
                "  gl_FragColor = vec4(ret, 1.0);\n" +
                "}"
            compFxProg = link(quadVs, fxFs)
            uFxMain = GLES20.glGetUniformLocation(compFxProg, "uMain")
            uFxBlur3 = GLES20.glGetUniformLocation(compFxProg, "uBlur3")
            uFxMirror = GLES20.glGetUniformLocation(compFxProg, "uMirror")
            uFxGlow = GLES20.glGetUniformLocation(compFxProg, "uGlow")
            uFxBright = GLES20.glGetUniformLocation(compFxProg, "uBright")
            uFxXf = GLES20.glGetUniformLocation(compFxProg, "uXf")
            uFxWide = GLES20.glGetUniformLocation(compFxProg, "uWide")
            uFxCol = GLES20.glGetUniformLocation(compFxProg, "uCol")
            uFxAdd = GLES20.glGetUniformLocation(compFxProg, "uAdd")
            RoyalLog.stageOk()
            true
        } catch (t: Throwable) {
            compFxFailed = true
            RoyalLog.stageOk()
            RoyalLog.error("compFxProg compile failed, falling back to compProg", t)
            false
        }
    }

    private fun ensureCompPhaseDProg(): Boolean {
        if (compPhaseDProg != 0) return true
        if (compPhaseDFailed || RoyalLog.isDisabled("compd")) return false
        return try {
            RoyalLog.stage("compd")
            val quadVs = "attribute vec2 aPos; varying vec2 vUv; void main(){ gl_Position = vec4(aPos, 0.0, 1.0); vUv = aPos * 0.5 + 0.5; }"
            val dFs = PRECISION +
                "uniform sampler2D uMain; uniform sampler2D uBlur3;\n" +
                "uniform float uMirror; uniform float uGlow; uniform float uBright;\n" +
                "uniform vec4 uXf; uniform float uWide; uniform mat3 uCol; uniform vec3 uAdd;\n" +
                "uniform vec4 uD1; uniform vec4 uD2;\n" + // uD1: ringAlpha, sparkle, scatter, ringR; uD2: fog, rays, time, aspect
                "varying vec2 vUv;\n" +
                "float hash12(vec2 p){\n" +
                "  vec3 p3 = fract(vec3(p.xyx) * 0.1031);\n" +
                "  p3 += dot(p3, p3.yzx + 33.33);\n" +
                "  return fract((p3.x + p3.y) * p3.z);\n" +
                "}\n" +
                "void main(){\n" +
                "  vec2 uv = vec2(vUv.x, 1.0 - vUv.y);\n" +
                "  vec2 p = uv - 0.5;\n" +
                "  p *= 1.0 + uWide * dot(p, p);\n" +
                "  float c = cos(uXf.y);\n" +
                "  float s = sin(uXf.y);\n" +
                "  p = vec2(c * p.x - s * p.y, s * p.x + c * p.y) * uXf.x + uXf.zw;\n" +
                "  uv = p + 0.5;\n" +
                "  if (uD1.z > 0.005) {\n" +
                "    vec2 cell = floor(uv * 36.0);\n" +
                "    float tk = floor(uD2.z * 24.0);\n" +
                "    vec2 jit = vec2(hash12(cell + tk), hash12(cell + tk + 17.3)) - 0.5;\n" +
                "    uv += jit * (0.03 * uD1.z);\n" +
                "  }\n" +
                "  vec2 m = (0.5 - uv) + 0.5;\n" +
                "  float k = 0.5 * uMirror;\n" +
                "  vec3 ret = (texture2D(uMain, uv).xyz * (1.0 - k) + texture2D(uMain, m).xyz * k) * 2.0;\n" +
                "  vec3 b = (texture2D(uBlur3, uv).xyz * (1.0 - k) + texture2D(uBlur3, m).xyz * k);\n" +
                "  ret += b * (4.0 * uGlow);\n" +
                "  if (uD2.y > 0.005) {\n" +
                "    vec2 r1 = (uv - 0.5) * 0.78 + 0.5;\n" +
                "    vec2 r2 = (uv - 0.5) * 0.56 + 0.5;\n" +
                "    vec3 rayCol = texture2D(uBlur3, r1).xyz * 0.6 + texture2D(uBlur3, r2).xyz * 0.4;\n" +
                "    ret += rayCol * (1.8 * uD2.y);\n" +
                "  }\n" +
                "  ret = ret * uBright;\n" +
                "  ret = uCol * ret + uAdd;\n" +
                "  if (uD2.x > 0.005) {\n" +
                "    float wave = 0.5 + 0.5 * sin(vUv.x * 5.0 + uD2.z * 0.45) * cos(vUv.y * 4.0 - uD2.z * 0.3);\n" +
                "    float rise = clamp(1.0 - vUv.y * 0.85, 0.15, 1.0);\n" +
                "    vec3 mist = mix(vec3(0.18, 0.24, 0.38), vec3(0.32, 0.24, 0.40), wave);\n" +
                "    ret += mist * (0.42 * uD2.x * rise * (0.55 + 0.45 * wave));\n" +
                "  }\n" +
                "  if (uD1.y > 0.005) {\n" +
                "    vec2 g = vUv * vec2(40.0 * uD2.w, 40.0);\n" +
                "    vec2 gi = floor(g);\n" +
                "    vec2 gf = fract(g) - 0.5;\n" +
                "    float rnd = hash12(gi);\n" +
                "    float twinkle = pow(max(0.0, sin(uD2.z * (3.0 + rnd * 6.0) + rnd * 40.0)), 8.0);\n" +
                "    float star = smoothstep(0.24, 0.02, length(gf)) * step(0.84, rnd);\n" +
                "    ret += vec3(1.0, 0.96, 0.88) * (star * twinkle * uD1.y * 0.9);\n" +
                "  }\n" +
                "  if (uD1.x > 0.005) {\n" +
                "    vec2 dp = (vUv - 0.5) * vec2(uD2.w, 1.0);\n" +
                "    float dist = length(dp);\n" +
                "    float band = smoothstep(0.055, 0.0, abs(dist - uD1.w * 0.72));\n" +
                "    ret += vec3(1.0, 0.93, 0.82) * (band * uD1.x * 0.55);\n" +
                "  }\n" +
                "  gl_FragColor = vec4(ret, 1.0);\n" +
                "}"
            compPhaseDProg = link(quadVs, dFs)
            uDMain = GLES20.glGetUniformLocation(compPhaseDProg, "uMain")
            uDBlur3 = GLES20.glGetUniformLocation(compPhaseDProg, "uBlur3")
            uDMirror = GLES20.glGetUniformLocation(compPhaseDProg, "uMirror")
            uDGlow = GLES20.glGetUniformLocation(compPhaseDProg, "uGlow")
            uDBright = GLES20.glGetUniformLocation(compPhaseDProg, "uBright")
            uDXf = GLES20.glGetUniformLocation(compPhaseDProg, "uXf")
            uDWide = GLES20.glGetUniformLocation(compPhaseDProg, "uWide")
            uDCol = GLES20.glGetUniformLocation(compPhaseDProg, "uCol")
            uDAdd = GLES20.glGetUniformLocation(compPhaseDProg, "uAdd")
            uDParams1 = GLES20.glGetUniformLocation(compPhaseDProg, "uD1")
            uDParams2 = GLES20.glGetUniformLocation(compPhaseDProg, "uD2")
            RoyalLog.stageOk()
            true
        } catch (t: Throwable) {
            compPhaseDFailed = true
            RoyalLog.stageOk()
            RoyalLog.error("compPhaseDProg compile failed, falling back to compFxProg", t)
            false
        }
    }

    fun release() {
        releaseTargets()
        for (p in intArrayOf(warpProg, blurHProg, blurVProg, colorProg, compProg, compFxProg, compPhaseDProg)) if (p != 0) GLES20.glDeleteProgram(p)
        warpProg = 0; blurHProg = 0; blurVProg = 0; colorProg = 0; compProg = 0; compFxProg = 0; compPhaseDProg = 0
        compFxFailed = false
        compPhaseDFailed = false
    }

    private fun link(vs: String, fs: String): Int {
        val v = compile(GLES20.GL_VERTEX_SHADER, vs)
        val f = compile(GLES20.GL_FRAGMENT_SHADER, fs)
        val p = GLES20.glCreateProgram()
        GLES20.glAttachShader(p, v)
        GLES20.glAttachShader(p, f)
        GLES20.glBindAttribLocation(p, POS, "aPos")
        GLES20.glBindAttribLocation(p, COLOR, "aColor")
        GLES20.glBindAttribLocation(p, UV, "aUv")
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
}
