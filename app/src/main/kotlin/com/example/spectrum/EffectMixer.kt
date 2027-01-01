package com.example.spectrum

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Combines [EffectMap.Mapping] and the 9 [InstrumentEngine] outputs into clamped comp-pass uniforms
 * and CPU preset multipliers. Pure Kotlin, no Android dependencies.
 *
 * Safety limits:
 *  - Flash is capped at 3 rising hits per second ([FLASH_MIN_INTERVAL_SEC]) and <= 0.25 per hit (sum <= 0.35).
 *  - When [reduceMotion] is true (Android animator duration scale == 0), Flash, Shake, Jump, and Tilt are zeroed.
 *  - Transform and colour matrices are stored in OpenGL ES 2.0 column-major order (transpose = false).
 *  - When nothing is active or silent, [Output] is exact identity so Aurora matches v2.6.
 */
class EffectMixer {

    companion object {
        const val MIN_SCALE = 0.85
        const val MAX_OFFSET = 0.06
        const val MAX_ROT_RAD = 0.08
        const val MAX_FLASH_PER_HIT = 0.25
        const val MAX_FLASH_SUM = 0.35
        /** Minimum seconds between flash rising edges (strictly <= 3 flashes in any 1.0 s window). */
        const val FLASH_MIN_INTERVAL_SEC = 0.34
        const val MAX_BRIGHT = 1.6
        const val MAX_SAT = 2.2
        const val MAX_CONTRAST = 1.5
        const val MAX_WARP_MUL = 16.0
        const val CONTRAST_PIVOT = 0.3

        private const val SHAKE_HZ = 30.0
        private const val SWAY_HZ = 0.35
        private const val DRIFT_HZ = 0.12
        private const val RING_SPEED = 1.75
        private const val RING_MAX_RADIUS = 1.15
        private val INV_SQRT3 = 1.0 / sqrt(3.0)

        /** Base oscillation rate multiplier derived from detected [bpm] (1.0 when unknown). */
        fun tempoScaleFor(bpm: Double): Double =
            if (bpm.isFinite() && bpm > 0.0) (bpm / 120.0).coerceIn(0.5, 1.8) else 1.0

        /**
         * Reference CPU version of the UV transform in `RoyalRenderer.compFxProg`, used to verify identity
         * and orientation in unit tests. Writes `(u', v')` into [dst].
         */
        fun transformUv(u: Double, v: Double, out: Output, dst: DoubleArray) {
            var px = u - 0.5
            var py = v - 0.5
            val k = 1.0 + out.wide.toDouble() * (px * px + py * py)
            px *= k
            py *= k
            val c = cos(out.rotRad.toDouble())
            val s = sin(out.rotRad.toDouble())
            val rx = (c * px - s * py) * out.scale.toDouble() + out.offX.toDouble()
            val ry = (s * px + c * py) * out.scale.toDouble() + out.offY.toDouble()
            dst[0] = rx + 0.5
            dst[1] = ry + 0.5
        }

        /** Reference CPU version of `uCol * ret + uAdd` (column-major `uCol`), writing RGB into [dst]. */
        fun applyColor(r: Double, g: Double, b: Double, out: Output, dst: DoubleArray) {
            val m = out.col
            val a = out.add
            dst[0] = m[0] * r + m[3] * g + m[6] * b + a[0]
            dst[1] = m[1] * r + m[4] * g + m[7] * b + a[1]
            dst[2] = m[2] * r + m[5] * g + m[8] * b + a[2]
        }
    }

    /** Pre-allocated per-frame outputs to avoid allocations in the render loop. */
    class Output {
        var active = false
        var scale = 1f
        var rotRad = 0f
        var offX = 0f
        var offY = 0f
        var wide = 0f
        var brightMul = 1f
        var glowMul = 1f
        /** Column-major 3x3 colour matrix (`col[c * 3 + r]`) for `glUniformMatrix3fv(..., transpose = false)`. */
        val col = FloatArray(9)
        val add = FloatArray(3)
        var speedMul = 1.0
        var sizeMul = 1.0
        var amountMul = 1.0
        var warpMul = 1.0
        // Phase D shader-variant outputs (only used when any Phase D effect is assigned & active)
        var phaseDActive = false
        var ringRadius = 0f
        var ringAlpha = 0f
        var sparkle = 0f
        var scatter = 0f
        var fog = 0f
        var rays = 0f
        var timeSec = 0f

