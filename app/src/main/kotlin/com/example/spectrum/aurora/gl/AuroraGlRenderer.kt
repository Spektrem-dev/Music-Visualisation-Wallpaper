package com.example.spectrum.aurora.gl

import android.opengl.GLES20
import android.opengl.GLES30
import com.example.spectrum.aurora.engine.AuroraEngine
import com.example.spectrum.aurora.engine.Royal197Core
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraOrganId
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * Modernized OpenGL ES 3.0 (with ES 2.0 fallback) renderer for Aurora ("$$$ Royal - Mashup (197)").
 *
 * Key upgrades over legacy RoyalRenderer:
 *  - Zero per-frame `glGetUniformLocation` calls (every uniform location cached once at [init]).
 *  - GPU-resident VBOs/IBO (`GL_ARRAY_BUFFER` / `GL_ELEMENT_ARRAY_BUFFER`) for quad, mesh, and ribbons.
 *  - Optional `RGBA16F` half-float FBOs on OpenGL ES 3.0 for silky, zero-banding OLED trails, with automatic
 *    completeness verification and transparent fallback to `RGBA8`.
 *  - `GL_REPEAT` texture wrap on ES 3.0 NPOT feedback textures, matching Butterchurn 2.6.7's `mainSampler`.
 *  - First-class Organ Enable / Solo rendering support (`OuterRibbon`, `MiddleRibbon`, `CoreRibbon`,
 *    `WarpField`, `RotatingVeil`, `CenterAnchor`, `BloomHalo`, `Kaleidoscope`).
 */
class AuroraGlRenderer(private val isGles3Context: Boolean = true) {

    companion object {
        private const val ATTR_POS = 0
        private const val ATTR_COLOR = 1
        private const val ATTR_UV = 2
        private const val TRACE_FRAMES = 5
    }

    private class RenderTarget(val w: Int, val h: Int, val tex: Int, val fbo: Int, val halfFloat: Boolean)

    var surfaceW: Int = 0; private set
    var surfaceH: Int = 0; private set
    var texX: Int = 0; private set
    var texY: Int = 0; private set
    var aspectX: Double = 1.0; private set
    var aspectY: Double = 1.0; private set
    var usingHalfFloat: Boolean = false; private set

    private var lastScale = 0f
    private var lastWantHalfFloat = false
    private var tracedFrames = 0

    private var prevTarget: RenderTarget? = null
    private var currTarget: RenderTarget? = null
    private val blurH = arrayOfNulls<RenderTarget>(3)
    private val blurV = arrayOfNulls<RenderTarget>(3)

    // Shader programs & cached uniform locations
    private var warpProg = 0
    private var uWarpMain = -1
    private var uWarpTexSize = -1
    private var uWarpTrailSub = -1

    private var blurHProg = 0
    private var uBlurHTex = -1
    private var uBlurHTexSize = -1

    private var blurVProg = 0
    private var uBlurVTex = -1
    private var uBlurVTexSize = -1
    private var uBlurVEd1 = -1
    private var uBlurVEd2 = -1

    private var colorProg = 0
    private var uColorOffset = -1

    private var compProg = 0
    private var uCompMain = -1
    private var uCompBlur3 = -1
    private var uCompMirror = -1
    private var uCompGlow = -1
    private var uCompBright = -1
    private var uCompWarmth = -1
    private var uCompMainWeight = -1

    // GPU Buffer Objects (VBOs & IBO)
    private var quadVbo = 0
    private var meshPosVbo = 0
    private var meshUvVbo = 0
    private var meshIdxIbo = 0
    private var ribbonPosVbo = 0
    private var ribbonColVbo = 0
    private var overlayPosVbo = 0
    private var overlayColVbo = 0

    // Direct staging buffers (allocated once, zero GC churn)
    private val meshUvBuf: FloatBuffer = directFloats((Royal197Core.MESH_W + 1) * (Royal197Core.MESH_H + 1) * 2)
    private val ribbonPosBuf: FloatBuffer = directFloats(Royal197Core.SMOOTH_POINTS * 2)
    private val ribbonColBuf: FloatBuffer = directFloats(Royal197Core.SMOOTH_POINTS * 4)
    private val overlayPosBuf: FloatBuffer = directFloats(8 * 2)
    private val overlayColBuf: FloatBuffer = directFloats(8 * 4)
    private val tmpArr = FloatArray(32)

