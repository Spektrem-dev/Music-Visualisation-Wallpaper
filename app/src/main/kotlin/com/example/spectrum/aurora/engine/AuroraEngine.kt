package com.example.spectrum.aurora.engine

import com.example.spectrum.aurora.audio.AuroraInstrumentDetector
import com.example.spectrum.aurora.audio.AuroraSpectrumAnalyzer
import com.example.spectrum.aurora.audio.AuroraTempoDetector
import com.example.spectrum.aurora.model.AuroraConfig
import com.example.spectrum.aurora.model.AuroraConfigStore
import com.example.spectrum.aurora.model.AuroraDirectorBus
import com.example.spectrum.aurora.model.AuroraOrganId
import com.example.spectrum.aurora.model.AuroraPatch
import com.example.spectrum.aurora.model.AuroraTelemetry
import com.example.spectrum.aurora.model.AuroraTelemetryHub
import com.example.spectrum.aurora.model.AuroraTraceRecorder
import com.example.spectrum.aurora.model.WarpFieldSnapshot
import kotlin.math.exp

/**
 * Single deterministic pure-Kotlin brain for Aurora ("$$$ Royal - Mashup (197)").
 * Shared identically across the live wallpaper, the in-app OpenGL Live Stage, and unit tests.
 */
class AuroraEngine {

    val spectrum = AuroraSpectrumAnalyzer()
    val tempo = AuroraTempoDetector()
    val instruments = AuroraInstrumentDetector()
    val modulator = AuroraModulator()
    val core = Royal197Core()

    private var cachedPatchRaw: String = ""
    private var cachedPatch: AuroraPatch = AuroraPatch.EMPTY

    /** Smooth `0.0` (idle) .. `1.0` (active music) activity blend. */
    var activityBlend: Double = 0.0
        private set
    var simTimeSec: Double = 0.0
        private set

    // Frame outputs read directly by AuroraGlRenderer
    var trailSubtract: Float = 0.416f; private set
    var bloomHaloGlow: Float = 0.75f; private set
    var kaleidoscopeMirror: Float = 1.0f; private set
    var rotatingVeilOpacityScale: Float = 1.1f; private set
    var warmthShift: Float = 0.0f; private set
    var sceneBrightness: Float = 0.80f; private set

    var warpFieldEnabled: Boolean = true; private set
    var rotatingVeilEnabled: Boolean = true; private set
    var centerAnchorEnabled: Boolean = true; private set
    var bloomHaloEnabled: Boolean = true; private set
    var kaleidoscopeEnabled: Boolean = true; private set

    fun reset() {
        spectrum.reset()
        tempo.reset()
        instruments.reset()
        core.reset()
        activityBlend = 0.0
        simTimeSec = 0.0
    }

