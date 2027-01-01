package com.example.spectrum

import android.opengl.GLES20
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Ultra-battery-efficient OpenGL ES 2.0 procedural SDF renderer for Spektrem.
 *
 * Maximizes battery life with zero visual quality loss:
 *  - Dynamic tight-bounded rotated vertex quad: the GPU ONLY rasterizes the exact pixels occupied
 *    by the visualizer + glow (~10% of the screen in calm idle, ~30% in active music), while the
 *    rest of the OLED display stays pure black via hardware fast-clear (0 fragment warps launched).
 *  - Hardware-interpolated `vLocalP` from the 4-vertex shader eliminates per-pixel rotation and
 *    `gl_FragCoord` math.
 *  - `mediump` (FP16) ALU throughout the fragment shader with zero `sin()`, `exp()`, or `pow()`.
 *  - Cached config uniforms (re-uploaded only when settings change) + 1 KB L1-cached 256x1 texture.
 */
class SpectrumRenderer {
    private val texBytes = ByteArray(CURVE_SAMPLES * 4)
    private val texBuffer: ByteBuffer =
        ByteBuffer.allocateDirect(texBytes.size).order(ByteOrder.nativeOrder())
    private val tmpIds = IntArray(1)

    private var program = 0
    private var quadVbo = 0
    private var dataTex = 0

    // Vertex uniforms
    private var uHalfExtents = -1
    private var uInvHalfRes = -1
    private var uTiltRot = -1
    private var uPulseScale = -1

    // Fragment uniforms
    private var uSpanMaxH = -1
    private var uBarCount = -1
    private var uStyle = -1
    private var uGlow = -1
    private var uShowPeaks = -1
    private var uLegacyIdleMix = -1
    private var uHeightScale = -1
    private var uEnergy = -1
    private var uCoreColor = -1
    private var uEdgeColor = -1

    private var lastW = -1
    private var lastH = -1
    private var lastConfig: SpectrumConfig? = null

