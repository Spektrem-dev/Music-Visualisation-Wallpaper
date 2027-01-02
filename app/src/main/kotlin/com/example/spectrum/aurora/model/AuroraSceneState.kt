package com.example.spectrum.aurora.model

/**
 * Per-ribbon computed parameters for one rendered frame.
 */
data class RibbonOrganSnapshot(
    val organ: AuroraOrganId,
    val enabled: Boolean = true,
    val speed: Float = 0.8f,
    val wasCrispnessCapped: Boolean = false,
    val wobbleScale: Float = 1f,
    val spanScale: Float = 1f,
    val brightness: Float = 1f,
    val hueOffsetRad: Float = 0f,
    val leadR: Float = 0.8f,
    val leadG: Float = 0.6f,
    val leadB: Float = 0.9f
)

/**
 * WarpField & feedback trail parameters for one rendered frame.
 */
data class WarpFieldSnapshot(
    val enabled: Boolean = true,
    val beatZoomQ3: Float = 1f,
    val rawVolumeRatio: Float = 1f,
    val wakeEnvelope: Float = 1f,
    val outwardFlow: Float = 1f,
    val swirlStrength: Float = 1f,
    val trailSubtract: Float = 0.4f
)

/**
 * Complete immutable telemetry snapshot of Aurora at a moment in time.
 * Published from the active AuroraEngine (live preview or live wallpaper) to UI and Scenario Snapshot export.
 */
data class AuroraTelemetry(
    val timestampMs: Long = 0L,
    val sourceLabel: String = "8-bit Visualizer",
    val isSounding: Boolean = false,
    val scenario: ScenarioTag = ScenarioTag.SILENCE_IDLE,
    val scenarioDurationSec: Float = 0f,
    val wakeEnvelope: Float = 1f,

    // Audio bands
    val band3Db: FloatArray = floatArrayOf(-90f, -90f, -90f),
    val band6Db: FloatArray = floatArrayOf(-90f, -90f, -90f, -90f, -90f, -90f),
    val bassLevel: Float = 1f,
    val midLevel: Float = 1f,
    val trebLevel: Float = 1f,
    val bassAtt: Float = 1f,

    // Tempo
    val bpm: Float = 0f,
    val rawBpm: Float = 0f,
    val tempoConfidence: Float = 0f,
    val tempoScale: Float = 1f,

    // 9 Instruments (indexed by AuroraInstrumentId.ordinal)
    val instrumentValues: FloatArray = FloatArray(AuroraInstrumentId.entries.size),
    val kickHits: Int = 0,
    val snareHits: Int = 0,
    val hatHits: Int = 0,
    val dropHits: Int = 0,
    val lastKickReason: String = "waiting",
    val lastSnareReason: String = "waiting",
    val lastHatReason: String = "waiting",

    // 8 Visual Organs
    val outerRibbon: RibbonOrganSnapshot = RibbonOrganSnapshot(AuroraOrganId.OUTER_RIBBON),
    val middleRibbon: RibbonOrganSnapshot = RibbonOrganSnapshot(AuroraOrganId.MIDDLE_RIBBON),
    val coreRibbon: RibbonOrganSnapshot = RibbonOrganSnapshot(AuroraOrganId.CORE_RIBBON),
    val warpField: WarpFieldSnapshot = WarpFieldSnapshot(),
    val rotatingVeilEnabled: Boolean = true,
    val rotatingVeilAngleRad: Float = 0f,
    val rotatingVeilOpacityScale: Float = 1f,
    val centerAnchorEnabled: Boolean = true,
    val bloomHaloEnabled: Boolean = true,
    val bloomHaloGlow: Float = 1f,
    val kaleidoscopeEnabled: Boolean = true,
    val kaleidoscopeMirror: Float = 1f,
    val warmthShift: Float = 0f,
    val sceneBrightness: Float = 1f,

    // Performance & attribution
    val frameMs: Float = 16.6f,
    val activeFps: Int = 60,
    val renderScalePct: Int = 75,
    val usingHalfFloat: Boolean = false,
    val attributions: List<String> = emptyList()
) {
    fun instrument(id: AuroraInstrumentId): Float =
        instrumentValues.getOrElse(id.ordinal) { 0f }
}

/**
 * Process-local hub holding the latest [AuroraTelemetry] emitted by whichever Aurora engine is visible
 * (in-app Live Stage when Aurora Studio is open, or home-screen AuroraRenderThread).
 *
 * Tracks active UI observers so the home-screen wallpaper skips telemetry object allocations when
 * nobody is inspecting Studio/Director.
 */
object AuroraTelemetryHub {
    private val observerCount = java.util.concurrent.atomic.AtomicInteger(0)

    @Volatile var latest: AuroraTelemetry = AuroraTelemetry()
        private set

    val hasObservers: Boolean get() = observerCount.get() > 0

    fun acquireObserver() {
        observerCount.incrementAndGet()
    }

    fun releaseObserver() {
        observerCount.updateAndGet { cur -> if (cur > 0) cur - 1 else 0 }
    }

    fun publish(snapshot: AuroraTelemetry) {
        latest = snapshot
    }
}