    /**
     * Steps simulation by [dt] seconds after [spectrum] has been updated with the latest audio frame.
     */
    fun step(
        dt: Double,
        activeFps: Int,
        aspectX: Double,
        aspectY: Double,
        config: AuroraConfig,
        reduceMotion: Boolean = false,
        respectDirectorBus: Boolean = true
    ) {
        val safeDt = dt.coerceIn(0.002, 0.1)

        if (config.patchEncoded != cachedPatchRaw) {
            cachedPatchRaw = config.patchEncoded
            cachedPatch = AuroraPatch.parse(config.patchEncoded)
        }

        // Only run the second Hann 6-band FFT when instruments, Studio UI, or trace recording need it
        spectrum.computeSixBands = cachedPatch.isNotEmpty ||
            AuroraTelemetryHub.hasObservers ||
            AuroraTraceRecorder.recording

        val tempoScale = tempo.update(spectrum.band3Db, safeDt, spectrum.isIdle)
        val needInstrumentStep = !spectrum.isIdle ||
            AuroraTelemetryHub.hasObservers ||
            AuroraTraceRecorder.recording

        if (needInstrumentStep) {
            instruments.update(
                band6Db = spectrum.band6Db,
                band6RiseDb = spectrum.band6RiseDb,
                band3Db = spectrum.band3Db,
                silent = !spectrum.isSounding,
                dt = safeDt,
                bpm = tempo.bpm,
                kickSensPct = config.kickSensitivityPct,
                snareSensPct = config.snareSensitivityPct,
                hatSensPct = config.hatSensitivityPct,
                consumeBusTriggers = respectDirectorBus
            )
        }

        val mods = modulator.evaluate(
            patch = cachedPatch,
            detector = instruments,
            isSounding = spectrum.isSounding,
            reduceMotion = reduceMotion
        )

        // Smooth wake / idle activity blend (fast 180ms wake, calm 1.25s settle into serene idle)
        val activityTarget = if (spectrum.silentSeconds < 0.35) 1.0 else 0.0
        val activityRate = if (activityTarget > activityBlend) 5.5 else 0.8
        activityBlend += (activityTarget - activityBlend) * (1.0 - exp(-safeDt * activityRate))

        val idleSpeed = config.idleSpeedPct / 100.0
        val speedFactor = idleSpeed + (1.0 - idleSpeed) * activityBlend
        val idleBright = config.idleBrightPct / 100.0
        val brightFactor = idleBright + (1.0 - idleBright) * activityBlend

        simTimeSec += safeDt * (config.motionPct / 100.0) * speedFactor * tempoScale

        // Band sensitivities around 1.0 neutral baseline
        val scaledBass = config.scaleBand(spectrum.bass, config.bassPct)
        val scaledMid = config.scaleBand(spectrum.mid, config.midPct)
        val scaledTreb = config.scaleBand(spectrum.treb, config.trebPct)
        val scaledBassAtt = config.scaleBand(spectrum.bassAtt, config.bassPct)

        // Organ visibility checks
        fun organOn(id: AuroraOrganId): Boolean =
            if (respectDirectorBus) AuroraDirectorBus.isOrganActive(id) else true

        warpFieldEnabled = organOn(AuroraOrganId.WARP_FIELD)
        rotatingVeilEnabled = organOn(AuroraOrganId.ROTATING_VEIL)
        centerAnchorEnabled = organOn(AuroraOrganId.CENTER_ANCHOR)
        bloomHaloEnabled = organOn(AuroraOrganId.BLOOM_HALO)
        kaleidoscopeEnabled = organOn(AuroraOrganId.KALEIDOSCOPE)

        // 1. Step unwarped Royal 197 frame equations (q1 veil angle + anti-flash q3 beat ratio)
        core.stepFrameEquations(
            realDt = safeDt,
            bass = scaledBass,
            mid = scaledMid,
            treb = scaledTreb,
            bassAtt = scaledBassAtt,
            wakeEnvelope = instruments.wakeEnvelope,
            veilSpinMul = mods.veilSpinMul,
            justWoke = spectrum.justWokeFromQuiet
        )

        // 2. Step 24x18 radial zoom + swirl feedback mesh (compensated for 24/30/60/90 fps)
        val fpsComp = (60.0 / activeFps.coerceIn(15, 144)).coerceIn(0.5, 2.5)
        val outwardFlow = if (warpFieldEnabled) speedFactor * tempoScale * fpsComp * mods.flowDriftMul else 0.0
        core.computeWarpMesh(
            aspectX = aspectX,
            aspectY = aspectY,
            simTime = simTimeSec,
            beatPulseGain = config.beatPulsePct / 100.0,
            extraBeatZoom = mods.beatZoomAdd,
            outwardFlow = outwardFlow,
            swirlMul = if (warpFieldEnabled) mods.swirlCurlMul else 0.0
        )

        // 3. Step portrait-fitted ribbons (during idle, sheds Outer & Core ribbons to leave 1 serene strand)
        val baseRibbonSpeed = (config.ribbonSpeedPct / 100.0) * speedFactor * tempoScale
        val bypassIdleShed = respectDirectorBus && AuroraDirectorBus.soloOrgan != null
        core.computeRibbons(
            wave512 = spectrum.wave512,
            simTime = simTimeSec,
            rawBass = scaledBass,
            rawBassAtt = scaledBassAtt,
            crispnessCap = config.crispnessCap,
            baseSpeedGain = baseRibbonSpeed,
            globalSpanScale = config.ribbonSpanPct / 100.0,
            mods = mods,
            activeCheck = ::organOn,
            activityBlend = activityBlend,
            bypassIdleShedding = bypassIdleShed
        )

        // 4. Resolve final shader uniforms (calm, clean idle attenuation on trails, halo & mirror)
        val idleTrailExtra = (0.035 * (1.0 - activityBlend)).toFloat()
        val baseTrailSub = 0.50f - 0.002f * config.trailsPct + idleTrailExtra
        trailSubtract = (baseTrailSub + mods.trailSubDelta).coerceIn(0.28f, 0.58f)

        val idleHaloScale = (0.45 + 0.55 * activityBlend).toFloat()
        bloomHaloGlow = if (bloomHaloEnabled) {
            ((config.glowPct / 100f) * mods.haloGlowMul * idleHaloScale).coerceIn(0f, 2.5f)
        } else 0f

        val idleMirrorScale = (0.25 + 0.75 * activityBlend).toFloat()
        kaleidoscopeMirror = if (kaleidoscopeEnabled) {
            (((config.mirrorPct / 100f) + mods.mirrorMixDelta) * idleMirrorScale).coerceIn(0f, 1f)
        } else 0f

        rotatingVeilOpacityScale = (config.veilPct / 100f).coerceIn(0f, 2f)
        warmthShift = mods.warmthShift
        sceneBrightness = ((config.brightPct / 100f) * brightFactor.toFloat() * mods.sceneBrightnessMul)
            .coerceIn(0.04f, 1.45f)
    }

