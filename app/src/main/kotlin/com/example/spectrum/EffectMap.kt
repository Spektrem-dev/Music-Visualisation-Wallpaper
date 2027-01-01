package com.example.spectrum

/**
 * Defines the 9 instrument/song-shape sources, the 19 Phase B Aurora effects, the 4 discrete strength steps,
 * and the serialization format ("kick=jump:2;bass=zoom:2"). Pure Kotlin, no Android dependencies.
 *
 * Rules enforced on parse (and later by the Phase C UI):
 *  - Unknown names, malformed tokens, NONE effects, and OFF strengths are ignored.
 *  - A source may appear only once (first wins).
 *  - Hit-only effects only accept hit sources (Kick, Snare, Hats, Drop).
 *  - Each effect may be owned by at most one source (the "(taken)" rule; first wins).
 */
object EffectMap {

    /** Default mapping: nothing assigned (Aurora behaves and costs exactly as in v2.6). */
    const val DEFAULT_STRING = ""

    /**
     * Proposed Phase B trial mapping (held inactive until real-song CSVs confirm detector behaviour).
     * Snare=flash:1 and Warp are intentionally deferred to separate follow-up checks.
     */
    const val TRIAL_STRING = "kick=jump:2;bass=zoom:2"

    enum class Source(val key: String, val label: String, val isHit: Boolean) {
        KICK("kick", "Kick", true),
        SNARE("snare", "Snare", true),
        HATS("hats", "Hats and cymbals", true),
        BASS("bass", "Bass", false),
        MIDS("mids", "Mids", false),
        HIGHS("highs", "Highs", false),
        ENERGY("energy", "Energy", false),
        BUILD_UP("build_up", "Build-up", false),
        DROP("drop", "Drop", true);

        companion object {
            fun fromKey(key: String): Source? = entries.firstOrNull { it.key == key }
        }
    }

    enum class Effect(val key: String, val label: String, val hitOnly: Boolean, val isPhaseD: Boolean = false) {
        NONE("none", "None", false),
        SPEED("speed", "Speed", false),
        JUMP("jump", "Jump", true),
        ZOOM("zoom", "Zoom", false),
        SHAKE("shake", "Shake", true),
        TILT("tilt", "Tilt", true),
        LEFT_RIGHT("left_right", "Left / right", true),
        SWAY("sway", "Sway", false),
        DRIFT("drift", "Drift", false),
        WIDE_ANGLE("wide_angle", "Wide angle", false),
        BRIGHTNESS("brightness", "Brightness", false),
        GLOW("glow", "Glow", false),
        FLASH("flash", "Flash", true),
        CONTRAST("contrast", "Contrast", false),
        COLOR_STRENGTH("color_strength", "Colour strength", false),
        COLOR_SHIFT("color_shift", "Colour shift", false),
        WARM_COOL("warm_cool", "Warm / cool", false),
        SIZE("size", "Size", false),
        AMOUNT("amount", "Amount", false),
        WARP("warp", "Warp", false),
        RING("ring", "Shockwave ring", true, isPhaseD = true),
        SPARKLE("sparkle", "Sparkle", false, isPhaseD = true),
        SCATTER("scatter", "Scatter", true, isPhaseD = true),
        FOG("fog", "Fog", false, isPhaseD = true),
        RAYS("rays", "Light rays", false, isPhaseD = true);

        companion object {
            fun fromKey(key: String): Effect? = entries.firstOrNull { it.key == key }
        }
    }

    enum class Strength(val code: Int, val label: String, val gain: Double) {
        OFF(0, "Off", 0.0),
        SUBTLE(1, "Subtle", 0.35),
        MEDIUM(2, "Medium", 0.7),
        STRONG(3, "Strong", 1.2);

        companion object {
            fun fromCode(code: Int): Strength? = entries.firstOrNull { it.code == code }
        }
    }

    data class StarterSet(val key: String, val label: String, val info: String, val mapping: String)

