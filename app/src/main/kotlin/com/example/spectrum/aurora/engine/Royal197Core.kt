package com.example.spectrum.aurora.engine

import com.example.spectrum.aurora.model.AURORA_WAVE_SAMPLES
import com.example.spectrum.aurora.model.AuroraOrganId
import com.example.spectrum.aurora.model.RibbonOrganSnapshot
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure-Kotlin mathematical core of "$$$ Royal - Mashup (197)" (Aurora), refined for portrait OLED phones:
 *  1. Unwarped real-time beat volume detector (`q3`) with asymmetric baseline recovery + wakeEnvelope
 *     ramp so post-silence flashes and 300x zoom spikes are impossible.
 *  2. Portrait-fit ribbon coordinate mapping so all three aurora ribbons (`80%`, `48%`, `20%` spans)
 *     fill the phone screen cleanly without clipping off the left/right edges.
 *  3. Clean, readable density (`256 -> 511` cubic-smoothed vertices per ribbon, `24x18` warp mesh)
 *     with soft-knee `tanh` bass ceiling and per-vertex phase step limiter so individual ribbons stay
 *     crisp, distinct, and easy to follow instead of scribbling into dense bright noise.
 *  4. Minimal idle shedding: as audio transitions to idle, Outer and Core ribbons smoothly fade out
 *     and skip CPU/GPU work entirely, leaving one serene slow-drifting Middle ribbon.
 */
class Royal197Core {

    companion object {
        const val MESH_W = 24
        const val MESH_H = 18
        const val RAW_POINTS = 256
        const val SMOOTH_POINTS = RAW_POINTS * 2 - 1 // 511 cubic-interpolated vertices per ribbon

        private const val BASE_WARP = 0.00052
        private const val MAX_PHASE_STEP = 0.62      // Smooth continuous curve steps (no hatched folding)
        private const val VOL_BASELINE_FLOOR = 4.0   // Neutral silence (1+1+1)^2 = 9.0
        private const val MAX_RAW_RATIO = 4.5

        private val R_FREQ = doubleArrayOf(1.22, 1.322, 1.622)
        private val G_FREQ = doubleArrayOf(1.307, 1.5407, 1.2407)
        private val B_FREQ = doubleArrayOf(1.959, 1.759, 1.359)
        private val RIBBON_IDS = arrayOf(
            AuroraOrganId.OUTER_RIBBON,
            AuroraOrganId.MIDDLE_RIBBON,
            AuroraOrganId.CORE_RIBBON
        )

        /** Smooth cubic Hermite ramp (`0..1`). */
        private fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
            val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
            return t * t * (3.0 - 2.0 * t)
        }

