package com.example.spectrum.aurora.engine

import com.example.spectrum.aurora.audio.AuroraInstrumentDetector
import com.example.spectrum.aurora.model.AuroraInstrumentId
import com.example.spectrum.aurora.model.AuroraPatch
import com.example.spectrum.aurora.model.AuroraTargetId
import java.util.Locale

/**
 * Resolves [AuroraPatch] instrument-to-organ routes into safe, clamped native organ modifiers
 * and records plain-English attribution strings for live inspection and AI Scenario Snapshots.
 */
class AuroraModulator {

    class OrganModifiers {
        var allRibbonSpeedMul = 1.0
        var outerSpanMul = 1.0
        var outerWobbleMul = 1.0
        var middleSpanMul = 1.0
        var middleHueShiftRad = 0.0
        var coreSpanMul = 1.0
        var coreWobbleMul = 1.0
        var coreBrightnessMul = 1.0

        var beatZoomAdd = 0.0
        var flowDriftMul = 1.0
        var swirlCurlMul = 1.0
        var trailSubDelta = 0.0f

        var veilSpinMul = 1.0
        var haloGlowMul = 1.0f
        var mirrorMixDelta = 0.0f
        var warmthShift = 0.0f
        var sceneBrightnessMul = 1.0f

        val attributions = ArrayList<String>(6)

        fun reset() {
            allRibbonSpeedMul = 1.0
            outerSpanMul = 1.0
            outerWobbleMul = 1.0
            middleSpanMul = 1.0
            middleHueShiftRad = 0.0
            coreSpanMul = 1.0
            coreWobbleMul = 1.0
            coreBrightnessMul = 1.0
            beatZoomAdd = 0.0
            flowDriftMul = 1.0
            swirlCurlMul = 1.0
            trailSubDelta = 0.0f
            veilSpinMul = 1.0
            haloGlowMul = 1.0f
            mirrorMixDelta = 0.0f
            warmthShift = 0.0f
            sceneBrightnessMul = 1.0f
            attributions.clear()
        }
    }

    val modifiers = OrganModifiers()

