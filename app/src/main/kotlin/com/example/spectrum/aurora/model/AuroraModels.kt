package com.example.spectrum.aurora.model

import java.util.concurrent.atomic.AtomicIntegerArray

const val AURORA_FFT_SIZE = 1024
const val AURORA_WAVE_SAMPLES = 512

/**
 * The 8 visual organs of "$$$ Royal - Mashup (197)" (Aurora).
 * Every organ has a single canonical name shared across UI controls, simulation, GL renderer, and AI snapshots.
 */
enum class AuroraOrganId(
    val key: String,
    val label: String,
    val role: String
) {
    OUTER_RIBBON("outer_ribbon", "Outer Ribbon", "Largest 80% sweeping aurora filament"),
    MIDDLE_RIBBON("middle_ribbon", "Middle Ribbon", "Mid-field 48% weaving aurora ribbon"),
    CORE_RIBBON("core_ribbon", "Core Ribbon", "Bright 20% central core filament"),
    WARP_FIELD("warp_field", "Warp & Trail Field", "Radial zoom mesh & reaction-diffusion trail decay"),
    ROTATING_VEIL("rotating_veil", "Rotating Dark Veil", "Bass-driven rotating shadow veil preventing wash-out"),
    CENTER_ANCHOR("center_anchor", "Center Anchor", "Subtle dark center diamond preventing white burn-in"),
    BLOOM_HALO("bloom_halo", "Bloom Halo", "3-stage Gaussian aurora glow behind crisp ribbons"),
    KALEIDOSCOPE("kaleidoscope", "Kaleidoscope", "180° point-symmetry reflection & final color stage");

    val bit: Int get() = 1 shl ordinal

    companion object {
        const val ALL_BITS: Int = 0xFF
        fun fromKey(key: String): AuroraOrganId? = entries.firstOrNull { it.key == key }
    }
}

/**
 * The 9 musical detectors: 4 transient hit triggers and 5 continuous song-relative curves.
 */
