package com.example.spectrum.aurora.model

import android.content.Context
import kotlin.math.max

/**
 * Typed configuration for the rebuilt Aurora wallpaper ("$$$ Royal - Mashup (197)").
 * All percentages use 100 as the calibrated baseline of the preset unless documented otherwise.
 */
data class AuroraConfig(
    val fps: Int = 60,
    val quality: Int = 2,                  // 0 = 35%, 1 = 50%, 2 = 75%
    val autoQuality: Boolean = true,
    val halfFloatFbo: Boolean = true,      // GLES 3.0 RGBA16F trails for zero 8-bit banding

    // Core music & ribbon physics
    val bassPct: Int = 100,
    val midPct: Int = 100,
    val trebPct: Int = 100,
    val beatPulsePct: Int = 100,           // Radial q3 zoom burst intensity
    val ribbonSpeedPct: Int = 100,         // Wandering speed of the 3 aurora ribbons
    val crispnessLimitPct: Int = 130,      // Anti-smear bass velocity ceiling (105..250%, 300 = off)
    val ribbonSpanPct: Int = 100,          // Overall portrait fit scale of the 3 ribbons (60..130%)

    // Look & organs
    val motionPct: Int = 100,              // Color cycling & swirl clock rate
    val trailsPct: Int = 50,               // 0..90% (50% => canonical trailSub = 0.40)
    val glowPct: Int = 100,                // BloomHalo strength
    val mirrorPct: Int = 100,              // Kaleidoscope 180° reflection mix
    val veilPct: Int = 100,                // RotatingVeil shadow depth
    val brightPct: Int = 100,              // Final aurora luminance

    // Quiet / idle drift
    val idleSpeedPct: Int = 25,
    val idleBrightPct: Int = 65,

    // Sync & instrument trim
    val syncDelayMs: Int = 0,
    val kickSensitivityPct: Int = 100,
    val snareSensitivityPct: Int = 100,
    val hatSensitivityPct: Int = 100,

    // Native instrument -> organ patch string
    val patchEncoded: String = AuroraPatch.STARTERS[1].encoded // "Native Groove" default or Pure 197 selectable
) {
    /** Look signature used to detect which preset chip is active. */
    fun lookSignature(): List<Int> = listOf(
        bassPct, midPct, trebPct, beatPulsePct, ribbonSpeedPct, crispnessLimitPct, ribbonSpanPct,
        motionPct, trailsPct, glowPct, mirrorPct, veilPct, brightPct, idleSpeedPct, idleBrightPct
    )

    /** Copies look parameters from [presetLook] while preserving device/system/patch settings. */
    fun withLookOf(presetLook: AuroraConfig): AuroraConfig = presetLook.copy(
        fps = fps,
        quality = quality,
        autoQuality = autoQuality,
        halfFloatFbo = halfFloatFbo,
        syncDelayMs = syncDelayMs,
        kickSensitivityPct = kickSensitivityPct,
        snareSensitivityPct = snareSensitivityPct,
        hatSensitivityPct = hatSensitivityPct,
        patchEncoded = patchEncoded
    )

    /** Anti-smear soft ceiling in normalized bass units (0.0 = uncapped). */
    val crispnessCap: Double
        get() = if (crispnessLimitPct >= 300) 0.0 else crispnessLimitPct / 100.0

    /** Reaction curve around 1.0 neutral baseline: `1.0 + (pct / 100) * (level - 1.0)`. */
    fun scaleBand(rawLevel: Double, pct: Int): Double =
        max(0.0, 1.0 + (pct / 100.0) * (rawLevel - 1.0))
}

data class AuroraStylePreset(
    val key: String,
    val name: String,
    val summary: String,
    val config: AuroraConfig
)

object AuroraConfigStore {
    const val PREFS_FILE = "aurora_studio_v3"
    private val BASE = AuroraConfig(patchEncoded = "")