        /** MilkDrop's cubic SmoothWave interpolator (`256 -> 511` vertices). */
        fun smoothRibbon(
            rawPos: FloatArray,
            rawCol: FloatArray,
            count: Int,
            outPos: FloatArray,
            outCol: FloatArray
        ): Int {
            var o = 0
            var prev = 0
            var next = 1
            for (m in 0 until count - 1) {
                val a = next
                next = min(count - 1, m + 2)
                outPos[2 * o] = rawPos[2 * m]
                outPos[2 * o + 1] = rawPos[2 * m + 1]
                for (axis in 0 until 2) {
                    outPos[2 * (o + 1) + axis] = 0.5f * (
                        -0.15f * rawPos[2 * prev + axis] +
                            1.15f * rawPos[2 * m + axis] +
                            1.15f * rawPos[2 * a + axis] -
                            0.15f * rawPos[2 * next + axis]
                        )
                }
                for (ch in 0 until 4) {
                    outCol[4 * o + ch] = rawCol[4 * m + ch]
                    outCol[4 * (o + 1) + ch] = 0.5f * (rawCol[4 * m + ch] + rawCol[4 * a + ch])
                }
                prev = m
                o += 2
            }
            outPos[2 * o] = rawPos[2 * (count - 1)]
            outPos[2 * o + 1] = rawPos[2 * (count - 1) + 1]
            for (ch in 0 until 4) {
                outCol[4 * o + ch] = rawCol[4 * (count - 1) + ch]
            }
            return 2 * count - 1
        }
    }

    class RibbonBuffer(val index: Int, val organId: AuroraOrganId) {
        var xs: Double = 0.0
        var ys: Double = 0.0
        var activeAlpha: Float = 1f
        val rawPos = FloatArray(RAW_POINTS * 2)
        val rawCol = FloatArray(RAW_POINTS * 4)
        val smoothPos = FloatArray(SMOOTH_POINTS * 2)
        val smoothCol = FloatArray(SMOOTH_POINTS * 4)
        var snapshot = RibbonOrganSnapshot(organId)

        val shouldDraw: Boolean get() = snapshot.enabled && activeAlpha >= 0.02f

        fun reset() {
            xs = 0.0
            ys = 0.0
            activeAlpha = 1f
        }
    }

    val ribbons = Array(3) { idx -> RibbonBuffer(idx, RIBBON_IDS[idx]) }
    val warpMeshUvs = FloatArray((MESH_W + 1) * (MESH_H + 1) * 2)

    private var bassTime = 1000.0
    private var q1 = 4000.0
    private var volBaseline = 9.0
    private var baselinePrimed = false

    var rawVolumeRatio: Double = 1.0
        private set
    var beatZoomQ3: Double = 1.0
        private set
    var rotatingVeilAngleRad: Double = 0.0
        private set

    fun reset() {
        bassTime = 1000.0
        q1 = 4000.0
        volBaseline = 9.0
        baselinePrimed = false
        rawVolumeRatio = 1.0
        beatZoomQ3 = 1.0
        rotatingVeilAngleRad = 0.0
        for (r in ribbons) r.reset()
    }

    /** Soft-knee anti-smear bass limiter (`0.0` cap = uncapped). */
    fun softLimitBass(level: Double, cap: Double): Double {
        if (cap <= 1.0 || level <= 1.0) return level
        val headroom = cap - 1.0
        return 1.0 + headroom * tanh((level - 1.0) / headroom)
    }

    /**
     * Advances per-frame equations (`q1`, `q3`, `RotatingVeil` angle) using true unwarped [realDt]
     * so beat ratio windows never stretch or misfire when animation speed changes.
     */
    fun stepFrameEquations(
        realDt: Double,
        bass: Double,
        mid: Double,
        treb: Double,
        bassAtt: Double,
        wakeEnvelope: Double,
        veilSpinMul: Double,
        justWoke: Boolean
    ) {
        val dtScale = (realDt * 60.0).coerceIn(0.25, 3.0)
        bassTime += 0.03 * bass * dtScale * veilSpinMul
        if (bassTime < 1000.0) bassTime = 1000.0
        q1 = 4.0 * bassTime
        bassTime += 0.03 * bassAtt * dtScale * veilSpinMul
        if (bassTime > 100_000.0) bassTime = 1000.0 + (bassTime % 10_000.0)
        rotatingVeilAngleRad = 0.2 * q1

        val sum = (bass + mid + treb).coerceAtLeast(0.0)
        val vol = sum * sum
        val clampedVol = maxOf(vol, VOL_BASELINE_FLOOR)
        val ratio: Double
        if (!baselinePrimed || justWoke) {
            volBaseline = clampedVol
            baselinePrimed = true
            ratio = 1.0
        } else {
            ratio = (vol / maxOf(volBaseline, VOL_BASELINE_FLOOR)).coerceIn(0.25, MAX_RAW_RATIO)
            val tau = if (clampedVol < volBaseline) 0.50 else 1.00
            val alpha = 1.0 - exp(-realDt.coerceIn(0.004, 0.1) / tau)
            volBaseline += (clampedVol - volBaseline) * alpha
        }

        rawVolumeRatio = ratio
        val wake = wakeEnvelope.coerceIn(0.0, 1.0)
        beatZoomQ3 = 1.0 + (ratio - 1.0) * wake
    }

    /**
     * Fills [warpMeshUvs] for the `(MESH_W + 1) x (MESH_H + 1)` grid (`row 0 = top`).
     * Radial zoom and swirl use true pixel-isotropic [aspectX] and [aspectY].
     */
    fun computeWarpMesh(
        aspectX: Double,
        aspectY: Double,
        simTime: Double,
        beatPulseGain: Double,
        extraBeatZoom: Double,
        outwardFlow: Double,
        swirlMul: Double
    ) {
        val n = simTime
        val m = 11.68 + 4.0 * cos(1.413 * n + 10.0)
        val u = 8.77 + 3.0 * cos(1.113 * n + 7.0)
        val g = 10.54 + 3.0 * cos(1.233 * n + 3.0)
        val a = 11.49 + 4.0 * cos(0.933 * n + 5.0)
        val effectivePulse = (beatZoomQ3 + extraBeatZoom).coerceIn(0.25, 6.0)
        val wAmt = 0.0035 * BASE_WARP * swirlMul

        var k = 0
        for (row in 0..MESH_H) {
            val r = row.toDouble() / MESH_H * 2.0 - 1.0
            for (col in 0..MESH_W) {
                val p = col.toDouble() / MESH_W * 2.0 - 1.0
                val rad = sqrt(p * p * aspectX * aspectX + r * r * aspectY * aspectY)
                val zoomTerm = (1.0 + beatPulseGain * (effectivePulse - 1.0)).coerceAtLeast(0.1)
                val zoom = (1.0 + 0.045 * zoomTerm * rad * outwardFlow).coerceAtLeast(0.25)
                val invZoom = 1.0 / zoom

                var uCoord = 0.5 * p * aspectX * invZoom + 0.5
                var vCoord = 0.5 * (-r) * aspectY * invZoom + 0.5

                if (wAmt != 0.0) {
                    uCoord += wAmt * sin(0.333 * n + (p * m - r * a))
                    vCoord += wAmt * cos(0.375 * n - (p * g + r * u))
                    uCoord += wAmt * cos(0.753 * n - (p * u - r * g))
                    vCoord += wAmt * sin(0.825 * n + (p * m + r * a))
                }

                uCoord = (uCoord - 0.5) / aspectX + 0.5
                vCoord = (vCoord - 0.5) / aspectY + 0.5
                warpMeshUvs[k++] = uCoord.toFloat()
                warpMeshUvs[k++] = vCoord.toFloat()
            }
        }
    }

    /**
     * Generates portrait-fitted, cubic-smoothed aurora ribbons (`511` vertices per active ribbon).
     *
     * During idle ([activityBlend] -> `0.0`), Outer and Core ribbons smoothly fade out and skip
     * computation entirely (unless explicitly soloed), leaving a single serene Middle ribbon.
     */
    fun computeRibbons(
        wave512: FloatArray,
        simTime: Double,
        rawBass: Double,
        rawBassAtt: Double,
        crispnessCap: Double,
        baseSpeedGain: Double,
        globalSpanScale: Double,
        mods: AuroraModulator.OrganModifiers,
        activeCheck: (AuroraOrganId) -> Boolean,
        activityBlend: Double = 1.0,
        bypassIdleShedding: Boolean = false
    ) {
        val cappedBassAtt = softLimitBass(rawBassAtt, crispnessCap)
        val cappedBass = softLimitBass(rawBass, crispnessCap)
        val wasCapped = crispnessCap > 1.0 && rawBassAtt > crispnessCap

        // Calmer base speed (0.58 vs 0.80) produces cleaner, easier-to-read flowing aurora ribbons
        val effectiveSpeed = (0.58 * cappedBassAtt * baseSpeedGain * mods.allRibbonSpeedMul).coerceAtLeast(0.0)
        val waveStride = (AURORA_WAVE_SAMPLES / RAW_POINTS).coerceAtLeast(1)

        for (ribbon in ribbons) {
            val idx = ribbon.index
            val enabled = activeCheck(ribbon.organId)

            // Distinct visual hierarchy during music + smooth minimal single-ribbon shedding during idle
            val alpha = if (!enabled) {
                0f
            } else if (bypassIdleShedding) {
                when (idx) {
                    0 -> 0.72f
                    1 -> 0.80f
                    else -> 0.90f
                }
            } else {
                when (idx) {
                    0 -> (0.70 * smoothstep(0.15, 0.75, activityBlend)).toFloat()
                    1 -> (0.48 + 0.32 * activityBlend).toFloat()
                    else -> (0.88 * smoothstep(0.20, 0.80, activityBlend)).toFloat()
                }
            }
            ribbon.activeAlpha = alpha

            val wobbleMul = when (idx) {
                0 -> mods.outerWobbleMul
                2 -> mods.coreWobbleMul
                else -> 1.0
            }
            val spanMul = globalSpanScale * when (idx) {
                0 -> mods.outerSpanMul
                1 -> mods.middleSpanMul
                else -> mods.coreSpanMul
            }
            val brightMul = if (idx == 2) mods.coreBrightnessMul else 1.0

            // Skip all CPU trig + smoothing for disabled or fully-faded idle ribbons
            if (alpha < 0.02f) {
                ribbon.snapshot = RibbonOrganSnapshot(
                    organ = ribbon.organId,
                    enabled = enabled,
                    speed = effectiveSpeed.toFloat(),
                    wasCrispnessCapped = wasCapped,
                    wobbleScale = wobbleMul.toFloat(),
                    spanScale = spanMul.toFloat(),
                    brightness = 0f,
                    hueOffsetRad = 0f
                )
                continue
            }

            val hueShift = if (idx == 1) mods.middleHueShiftRad else 0.0
            val waveScale = 0.004 * wobbleMul
            val yFreq = if (idx == 0) 0.12 else 0.14
            val rF = R_FREQ[idx]
            val gF = G_FREQ[idx]
            val bF = B_FREQ[idx]

            val rawPos = ribbon.rawPos
            val rawCol = ribbon.rawCol
            var midR = 0.7f
            var midG = 0.5f
            var midB = 0.8f

            // Precompute time-constant red component for this frame
            val rBase = ((0.45 * sin(rF * simTime + hueShift) + 0.52) * brightMul).coerceIn(0.0, 1.0)
            val cosTime2 = 0.2 * simTime
            val cosTime1 = 0.1 * simTime
            val gTime = gF * simTime + hueShift
            val bTime = bF * simTime - hueShift * 0.5

            for (c in 0 until RAW_POINTS) {
                val sample = c.toDouble() / (RAW_POINTS - 1)
                val value2 = wave512[c * waveStride] * waveScale
                val v = 1e6 * sample + value2 * cappedBass * 0.1

                val dx = (sin(v) * effectiveSpeed * atan(1.51 * v)).coerceIn(-MAX_PHASE_STEP, MAX_PHASE_STEP)
                val dy = (sin(v) * effectiveSpeed * atan(10.0 * v)).coerceIn(-MAX_PHASE_STEP, MAX_PHASE_STEP)
                ribbon.xs += dx
                ribbon.ys += dy

                var x = 0.5 + 0.5 * sin(0.1 * ribbon.xs) * cos(cosTime2 + ribbon.xs)
                var y = 0.5 + 0.5 * sin(yFreq * ribbon.ys) * cos(cosTime1 + ribbon.xs)

                // Canonical Royal 197 nested ribbon boxes (80%, 48%, 20%)
                x = 0.8 * x + 0.1
                y = 0.8 * y + 0.1
                if (idx == 1) {
                    x = 0.6 * x + 0.2
                    y = 0.6 * y + 0.2
                } else if (idx == 2) {
                    x = 0.25 * x + 0.375
                    y = 0.25 * y + 0.375
                }

                if (spanMul != 1.0) {
                    x = 0.5 + (x - 0.5) * spanMul
                    y = 0.5 + (y - 0.5) * spanMul
                }

                val g = ((0.38 + 0.38 * sin(gTime + 2.0 * y)) * brightMul).coerceIn(0.0, 1.0)
                val b = ((0.38 + 0.38 * sin(bTime + 2.0 * x)) * brightMul).coerceIn(0.0, 1.0)

                if (abs(ribbon.xs) > 1000.0) ribbon.xs = 0.0
                if (abs(ribbon.ys) > 1000.0) ribbon.ys = 0.0

                // Portrait-fit NDC mapping [-1..+1]
                rawPos[2 * c] = (2.0 * x - 1.0).toFloat()
                rawPos[2 * c + 1] = (-2.0 * y + 1.0).toFloat()

                rawCol[4 * c] = rBase.toFloat()
                rawCol[4 * c + 1] = g.toFloat()
                rawCol[4 * c + 2] = b.toFloat()
                rawCol[4 * c + 3] = alpha

                if (c == RAW_POINTS / 2) {
                    midR = rBase.toFloat()
                    midG = g.toFloat()
                    midB = b.toFloat()
                }
            }

            smoothRibbon(rawPos, rawCol, RAW_POINTS, ribbon.smoothPos, ribbon.smoothCol)

            ribbon.snapshot = RibbonOrganSnapshot(
                organ = ribbon.organId,
                enabled = enabled,
                speed = effectiveSpeed.toFloat(),
                wasCrispnessCapped = wasCapped,
                wobbleScale = wobbleMul.toFloat(),
                spanScale = spanMul.toFloat(),
                brightness = (brightMul * alpha).toFloat(),
                hueOffsetRad = hueShift.toFloat(),
                leadR = midR,
                leadG = midG,
                leadB = midB
            )
        }
    }
}