enum class AuroraInstrumentId(
    val key: String,
    val label: String,
    val isHit: Boolean,
    val summary: String
) {
    KICK("kick", "Kick", true, "Sub-bass 40–130 Hz drum punch"),
    SNARE("snare", "Snare", true, "Broadband 1.2–16 kHz snare & clap snap"),
    HI_HAT("hi_hat", "Hi-Hat", true, "Crisp 8–16 kHz cymbal & hi-hat tick"),
    DROP("drop", "Drop", true, "Climax impact after build-up or silence"),
    BASS("bass", "Bass", false, "Song-relative low-end weight"),
    MIDS("mids", "Mids", false, "Song-relative vocals & harmonic body"),
    HIGHS("highs", "Highs", false, "Song-relative treble air & shimmer"),
    ENERGY("energy", "Energy", false, "Overall song-relative spectral fullness"),
    BUILD_UP("build_up", "Build-Up", false, "Sustained rising crescendo ramp");

    companion object {
        fun fromKey(key: String): AuroraInstrumentId? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Native Aurora organ modulation targets.
 * Instead of bolted-on post-processing stickers, instruments drive Aurora's actual organs directly.
 */
enum class AuroraTargetId(
    val key: String,
    val label: String,
    val organ: AuroraOrganId?,
    val hitOnly: Boolean,
    val description: String
) {
    NONE("none", "None", null, false, "No modulation"),

    // Ribbons
    ALL_RIBBON_SPEED(
        "all_ribbon_speed",
        "All Ribbons · Flow Speed",
        AuroraOrganId.OUTER_RIBBON,
        false,
        "Accelerates path motion across all three aurora ribbons"
    ),
    OUTER_RIBBON_SPAN(
        "outer_span",
        "Outer Ribbon · Span",
        AuroraOrganId.OUTER_RIBBON,
        false,
        "Expands the outer aurora filament toward the screen edges"
    ),
    OUTER_RIBBON_WOBBLE(
        "outer_wobble",
        "Outer Ribbon · Ripple",
        AuroraOrganId.OUTER_RIBBON,
        false,
        "Amplifies live waveform ripple along the outer filament"
    ),
    MIDDLE_RIBBON_SPAN(
        "middle_span",
        "Middle Ribbon · Span",
        AuroraOrganId.MIDDLE_RIBBON,
        false,
        "Breathing expansion on the mid-field aurora ribbon"
    ),
    MIDDLE_RIBBON_COLOR(
        "middle_color",
        "Middle Ribbon · Hue Phase",
        AuroraOrganId.MIDDLE_RIBBON,
        false,
        "Shifts colour cycling phase of the mid-field ribbon"
    ),
    CORE_RIBBON_BURST(
        "core_burst",
        "Core Ribbon · Pulse Burst",
        AuroraOrganId.CORE_RIBBON,
        true,
        "Expands and brightens the inner core filament on hits"
    ),
    CORE_RIBBON_SHIMMER(
        "core_shimmer",
        "Core Ribbon · Shimmer",
        AuroraOrganId.CORE_RIBBON,
        false,
        "Adds fine waveform ripple & crispness to the central core"
    ),

    // Warp & Trail Field
    BEAT_ZOOM(
        "beat_zoom",
        "Warp Field · Beat Zoom",
        AuroraOrganId.WARP_FIELD,
        true,
        "Radial outward zoom pulse through the feedback mesh"
    ),
    FLOW_DRIFT(
        "flow_drift",
        "Warp Field · Outward Flow",
        AuroraOrganId.WARP_FIELD,
        false,
        "Scales continuous outward expansion speed of trails"
    ),
    SWIRL_CURL(
        "swirl_curl",
        "Warp Field · Organic Swirl",
        AuroraOrganId.WARP_FIELD,
        false,
        "Deepens the 4-wave organic curl inside the feedback field"
    ),
    TRAIL_PERSISTENCE(
        "trail_persistence",
        "Warp Field · Trail Length",
        AuroraOrganId.WARP_FIELD,
        false,
        "Lengthens glowing afterimage trails during musical swells"
    ),

    // Veil, Bloom & Kaleidoscope
    VEIL_SPIN(
        "veil_spin",
        "Rotating Veil · Spin & Depth",
        AuroraOrganId.ROTATING_VEIL,
        false,
        "Accelerates rotating dark veil for deeper shadow contrast"
    ),
    HALO_GLOW(
        "halo_glow",
        "Bloom Halo · Glow Intensity",
        AuroraOrganId.BLOOM_HALO,
        false,
        "Boosts the 3-stage soft Gaussian aurora halo"
    ),
    MIRROR_SYMMETRY(
        "mirror_symmetry",
        "Kaleidoscope · Symmetry",
        AuroraOrganId.KALEIDOSCOPE,
        false,
        "Modulates 180° reflection balance"
    ),
    COLOR_WARMTH(
        "color_warmth",
        "Kaleidoscope · Warm / Cool",
        AuroraOrganId.KALEIDOSCOPE,
        false,
        "Shifts palette warmth smoothly with musical tone"
    ),
    SCENE_BRIGHTNESS(
        "scene_brightness",
        "Kaleidoscope · Luminance Lift",
        AuroraOrganId.KALEIDOSCOPE,
        false,
        "Smoothly lifts aurora luminance without harsh white flashes"
    );

    companion object {
        fun fromKey(key: String): AuroraTargetId? = entries.firstOrNull { it.key == key }

        fun availableFor(instrument: AuroraInstrumentId): List<AuroraTargetId> =
            entries.filter { it != NONE && (!it.hitOnly || instrument.isHit) }
    }
}

enum class ModulationStrength(val code: Int, val label: String, val gain: Double) {
    OFF(0, "Off", 0.0),
    SUBTLE(1, "Subtle", 0.45),
    MEDIUM(2, "Med", 0.85),
    STRONG(3, "Strong", 1.30);

    companion object {
        fun fromCode(code: Int): ModulationStrength? = entries.firstOrNull { it.code == code }
    }
}

/**
 * Automatic classification of the current musical context.
 * Shared across the engine, anti-flash guards, live UI badge, and AI Scenario Snapshots.
 */
enum class ScenarioTag(val key: String, val label: String, val description: String) {
    SILENCE_IDLE("silence_idle", "Silence · Idle Drift", "No music playing; calm dimmed aurora drift"),
    WAKE_FROM_SILENCE("wake_from_silence", "Wake from Silence", "Smooth 0.6s anti-flash ramp entering from quiet"),
    QUIET_PASSAGE("quiet_passage", "Quiet Passage", "Soft or sparse musical passage"),
    STEADY_GROOVE("steady_groove", "Steady Groove", "Active groove with balanced dynamics"),
    BUILD_UP_RAMP("build_up_ramp", "Build-Up Ramp", "Sustained rising energy or crescendo"),
    CLIMAX_DROP("climax_drop", "Climax / Drop", "High-impact drop after build-up or silence"),
    LOUD_SUSTAIN("loud_sustain", "Loud Sustain", "Dense loud passage; ribbon crispness guard active")
}

/**
 * Built-in synthetic musical scenarios for Scenario Director testing without needing external playback.
 */
enum class SyntheticScenario(val key: String, val label: String, val summary: String) {
    LIVE_AUDIO("live", "Live Audio", "Real audio playing on the phone"),
    WAKE_BURST("wake_burst", "Wake Burst", "1.2s silence → sudden beat hit (verifies zero post-silence flash)"),
    QUIET_TICK("quiet_tick", "Quiet Tick", "Soft ambient pad + 48 BPM crisp tick (verifies zero false triggers)"),
    SLOW_BUILD("slow_build", "Slow Build", "Layered rising harmonic crescendo (verifies Build-Up ramp)"),
    HARD_DROP("hard_drop", "Hard Drop", "126 BPM kick + snare + bass drop (verifies drum separation)"),
    LOUD_WALL("loud_wall", "Loud Sustain", "Dense loud bass + full mix (verifies anti-smear ribbon crispness)")
}

/**
 * Immutable routing table mapping instruments to native Aurora organ targets.
 * Encoded cleanly as "kick=beat_zoom:2;bass=outer_span:2".
 */
data class AuroraPatch(val routes: List<Route>) {
    data class Route(
        val instrument: AuroraInstrumentId,
        val target: AuroraTargetId,
        val strength: ModulationStrength
    )

    val isEmpty: Boolean get() = routes.isEmpty()
    val isNotEmpty: Boolean get() = routes.isNotEmpty()

    fun routeFor(instrument: AuroraInstrumentId): Route? =
        routes.firstOrNull { it.instrument == instrument }

    fun ownerOf(target: AuroraTargetId): AuroraInstrumentId? =
        routes.firstOrNull { it.target == target }?.instrument

    fun withRoute(
        instrument: AuroraInstrumentId,
        target: AuroraTargetId,
        strength: ModulationStrength
    ): AuroraPatch {
        if (target == AuroraTargetId.NONE || strength == ModulationStrength.OFF) {
            val next = routes.filterNot { it.instrument == instrument }
            return if (next.isEmpty()) EMPTY else AuroraPatch(next)
        }
        if (target.hitOnly && !instrument.isHit) return this
        val existingOwner = ownerOf(target)
        if (existingOwner != null && existingOwner != instrument) return this
        val updated = (routes.filterNot { it.instrument == instrument } + Route(instrument, target, strength))
            .sortedBy { it.instrument.ordinal }
        return AuroraPatch(updated)
    }

    fun encode(): String = routes.joinToString(";") {
        "${it.instrument.key}=${it.target.key}:${it.strength.code}"
    }

    data class Starter(val key: String, val label: String, val summary: String, val encoded: String)

    companion object {
        val EMPTY = AuroraPatch(emptyList())

        val STARTERS: List<Starter> = listOf(
            Starter(
                key = "pure_197",
                label = "Pure 197",
                summary = "Original $$$ Royal - Mashup (197) response with zero extra organ routing.",
                encoded = ""
            ),
            Starter(
                key = "native_groove",
                label = "Native Groove",
                summary = "Kick pulses Beat Zoom, Hi-Hat shimmers Core Ribbon, Bass breathes Outer Span, Mids shift Middle Hue, Energy lifts Halo Glow.",
                encoded = "kick=beat_zoom:2;hi_hat=core_shimmer:1;bass=outer_span:2;mids=middle_color:1;energy=halo_glow:1"
            ),
            Starter(
                key = "cinematic_build",
                label = "Cinematic Build",
                summary = "Built for crescendos & drops: Build-Up lengthens Trails, Drop bursts Core Ribbon, Bass drives Flow, Energy swells Halo.",
                encoded = "drop=core_burst:3;bass=flow_drift:2;mids=middle_span:1;energy=halo_glow:2;build_up=trail_persistence:2"
            ),
            Starter(
                key = "crisp_drums",
                label = "Crisp Drums",
                summary = "Tight percussive definition: Kick bursts Core Ribbon, Snare pulses Beat Zoom, Hi-Hat ripples Outer Ribbon.",
                encoded = "kick=core_burst:2;snare=beat_zoom:2;hi_hat=outer_wobble:1;bass=all_ribbon_speed:1"
            )
        )

        fun parse(raw: String?): AuroraPatch {
            if (raw.isNullOrBlank()) return EMPTY
            val list = ArrayList<Route>()
            val usedInstruments = HashSet<AuroraInstrumentId>()
            val usedTargets = HashSet<AuroraTargetId>()
            for (token in raw.split(';')) {
                val part = token.trim()
                if (part.isEmpty()) continue
                val eq = part.indexOf('=')
                val colon = part.indexOf(':')
                if (eq <= 0 || colon <= eq + 1 || colon >= part.length - 1) continue
                val inst = AuroraInstrumentId.fromKey(part.substring(0, eq).trim()) ?: continue
                val target = AuroraTargetId.fromKey(part.substring(eq + 1, colon).trim()) ?: continue
                val code = part.substring(colon + 1).trim().toIntOrNull() ?: continue
                val strength = ModulationStrength.fromCode(code) ?: continue
                if (target == AuroraTargetId.NONE || strength == ModulationStrength.OFF) continue
                if (target.hitOnly && !inst.isHit) continue
                if (!usedInstruments.add(inst)) continue
                if (!usedTargets.add(target)) continue
                list.add(Route(inst, target, strength))
            }
            return if (list.isEmpty()) EMPTY else AuroraPatch(list.sortedBy { it.instrument.ordinal })
        }
    }
}

/**
 * Live interactive overrides controlled from Aurora Studio / Scenario Director.
 * Shared atomically so toggling/soloing an organ or firing an instrument works instantaneously.
 */
object AuroraDirectorBus {
    @Volatile var enabledOrgansMask: Int = AuroraOrganId.ALL_BITS
    @Volatile var soloOrgan: AuroraOrganId? = null
    @Volatile var syntheticScenario: SyntheticScenario = SyntheticScenario.LIVE_AUDIO
    @Volatile var applyToWallpaper: Boolean = false

    private val manualTriggers = AtomicIntegerArray(AuroraInstrumentId.entries.size)

    fun isOrganActive(organ: AuroraOrganId): Boolean {
        val solo = soloOrgan
        if (solo != null) {
            // When soloing a visual organ, keep WarpField + Kaleidoscope active appropriately only if needed,
            // or isolate strictly when soloing individual ribbons/halo/veil.
            return when (solo) {
                AuroraOrganId.OUTER_RIBBON,
                AuroraOrganId.MIDDLE_RIBBON,
                AuroraOrganId.CORE_RIBBON -> organ == solo || organ == AuroraOrganId.WARP_FIELD
                AuroraOrganId.BLOOM_HALO -> organ == AuroraOrganId.BLOOM_HALO ||
                    organ == AuroraOrganId.WARP_FIELD ||
                    organ == AuroraOrganId.OUTER_RIBBON ||
                    organ == AuroraOrganId.MIDDLE_RIBBON ||
                    organ == AuroraOrganId.CORE_RIBBON
                else -> (enabledOrgansMask and organ.bit) != 0
            }
        }
        return (enabledOrgansMask and organ.bit) != 0
    }

    fun isOrganEnabledRaw(organ: AuroraOrganId): Boolean =
        (enabledOrgansMask and organ.bit) != 0

    fun setOrganEnabled(organ: AuroraOrganId, enabled: Boolean) {
        enabledOrgansMask = if (enabled) {
            enabledOrgansMask or organ.bit
        } else {
            enabledOrgansMask and organ.bit.inv()
        }
    }

    fun toggleSolo(organ: AuroraOrganId?) {
        soloOrgan = if (soloOrgan == organ) null else organ
    }

    fun fireManualTrigger(instrument: AuroraInstrumentId) {
        manualTriggers.incrementAndGet(instrument.ordinal)
    }

    /** Consumes pending manual trigger hits for [instrument] (`true` if fired since last drain). */
    fun consumeManualTrigger(instrument: AuroraInstrumentId): Boolean {
        val idx = instrument.ordinal
        while (true) {
            val cur = manualTriggers.get(idx)
            if (cur <= 0) return false
            if (manualTriggers.compareAndSet(idx, cur, 0)) return true
        }
    }

    fun resetAll() {
        enabledOrgansMask = AuroraOrganId.ALL_BITS
        soloOrgan = null
        syntheticScenario = SyntheticScenario.LIVE_AUDIO
        for (i in 0 until AuroraInstrumentId.entries.size) manualTriggers.set(i, 0)
    }
}
