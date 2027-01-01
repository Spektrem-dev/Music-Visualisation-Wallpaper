package com.example.spectrum.aurora.model

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Formats an exact, self-explanatory Human + AI Scenario Snapshot using the canonical Aurora organ
 * and instrument vocabulary so any musical moment can be pasted directly into chat.
 */
object ScenarioSnapshotFormatter {

    fun formatForAi(
        telemetry: AuroraTelemetry,
        config: AuroraConfig,
        userNote: String = "",
        soloOrgan: AuroraOrganId? = AuroraDirectorBus.soloOrgan,
        enabledMask: Int = AuroraDirectorBus.enabledOrgansMask,
        syntheticScenario: SyntheticScenario = AuroraDirectorBus.syntheticScenario
    ): String {
        fun f1(v: Float) = String.format(Locale.US, "%.1f", v)
        fun f2(v: Float) = String.format(Locale.US, "%.2f", v)
        val sb = StringBuilder(1400)
        sb.append("[Aurora Scenario Snapshot · Prysm]\n")
        if (userNote.isNotBlank()) {
            sb.append("User Note: \"").append(userNote.trim()).append("\"\n")
        }
        sb.append("Scenario: ").append(telemetry.scenario.name)
            .append(" (\"").append(telemetry.scenario.label).append("\", ")
            .append(f1(telemetry.scenarioDurationSec)).append("s, wakeEnv=")
            .append(f2(telemetry.wakeEnvelope)).append(")")
        if (syntheticScenario != SyntheticScenario.LIVE_AUDIO) {
            sb.append(" [Sim=").append(syntheticScenario.key).append("]")
        }
        sb.append('\n')

        sb.append("Tempo & Perf: ")
            .append(if (telemetry.bpm > 0f) "${f1(telemetry.bpm)} BPM (conf ${f2(telemetry.tempoConfidence)}, scale ${f2(telemetry.tempoScale)}x)" else "unlocked (scale 1.00x)")
            .append(" | ").append(telemetry.activeFps).append("fps (").append(f1(telemetry.frameMs)).append("ms, ")
            .append(telemetry.renderScalePct).append("%")
            .append(if (telemetry.usingHalfFloat) " RGBA16F" else " RGBA8").append(")\n")

        sb.append("Audio (").append(telemetry.sourceLabel).append("): ")
            .append("Bass ").append(f1(telemetry.band3Db[0])).append("dB (").append(f2(telemetry.bassLevel)).append("x, att ").append(f2(telemetry.bassAtt)).append("x) | ")
            .append("Mids ").append(f1(telemetry.band3Db[1])).append("dB (").append(f2(telemetry.midLevel)).append("x) | ")
            .append("Highs ").append(f1(telemetry.band3Db[2])).append("dB (").append(f2(telemetry.trebLevel)).append("x)\n")

        val b6 = telemetry.band6Db
        sb.append("6-Band dB: ")
            .append("Sub40-130=").append(f1(b6[0])).append(" ")
            .append("Low130-320=").append(f1(b6[1])).append(" ")
            .append("Body320-1.2k=").append(f1(b6[2])).append(" ")
            .append("Pres1.2-4k=").append(f1(b6[3])).append(" ")
            .append("Snap4-8k=").append(f1(b6[4])).append(" ")
            .append("Air8-16k=").append(f1(b6[5])).append('\n')

        sb.append("Instruments: ")
            .append("Kick=").append(f2(telemetry.instrument(AuroraInstrumentId.KICK))).append("(#").append(telemetry.kickHits).append(") ")
            .append("Snare=").append(f2(telemetry.instrument(AuroraInstrumentId.SNARE))).append("(#").append(telemetry.snareHits).append(") ")
            .append("HiHat=").append(f2(telemetry.instrument(AuroraInstrumentId.HI_HAT))).append("(#").append(telemetry.hatHits).append(") ")
            .append("Drop=").append(f2(telemetry.instrument(AuroraInstrumentId.DROP))).append("(#").append(telemetry.dropHits).append(") | ")
            .append("Curves B=").append(f2(telemetry.instrument(AuroraInstrumentId.BASS)))
            .append(" M=").append(f2(telemetry.instrument(AuroraInstrumentId.MIDS)))
            .append(" H=").append(f2(telemetry.instrument(AuroraInstrumentId.HIGHS)))
            .append(" E=").append(f2(telemetry.instrument(AuroraInstrumentId.ENERGY)))
            .append(" Build=").append(f2(telemetry.instrument(AuroraInstrumentId.BUILD_UP))).append('\n')

        sb.append("Detector Status: Kick[").append(telemetry.lastKickReason)
            .append("] | Snare[").append(telemetry.lastSnareReason)
            .append("] | HiHat[").append(telemetry.lastHatReason).append("]\n")

        val disabledOrgans = AuroraOrganId.entries.filter { (enabledMask and it.bit) == 0 }.map { it.label }
        sb.append("Organs (Solo=").append(soloOrgan?.label ?: "NONE")
        if (disabledOrgans.isNotEmpty()) sb.append(", Muted=").append(disabledOrgans.joinToString(","))
        sb.append("):\n")

        fun appendRibbon(r: RibbonOrganSnapshot) {
            sb.append("  ").append(r.organ.label.padEnd(13)).append(": ")
                .append(if (r.enabled) "ON " else "OFF")
                .append(" | speed=").append(f2(r.speed))
                .append(if (r.wasCrispnessCapped) "(capped)" else "")
                .append(" ripple=").append(f2(r.wobbleScale))
                .append(" span=").append(f2(r.spanScale))
                .append(" bright=").append(f2(r.brightness)).append('\n')
        }
        appendRibbon(telemetry.outerRibbon)
        appendRibbon(telemetry.middleRibbon)
        appendRibbon(telemetry.coreRibbon)

        val wf = telemetry.warpField
        sb.append("  WarpField    : ").append(if (wf.enabled) "ON " else "OFF")
            .append(" | beatZoomQ3=").append(f2(wf.beatZoomQ3)).append("x (rawRatio=").append(f2(wf.rawVolumeRatio))
            .append(") flow=").append(f2(wf.outwardFlow))
            .append(" swirl=").append(f2(wf.swirlStrength))
            .append(" trailSub=").append(f2(wf.trailSubtract)).append('\n')

        sb.append("  Halo & Mirror: ")
            .append("BloomHalo=").append(if (telemetry.bloomHaloEnabled) f2(telemetry.bloomHaloGlow) else "OFF")
            .append(" | Kaleidoscope=").append(if (telemetry.kaleidoscopeEnabled) f2(telemetry.kaleidoscopeMirror) else "OFF")
            .append(" | Veil=").append(if (telemetry.rotatingVeilEnabled) "${f2(telemetry.rotatingVeilOpacityScale)}x" else "OFF")
            .append(" | Bright=").append(f2(telemetry.sceneBrightness))
            .append(" Warmth=").append(f2(telemetry.warmthShift)).append('\n')

        sb.append("Config: bass=").append(config.bassPct)
            .append("% mid=").append(config.midPct)
            .append("% treb=").append(config.trebPct)
            .append("% pulse=").append(config.beatPulsePct)
            .append("% ribSpeed=").append(config.ribbonSpeedPct)
            .append("% crispCap=").append(if (config.crispnessLimitPct >= 300) "off" else "${config.crispnessLimitPct}%")
            .append(" span=").append(config.ribbonSpanPct)
            .append("% trails=").append(config.trailsPct)
            .append("% glow=").append(config.glowPct)
            .append("% mirror=").append(config.mirrorPct)
            .append("% sync=").append(config.syncDelayMs).append("ms\n")

        sb.append("Patch: ").append(config.patchEncoded.ifBlank { "(Pure 197 — none)" }).append('\n')
        if (telemetry.attributions.isNotEmpty()) {
            sb.append("Live Modulations: ").append(telemetry.attributions.joinToString(" · ")).append('\n')
        }
        return sb.toString().trimEnd()
    }
}