    private fun directFloats(count: Int): FloatBuffer =
        ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    fun init() {
        warpProg = linkProgram(AuroraShaders.MESH_WARP_VERTEX, AuroraShaders.WARP_FRAGMENT)
        uWarpMain = GLES20.glGetUniformLocation(warpProg, "uMain")
        uWarpTexSize = GLES20.glGetUniformLocation(warpProg, "uTexSize")
        uWarpTrailSub = GLES20.glGetUniformLocation(warpProg, "uTrailSub")

        blurHProg = linkProgram(AuroraShaders.FULLSCREEN_QUAD_VERTEX, AuroraShaders.buildBlurHorizontalFragment())
        uBlurHTex = GLES20.glGetUniformLocation(blurHProg, "uTex")
        uBlurHTexSize = GLES20.glGetUniformLocation(blurHProg, "uTexSize")

        blurVProg = linkProgram(AuroraShaders.FULLSCREEN_QUAD_VERTEX, AuroraShaders.buildBlurVerticalFragment())
        uBlurVTex = GLES20.glGetUniformLocation(blurVProg, "uTex")
        uBlurVTexSize = GLES20.glGetUniformLocation(blurVProg, "uTexSize")
        uBlurVEd1 = GLES20.glGetUniformLocation(blurVProg, "uEd1")
        uBlurVEd2 = GLES20.glGetUniformLocation(blurVProg, "uEd2")

        colorProg = linkProgram(AuroraShaders.COLOR_GEOMETRY_VERTEX, AuroraShaders.COLOR_GEOMETRY_FRAGMENT)
        uColorOffset = GLES20.glGetUniformLocation(colorProg, "uOffset")

        compProg = linkProgram(AuroraShaders.FULLSCREEN_QUAD_VERTEX, AuroraShaders.COMPOSITE_FRAGMENT)
        uCompMain = GLES20.glGetUniformLocation(compProg, "uMain")
        uCompBlur3 = GLES20.glGetUniformLocation(compProg, "uBlur3")
        uCompMirror = GLES20.glGetUniformLocation(compProg, "uMirror")
        uCompGlow = GLES20.glGetUniformLocation(compProg, "uGlow")
        uCompBright = GLES20.glGetUniformLocation(compProg, "uBright")
        uCompWarmth = GLES20.glGetUniformLocation(compProg, "uWarmth")
        uCompMainWeight = GLES20.glGetUniformLocation(compProg, "uMainWeight")

        initBuffers()
    }

