package com.example.spectrum

import java.util.Locale

/**
 * Records what Aurora reacts to, for tuning it with real music. One shared recorder (the wallpaper and the sound
 * check both feed it, whichever is running; the wallpaper only draws while it is visible, the sound check only
 * while it is open, so they rarely overlap and a second feeder is ignored while the first one is active).
 *
 *  - Only moments with music are kept. Silence adds no rows, so a pause between songs leaves no empty stretch.
 *  - Rows are taken on a fixed 50 Hz grid whatever the frame rate is; the onset of the skipped frames in between is
 *    added up, so no hit is lost.
 *  - It keeps the last [MAX_ROWS] rows (5 minutes of music). Older rows are dropped as new ones come in.
 *  - [csv] turns the rows into a text file: lines starting with # describe the recording and the columns, then a
 *    header line and one line per row. Any spreadsheet or pandas.read_csv(..., comment="#") reads it.
 *
 * Pure Kotlin, no Android classes.
 */
object ReactionRecorder {
    const val STEP_NS = 20_000_000L
    const val MAX_ROWS = 15_000
    const val SOURCE_SOUND_CHECK = 0
    const val SOURCE_WALLPAPER = 1

    /** Order of the values handed to [offer]. */
    const val V_DB_BASS = 0
    const val V_DB_MID = 1
    const val V_DB_TREB = 2
    const val V_BASS = 3
    const val V_MID = 4
    const val V_TREB = 5
    const val V_BASS_ATT = 6
    const val V_BEAT = 7
    const val V_LINE_SPEED = 8
    const val V_ONSET = 9
    const val V_BPM = 10
    const val V_RAW_BPM = 11
    const val V_CONFIDENCE = 12
    const val V_TEMPO_FACTOR = 13
    const val V_FRAME_MS = 14
    const val V_WAVE_NEW = 15
    /** Six wider bands in dB (phase A instruments), V_BAND6 until V_BAND6 + 5. */
    const val V_BAND6 = 16
    const val V_ENV_KICK = 22
    const val V_ENV_SNARE = 23
    const val V_ENV_HATS = 24
    const val V_LVL_BASS = 25
    const val V_LVL_MIDS = 26
    const val V_LVL_HIGHS = 27
    const val V_LVL_ENERGY = 28
    const val V_BUILD_UP = 29
    const val V_DROP = 30
    const val VALUES = 31

    private const val COLS = VALUES + 3          // t_wall, t_music, source + the values
    private val NAMES = listOf(
        "t_wall", "t_music", "source",
        "db_bass", "db_mid", "db_treb", "bass", "mid", "treb", "bass_att", "beat", "line_speed",
        "onset", "bpm", "raw_bpm", "confidence", "tempo_factor", "frame_ms", "wave_new",
        "hz40_130", "hz130_320", "hz320_1200", "hz1200_4000", "hz4000_8000", "hz8000_16000",
        "env_kick", "env_snare", "env_hats", "lvl_bass", "lvl_mids", "lvl_highs", "lvl_energy", "build_up", "drop"
    )

    private val lock = Any()
    private val data = FloatArray(MAX_ROWS * COLS)
    private var head = 0
    private var count = 0
    private var totalRows = 0L
    private var startNs = 0L
    private var nextRowNs = 0L
    private var lastRowNs = 0L
    private var prevWasMusic = false
    private var musicSec = 0.0
    private var lastOfferNs = 0L
    private var owner = -1
    private var pendingOnset = 0.0
    private var pendingWave = 0.0

    @Volatile var recording = false
        private set

    /** Rows currently kept (at most [MAX_ROWS]). */
    val rows: Int get() = synchronized(lock) { count }

    /** Seconds of music currently kept (at most 300). */
    val keptSeconds: Double get() = synchronized(lock) {
        if (count == 0) 0.0
        else {
            val first = if (count < MAX_ROWS) 0 else head
            val last = (head - 1 + MAX_ROWS) % MAX_ROWS
            (data[last * COLS + 1] - data[first * COLS + 1]).toDouble() + STEP_NS / 1e9
        }
    }

    /** Rows seen since the recording started, including those already dropped from the 5-minute window. */
    val rowsSinceStart: Long get() = synchronized(lock) { totalRows }

    fun start(nowNs: Long = System.nanoTime()) {
        synchronized(lock) {
            head = 0; count = 0; totalRows = 0
            startNs = nowNs; nextRowNs = 0L; lastRowNs = 0L; prevWasMusic = false; musicSec = 0.0
            lastOfferNs = 0L; owner = -1; pendingOnset = 0.0; pendingWave = 0.0
            recording = true
        }
    }

    /** Stops recording. The rows stay available for [csv] until the next [start]. */
    fun stop() { recording = false }