/**
 * Rolling 50 Hz (5-minute) musical trace recorder for Aurora Studio.
 * Captures both audio perception and exact Aurora organ outputs for deep offline analysis.
 */
object AuroraTraceRecorder {
    const val STEP_NS = 20_000_000L
    const val MAX_ROWS = 15_000
    private const val COLS = 28

    private val HEADERS = listOf(
        "t_wall", "t_music", "scenario", "wake_env",
        "db_bass", "db_mid", "db_treb",
        "hz40_130", "hz130_320", "hz320_1200", "hz1200_4000", "hz4000_8000", "hz8000_16000",
        "bpm", "tempo_scale",
        "kick", "snare", "hi_hat", "drop", "lvl_bass", "lvl_mids", "lvl_highs", "lvl_energy", "build_up",
        "beat_zoom_q3", "outer_speed", "halo_glow", "frame_ms"
    )

    private val lock = Any()
    private val data = FloatArray(MAX_ROWS * COLS)
    private val scenarios = IntArray(MAX_ROWS)
    private var head = 0
    private var count = 0
    private var startNs = 0L
    private var nextRowNs = 0L
    private var lastRowNs = 0L
    private var prevWasMusic = false
    private var musicSec = 0.0

    @Volatile var recording: Boolean = false
        private set

    val rows: Int get() = synchronized(lock) { count }