        fun resetToIdentity() {
            active = false
            scale = 1f
            rotRad = 0f
            offX = 0f
            offY = 0f
            wide = 0f
            brightMul = 1f
            glowMul = 1f
            col[0] = 1f; col[1] = 0f; col[2] = 0f
            col[3] = 0f; col[4] = 1f; col[5] = 0f
            col[6] = 0f; col[7] = 0f; col[8] = 1f
            add[0] = 0f; add[1] = 0f; add[2] = 0f
            speedMul = 1.0
            sizeMul = 1.0
            amountMul = 1.0
            warpMul = 1.0
            phaseDActive = false
            ringRadius = 0f
            ringAlpha = 0f
            sparkle = 0f
            scatter = 0f
            fog = 0f
            rays = 0f
            timeSec = 0f
        }

        init {
            resetToIdentity()
        }
    }

    val output = Output()

    private val srcBuf = DoubleArray(EffectMap.Source.entries.size)
    private val prevSrc = DoubleArray(EffectMap.Source.entries.size)
    private val tiltSign = DoubleArray(EffectMap.Source.entries.size) { 1.0 }
    private val lrSign = DoubleArray(EffectMap.Source.entries.size) { 1.0 }
    private var flashAllowed = false
    private var lastFlashSec = -1e9
    private var clock = 0.0
    private var swayPhase = 0.0
    private var driftPhase = 0.0
    private var ringRadius = 0.0
    private var ringAlpha = 0.0
    private var lastShakeTick = -1L
    private var shakeX = 0.0
    private var shakeY = 0.0

    // Row-major scratch matrices for composing hue -> sat -> tint -> contrast
    private val matA = DoubleArray(9)
    private val matB = DoubleArray(9)
    private val matTmp = DoubleArray(9)

    fun reset() {
        prevSrc.fill(0.0)
        tiltSign.fill(1.0)
        lrSign.fill(1.0)
        flashAllowed = false
        lastFlashSec = -1e9
        clock = 0.0
        swayPhase = 0.0
        driftPhase = 0.0
        ringRadius = 0.0
        ringAlpha = 0.0
        lastShakeTick = -1L
        shakeX = 0.0
        shakeY = 0.0
        output.resetToIdentity()
    }

    /** Convenience overload reading all 9 outputs directly from [inst]. */
    fun update(
        mapping: EffectMap.Mapping,
        inst: InstrumentEngine,
        dt: Double,
        reduceMotion: Boolean,
        bpm: Double = 0.0
    ): Output {
        EffectMap.readSources(inst, srcBuf)
        return update(mapping, srcBuf, dt, reduceMotion, bpm)
    }

