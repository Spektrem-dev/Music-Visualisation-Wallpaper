package com.example.spectrum

import android.content.Context
import kotlin.math.max

/** Settings of the Aurora look (internally still called "Royal"), shared by the service, render thread and screens. */
object RoyalSettings {
    const val FILE = "royal_settings"

    /**
     * Everything is a percentage unless noted; 100 = exactly like the original preset.
     *
     * Music reaction: [bassPct] [midPct] [trebPct] scale how far each band moves away from its average
     * (0 = ignore that band, 200 = twice as strong), [punchPct] the zoom pulse on loudness jumps,
     * [waveSpeedPct] the speed of the three wandering lines, [loudPct] the limit for the line speed in loud
     * music (105..295 = limit in %, 300 = off = the original behaviour, where loud music smears the lines).
     * Look: [motionPct] overall speed, [trailsPct] 0..90 trail length (50 = original), [glowPct] the blurred
     * halo, [mirrorPct] the point mirror (kaleidoscope), [brightPct] final brightness.
     * No music: [idleSpeedPct] and [idleBrightPct] are the speed and brightness while nothing plays.
     * [fps] is 30, 60 (default), or 90 (opt-in, active only while music plays and Battery saver is off);
     * [quality] 0 = 35 % (very poor), 1 = 50 %, 2 = 75 % of the screen resolution; [autoQuality] steps quality
     * down temporarily when frames run long on a hot or busy phone, and recovers once smooth.
     * [syncMs] holds the picture back by this many milliseconds (0..400) so it lands with the sound you hear
     * (wireless earbuds delay the sound). Not part of a look, a preset or Reset.
     */
    data class Settings(
        val fps: Int = 60,
        val quality: Int = 2,
        val autoQuality: Boolean = true,
        val bassPct: Int = 100,
        val midPct: Int = 100,
        val trebPct: Int = 100,
        val punchPct: Int = 100,
        val waveSpeedPct: Int = 100,
        val loudPct: Int = 130,
        val motionPct: Int = 100,
        val trailsPct: Int = 50,
        val glowPct: Int = 100,
        val mirrorPct: Int = 100,
        val brightPct: Int = 100,
        val idleSpeedPct: Int = 25,
        val idleBrightPct: Int = 65,
        val syncMs: Int = 0,
        val effectMap: String = EffectMap.DEFAULT_STRING
    ) {
        /** The 13 values that make up a "look" (everything except frame rate, picture quality, sync delay, and effects). */
        fun look() = listOf(
            bassPct, midPct, trebPct, punchPct, waveSpeedPct, loudPct, motionPct,
            trailsPct, glowPct, mirrorPct, brightPct, idleSpeedPct, idleBrightPct
        )

        /** Same look values as [other], keeping this one's frame rate, quality, auto-quality, sync delay, and instrument effects. */
        fun withLookOf(other: Settings) = other.copy(
            fps = fps, quality = quality, autoQuality = autoQuality, syncMs = syncMs, effectMap = effectMap
        )
    }

    /** Clamps any saved frame-rate value to the supported set (30, 60, 90). */
    fun normalizeFps(v: Int): Int = when (v) { 30 -> 30; 90 -> 90; else -> 60 }

    /** Fraction of the screen resolution the wallpaper surface is rendered at (the system scales it up). */
    fun scaleFor(quality: Int): Float = when (quality) { 0 -> 0.35f; 1 -> 0.5f; else -> 0.75f }

    /** Cap for the line speed in loud music as the preset wants it (0 = off). */
    fun loudCapFor(s: Settings): Double = if (s.loudPct >= 300) 0.0 else s.loudPct / 100.0

    /** How far a band is allowed to move from its average: 1.0 + pct x (value - 1), never below 0. */
    fun react(v: Double, pct: Int): Double = max(0.0, 1.0 + (pct / 100.0) * (v - 1.0))