    fun evaluate(
        patch: AuroraPatch,
        detector: AuroraInstrumentDetector,
        isSounding: Boolean,
        reduceMotion: Boolean = false
    ): OrganModifiers {
        modifiers.reset()
        if (patch.isEmpty || !isSounding) return modifiers

        val wakeGuard = detector.wakeEnvelope.coerceIn(0.15, 1.0)

        for (route in patch.routes) {
            val raw = detector.values[route.instrument.ordinal].coerceIn(0.0, 1.0)
            if (raw <= 0.02) continue
            val gain = route.strength.gain
            val v = raw * gain

            when (route.target) {
                AuroraTargetId.NONE -> Unit

                AuroraTargetId.ALL_RIBBON_SPEED -> {
                    val add = 0.42 * v
                    modifiers.allRibbonSpeedMul += add
                    recordIfNotable(route, raw, "+${fmt(add)}x speed")
                }

                AuroraTargetId.OUTER_RIBBON_SPAN -> {
                    val add = 0.16 * v
                    modifiers.outerSpanMul += add
                    recordIfNotable(route, raw, "+${fmt(add)}x span")
                }

                AuroraTargetId.OUTER_RIBBON_WOBBLE -> {
                    val add = 0.85 * v
                    modifiers.outerWobbleMul += add
                    recordIfNotable(route, raw, "+${fmt(add)}x ripple")
                }

                AuroraTargetId.MIDDLE_RIBBON_SPAN -> {
                    val add = 0.24 * v
                    modifiers.middleSpanMul += add
                    recordIfNotable(route, raw, "+${fmt(add)}x span")
                }

                AuroraTargetId.MIDDLE_RIBBON_COLOR -> {
                    val rad = 1.6 * v
                    modifiers.middleHueShiftRad += rad
                    recordIfNotable(route, raw, "+${fmt(rad)}rad hue")
                }

                AuroraTargetId.CORE_RIBBON_BURST -> {
                    val guarded = if (reduceMotion) v * 0.35 else v * wakeGuard
                    val spanAdd = 0.45 * guarded
                    val brightAdd = 0.30 * guarded
                    modifiers.coreSpanMul += spanAdd
                    modifiers.coreBrightnessMul += brightAdd
                    recordIfNotable(route, raw, "+${fmt(spanAdd)}x burst")
                }

                AuroraTargetId.CORE_RIBBON_SHIMMER -> {
                    val wobAdd = 0.95 * v
                    val brightAdd = 0.18 * v
                    modifiers.coreWobbleMul += wobAdd
                    modifiers.coreBrightnessMul += brightAdd
                    recordIfNotable(route, raw, "+${fmt(wobAdd)}x shimmer")
                }

                AuroraTargetId.BEAT_ZOOM -> {
                    if (!reduceMotion) {
                        val zoomAdd = 1.35 * v * wakeGuard
                        modifiers.beatZoomAdd += zoomAdd
                        recordIfNotable(route, raw, "+${fmt(zoomAdd)} zoom")
                    }
                }

                AuroraTargetId.FLOW_DRIFT -> {
                    val add = 0.55 * v
                    modifiers.flowDriftMul += add
                    recordIfNotable(route, raw, "+${fmt(add)}x flow")
                }

                AuroraTargetId.SWIRL_CURL -> {
                    val add = 3.5 * v
                    modifiers.swirlCurlMul += add
                    recordIfNotable(route, raw, "+${fmt(add)}x swirl")
                }

                AuroraTargetId.TRAIL_PERSISTENCE -> {
                    // Lowering trailSub lengthens afterimage trails safely (clamped so it never washes out white)
                    val delta = (-0.075 * v).toFloat()
                    modifiers.trailSubDelta += delta
                    recordIfNotable(route, raw, "${fmt(delta.toDouble())} decay")
                }

                AuroraTargetId.VEIL_SPIN -> {
                    val add = 0.9 * v
                    modifiers.veilSpinMul += add
                    recordIfNotable(route, raw, "+${fmt(add)}x veil")
                }

                AuroraTargetId.HALO_GLOW -> {
                    val add = (0.48 * v * wakeGuard).toFloat()
                    modifiers.haloGlowMul += add
                    recordIfNotable(route, raw, "+${fmt(add.toDouble())}x glow")
                }

                AuroraTargetId.MIRROR_SYMMETRY -> {
                    val delta = (0.25 * (v - 0.35)).toFloat()
                    modifiers.mirrorMixDelta += delta
                    recordIfNotable(route, raw, "${if (delta >= 0) "+" else ""}${fmt(delta.toDouble())} mirror")
                }

                AuroraTargetId.COLOR_WARMTH -> {
                    val shift = (0.22 * v).toFloat()
                    modifiers.warmthShift += shift
                    recordIfNotable(route, raw, "+${fmt(shift.toDouble())} warmth")
                }

                AuroraTargetId.SCENE_BRIGHTNESS -> {
                    // Smooth anti-flash brightness lift (strictly capped at +28% so no sudden white flash can occur)
                    val add = (0.22 * v * wakeGuard).coerceAtMost(0.28).toFloat()
                    modifiers.sceneBrightnessMul += add
                    recordIfNotable(route, raw, "+${fmt(add.toDouble())}x bright")
                }
            }
        }

        // Global safety clamps
        modifiers.allRibbonSpeedMul = modifiers.allRibbonSpeedMul.coerceIn(0.4, 1.85)
        modifiers.outerSpanMul = modifiers.outerSpanMul.coerceIn(0.6, 1.22)
        modifiers.outerWobbleMul = modifiers.outerWobbleMul.coerceIn(0.5, 2.5)
        modifiers.middleSpanMul = modifiers.middleSpanMul.coerceIn(0.6, 1.45)
        modifiers.coreSpanMul = modifiers.coreSpanMul.coerceIn(0.6, 1.85)
        modifiers.coreWobbleMul = modifiers.coreWobbleMul.coerceIn(0.5, 2.5)
        modifiers.coreBrightnessMul = modifiers.coreBrightnessMul.coerceIn(0.6, 1.45)
        modifiers.beatZoomAdd = modifiers.beatZoomAdd.coerceIn(0.0, 2.4)
        modifiers.flowDriftMul = modifiers.flowDriftMul.coerceIn(0.5, 1.9)
        modifiers.swirlCurlMul = modifiers.swirlCurlMul.coerceIn(0.5, 8.0)
        modifiers.trailSubDelta = modifiers.trailSubDelta.coerceIn(-0.11f, 0.10f)
        modifiers.veilSpinMul = modifiers.veilSpinMul.coerceIn(0.5, 2.6)
        modifiers.haloGlowMul = modifiers.haloGlowMul.coerceIn(0.5f, 1.75f)
        modifiers.mirrorMixDelta = modifiers.mirrorMixDelta.coerceIn(-0.5f, 0.5f)
        modifiers.warmthShift = modifiers.warmthShift.coerceIn(-0.3f, 0.3f)
        modifiers.sceneBrightnessMul = modifiers.sceneBrightnessMul.coerceIn(0.7f, 1.28f)
        return modifiers
    }

    private fun recordIfNotable(route: AuroraPatch.Route, rawValue: Double, effectSummary: String) {
        if (rawValue >= 0.22 && modifiers.attributions.size < 6) {
            modifiers.attributions.add("${route.instrument.label}→${route.target.label.substringAfterLast("·").trim()} ($effectSummary)")
        }
    }

    private fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v)
}