    fun init() {
        program = link(VERTEX_SHADER, FRAGMENT_SHADER)
        val aPos = GLES20.glGetAttribLocation(program, "aPos")
        uHalfExtents = GLES20.glGetUniformLocation(program, "uHalfExtents")
        uInvHalfRes = GLES20.glGetUniformLocation(program, "uInvHalfRes")
        uTiltRot = GLES20.glGetUniformLocation(program, "uTiltRot")
        uPulseScale = GLES20.glGetUniformLocation(program, "uPulseScale")

        uSpanMaxH = GLES20.glGetUniformLocation(program, "uSpanMaxH")
        uBarCount = GLES20.glGetUniformLocation(program, "uBarCount")
        uStyle = GLES20.glGetUniformLocation(program, "uStyle")
        uGlow = GLES20.glGetUniformLocation(program, "uGlow")
        uShowPeaks = GLES20.glGetUniformLocation(program, "uShowPeaks")
        uLegacyIdleMix = GLES20.glGetUniformLocation(program, "uLegacyIdleMix")
        uHeightScale = GLES20.glGetUniformLocation(program, "uHeightScale")
        uEnergy = GLES20.glGetUniformLocation(program, "uEnergy")
        uCoreColor = GLES20.glGetUniformLocation(program, "uCoreColor")
        uEdgeColor = GLES20.glGetUniformLocation(program, "uEdgeColor")
        val uDataTex = GLES20.glGetUniformLocation(program, "uDataTex")

        val quad = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val quadBuf: FloatBuffer = ByteBuffer.allocateDirect(quad.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
            .apply { put(quad); position(0) }

        GLES20.glGenBuffers(1, tmpIds, 0)
        quadVbo = tmpIds[0]
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, quadVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, quad.size * 4, quadBuf, GLES20.GL_STATIC_DRAW)

        // 256x1 RGBA8 dynamic texture: R = barH, G = peakH, B = legacyThick, A = legacyCy (128 = 0).
        GLES20.glGenTextures(1, tmpIds, 0)
        dataTex = tmpIds[0]
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, dataTex)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        texBytes.fill(0)
        texBuffer.position(0)
        texBuffer.put(texBytes)
        texBuffer.position(0)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA,
            CURVE_SAMPLES, 1, 0,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, texBuffer,
        )

        GLES20.glClearColor(0f, 0f, 0f, 1f)
        GLES20.glUseProgram(program)
        GLES20.glUniform1i(uDataTex, 0)
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glEnableVertexAttribArray(aPos)
        lastConfig = null
    }

    fun draw(
        bars: FloatArray,
        peaks: FloatArray,
        config: SpectrumConfig,
        tiltDeg: Float,
        energy: Float,
        width: Int,
        height: Int,
        @Suppress("UNUSED_PARAMETER") centers: FloatArray? = null,
        legacyIdleMix: Float = 0f,
        legacyTick: Float = 0f,
    ) {
        if (width <= 0 || height <= 0) return
        val spanW = width.toFloat()
        val maxH = min(width, height) * 0.36f
        if (width != lastW || height != lastH) {
            GLES20.glViewport(0, 0, width, height)
            GLES20.glUniform2f(uInvHalfRes, 2f / width, 2f / height)
            GLES20.glUniform2f(uSpanMaxH, spanW, maxH)
            lastW = width
            lastH = height
        }

        val count = config.barCount.coerceIn(1, Spectrum.MAX_BARS)
        val glowNorm = config.glowPct / 100f
        val heightScale = config.heightPct / 100f
        if (config != lastConfig) {
            val theme = config.theme
            GLES20.glUniform1f(uBarCount, count.toFloat())
            GLES20.glUniform1f(uStyle, config.style.shaderMode)
            GLES20.glUniform1f(uGlow, glowNorm)
            GLES20.glUniform1f(uShowPeaks, if (config.showPeaks) 1f else 0f)
            GLES20.glUniform1f(uHeightScale, heightScale)
            GLES20.glUniform3f(uCoreColor, theme.coreR, theme.coreG, theme.coreB)
            GLES20.glUniform3f(uEdgeColor, theme.edgeR, theme.edgeG, theme.edgeB)
            lastConfig = config
        }

        val clampedMix = legacyIdleMix.coerceIn(0f, 1f)
        val needLegacy = clampedMix > 0.001f
        val needBars = clampedMix < 0.999f
        val isWave = config.style == SpectrumStyle.WAVEFORM

        // Track exact maximum vertical extent so the GPU only shades the tight active strip.
        var maxBarNorm = 0f
        if (needBars) {
            for (b in 0 until count) {
                val h = bars[b]
                if (h > maxBarNorm) maxBarNorm = h
                if (config.showPeaks) {
                    val p = peaks[b]
                    if (p > maxBarNorm) maxBarNorm = p
                }
            }
        }

        var maxLegacyExtent = 0f
        val pulse = Transform.pulse(tiltDeg)
        val invScale = 1f / max(pulse, 0.5f)

        if (needLegacy) {
            val td = legacyTick.toDouble()
            val a1 = 120.0 * sin(td * 0.007)
            val a2 = 80.0 * sin(td * 0.023)
            val a3 = 40.0 * sin(td * 0.011)
            val a4 = 20.0 * sin(td * 0.031)
            val p0 = td * 0.013; var s0 = sin(p0); var c0 = cos(p0)
            val p1 = -td * 0.029; var s1 = sin(p1); var c1 = cos(p1)
            val p2 = td * 0.005; var s2 = sin(p2); var c2 = cos(p2)
            val p3 = td * 0.017; var s3 = sin(p3); var c3 = cos(p3)

            var k = 0
            for (i in 0 until CURVE_SAMPLES) {
                if (needBars) {
                    val h: Float
                    val p: Float
                    if (isWave) {
                        val f = i.toFloat() * (count - 1) / (CURVE_SAMPLES - 1)
                        val i0 = f.toInt().coerceIn(0, count - 1)
                        val i1 = (i0 + 1).coerceAtMost(count - 1)
                        val frac = f - i0
                        h = (bars[i0] + (bars[i1] - bars[i0]) * frac).coerceIn(0f, 1f)
                        p = (peaks[i0] + (peaks[i1] - peaks[i0]) * frac).coerceIn(0f, 1f)
                    } else {
                        val b = (i * count / CURVE_SAMPLES).coerceIn(0, count - 1)
                        h = bars[b].coerceIn(0f, 1f)
                        p = peaks[b].coerceIn(0f, 1f)
                    }
                    texBytes[k++] = (h * 255f).roundToInt().toByte()
                    texBytes[k++] = (p * 255f).roundToInt().toByte()
                } else {
                    k += 2
                }

                val rawThick = max(2.0, abs(a1 * s0 + a2 * s1))
                val rawCenter = a3 * s2 + a4 * s3
                val thickNorm = (rawThick / 240.0).coerceIn(0.0, 1.0)
                val centerNorm = (rawCenter / 75.0).coerceIn(-1.0, 1.0)
                texBytes[k++] = (thickNorm * 255.0).roundToInt().toByte()
                texBytes[k++] = (128 + (centerNorm * 127.0).roundToInt()).coerceIn(0, 255).toByte()

                val ext = (abs(centerNorm).toFloat() * invScale + thickNorm.toFloat() * heightScale) * maxH
                if (ext > maxLegacyExtent) maxLegacyExtent = ext

                val ns0 = s0 * COS_D0 + c0 * SIN_D0; c0 = c0 * COS_D0 - s0 * SIN_D0; s0 = ns0
                val ns1 = s1 * COS_D1 + c1 * SIN_D1; c1 = c1 * COS_D1 - s1 * SIN_D1; s1 = ns1
                val ns2 = s2 * COS_D2 + c2 * SIN_D2; c2 = c2 * COS_D2 - s2 * SIN_D2; s2 = ns2
                val ns3 = s3 * COS_D3 + c3 * SIN_D3; c3 = c3 * COS_D3 - s3 * SIN_D3; s3 = ns3
            }
        } else {
            // Fast path for Modern/live mode: zero trig math, tight branch-free fill.
            var k = 0
            if (isWave) {
                for (i in 0 until CURVE_SAMPLES) {
                    val f = i.toFloat() * (count - 1) / (CURVE_SAMPLES - 1)
                    val i0 = f.toInt().coerceIn(0, count - 1)
                    val i1 = (i0 + 1).coerceAtMost(count - 1)
                    val frac = f - i0
                    val h = (bars[i0] + (bars[i1] - bars[i0]) * frac).coerceIn(0f, 1f)
                    texBytes[k++] = (h * 255f).roundToInt().toByte()
                    texBytes[k++] = 0
                    texBytes[k++] = 0
                    texBytes[k++] = 128.toByte()
                }
            } else {
                for (i in 0 until CURVE_SAMPLES) {
                    val b = (i * count / CURVE_SAMPLES).coerceIn(0, count - 1)
                    texBytes[k++] = (bars[b].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                    texBytes[k++] = (peaks[b].coerceIn(0f, 1f) * 255f).roundToInt().toByte()
                    texBytes[k++] = 0
                    texBytes[k++] = 128.toByte()
                }
            }
        }

        texBuffer.position(0)
        texBuffer.put(texBytes)
        texBuffer.position(0)
        GLES20.glTexSubImage2D(
            GLES20.GL_TEXTURE_2D, 0, 0, 0,
            CURVE_SAMPLES, 1,
            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, texBuffer,
        )

        val glowPad = if (glowNorm > 0.001f) 18f + 54f * glowNorm else 8f
        val barExtent = max(maxBarNorm * maxH + 12f, 10f)
        val activeExtent = if (needLegacy) max(barExtent, maxLegacyExtent + 8f) else barExtent
        val halfW = spanW * 0.5f + glowPad
        val halfH = min(activeExtent + glowPad, max(width, height).toFloat())

        val rad = Math.toRadians(tiltDeg.toDouble())
        GLES20.glUniform2f(uHalfExtents, halfW, halfH)
        GLES20.glUniform2f(uTiltRot, cos(rad).toFloat(), sin(rad).toFloat())
        GLES20.glUniform1f(uPulseScale, pulse)
        GLES20.glUniform1f(uLegacyIdleMix, clampedMix)
        GLES20.glUniform1f(uEnergy, energy.coerceIn(0f, 1f))

        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    fun release() {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        if (quadVbo != 0) {
            tmpIds[0] = quadVbo
            GLES20.glDeleteBuffers(1, tmpIds, 0)
            quadVbo = 0
        }
        if (dataTex != 0) {
            tmpIds[0] = dataTex
            GLES20.glDeleteTextures(1, tmpIds, 0)
            dataTex = 0
        }
        if (program != 0) {
            GLES20.glDeleteProgram(program)
            program = 0
        }
        lastW = -1
        lastH = -1
        lastConfig = null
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
        const val CURVE_SAMPLES = 256
        const val COL_STEP = 1024.0 / (CURVE_SAMPLES - 1)
        const val D0 = COL_STEP * 0.013; val COS_D0 = cos(D0); val SIN_D0 = sin(D0)
        const val D1 = COL_STEP * 0.029; val COS_D1 = cos(D1); val SIN_D1 = sin(D1)
        const val D2 = COL_STEP * 0.005; val COS_D2 = cos(D2); val SIN_D2 = sin(D2)
        const val D3 = COL_STEP * 0.017; val COS_D3 = cos(D3); val SIN_D3 = sin(D3)

        const val VERTEX_SHADER = """
            attribute vec2 aPos;
            uniform vec2 uHalfExtents;
            uniform vec2 uInvHalfRes;
            uniform vec2 uTiltRot;
            uniform mediump float uPulseScale;
            varying mediump vec2 vLocalP;
            void main() {
                vec2 localP = aPos * uHalfExtents;
                vLocalP = localP;
                vec2 scaled = localP * uPulseScale;
                vec2 screenP = vec2(
                    scaled.x * uTiltRot.x + scaled.y * uTiltRot.y,
                    -scaled.x * uTiltRot.y + scaled.y * uTiltRot.x
                );
                gl_Position = vec4(screenP * uInvHalfRes, 0.0, 1.0);
            }
        """

        const val FRAGMENT_SHADER = """
            precision mediump float;
            varying vec2 vLocalP;
            uniform sampler2D uDataTex;
            uniform vec2 uSpanMaxH;
            uniform float uBarCount;
            uniform float uStyle;
            uniform float uGlow;
            uniform float uShowPeaks;
            uniform float uPulseScale;
            uniform float uLegacyIdleMix;
            uniform float uHeightScale;
            uniform float uEnergy;
            uniform vec3 uCoreColor;
            uniform vec3 uEdgeColor;

            float sdRoundedBox(vec2 p, vec2 b, float r) {
                vec2 q = abs(p) - b + r;
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
            }

            void main() {
                vec2 p = vLocalP;
                float invScale = 1.0 / max(uPulseScale, 0.5);
                float spanW = uSpanMaxH.x;
                float maxH = uSpanMaxH.y;

                float aa = 0.75 * invScale;
                float u = p.x / spanW + 0.5;
                float cuSpan = clamp(u, 0.0, 1.0);
                float spanMask = smoothstep(-0.0015, 0.0015, u) * (1.0 - smoothstep(0.9985, 1.0015, u));

                // Quintic smootherstep for slow, intentional morph: 0 = Modern bars, 1 = Legacy squiggly ribbon.
                float mt = clamp(uLegacyIdleMix, 0.0, 1.0);
                float morph = mt * mt * mt * (mt * (mt * 6.0 - 15.0) + 10.0);
                float fuse = smoothstep(0.0, 0.60, morph);
                float bend = smoothstep(0.18, 1.0, morph);

                float legacyThick = 2.0;
                float legacyCy = 0.0;
                if (uLegacyIdleMix > 0.001 && u >= -0.02 && u <= 1.02) {
                    float txSmooth = (cuSpan * 255.0 + 0.5) / 256.0;
                    vec2 leg = texture2D(uDataTex, vec2(txSmooth, 0.5)).ba;
                    legacyThick = max(2.0, leg.x * uHeightScale * maxH);
                    legacyCy = (leg.y - (128.0 / 255.0)) * 2.0 * maxH * invScale;
                }

                float cy = legacyCy * bend;
                float ay = abs(p.y - cy);
                vec3 col = vec3(0.0);

                if (fuse < 0.999) {
                    float axis = (1.0 - smoothstep(0.4 * invScale, 1.35 * invScale, ay)) * spanMask * (1.0 - fuse);
                    col += mix(uEdgeColor, uCoreColor, 0.45) * axis * (0.14 + 0.14 * uEnergy);
                }

                if (u >= -0.02 && u <= 1.02) {
                    if (uStyle < 0.5) {
                        // ---- Style 0: Mirrored rounded bars that physically widen, fuse, and bend into the Legacy ribbon ----
                        float cu = clamp(u, 0.0, 0.9999);
                        float cell = floor(cu * uBarCount);
                        float cellW = spanW / uBarCount;
                        float lx = (cu * uBarCount - (cell + 0.5)) * cellW;
                        float barH = 0.0;
                        float peakH = 0.0;
                        if (morph < 0.999) {
                            float txBar = (cell + 0.5) / uBarCount;
                            vec2 sampleData = texture2D(uDataTex, vec2(txBar, 0.5)).rg;
                            barH = sampleData.r * maxH;
                            peakH = sampleData.g * maxH;
                        }

                        float baseBw = max(1.4, cellW * 0.30);
                        float bw = mix(baseBw, cellW * 0.55, fuse);
                        float cornerR = baseBw * (1.0 - fuse);
                        float bh = max(mix(baseBw, 2.0, fuse), mix(barH, legacyThick, morph));
                        float dBar = sdRoundedBox(vec2(lx, ay), vec2(bw, bh), cornerR);

                        float barFill = (1.0 - smoothstep(-aa, aa, dBar)) * spanMask;
                        float grad = clamp(ay / max(bh, 1.0), 0.0, 1.0);
                        float shade = mix(grad, sqrt(grad), 0.45);
                        col = max(col, mix(uCoreColor, uEdgeColor, shade) * barFill);

                        if (uGlow > 0.001) {
                            float glowR = 14.0 + 46.0 * uGlow;
                            float gd = max(dBar, 0.0);
                            if (gd < glowR) {
                                float g = 1.0 - gd / glowR;
                                float normH = clamp(bh / max(maxH, 1.0), 0.0, 1.0);
                                col += mix(uEdgeColor, uCoreColor, 0.35) * (g * g * g * uGlow * (0.28 + 0.26 * normH) * spanMask);
                            }
                        }

                        if (uShowPeaks > 0.5 && fuse < 0.99) {
                            float gap = (peakH - barH) / max(maxH, 1.0);
                            float peakAlpha = smoothstep(0.015, 0.055, gap) * spanMask * (1.0 - fuse);
                            if (peakAlpha > 0.001) {
                                float py = peakH + 4.5;
                                float dPeak = sdRoundedBox(vec2(lx, ay - py), vec2(baseBw, 1.3), 1.0);
                                float peakFill = (1.0 - smoothstep(-aa, aa, dPeak)) * peakAlpha;
                                col = max(col, uCoreColor * peakFill * 0.92);
                            }
                        }
                    } else if (uStyle < 1.5) {
                        // ---- Style 1: Smooth mirrored geometric waveform that morphs directly into the Legacy ribbon ----
                        float waveH = 0.0;
                        if (morph < 0.999) {
                            float txSmooth = (cuSpan * 255.0 + 0.5) / 256.0;
                            waveH = texture2D(uDataTex, vec2(txSmooth, 0.5)).r * maxH;
                        }

                        float h = max(1.8, mix(waveH, legacyThick, morph));
                        float dWave = ay - h;

                        float bodyMask = (1.0 - smoothstep(-aa, aa, dWave)) * spanMask;
                        float grad = clamp(ay / max(h, 1.0), 0.0, 1.0);
                        float shade = mix(grad, sqrt(grad), 0.45);
                        vec3 waveBody = mix(uCoreColor * 0.16, uEdgeColor * 0.52, grad);
                        vec3 ribbonBody = mix(uCoreColor, uEdgeColor, shade);
                        col = max(col, mix(waveBody, ribbonBody, morph) * bodyMask);

                        if (morph < 0.99) {
                            float ridge = (1.0 - smoothstep(0.8 * invScale, 2.2 * invScale, abs(dWave))) * spanMask * (1.0 - morph);
                            col = max(col, mix(uEdgeColor, uCoreColor, 0.72) * ridge);
                        }

                        if (uGlow > 0.001) {
                            float glowR = 16.0 + 50.0 * uGlow;
                            float gd = mix(abs(dWave), max(dWave, 0.0), morph);
                            if (gd < glowR) {
                                float g = 1.0 - gd / glowR;
                                float normH = clamp(h / max(maxH, 1.0), 0.0, 1.0);
                                col += mix(uEdgeColor, uCoreColor, 0.32) * (g * g * g * uGlow * (0.30 + 0.24 * normH) * spanMask);
                            }
                        }
                    } else {
                        // ---- Style 2: Floating horizon ticks that expand and fuse directly into the Legacy ribbon ----
                        float cu = clamp(u, 0.0, 0.9999);
                        float cell = floor(cu * uBarCount);
                        float cellW = spanW / uBarCount;
                        float lx = (cu * uBarCount - (cell + 0.5)) * cellW;
                        float tickH = 0.0;
                        if (morph < 0.999) {
                            float txBar = (cell + 0.5) / uBarCount;
                            tickH = texture2D(uDataTex, vec2(txBar, 0.5)).r * maxH;
                        }

                        float h = max(2.0, mix(tickH, legacyThick, morph));
                        float baseTw = max(1.6, cellW * 0.34);
                        float tw = mix(baseTw, cellW * 0.55, fuse);

                        if (fuse < 0.999) {
                            float stemMask = (1.0 - smoothstep(0.45, 1.15, abs(lx)))
                                * (1.0 - smoothstep(h - 1.0, h + 1.0, ay)) * spanMask * (1.0 - fuse);
                            col = max(col, uEdgeColor * stemMask * 0.22);
                        }

                        float boxCenterY = h * (1.0 - morph);
                        float boxHalfH = mix(2.0, h, morph);
                        float boxR = 1.6 * (1.0 - fuse);
                        float dShape = sdRoundedBox(vec2(lx, ay - boxCenterY), vec2(tw, boxHalfH), boxR);
                        float mask = (1.0 - smoothstep(-aa, aa, dShape)) * spanMask;

                        float grad = clamp(ay / max(h, 1.0), 0.0, 1.0);
                        float shade = mix(grad, sqrt(grad), 0.45);
                        float normH = clamp(h / max(maxH, 1.0), 0.0, 1.0);
                        vec3 tickCol = mix(uEdgeColor, uCoreColor, 0.45 + 0.55 * normH);
                        vec3 ribbonCol = mix(uCoreColor, uEdgeColor, shade);
                        col = max(col, mix(tickCol, ribbonCol, morph) * mask);

                        if (uGlow > 0.001) {
                            float glowR = 14.0 + 46.0 * uGlow;
                            float gd = max(dShape, 0.0);
                            if (gd < glowR) {
                                float g = 1.0 - gd / glowR;
                                col += mix(uEdgeColor, uCoreColor, 0.35) * (g * g * g * uGlow * (0.28 + 0.24 * normH) * spanMask);
                            }
                        }
                    }
                }

                gl_FragColor = vec4(clamp(col, 0.0, 1.0), 1.0);
            }
        """
    }
}