    private fun initBuffers() {
        val ids = IntArray(8)
        GLES20.glGenBuffers(8, ids, 0)
        quadVbo = ids[0]
        meshPosVbo = ids[1]
        meshUvVbo = ids[2]
        meshIdxIbo = ids[3]
        ribbonPosVbo = ids[4]
        ribbonColVbo = ids[5]
        overlayPosVbo = ids[6]
        overlayColVbo = ids[7]

        // 1. Fullscreen quad VBO
        val quadBuf = directFloats(8).apply {
            put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            position(0)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 8 * 4, quadBuf, GLES20.GL_STATIC_DRAW)

        // 2. Static 32x24 mesh positions + indices
        val w = Royal197Core.MESH_W
        val h = Royal197Core.MESH_H
        val meshPosBuf = directFloats((w + 1) * (h + 1) * 2)
        for (r in 0..h) {
            val y = -(r.toFloat() / h * 2f - 1f)
            for (c in 0..w) {
                meshPosBuf.put(c.toFloat() / w * 2f - 1f)
                meshPosBuf.put(y)
            }
        }
        meshPosBuf.position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, meshPosVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, (w + 1) * (h + 1) * 2 * 4, meshPosBuf, GLES20.GL_STATIC_DRAW)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, meshUvVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, (w + 1) * (h + 1) * 2 * 4, null, GLES20.GL_DYNAMIC_DRAW)

        val idxBuf: ShortBuffer = ByteBuffer.allocateDirect(w * h * 6 * 2).order(ByteOrder.nativeOrder()).asShortBuffer()
        val stride = w + 1
        for (r in 0 until h) {
            for (c in 0 until w) {
                val a = (c + stride * r).toShort()
                val b = (c + stride * (r + 1)).toShort()
                val d = (c + 1 + stride * (r + 1)).toShort()
                val e = (c + 1 + stride * r).toShort()
                idxBuf.put(a).put(b).put(e).put(b).put(d).put(e)
            }
        }
        idxBuf.position(0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, meshIdxIbo)
        GLES20.glBufferData(GLES20.GL_ELEMENT_ARRAY_BUFFER, w * h * 6 * 2, idxBuf, GLES20.GL_STATIC_DRAW)

        // 3. Streaming ribbon & overlay VBOs
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ribbonPosVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, Royal197Core.SMOOTH_POINTS * 2 * 4, null, GLES20.GL_DYNAMIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ribbonColVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, Royal197Core.SMOOTH_POINTS * 4 * 4, null, GLES20.GL_DYNAMIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, overlayPosVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 8 * 2 * 4, null, GLES20.GL_DYNAMIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, overlayColVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 8 * 4 * 4, null, GLES20.GL_DYNAMIC_DRAW)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
    }

    /**
     * Ensures offscreen ping-pong and 3-level Gaussian blur render targets match [width], [height],
     * [renderScale], and [preferHalfFloat].
     */
    fun ensureSize(width: Int, height: Int, renderScale: Float, preferHalfFloat: Boolean) {
        if (width <= 0 || height <= 0) return
        val allowHf = preferHalfFloat && isGles3Context && !AuroraDiagnostics.isStageDisabled("halffloat")
        if (width == surfaceW && height == surfaceH && renderScale == lastScale && allowHf == lastWantHalfFloat && texX > 0) {
            return
        }
        surfaceW = width
        surfaceH = height
        lastScale = renderScale
        lastWantHalfFloat = allowHf
        texX = max(16, (width * renderScale).toInt() and 1.inv())
        texY = max(16, (height * renderScale).toInt() and 1.inv())
        aspectX = if (texY > texX) texX.toDouble() / texY else 1.0
        aspectY = if (texX > texY) texY.toDouble() / texX else 1.0

        releaseTargets()

        val wrapMain = if (isGles3Context) GLES20.GL_REPEAT else GLES20.GL_CLAMP_TO_EDGE
        val p = createTarget(texX, texY, wrapMain, allowHf)
        usingHalfFloat = p.halfFloat
        prevTarget = p
        currTarget = createTarget(texX, texY, wrapMain, usingHalfFloat)

        val ratios = arrayOf(
            floatArrayOf(0.5f, 0.25f),
            floatArrayOf(0.125f, 0.125f),
            floatArrayOf(0.0625f, 0.0625f)
        )
        for (i in 0 until 3) {
            blurH[i] = createTarget(blurSizeX(ratios[i][0]), blurSizeY(ratios[i][0]), GLES20.GL_CLAMP_TO_EDGE, usingHalfFloat)
            blurV[i] = createTarget(blurSizeX(ratios[i][1]), blurSizeY(ratios[i][1]), GLES20.GL_CLAMP_TO_EDGE, usingHalfFloat)
        }

        clearTarget(prevTarget!!)
        clearTarget(currTarget!!)
        for (i in 0 until 3) {
            clearTarget(blurH[i]!!)
            clearTarget(blurV[i]!!)
        }
        tracedFrames = 0
    }

    private fun blurSizeX(ratio: Float): Int = 16 * floor((max(texX * ratio, 16f) + 3f) / 16f).toInt()
    private fun blurSizeY(ratio: Float): Int = 4 * floor((max(texY * ratio, 16f) + 3f) / 4f).toInt()

    /**
     * Executes all 5 passes of the Royal 197 pipeline from the current state of [engine].
     */
    fun renderFrame(engine: AuroraEngine, respectDirectorSolo: Boolean = true) {
        val prev = prevTarget ?: return
        val target = currTarget ?: return
        if (texX == 0 || surfaceW == 0) return

        // 1. Reaction-Diffusion Warp Pass (prev -> target)
        mark("warp")
        GLES20.glDisable(GLES20.GL_BLEND)
        bindTarget(target)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

        if (engine.warpFieldEnabled) {
            meshUvBuf.position(0)
            meshUvBuf.put(engine.core.warpMeshUvs)
            meshUvBuf.position(0)

            GLES20.glUseProgram(warpProg)
            bindTexture(0, prev.tex)
            GLES20.glUniform1i(uWarpMain, 0)
            GLES20.glUniform4f(uWarpTexSize, texX.toFloat(), texY.toFloat(), 1f / texX, 1f / texY)
            GLES20.glUniform1f(uWarpTrailSub, engine.trailSubtract)

            bindVboAttrib(meshPosVbo, ATTR_POS, 2)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, meshUvVbo)
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, engine.core.warpMeshUvs.size * 4, meshUvBuf)
            GLES20.glEnableVertexAttribArray(ATTR_UV)
            GLES20.glVertexAttribPointer(ATTR_UV, 2, GLES20.GL_FLOAT, false, 0, 0)

            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, meshIdxIbo)
            GLES20.glDrawElements(
                GLES20.GL_TRIANGLES,
                Royal197Core.MESH_W * Royal197Core.MESH_H * 6,
                GLES20.GL_UNSIGNED_SHORT,
                0
            )
            GLES20.glBindBuffer(GLES20.GL_ELEMENT_ARRAY_BUFFER, 0)
            GLES20.glDisableVertexAttribArray(ATTR_UV)
        }

        // 2. 3-Stage Separable Gaussian Blur Pyramid (computed BEFORE drawing current-frame ribbons, matching MilkDrop)
        mark("blur")
        val wantBlur = engine.bloomHaloEnabled && !AuroraDiagnostics.isStageDisabled("blur")
        if (wantBlur) {
            renderBlurLevel(0, target, texX, texY)
            val bv0 = blurV[0]!!
            renderBlurLevel(1, bv0, bv0.w, bv0.h)
            val bv1 = blurV[1]!!
            renderBlurLevel(2, bv1, bv1.w, bv1.h)
        }

        // 3. Overlay Pass on target FBO: RotatingVeil -> 3 Aurora Ribbons -> CenterAnchor
        bindTarget(target)
        GLES20.glEnable(GLES20.GL_BLEND)
        GLES20.glBlendFuncSeparate(
            GLES20.GL_SRC_ALPHA, GLES20.GL_ONE_MINUS_SRC_ALPHA,
            GLES20.GL_ZERO, GLES20.GL_ONE
        )

        if (engine.rotatingVeilEnabled && engine.rotatingVeilOpacityScale > 0.01f && !AuroraDiagnostics.isStageDisabled("veil")) {
            mark("veil")
            drawRotatingVeil(engine.core.rotatingVeilAngleRad, engine.rotatingVeilOpacityScale)
        }

        if (!AuroraDiagnostics.isStageDisabled("ribbons")) {
            mark("ribbons")
            drawRibbons(engine)
        }

        if (engine.centerAnchorEnabled && !AuroraDiagnostics.isStageDisabled("anchor")) {
            mark("anchor")
            drawCenterAnchor()
        }

        // 4. Kaleidoscope + BloomHalo Composite Pass -> Screen
        mark("comp")
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
        GLES20.glViewport(0, 0, surfaceW, surfaceH)
        GLES20.glDisable(GLES20.GL_BLEND)
        GLES20.glUseProgram(compProg)
        bindTexture(0, target.tex)
        bindTexture(1, if (wantBlur) blurV[2]!!.tex else target.tex)
        GLES20.glUniform1i(uCompMain, 0)
        GLES20.glUniform1i(uCompBlur3, 1)
        GLES20.glUniform1f(uCompMirror, engine.kaleidoscopeMirror)
        GLES20.glUniform1f(uCompGlow, if (wantBlur) engine.bloomHaloGlow else 0f)
        GLES20.glUniform1f(uCompBright, engine.sceneBrightness)
        GLES20.glUniform1f(uCompWarmth, engine.warmthShift)
        val soloHaloOnly = respectDirectorSolo && AuroraDirectorBus.soloOrgan == AuroraOrganId.BLOOM_HALO
        GLES20.glUniform1f(uCompMainWeight, if (soloHaloOnly) 0f else 2f)

        bindVboAttrib(quadVbo, ATTR_POS, 2)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)

        // 5. Swap ping-pong FBO targets for next frame
        prevTarget = target
        currTarget = prev

        if (tracedFrames < TRACE_FRAMES) {
            tracedFrames++
            if (tracedFrames == TRACE_FRAMES) AuroraDiagnostics.markStageOk()
        }
    }

    private fun renderBlurLevel(level: Int, src: RenderTarget, srcW: Int, srcH: Int) {
        val h = blurH[level]!!
        val v = blurV[level]!!
        bindTarget(h)
        GLES20.glUseProgram(blurHProg)
        bindTexture(0, src.tex)
        GLES20.glUniform1i(uBlurHTex, 0)
        GLES20.glUniform4f(uBlurHTexSize, srcW.toFloat(), srcH.toFloat(), 1f / srcW, 1f / srcH)
        bindVboAttrib(quadVbo, ATTR_POS, 2)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        bindTarget(v)
        GLES20.glUseProgram(blurVProg)
        bindTexture(0, h.tex)
        GLES20.glUniform1i(uBlurVTex, 0)
        GLES20.glUniform4f(uBlurVTexSize, h.w.toFloat(), h.h.toFloat(), 1f / h.w, 1f / h.h)
        val ed = if (level == 0) 0.25f else 0f
        GLES20.glUniform1f(uBlurVEd1, 1f - ed)
        GLES20.glUniform1f(uBlurVEd2, ed)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun drawRotatingVeil(angleRad: Double, opacityScale: Float) {
        val sides = 4
        val cx = 2.0 * 0.25 - 1.0
        val cy = -2.0 * 0.75 + 1.0
        val rad = 4.44708
        val centerAlpha = (0.10f * opacityScale).coerceIn(0f, 0.45f)
        val cornerAlpha = (0.20f * opacityScale).coerceIn(0f, 0.65f)

        overlayPosBuf.position(0)
        overlayColBuf.position(0)
        overlayPosBuf.put(cx.toFloat()).put(cy.toFloat())
        overlayColBuf.put(0f).put(0f).put(0f).put(centerAlpha)

        for (j in 0..sides) {
            val a = angleRad + j * 2.0 * PI / sides + PI / 4.0
            // True Butterchurn shape coordinates: aspectY on X, unscaled Y so portrait veil isn't squashed
            overlayPosBuf.put((cx + rad * cos(a) * aspectY).toFloat())
            overlayPosBuf.put((cy + rad * sin(a)).toFloat())
            overlayColBuf.put(0f).put(0f).put(0f).put(cornerAlpha)
        }
        overlayPosBuf.position(0)
        overlayColBuf.position(0)

        GLES20.glUseProgram(colorProg)
        GLES20.glUniform2f(uColorOffset, 0f, 0f)
        uploadAndBindOverlay(sides + 2)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, sides + 2)
        GLES20.glDisableVertexAttribArray(ATTR_COLOR)
    }

    private fun drawRibbons(engine: AuroraEngine) {
        GLES20.glUseProgram(colorProg)
        GLES20.glLineWidth(1f)
        val ox = 2f / texX
        val oy = 2f / texY
        val count = Royal197Core.SMOOTH_POINTS

        for (ribbon in engine.core.ribbons) {
            if (!ribbon.snapshot.enabled) continue
            ribbonPosBuf.position(0)
            ribbonPosBuf.put(ribbon.smoothPos, 0, count * 2)
            ribbonPosBuf.position(0)

            ribbonColBuf.position(0)
            ribbonColBuf.put(ribbon.smoothCol, 0, count * 4)
            ribbonColBuf.position(0)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ribbonPosVbo)
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, count * 2 * 4, ribbonPosBuf)
            GLES20.glEnableVertexAttribArray(ATTR_POS)
            GLES20.glVertexAttribPointer(ATTR_POS, 2, GLES20.GL_FLOAT, false, 0, 0)

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, ribbonColVbo)
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, count * 4 * 4, ribbonColBuf)
            GLES20.glEnableVertexAttribArray(ATTR_COLOR)
            GLES20.glVertexAttribPointer(ATTR_COLOR, 4, GLES20.GL_FLOAT, false, 0, 0)

            // MilkDrop thick=1: 4 sub-pixel/1-pixel offset passes from GPU-resident VBO
            for (pass in 0 until 4) {
                val dx = if (pass == 1 || pass == 3) ox else 0f
                val dy = if (pass == 2 || pass == 3) oy else 0f
                GLES20.glUniform2f(uColorOffset, dx, dy)
                GLES20.glDrawArrays(GLES20.GL_LINE_STRIP, 0, count)
            }
        }
        GLES20.glDisableVertexAttribArray(ATTR_COLOR)
    }

    private fun drawCenterAnchor() {
        val ay = aspectY.toFloat()
        val ax = aspectX.toFloat()
        // Isotropic diamond around center
        val rx = 0.05f * ay
        val ry = 0.05f * ax
        tmpArr[0] = 0f;  tmpArr[1] = 0f
        tmpArr[2] = -rx; tmpArr[3] = 0f
        tmpArr[4] = 0f;  tmpArr[5] = -ry
        tmpArr[6] = rx;  tmpArr[7] = 0f
        tmpArr[8] = 0f;  tmpArr[9] = ry
        tmpArr[10] = -rx; tmpArr[11] = 0f

        overlayPosBuf.position(0)
        overlayPosBuf.put(tmpArr, 0, 12)
        overlayPosBuf.position(0)

        overlayColBuf.position(0)
        overlayColBuf.put(0f).put(0f).put(0f).put(3f / 32f)
        repeat(5) { overlayColBuf.put(0f).put(0f).put(0f).put(0f) }
        overlayColBuf.position(0)

        GLES20.glUseProgram(colorProg)
        GLES20.glUniform2f(uColorOffset, 0f, 0f)
        uploadAndBindOverlay(6)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_FAN, 0, 6)
        GLES20.glDisableVertexAttribArray(ATTR_COLOR)
    }

    private fun uploadAndBindOverlay(vertexCount: Int) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, overlayPosVbo)
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, vertexCount * 2 * 4, overlayPosBuf)
        GLES20.glEnableVertexAttribArray(ATTR_POS)
        GLES20.glVertexAttribPointer(ATTR_POS, 2, GLES20.GL_FLOAT, false, 0, 0)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, overlayColVbo)
        GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, vertexCount * 4 * 4, overlayColBuf)
        GLES20.glEnableVertexAttribArray(ATTR_COLOR)
        GLES20.glVertexAttribPointer(ATTR_COLOR, 4, GLES20.GL_FLOAT, false, 0, 0)
    }

    private fun bindVboAttrib(vbo: Int, attr: Int, size: Int) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, vbo)
        GLES20.glEnableVertexAttribArray(attr)
        GLES20.glVertexAttribPointer(attr, size, GLES20.GL_FLOAT, false, 0, 0)
    }

    private fun bindTexture(unit: Int, tex: Int) {
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0 + unit)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
    }

    private fun bindTarget(rt: RenderTarget) {
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, rt.fbo)
        GLES20.glViewport(0, 0, rt.w, rt.h)
    }

    private fun clearTarget(rt: RenderTarget) {
        bindTarget(rt)
        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
    }

    private fun createTarget(w: Int, h: Int, wrapMode: Int, tryHalfFloat: Boolean): RenderTarget {
        if (tryHalfFloat && isGles3Context) {
            val hf = tryAllocateTarget(
                w = w,
                h = h,
                internalFormat = GLES30.GL_RGBA16F,
                format = GLES20.GL_RGBA,
                type = GLES30.GL_HALF_FLOAT,
                wrapMode = wrapMode,
                halfFloat = true
            )
            if (hf != null) return hf
        }
        return tryAllocateTarget(
            w = w,
            h = h,
            internalFormat = GLES20.GL_RGBA,
            format = GLES20.GL_RGBA,
            type = GLES20.GL_UNSIGNED_BYTE,
            wrapMode = wrapMode,
            halfFloat = false
        ) ?: throw RuntimeException("Failed to allocate ${w}x${h} RGBA8 framebuffer")
    }

    private fun tryAllocateTarget(
        w: Int,
        h: Int,
        internalFormat: Int,
        format: Int,
        type: Int,
        wrapMode: Int,
        halfFloat: Boolean
    ): RenderTarget? {
        val ids = IntArray(2)
        GLES20.glGenTextures(1, ids, 0)
        val tex = ids[0]
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, wrapMode)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, wrapMode)
        // Clear any pre-existing GL error before probing RGBA16F completeness
        while (GLES20.glGetError() != GLES20.GL_NO_ERROR) { /* drain */ }
        GLES20.glTexImage2D(GLES20.GL_TEXTURE_2D, 0, internalFormat, w, h, 0, format, type, null)
        if (GLES20.glGetError() != GLES20.GL_NO_ERROR) {
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            return null
        }

        GLES20.glGenFramebuffers(1, ids, 1)
        val fbo = ids[1]
        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fbo)
        GLES20.glFramebufferTexture2D(GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0, GLES20.GL_TEXTURE_2D, tex, 0)
        val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
        if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, 0)
            GLES20.glDeleteFramebuffers(1, intArrayOf(fbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
            return null
        }
        return RenderTarget(w, h, tex, fbo, halfFloat)
    }

    private fun releaseTargets() {
        val all = ArrayList<RenderTarget>(8)
        prevTarget?.let { all.add(it) }
        currTarget?.let { all.add(it) }
        for (i in 0 until 3) {
            blurH[i]?.let { all.add(it) }
            blurV[i]?.let { all.add(it) }
            blurH[i] = null
            blurV[i] = null
        }
        prevTarget = null
        currTarget = null
        for (rt in all) {
            GLES20.glDeleteFramebuffers(1, intArrayOf(rt.fbo), 0)
            GLES20.glDeleteTextures(1, intArrayOf(rt.tex), 0)
        }
    }

    fun release() {
        releaseTargets()
        val bufs = intArrayOf(quadVbo, meshPosVbo, meshUvVbo, meshIdxIbo, ribbonPosVbo, ribbonColVbo, overlayPosVbo, overlayColVbo)
        GLES20.glDeleteBuffers(bufs.size, bufs, 0)
        quadVbo = 0
        for (p in intArrayOf(warpProg, blurHProg, blurVProg, colorProg, compProg)) {
            if (p != 0) GLES20.glDeleteProgram(p)
        }
        warpProg = 0; blurHProg = 0; blurVProg = 0; colorProg = 0; compProg = 0
    }

    private fun mark(stage: String) {
        if (tracedFrames < TRACE_FRAMES) AuroraDiagnostics.markStage(stage, tracedFrames)
    }

    private fun linkProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fsSrc)
        val prog = GLES20.glCreateProgram()
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glBindAttribLocation(prog, ATTR_POS, "aPos")
        GLES20.glBindAttribLocation(prog, ATTR_COLOR, "aColor")
        GLES20.glBindAttribLocation(prog, ATTR_UV, "aUv")
        GLES20.glLinkProgram(prog)
        val ok = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, ok, 0)
        if (ok[0] == 0) {
            val info = GLES20.glGetProgramInfoLog(prog)
            GLES20.glDeleteProgram(prog)
            throw RuntimeException("Aurora shader link failed: $info")
        }
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        return prog
    }

    private fun compileShader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src)
        GLES20.glCompileShader(s)
        val ok = IntArray(1)
        GLES20.glGetShaderiv(s, GLES20.GL_COMPILE_STATUS, ok, 0)
        if (ok[0] == 0) {
            val info = GLES20.glGetShaderInfoLog(s)
            GLES20.glDeleteShader(s)
            throw RuntimeException("Aurora shader compile failed: $info")
        }
        return s
    }
}