    /**
     * Built-in starter mappings for Phase C3 (and Phase B4's trial mapping).
     * None of them enables Warp automatically, because Warp lives inside the feedback loop.
     */
    val STARTER_SETS: List<StarterSet> = listOf(
        StarterSet(
            key = "trial",
            label = "Trial",
            info = "Phase B trial set: Kick drives Jump, Bass drives Zoom.",
            mapping = TRIAL_STRING
        ),
        StarterSet(
            key = "gentle",
            label = "Gentle",
            info = "Smooth reactions with no flashes or shakes: Bass glow, Energy speed, Build-up brightness, Mids colour shift.",
            mapping = "bass=glow:1;energy=speed:1;build_up=brightness:1;mids=color_shift:1"
        ),
        StarterSet(
            key = "punchy",
            label = "Punchy",
            info = "Livelier beat hits: Kick jump, Snare flash (subtle), Hats tilt, Bass zoom, Energy glow, Drop brightness.",
            mapping = "kick=jump:2;snare=flash:1;hats=tilt:1;bass=zoom:2;energy=glow:1;drop=brightness:2"
        )
    )

    /** Effects that may be assigned to [source] (excludes [Effect.NONE], filters out hit-only effects for level sources). */
    fun effectsFor(source: Source): List<Effect> =
        Effect.entries.filter { it != Effect.NONE && (!it.hitOnly || source.isHit) }

    data class Entry(val source: Source, val effect: Effect, val strength: Strength)

    data class Mapping(val entries: List<Entry>) {
        val isEmpty: Boolean get() = entries.isEmpty()
        val isNotEmpty: Boolean get() = entries.isNotEmpty()
        val hasPhaseD: Boolean get() = entries.any { it.effect.isPhaseD }

        fun forSource(source: Source): Entry? = entries.firstOrNull { it.source == source }
        fun ownerOf(effect: Effect): Source? = entries.firstOrNull { it.effect == effect }?.source

        /**
         * Returns a new [Mapping] with [source] updated to ([effect], [strength]), preserving [Source] order.
         * Enforces the same rules as [parse]: NONE/OFF removes the source, hit-only effects require hit sources,
         * and effects already owned by another source cannot be stolen.
         */
        fun withChange(source: Source, effect: Effect, strength: Strength): Mapping {
            if (effect == Effect.NONE || strength == Strength.OFF) {
                val filtered = entries.filterNot { it.source == source }
                return if (filtered.isEmpty()) EMPTY else Mapping(filtered)
            }
            if (effect.hitOnly && !source.isHit) return this
            val owner = ownerOf(effect)
            if (owner != null && owner != source) return this
            val updated = entries.filterNot { it.source == source } + Entry(source, effect, strength)
            return Mapping(updated.sortedBy { it.source.ordinal })
        }

        fun encode(): String = entries.joinToString(";") {
            "${it.source.key}=${it.effect.key}:${it.strength.code}"
        }

        companion object {
            val EMPTY = Mapping(emptyList())
        }
    }

    /** Parses a mapping string, enforcing valid keys, hit-only compatibility, and one-effect-per-source. */
    fun parse(raw: String?): Mapping {
        if (raw.isNullOrBlank()) return Mapping.EMPTY
        val result = ArrayList<Entry>()
        val usedSources = HashSet<Source>()
        val takenEffects = HashSet<Effect>()
        for (part in raw.split(';')) {
            val token = part.trim()
            if (token.isEmpty()) continue
            val eq = token.indexOf('=')
            val colon = token.indexOf(':')
            if (eq <= 0 || colon <= eq + 1 || colon >= token.length - 1) continue
            val src = Source.fromKey(token.substring(0, eq).trim()) ?: continue
            val fx = Effect.fromKey(token.substring(eq + 1, colon).trim()) ?: continue
            val code = token.substring(colon + 1).trim().toIntOrNull() ?: continue
            val strength = Strength.fromCode(code) ?: continue
            if (fx == Effect.NONE || strength == Strength.OFF) continue
            if (fx.hitOnly && !src.isHit) continue
            if (!usedSources.add(src)) continue
            if (!takenEffects.add(fx)) continue
            result.add(Entry(src, fx, strength))
        }
        return if (result.isEmpty()) Mapping.EMPTY else Mapping(result)
    }

    /** Writes the 9 [InstrumentEngine] outputs into [out] indexed by [Source.ordinal]. */
    fun readSources(inst: InstrumentEngine, out: DoubleArray) {
        out[Source.KICK.ordinal] = inst.kick
        out[Source.SNARE.ordinal] = inst.snare
        out[Source.HATS.ordinal] = inst.hats
        out[Source.BASS.ordinal] = inst.bass
        out[Source.MIDS.ordinal] = inst.mids
        out[Source.HIGHS.ordinal] = inst.highs
        out[Source.ENERGY.ordinal] = inst.energy
        out[Source.BUILD_UP.ordinal] = inst.buildUp
        out[Source.DROP.ordinal] = inst.drop
    }
}