    fun read(context: Context): Settings {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!p.getBoolean("v2", false)) {
            // one-time: the default quality changed from 50 % to 75 %, so an old saved quality is dropped
            p.edit().remove("quality").putBoolean("v2", true).apply()
        }
        val d = Settings()
        return Settings(
            fps = normalizeFps(p.getInt("fps", d.fps)),
            quality = p.getInt("quality", d.quality).coerceIn(0, 2),
            autoQuality = p.getBoolean("auto_quality", d.autoQuality),
            bassPct = p.getInt("bass", d.bassPct).coerceIn(0, 300),
            midPct = p.getInt("mid", d.midPct).coerceIn(0, 300),
            trebPct = p.getInt("treb", d.trebPct).coerceIn(0, 300),
            punchPct = p.getInt("punch", d.punchPct).coerceIn(0, 300),
            waveSpeedPct = p.getInt("wave_speed", d.waveSpeedPct).coerceIn(0, 300),
            loudPct = p.getInt("loud", d.loudPct).coerceIn(105, 300),
            motionPct = p.getInt("motion", d.motionPct).coerceIn(10, 300),
            trailsPct = p.getInt("trails", d.trailsPct).coerceIn(0, 90),
            glowPct = p.getInt("glow", d.glowPct).coerceIn(0, 300),
            mirrorPct = p.getInt("mirror", d.mirrorPct).coerceIn(0, 100),
            brightPct = p.getInt("bright", d.brightPct).coerceIn(20, 200),
            idleSpeedPct = p.getInt("idle_speed", d.idleSpeedPct).coerceIn(0, 100),
            idleBrightPct = p.getInt("idle_bright", d.idleBrightPct).coerceIn(5, 100),
            syncMs = p.getInt("sync", d.syncMs).coerceIn(0, 400),
            effectMap = p.getString("effects", d.effectMap) ?: d.effectMap
        )
    }

    fun write(context: Context, s: Settings) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt("fps", normalizeFps(s.fps)).putInt("quality", s.quality)
            .putBoolean("auto_quality", s.autoQuality)
            .putInt("bass", s.bassPct).putInt("mid", s.midPct).putInt("treb", s.trebPct)
            .putInt("punch", s.punchPct).putInt("wave_speed", s.waveSpeedPct).putInt("loud", s.loudPct)
            .putInt("motion", s.motionPct).putInt("trails", s.trailsPct)
            .putInt("glow", s.glowPct).putInt("mirror", s.mirrorPct).putInt("bright", s.brightPct)
            .putInt("idle_speed", s.idleSpeedPct).putInt("idle_bright", s.idleBrightPct)
            .putInt("sync", s.syncMs)
            .putString("effects", s.effectMap)
            .apply()
    }

    /** Back to the defaults; sync delay and instrument effect mappings are kept. */
    fun reset(context: Context) {
        val prev = read(context)
        write(context, Settings(syncMs = prev.syncMs, effectMap = prev.effectMap))
    }

    /** Clears all instrument effect mappings without changing any look setting. */
    fun clearEffects(context: Context) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("effects", "").apply()
    }

    // ---- the "Custom" slot: the user's own look, kept while the presets are tried ----

    /** The saved Custom look, or null if none was saved yet. Frame rate and quality are not part of it. */
    fun readCustom(context: Context): Settings? {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!p.getBoolean("c_saved", false)) return null
        val d = Settings()
        return Settings(
            bassPct = p.getInt("c_bass", d.bassPct), midPct = p.getInt("c_mid", d.midPct), trebPct = p.getInt("c_treb", d.trebPct),
            punchPct = p.getInt("c_punch", d.punchPct), waveSpeedPct = p.getInt("c_wave_speed", d.waveSpeedPct),
            loudPct = p.getInt("c_loud", d.loudPct), motionPct = p.getInt("c_motion", d.motionPct),
            trailsPct = p.getInt("c_trails", d.trailsPct), glowPct = p.getInt("c_glow", d.glowPct),
            mirrorPct = p.getInt("c_mirror", d.mirrorPct), brightPct = p.getInt("c_bright", d.brightPct),
            idleSpeedPct = p.getInt("c_idle_speed", d.idleSpeedPct), idleBrightPct = p.getInt("c_idle_bright", d.idleBrightPct)
        )
    }

    fun writeCustom(context: Context, s: Settings) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("c_saved", true)
            .putInt("c_bass", s.bassPct).putInt("c_mid", s.midPct).putInt("c_treb", s.trebPct)
            .putInt("c_punch", s.punchPct).putInt("c_wave_speed", s.waveSpeedPct).putInt("c_loud", s.loudPct)
            .putInt("c_motion", s.motionPct).putInt("c_trails", s.trailsPct)
            .putInt("c_glow", s.glowPct).putInt("c_mirror", s.mirrorPct).putInt("c_bright", s.brightPct)
            .putInt("c_idle_speed", s.idleSpeedPct).putInt("c_idle_bright", s.idleBrightPct)
            .apply()
    }
}