    /** Updates [output] from [values] (indexed by [EffectMap.Source.ordinal]). */
    fun update(
        mapping: EffectMap.Mapping,
        values: DoubleArray,
        dt: Double,
        reduceMotion: Boolean,
        bpm: Double = 0.0
    ): Output {
        output.resetToIdentity()
        if (mapping.isEmpty) {
            System.arraycopy(values, 0, prevSrc, 0, min(values.size, prevSrc.size))
            return output
        }

        val d = if (dt.isFinite()) dt.coerceIn(0.001, 0.2) else 0.02
        clock += d
        val tempoScale = tempoScaleFor(bpm)
        swayPhase += 2.0 * PI * SWAY_HZ * tempoScale * d
        driftPhase += 2.0 * PI * DRIFT_HZ * tempoScale * d
        if (swayPhase > 1e6) swayPhase %= (2.0 * PI)
        if (driftPhase > 1e6) driftPhase %= (2.0 * PI)

        val shakeTick = (clock * SHAKE_HZ).toLong()
        if (shakeTick != lastShakeTick) {
            lastShakeTick = shakeTick
            shakeX = hashSigned(shakeTick * 2L)
            shakeY = hashSigned(shakeTick * 2L + 1L)
        }

        var scale = 1.0
        var rotRad = 0.0
        var offX = 0.0
        var offY = 0.0
        var wide = 0.0
        var brightMul = 1.0
        var glowMul = 1.0
        var flash = 0.0
        var contrastScale = 1.0
        var satScale = 1.0
        var hueRad = 0.0
        var tint = 0.0
        var speedMul = 1.0
        var sizeMul = 1.0
        var amountMul = 1.0
        var warpMul = 1.0
        var sparkle = 0.0
        var scatter = 0.0
        var fog = 0.0
        var rays = 0.0

        // Advance active shockwave ring
        if (ringAlpha > 0.0) {
            ringRadius += RING_SPEED * d
            ringAlpha = (1.0 - ringRadius / RING_MAX_RADIUS).coerceIn(0.0, 1.0)
        }

        for (entry in mapping.entries) {
            val idx = entry.source.ordinal
            val raw = if (idx < values.size && values[idx].isFinite()) values[idx].coerceIn(0.0, 1.0) else 0.0
            val prev = prevSrc[idx]
            val rising = raw > 0.5 && (raw - prev) > 0.25
            val g = entry.strength.gain
            val v = raw * g

            when (entry.effect) {
                EffectMap.Effect.NONE -> Unit
                EffectMap.Effect.SPEED -> speedMul *= 1.0 + 0.6 * v
                EffectMap.Effect.JUMP -> if (!reduceMotion) scale *= 1.0 - 0.05 * v
                EffectMap.Effect.ZOOM -> scale *= 1.0 - 0.08 * v
                EffectMap.Effect.SHAKE -> if (!reduceMotion) {
                    val amp = 0.006 * v
                    offX += shakeX * amp
                    offY += shakeY * amp
                }
                EffectMap.Effect.TILT -> if (!reduceMotion) {
                    if (rising) tiltSign[idx] = -tiltSign[idx]
                    rotRad += 0.05 * v * tiltSign[idx]
                }
                EffectMap.Effect.LEFT_RIGHT -> {
                    if (rising) lrSign[idx] = -lrSign[idx]
                    offX += 0.025 * v * lrSign[idx]
                }
                EffectMap.Effect.SWAY -> rotRad += 0.04 * v * sin(swayPhase)
                EffectMap.Effect.DRIFT -> {
                    offX += 0.02 * v * cos(driftPhase)
                    offY += 0.02 * v * sin(driftPhase)
                }
                EffectMap.Effect.WIDE_ANGLE -> wide += 0.25 * v
                EffectMap.Effect.BRIGHTNESS -> brightMul *= 1.0 + 0.5 * v
                EffectMap.Effect.GLOW -> glowMul *= 1.0 + 1.0 * v
                EffectMap.Effect.FLASH -> if (!reduceMotion) {
                    if (rising) {
                        if (clock - lastFlashSec >= FLASH_MIN_INTERVAL_SEC) {
                            lastFlashSec = clock
                            flashAllowed = true
                        } else {
                            flashAllowed = false
                        }
                    } else if (raw <= 0.05) {
                        flashAllowed = false
                    }
                    if (flashAllowed) {
                        flash += min(0.25 * v, MAX_FLASH_PER_HIT)
                    }
                }
                EffectMap.Effect.CONTRAST -> contrastScale *= 1.0 + 0.6 * v
                EffectMap.Effect.COLOR_STRENGTH -> satScale *= 1.0 + 0.9 * v
                EffectMap.Effect.COLOR_SHIFT -> hueRad += (60.0 * PI / 180.0) * v
                EffectMap.Effect.WARM_COOL -> tint += 0.3 * (2.0 * raw - 1.0) * g
                EffectMap.Effect.SIZE -> sizeMul *= 1.0 + 0.4 * (2.0 * raw - 1.0) * g
                EffectMap.Effect.AMOUNT -> amountMul *= 1.0 + 3.0 * v
                EffectMap.Effect.WARP -> warpMul *= 1.0 + 15.0 * v
                EffectMap.Effect.RING -> if (!reduceMotion) {
                    if (rising) {
                        ringRadius = 0.04
                        ringAlpha = (0.85 * g).coerceIn(0.0, 1.0)
                    }
                }
                EffectMap.Effect.SPARKLE -> sparkle += v
                EffectMap.Effect.SCATTER -> if (!reduceMotion) scatter += v
                EffectMap.Effect.FOG -> fog += v
                EffectMap.Effect.RAYS -> rays += v
            }
        }

        System.arraycopy(values, 0, prevSrc, 0, min(values.size, prevSrc.size))

        // Clamps from the spec
        output.active = true
        output.scale = scale.coerceIn(MIN_SCALE, 1.0).toFloat()
        output.rotRad = rotRad.coerceIn(-MAX_ROT_RAD, MAX_ROT_RAD).toFloat()
        output.offX = offX.coerceIn(-MAX_OFFSET, MAX_OFFSET).toFloat()
        output.offY = offY.coerceIn(-MAX_OFFSET, MAX_OFFSET).toFloat()
        output.wide = wide.coerceAtLeast(0.0).toFloat()
        output.brightMul = brightMul.coerceIn(0.0, MAX_BRIGHT).toFloat()
        output.glowMul = glowMul.coerceAtLeast(0.0).toFloat()
        output.speedMul = speedMul.coerceAtLeast(0.1)
        output.sizeMul = sizeMul.coerceAtLeast(0.1)
        output.amountMul = amountMul.coerceAtLeast(0.0)
        output.warpMul = warpMul.coerceIn(0.0, MAX_WARP_MUL)

        // Phase D outputs (kept strictly 0 / inactive when not assigned or silenced by reduceMotion)
        val clampedRingAlpha = if (reduceMotion) 0f else ringAlpha.coerceIn(0.0, 1.0).toFloat()
        val clampedSparkle = sparkle.coerceIn(0.0, 1.0).toFloat()
        val clampedScatter = if (reduceMotion) 0f else scatter.coerceIn(0.0, 1.0).toFloat()
        val clampedFog = fog.coerceIn(0.0, 1.0).toFloat()
        val clampedRays = rays.coerceIn(0.0, 1.0).toFloat()
        output.ringRadius = ringRadius.toFloat()
        output.ringAlpha = clampedRingAlpha
        output.sparkle = clampedSparkle
        output.scatter = clampedScatter
        output.fog = clampedFog
        output.rays = clampedRays
        output.timeSec = clock.toFloat()
        output.phaseDActive = mapping.hasPhaseD && (
            clampedRingAlpha > 0.005f || clampedSparkle > 0.005f ||
                clampedScatter > 0.005f || clampedFog > 0.005f || clampedRays > 0.005f
            )

        // Fold hue -> saturation -> warm/cool tint -> contrast scale into one row-major matrix, then store column-major
        val cSat = satScale.coerceIn(0.0, MAX_SAT)
        val cCon = contrastScale.coerceIn(0.0, MAX_CONTRAST)
        val cFlash = flash.coerceIn(0.0, MAX_FLASH_SUM)

        setHue(matA, hueRad)
        setSat(matB, cSat)
        mul3(matB, matA, matTmp)
        setTint(matB, tint)
        mul3(matB, matTmp, matA)
        for (i in 0 until 9) matA[i] *= cCon

        // Transpose row-major matA into OpenGL ES 2.0 column-major output.col
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                output.col[c * 3 + r] = matA[r * 3 + c].toFloat()
            }
        }
        val offset = (CONTRAST_PIVOT * (1.0 - cCon) + cFlash).toFloat()
        output.add[0] = offset
        output.add[1] = offset
        output.add[2] = offset
        return output
    }

    private fun setHue(m: DoubleArray, rad: Double) {
        val c = cos(rad)
        val s = sin(rad)
        val k = (1.0 - c) / 3.0
        val d = s * INV_SQRT3
        m[0] = k + c; m[1] = k - d; m[2] = k + d
        m[3] = k + d; m[4] = k + c; m[5] = k - d
        m[6] = k - d; m[7] = k + d; m[8] = k + c
    }

    private fun setSat(m: DoubleArray, sat: Double) {
        val inv = 1.0 - sat
        val lr = 0.2126 * inv
        val lg = 0.7152 * inv
        val lb = 0.0722 * inv
        m[0] = lr + sat; m[1] = lg;       m[2] = lb
        m[3] = lr;       m[4] = lg + sat; m[5] = lb
        m[6] = lr;       m[7] = lg;       m[8] = lb + sat
    }

    private fun setTint(m: DoubleArray, t: Double) {
        val r = (1.0 + t).coerceAtLeast(0.0)
        val b = (1.0 - t).coerceAtLeast(0.0)
        m[0] = r;   m[1] = 0.0; m[2] = 0.0
        m[3] = 0.0; m[4] = 1.0; m[5] = 0.0
        m[6] = 0.0; m[7] = 0.0; m[8] = b
    }

    private fun mul3(left: DoubleArray, right: DoubleArray, out: DoubleArray) {
        for (r in 0 until 3) {
            for (c in 0 until 3) {
                out[r * 3 + c] =
                    left[r * 3 + 0] * right[0 * 3 + c] +
                    left[r * 3 + 1] * right[1 * 3 + c] +
                    left[r * 3 + 2] * right[2 * 3 + c]
            }
        }
    }

    /** Deterministic pseudo-random value in [-1, 1] from a tick index (used for 30 Hz Shake). */
    private fun hashSigned(seed: Long): Double {
        var x = seed * -7046029254386353131L
        x = (x xor (x ushr 30)) * -4658895280553007687L
        x = (x xor (x ushr 27)) * -7723592293110705685L
        x = x xor (x ushr 31)
        val u = (x ushr 11).toDouble() / (1L shl 53).toDouble()
        return u * 2.0 - 1.0
    }
}