    /**
     * Offer the current state. [values] has [VALUES] entries (see the V_ constants). [music] is true while sound is
     * playing; without music nothing is kept. Cheap enough to call every frame.
     */
    fun offer(source: Int, nowNs: Long, music: Boolean, values: FloatArray) {
        if (!recording) return
        synchronized(lock) {
            if (!recording) return
            // one feeder at a time: another one is ignored while the first has been feeding in the last half second
            if (owner != source) {
                if (owner != -1 && nowNs - lastOfferNs < 500_000_000L) return
                owner = source
            }
            lastOfferNs = nowNs
            if (!music) { pendingOnset = 0.0; pendingWave = 0.0; prevWasMusic = false; return }
            pendingOnset += values[V_ONSET]
            pendingWave += values[V_WAVE_NEW]
            if (nowNs < nextRowNs - 1_000_000L) return                  // not time for the next row yet
            // a fixed 50 Hz grid; if frames came late (or music just started) the grid restarts from now
            nextRowNs = if (nextRowNs == 0L || nowNs - nextRowNs > STEP_NS) nowNs + STEP_NS else nextRowNs + STEP_NS
            val gap = if (prevWasMusic) minOf((nowNs - lastRowNs) / 1e9, 0.1) else STEP_NS / 1e9
            musicSec += gap
            prevWasMusic = true
            lastRowNs = nowNs
            val base = head * COLS
            data[base] = ((nowNs - startNs) / 1e9).toFloat()
            data[base + 1] = musicSec.toFloat()
            data[base + 2] = source.toFloat()
            for (i in 0 until VALUES) data[base + 3 + i] = values[i].toFloat()
            data[base + 3 + V_ONSET] = pendingOnset.toFloat()
            data[base + 3 + V_WAVE_NEW] = pendingWave.toFloat()
            pendingOnset = 0.0; pendingWave = 0.0
            head = (head + 1) % MAX_ROWS
            if (count < MAX_ROWS) count++
            totalRows++
        }
    }

    /** The kept rows as a text file; [meta] lines are written first as # comments. Takes a moment, call it off the UI thread. */
    fun csv(meta: List<String>): String {
        val sb = StringBuilder(count * 90 + 2000)
        for (m in meta) sb.append("# ").append(m).append('\n')
        sb.append("# Columns: t_wall = seconds since Start (gaps = silence that was skipped), t_music = seconds of music kept,\n")
        sb.append("#   source = 0 sound check / 1 wallpaper, db_* = band energy in dB (bass, mids, treble),\n")
        sb.append("#   bass/mid/treb = reaction levels as the wallpaper uses them (1.0 = average), bass_att = smoothed bass,\n")
        sb.append("#   beat = beat pulse (q3), line_speed = line speed after the loud-music limit (x normal),\n")
        sb.append("#   onset = beat-detector input for that 20 ms, bpm = tempo in use (0 = unknown), raw_bpm/confidence = latest raw reading,\n")
        sb.append("#   tempo_factor = speed factor from the tempo (1.0 = normal),\n")
        sb.append("#   frame_ms = length of the latest drawn frame (wallpaper) or tick (sound check) in milliseconds,\n")
        sb.append("#   wave_new = how many different waveforms the capture delivered since the previous row (about 1 per row = 50 a second).\n")
        sb.append("#   hz* = energy in dB of six bands (40-130, 130-320, 320-1200 Hz, 1.2-4k, 4-8k, 8-16k Hz).\n")
        sb.append("#   env_kick/env_snare/env_hats = hit envelopes 0..1 (jump to 1 on a detected hit, then fade).\n")
        sb.append("#   lvl_bass/lvl_mids/lvl_highs/lvl_energy = levels 0..1 (0 = quiet for this song, 1 = its loudest),\n")
        sb.append("#   build_up = 0..1 while the energy keeps climbing, drop = 0..1 one-shot at a sudden jump.\n")
        sb.append(NAMES.joinToString(",")).append('\n')
        synchronized(lock) {
            val n = count
            val first = if (count < MAX_ROWS) 0 else head
            for (r in 0 until n) {
                val base = ((first + r) % MAX_ROWS) * COLS
                sb.append(String.format(Locale.US, "%.2f,%.2f,%d", data[base], data[base + 1], data[base + 2].toInt()))
                for (i in 0 until VALUES) {
                    val v = data[base + 3 + i]
                    sb.append(',')
                    when (i) {
                        V_DB_BASS, V_DB_MID, V_DB_TREB, V_BPM, V_RAW_BPM, V_FRAME_MS -> sb.append(String.format(Locale.US, "%.1f", v))
                        in V_BAND6 until V_BAND6 + 6 -> sb.append(String.format(Locale.US, "%.1f", v))
                        V_WAVE_NEW -> sb.append(String.format(Locale.US, "%.0f", v))
                        else -> sb.append(String.format(Locale.US, "%.3f", v))
                    }
                }
                sb.append('\n')
            }
        }
        return sb.toString()
    }
}