    val PRESETS: List<AuroraStylePreset> = listOf(
        AuroraStylePreset(
            key = "original_197",
            name = "Original 197",
            summary = "Calibrated $$$ Royal - Mashup (197) balance fitted cleanly for portrait OLED screens.",
            config = BASE
        ),
        AuroraStylePreset(
            key = "crisp_neon",
            name = "Crisp Neon",
            summary = "Razor-sharp filaments, tighter trails, punchy beat zoom, and extra anti-smear headroom.",
            config = BASE.copy(
                bassPct = 125,
                beatPulsePct = 145,
                ribbonSpeedPct = 110,
                crispnessLimitPct = 120,
                trailsPct = 42,
                glowPct = 115,
                brightPct = 110
            )
        ),
        AuroraStylePreset(
            key = "deep_flow",
            name = "Deep Flow",
            summary = "Longer silky trails, rich bloom halo, and expansive portrait aurora sweep.",
            config = BASE.copy(
                beatPulsePct = 120,
                ribbonSpeedPct = 95,
                ribbonSpanPct = 108,
                motionPct = 115,
                trailsPct = 65,
                glowPct = 135
            )
        ),
        AuroraStylePreset(
            key = "calm_drift",
            name = "Calm Drift",
            summary = "Gentle motion, softer beat bursts, and relaxed ambient glow.",
            config = BASE.copy(
                bassPct = 70,
                midPct = 75,
                trebPct = 75,
                beatPulsePct = 45,
                ribbonSpeedPct = 65,
                motionPct = 70,
                trailsPct = 58,
                brightPct = 90
            )
        )
    )

    fun normalizeFps(v: Int): Int = when (v) {
        30 -> 30
        90 -> 90
        else -> 60
    }

    fun scaleForQuality(quality: Int): Float = when (quality) {
        0 -> 0.35f
        1 -> 0.50f
        else -> 0.75f
    }

    fun read(context: Context): AuroraConfig {
        val p = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        val d = AuroraConfig()
        return AuroraConfig(
            fps = normalizeFps(p.getInt("fps", d.fps)),
            quality = p.getInt("quality", d.quality).coerceIn(0, 2),
            autoQuality = p.getBoolean("auto_quality", d.autoQuality),
            halfFloatFbo = p.getBoolean("half_float_fbo", d.halfFloatFbo),
            bassPct = p.getInt("bass", d.bassPct).coerceIn(0, 250),
            midPct = p.getInt("mid", d.midPct).coerceIn(0, 250),
            trebPct = p.getInt("treb", d.trebPct).coerceIn(0, 250),
            beatPulsePct = p.getInt("beat_pulse", d.beatPulsePct).coerceIn(0, 250),
            ribbonSpeedPct = p.getInt("ribbon_speed", d.ribbonSpeedPct).coerceIn(10, 250),
            crispnessLimitPct = p.getInt("crispness_limit", d.crispnessLimitPct).coerceIn(105, 300),
            ribbonSpanPct = p.getInt("ribbon_span", d.ribbonSpanPct).coerceIn(60, 130),
            motionPct = p.getInt("motion", d.motionPct).coerceIn(10, 250),
            trailsPct = p.getInt("trails", d.trailsPct).coerceIn(0, 90),
            glowPct = p.getInt("glow", d.glowPct).coerceIn(0, 250),
            mirrorPct = p.getInt("mirror", d.mirrorPct).coerceIn(0, 100),
            veilPct = p.getInt("veil", d.veilPct).coerceIn(0, 200),
            brightPct = p.getInt("bright", d.brightPct).coerceIn(25, 200),
            idleSpeedPct = p.getInt("idle_speed", d.idleSpeedPct).coerceIn(0, 100),
            idleBrightPct = p.getInt("idle_bright", d.idleBrightPct).coerceIn(10, 100),
            syncDelayMs = p.getInt("sync_delay_ms", d.syncDelayMs).coerceIn(0, 400),
            kickSensitivityPct = p.getInt("kick_sens", d.kickSensitivityPct).coerceIn(50, 150),
            snareSensitivityPct = p.getInt("snare_sens", d.snareSensitivityPct).coerceIn(50, 150),
            hatSensitivityPct = p.getInt("hat_sens", d.hatSensitivityPct).coerceIn(50, 150),
            patchEncoded = p.getString("patch", d.patchEncoded) ?: d.patchEncoded
        )
    }

