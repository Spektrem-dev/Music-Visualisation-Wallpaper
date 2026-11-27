package com.example.spectrum

import android.content.Context

/** Settings shared by the wallpaper service and the settings screen (same process, SharedPreferences). */
object TuningStore {
    private const val FILE = "spectrum_tuning"

    data class Settings(val auto: Boolean, val tuning: AutoTuning)

    val DEFAULTS = Settings(auto = true, tuning = AutoTuning())

    fun read(context: Context): Settings {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val d = DEFAULTS.tuning
        return Settings(
            auto = p.getBoolean("auto", true),
            tuning = AutoTuning(
                bassPct = p.getInt("bass_pct", d.bassPct.toInt()).toFloat(),
                vocalPct = p.getInt("vocal_pct", d.vocalPct.toInt()).toFloat(),
                treblePct = p.getInt("treble_pct", d.treblePct.toInt()).toFloat(),
                tiltDbPerOctave = d.tiltDbPerOctave,
                heightUnits = p.getInt("height", d.heightUnits.toInt()).toFloat(),
                contrast = p.getInt("contrast_pct", Math.round(d.contrast * 100)) / 100f
            )
        )
    }

    fun write(context: Context, s: Settings) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putBoolean("auto", s.auto)
            .putInt("bass_pct", s.tuning.bassPct.toInt())
            .putInt("vocal_pct", s.tuning.vocalPct.toInt())
            .putInt("treble_pct", s.tuning.treblePct.toInt())
            .putInt("height", s.tuning.heightUnits.toInt())
            .putInt("contrast_pct", Math.round(s.tuning.contrast * 100))
            .apply()
    }
}