    /** Creates an immutable [AuroraTelemetry] snapshot for UI display, trace recording, or AI Snapshot export. */
    fun buildTelemetry(
        nowMs: Long,
        sourceLabel: String,
        config: AuroraConfig,
        frameMs: Float,
        activeFps: Int,
        effectiveQuality: Int,
        usingHalfFloat: Boolean
    ): AuroraTelemetry {
        val instArr = FloatArray(instruments.values.size) { instruments.values[it].toFloat() }
        val b3 = FloatArray(3) { spectrum.band3Db[it].toFloat() }
        val b6 = FloatArray(6) { spectrum.band6Db[it].toFloat() }
        val fpsComp = (60.0 / activeFps.coerceIn(15, 144)).coerceIn(0.5, 2.5)

        val attrs = ArrayList<String>(modulator.modifiers.attributions.size + 2)
        if (core.ribbons[0].snapshot.wasCrispnessCapped) {
            attrs.add("CrispnessGuard(capped@${config.crispnessLimitPct}%)")
        }
        if (instruments.wakeEnvelope < 0.95 && spectrum.isSounding) {
            attrs.add("WakeAntiFlash(${(instruments.wakeEnvelope * 100).toInt()}%)")
        }
        attrs.addAll(modulator.modifiers.attributions)

        return AuroraTelemetry(
            timestampMs = nowMs,
            sourceLabel = sourceLabel,
            isSounding = spectrum.isSounding,
            scenario = instruments.scenario,
            scenarioDurationSec = instruments.scenarioDurationSec.toFloat(),
            wakeEnvelope = instruments.wakeEnvelope.toFloat(),
            band3Db = b3,
            band6Db = b6,
            bassLevel = config.scaleBand(spectrum.bass, config.bassPct).toFloat(),
            midLevel = config.scaleBand(spectrum.mid, config.midPct).toFloat(),
            trebLevel = config.scaleBand(spectrum.treb, config.trebPct).toFloat(),
            bassAtt = config.scaleBand(spectrum.bassAtt, config.bassPct).toFloat(),
            bpm = tempo.bpm.toFloat(),
            rawBpm = tempo.rawBpm.toFloat(),
            tempoConfidence = tempo.confidence.toFloat(),
            tempoScale = tempo.targetSpeedScale.toFloat(),
            instrumentValues = instArr,
            kickHits = instruments.kickHits,
            snareHits = instruments.snareHits,
            hatHits = instruments.hatHits,
            dropHits = instruments.dropHits,
            lastKickReason = instruments.lastKickReason,
            lastSnareReason = instruments.lastSnareReason,
            lastHatReason = instruments.lastHatReason,
            outerRibbon = core.ribbons[0].snapshot,
            middleRibbon = core.ribbons[1].snapshot,
            coreRibbon = core.ribbons[2].snapshot,
            warpField = WarpFieldSnapshot(
                enabled = warpFieldEnabled,
                beatZoomQ3 = (core.beatZoomQ3 + modulator.modifiers.beatZoomAdd).toFloat(),
                rawVolumeRatio = core.rawVolumeRatio.toFloat(),
                wakeEnvelope = instruments.wakeEnvelope.toFloat(),
                outwardFlow = (tempo.targetSpeedScale * fpsComp * modulator.modifiers.flowDriftMul).toFloat(),
                swirlStrength = modulator.modifiers.swirlCurlMul.toFloat(),
                trailSubtract = trailSubtract
            ),
            rotatingVeilEnabled = rotatingVeilEnabled,
            rotatingVeilAngleRad = core.rotatingVeilAngleRad.toFloat(),
            rotatingVeilOpacityScale = rotatingVeilOpacityScale,
            centerAnchorEnabled = centerAnchorEnabled,
            bloomHaloEnabled = bloomHaloEnabled,
            bloomHaloGlow = bloomHaloGlow,
            kaleidoscopeEnabled = kaleidoscopeEnabled,
            kaleidoscopeMirror = kaleidoscopeMirror,
            warmthShift = warmthShift,
            sceneBrightness = sceneBrightness,
            frameMs = frameMs,
            activeFps = activeFps,
            renderScalePct = (AuroraConfigStore.scaleForQuality(effectiveQuality) * 100).toInt(),
            usingHalfFloat = usingHalfFloat,
            attributions = attrs
        )
    }
}