    val keptSeconds: Double
        get() = synchronized(lock) {
            if (count == 0) 0.0
            else {
                val first = if (count < MAX_ROWS) 0 else head
                val last = (head - 1 + MAX_ROWS) % MAX_ROWS
                (data[last * COLS + 1] - data[first * COLS + 1]).toDouble() + STEP_NS / 1e9
            }
        }

    fun start(nowNs: Long = System.nanoTime()) {
        synchronized(lock) {
            head = 0
            count = 0
            startNs = nowNs
            nextRowNs = 0L
            lastRowNs = 0L
            prevWasMusic = false
            musicSec = 0.0
            recording = true
        }
    }

    fun stop() {
        recording = false
    }

    fun offer(nowNs: Long, t: AuroraTelemetry) {
        if (!recording) return
        synchronized(lock) {
            if (!recording) return
            if (!t.isSounding) {
                prevWasMusic = false
                return
            }
            if (nowNs < nextRowNs - 1_000_000L) return
            nextRowNs = if (nextRowNs == 0L || nowNs - nextRowNs > STEP_NS) nowNs + STEP_NS else nextRowNs + STEP_NS
            val gap = if (prevWasMusic) minOf((nowNs - lastRowNs) / 1e9, 0.1) else STEP_NS / 1e9
            musicSec += gap
            prevWasMusic = true
            lastRowNs = nowNs

            val b = head * COLS
            data[b + 0] = ((nowNs - startNs) / 1e9).toFloat()
            data[b + 1] = musicSec.toFloat()
            scenarios[head] = t.scenario.ordinal
            data[b + 2] = t.scenario.ordinal.toFloat()
            data[b + 3] = t.wakeEnvelope
            data[b + 4] = t.band3Db[0]
            data[b + 5] = t.band3Db[1]
            data[b + 6] = t.band3Db[2]
            for (i in 0 until 6) data[b + 7 + i] = t.band6Db[i]
            data[b + 13] = t.bpm
            data[b + 14] = t.tempoScale
            data[b + 15] = t.instrument(AuroraInstrumentId.KICK)
            data[b + 16] = t.instrument(AuroraInstrumentId.SNARE)
            data[b + 17] = t.instrument(AuroraInstrumentId.HI_HAT)
            data[b + 18] = t.instrument(AuroraInstrumentId.DROP)
            data[b + 19] = t.instrument(AuroraInstrumentId.BASS)
            data[b + 20] = t.instrument(AuroraInstrumentId.MIDS)
            data[b + 21] = t.instrument(AuroraInstrumentId.HIGHS)
            data[b + 22] = t.instrument(AuroraInstrumentId.ENERGY)
            data[b + 23] = t.instrument(AuroraInstrumentId.BUILD_UP)
            data[b + 24] = t.warpField.beatZoomQ3
            data[b + 25] = t.outerRibbon.speed
            data[b + 26] = t.bloomHaloGlow
            data[b + 27] = t.frameMs

            head = (head + 1) % MAX_ROWS
            if (count < MAX_ROWS) count++
        }
    }

    fun buildCsv(config: AuroraConfig, note: String = ""): String {
        val sb = StringBuilder(count * 120 + 1024)
        sb.append("# Prysm Aurora Scenario Trace (50 Hz)\n")
        if (note.isNotBlank()) sb.append("# Note: ").append(note.trim()).append('\n')
        sb.append("# Patch: ").append(config.patchEncoded.ifBlank { "pure_197" }).append('\n')
        sb.append(HEADERS.joinToString(",")).append('\n')
        val tags = ScenarioTag.entries
        synchronized(lock) {
            val first = if (count < MAX_ROWS) 0 else head
            for (r in 0 until count) {
                val rowIdx = (first + r) % MAX_ROWS
                val b = rowIdx * COLS
                val tag = tags.getOrElse(scenarios[rowIdx]) { ScenarioTag.STEADY_GROOVE }.key
                sb.append(String.format(Locale.US, "%.2f,%.2f,%s,%.2f", data[b], data[b + 1], tag, data[b + 3]))
                for (c in 4 until COLS) {
                    val fmt = if (c in 4..13 || c == 27) "%.1f" else "%.3f"
                    sb.append(',').append(String.format(Locale.US, fmt, data[b + c]))
                }
                sb.append('\n')
            }
        }
        return sb.toString()
    }

    fun saveToDownloads(context: Context, csvText: String): Uri? {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val name = "prysm-aurora-trace-$stamp.csv"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    put(MediaStore.Downloads.MIME_TYPE, "text/csv")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Prysm")
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
                resolver.openOutputStream(uri)?.use { it.write(csvText.toByteArray(Charsets.UTF_8)) }
                uri
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "Prysm").apply { mkdirs() }
                val file = File(dir, name)
                file.writeText(csvText, Charsets.UTF_8)
                Uri.fromFile(file)
            }
        } catch (_: Exception) {
            null
        }
    }
}