    fun write(context: Context, c: AuroraConfig, saveCustomLook: Boolean = false) {
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit()
            .putInt("fps", normalizeFps(c.fps))
            .putInt("quality", c.quality.coerceIn(0, 2))
            .putBoolean("auto_quality", c.autoQuality)
            .putBoolean("half_float_fbo", c.halfFloatFbo)
            .putInt("bass", c.bassPct)
            .putInt("mid", c.midPct)
            .putInt("treb", c.trebPct)
            .putInt("beat_pulse", c.beatPulsePct)
            .putInt("ribbon_speed", c.ribbonSpeedPct)
            .putInt("crispness_limit", c.crispnessLimitPct)
            .putInt("ribbon_span", c.ribbonSpanPct)
            .putInt("motion", c.motionPct)
            .putInt("trails", c.trailsPct)
            .putInt("glow", c.glowPct)
            .putInt("mirror", c.mirrorPct)
            .putInt("veil", c.veilPct)
            .putInt("bright", c.brightPct)
            .putInt("idle_speed", c.idleSpeedPct)
            .putInt("idle_bright", c.idleBrightPct)
            .putInt("sync_delay_ms", c.syncDelayMs)
            .putInt("kick_sens", c.kickSensitivityPct)
            .putInt("snare_sens", c.snareSensitivityPct)
            .putInt("hat_sens", c.hatSensitivityPct)
            .putString("patch", c.patchEncoded)
            .apply()

        if (saveCustomLook && PRESETS.none { it.config.lookSignature() == c.lookSignature() }) {
            writeCustomLook(context, c)
        }
    }

    fun resetLookToDefault(context: Context): AuroraConfig {
        val prev = read(context)
        val reset = prev.withLookOf(PRESETS.first().config)
        write(context, reset, saveCustomLook = false)
        return reset
    }

    fun readCustomLook(context: Context): AuroraConfig? {
        val p = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
        if (!p.getBoolean("c_saved", false)) return null
        val d = AuroraConfig()
        return d.copy(
            bassPct = p.getInt("c_bass", d.bassPct),
            midPct = p.getInt("c_mid", d.midPct),
            trebPct = p.getInt("c_treb", d.trebPct),
            beatPulsePct = p.getInt("c_beat_pulse", d.beatPulsePct),
            ribbonSpeedPct = p.getInt("c_ribbon_speed", d.ribbonSpeedPct),
            crispnessLimitPct = p.getInt("c_crispness_limit", d.crispnessLimitPct),
            ribbonSpanPct = p.getInt("c_ribbon_span", d.ribbonSpanPct),
            motionPct = p.getInt("c_motion", d.motionPct),
            trailsPct = p.getInt("c_trails", d.trailsPct),
            glowPct = p.getInt("c_glow", d.glowPct),
            mirrorPct = p.getInt("c_mirror", d.mirrorPct),
            veilPct = p.getInt("c_veil", d.veilPct),
            brightPct = p.getInt("c_bright", d.brightPct),
            idleSpeedPct = p.getInt("c_idle_speed", d.idleSpeedPct),
            idleBrightPct = p.getInt("c_idle_bright", d.idleBrightPct)
        )
    }

    private fun writeCustomLook(context: Context, c: AuroraConfig) {
        context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("c_saved", true)
            .putInt("c_bass", c.bassPct)
            .putInt("c_mid", c.midPct)
            .putInt("c_treb", c.trebPct)
            .putInt("c_beat_pulse", c.beatPulsePct)
            .putInt("c_ribbon_speed", c.ribbonSpeedPct)
            .putInt("c_crispness_limit", c.crispnessLimitPct)
            .putInt("c_ribbon_span", c.ribbonSpanPct)
            .putInt("c_motion", c.motionPct)
            .putInt("c_trails", c.trailsPct)
            .putInt("c_glow", c.glowPct)
            .putInt("c_mirror", c.mirrorPct)
            .putInt("c_veil", c.veilPct)
            .putInt("c_bright", c.brightPct)
            .putInt("c_idle_speed", c.idleSpeedPct)
            .putInt("c_idle_bright", c.idleBrightPct)
            .apply()
    }
}
