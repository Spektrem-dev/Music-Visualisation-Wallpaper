package com.example.spectrum

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Sound check: see what the wallpaper hears. Live meters for the three bands (1.0x = average loudness), the beat
 * pulse and the line speed, fed by the same capture and analysis the wallpaper uses, with your current Aurora
 * settings applied. Play built-in test sounds (bass, vocals, treble and mixes) or any music from another app.
 */
class SoundCheckActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private val audio = MilkAudio().apply { wantSixBands = true }
    private val instruments = InstrumentEngine()
    private val tempo = TempoTracker()
    private val tempoSmoother = TempoSmoother()
    private val preset = RoyalPreset()
    private val wave = ByteArray(MilkAudio.FFT_SIZE)
    private var capture: WaveCapture? = null
    private var settings = RoyalSettings.Settings()
    private var time = 0.0
    private var ticks = 0L
    private var lastTickNs = 0L
    private val recordValues = FloatArray(ReactionRecorder.VALUES)
    private var savedUri: android.net.Uri? = null
    private lateinit var recordButton: Button
    private lateinit var recordStatus: TextView
    private lateinit var shareButton: Button
    private val delayBuf = WaveDelay()
    private val delayedWave = ByteArray(MilkAudio.FFT_SIZE)
    private lateinit var flashView: View
    private lateinit var syncText: TextView
    private var flashLevel = 0f
    private var prevSyncLoud = false
    private var track: AudioTrack? = null
    private var playing: TestTones.Test? = null

    private lateinit var audioSlot: LinearLayout
    private lateinit var stateText: TextView
    private lateinit var tempoText: TextView
    private lateinit var instText: TextView
    private lateinit var expectText: TextView
    private val meters = HashMap<String, Pair<MeterView, TextView>>()
    private val testButtons = HashMap<TestTones.Test, Button>()

    private val loop = object : Runnable {
        override fun run() {
            tickOnce()
            handler.postDelayed(this, 20)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        java.util.Arrays.fill(wave, 0x80.toByte())
        screen("Sound check", "See what the wallpaper hears") {
            audioSlot = LinearLayout(this@SoundCheckActivity).apply { orientation = LinearLayout.VERTICAL }
            add(audioSlot, 8)

            add(sectionTitle("Where the sound is (energy)"), 0)
            val energy = card()
            energy.addView(label("How much sound each band carries, in dB (0 dB is the loudest possible). Bars far to the left mean nothing there.", 12f, Ui.MUTED))
            addMeter(energy, "ebass", "Bass (20-320 Hz)", Ui.ROYAL, 90f)
            addMeter(energy, "emid", "Vocals and mids (320-2800 Hz)", Ui.ACCENT, 90f)
            addMeter(energy, "etreb", "Treble (2800 Hz and up)", Ui.SPECTRUM, 90f)
            add(energy, 0)

            add(sectionTitle("Instruments (what the effects will react to)"), 0)
            val inst = card()
            inst.addView(label("Judge these on real music before anything depends on them. The kick, snare and hi-hat bars jump to full on every hit they find and fade after it. The level bars show how each part of the sound moves: 0 is quiet for this song, 1 is its loudest. Build-up rises while the sound keeps climbing; the drop bar jumps at a sudden step up after a build-up or after silence.", 12f, Ui.MUTED))
            addMeter(inst, "kick", "Kick (hit)", Ui.WARN, 1f, normalAt = null)
            addMeter(inst, "snare", "Snare (hit)", Ui.ACCENT, 1f, normalAt = null)
            addMeter(inst, "hats", "Hi-hats and cymbals (hit)", Ui.SPECTRUM, 1f, normalAt = null)
            addMeter(inst, "lbass", "Bass level", Ui.ROYAL, 1f, normalAt = null)
            addMeter(inst, "lmids", "Mids level", Ui.ACCENT, 1f, normalAt = null)
            addMeter(inst, "lhighs", "Highs level", Ui.SPECTRUM, 1f, normalAt = null)
            addMeter(inst, "lenergy", "Energy level", Ui.ROYAL, 1f, normalAt = null)
            addMeter(inst, "build", "Build-up", Ui.WARN, 1f, normalAt = null)
            addMeter(inst, "drop", "Drop", Ui.WARN, 1f, normalAt = null)
            instText = label("", 13f, Ui.TEXT)
            inst.add(instText, 10)
            add(inst, 0)

            add(sectionTitle("How the wallpaper reacts"), 0)
            val live = card()
            live.addView(label("Each band is judged against its own average of the last few seconds: 1.0x is normal, and the wallpaper reacts to how far a level moves away from it. A band with no sound at all still reads about 1.0x and flickers a little.", 12f, Ui.MUTED))
            addMeter(live, "bass", "Bass reaction", Ui.ROYAL, 3f)
            addMeter(live, "mid", "Vocals and mids reaction", Ui.ACCENT, 3f)
            addMeter(live, "treb", "Treble reaction", Ui.SPECTRUM, 3f)
            addMeter(live, "beat", "Beat pulse (loudness against the last second)", Ui.WARN, 4f)
            addMeter(live, "speed", "Line speed (after the loud-music limit)", Ui.ROYAL, 2f)
            stateText = label("Waiting for audio...", 14f, Ui.TEXT, bold = true)
            live.add(stateText, 14)
            add(live, 0)

            add(sectionTitle("Tempo"), 0)
            val tempoCard = card()
            tempoCard.addView(label("The wallpaper listens for the beat and its speed follows the tempo of the music by itself. It needs about 6 seconds of music to lock on. Without a clear beat it shows no tempo and the speed stays normal.", 12f, Ui.MUTED))
            addMeter(tempoCard, "tempo", "Tempo found", Ui.ROYAL, 200f)
            addMeter(tempoCard, "tempospeed", "Speed from tempo", Ui.ACCENT, 2f)
            tempoText = label("Waiting for audio...", 14f, Ui.TEXT, bold = true)
            tempoCard.add(tempoText, 14)
            add(tempoCard, 0)

            add(sectionTitle("Sync check"), 0)
            val sync = card()
            sync.addView(label("Makes the picture land with the sound you hear. Play the Click test below (or music with a clear beat) and watch the bar: it should flash at the very moment you hear the click. Bar early: add delay. Bar late: take some away. It is saved at once.", 12f, Ui.MUTED))
            flashView = View(this@SoundCheckActivity).apply { background = rounded(Ui.ROYAL, 12); alpha = 0.15f }
            sync.add(flashView, 12).layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)).apply { topMargin = dp(12) }
            syncText = label("", 14f, Ui.TEXT, bold = true)
            sync.add(syncText, 10)
            val syncRow = LinearLayout(this@SoundCheckActivity).apply { orientation = LinearLayout.HORIZONTAL }
            val deltas = listOf("-50" to -50, "-10" to -10, "+10" to 10, "+50" to 50)
            for ((idx, pair) in deltas.withIndex()) {
                val (text, delta) = pair
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                if (idx > 0) lp.leftMargin = dp(6)
                syncRow.addView(secondaryButton(text) { changeSync(delta) }, lp)
            }
            sync.add(syncRow, 8)
            add(sync, 0)

            add(sectionTitle("Record the reaction"), 0)
            val rec = card()
            rec.addView(label("Tap Start, play music (here, or watch the wallpaper on the home screen), then come back and tap Stop. It keeps the last 5 minutes of music and skips silence, writing 50 rows a second as a CSV file.", 12f, Ui.MUTED))
            recordButton = primaryButton("Start recording", Ui.ROYAL) { toggleRecording() }
            rec.add(recordButton, 12)
            recordStatus = label("", 13f, Ui.TEXT)
            rec.add(recordStatus, 10)
            shareButton = secondaryButton("Share the file") { shareSaved() }
            shareButton.visibility = View.GONE
            rec.add(shareButton, 10)
            add(rec, 0)

            add(sectionTitle("Play a test sound"), 0)
            val tests = card()
            tests.addView(label("Turn the media volume to a comfortable level. The wallpaper reacts to these sounds too, so you can watch it on the home screen.", 12f, Ui.MUTED))
            for (t in TestTones.Test.values()) {
                val b = secondaryButton(t.label) { toggle(t) }
                testButtons[t] = b
                tests.add(b, 8)
            }
            expectText = label("Pick a sound to see what should happen.", 13f, Ui.TEXT)
            tests.add(expectText, 14)
            add(tests, 0)

            add(sectionTitle("Your own music"), 0)
            val own = card()
            own.addView(label("Play anything in another app and come back here (or use split screen). The meters above show what the wallpaper hears.", 13f, Ui.MUTED))
            add(own, 0)
        }
    }

    override fun onResume() {
        super.onResume()
        settings = RoyalSettings.read(this)
        preset.loudCap = RoyalSettings.loudCapFor(settings)
        audioSlot.removeAllViews()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioSlot.addView(banner("Allow audio access so the sound check can hear the sound.", "Allow audio access") {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            })
        }
        capture = WaveCapture(this).also { it.start() }
        lastTickNs = System.nanoTime()
        delayBuf.clear()
        updateSyncText()
        updateRecordUi()
        handler.post(loop)
    }

    override fun onPause() {
        handler.removeCallbacks(loop)
        capture?.release(); capture = null
        stopTest()
        super.onPause()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, perms, results)
        onResume()
    }

    private fun addMeter(
        parent: LinearLayout, key: String, title: String, accent: Int, max: Float,
        normalAt: Float? = if (max <= 10f) 1f else null
    ) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val name = label(title, 13f).apply { layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        val value = label("", 13f, accent, bold = true)
        row.addView(name); row.addView(value)
        parent.add(row, 14)
        val meter = MeterView(this, accent, max, normalAt)
        parent.add(meter, 4)
        meters[key] = meter to value
    }

    private fun tickOnce() {
        val nowNs = System.nanoTime()
        // the handler is not exact: measure the real time since the last tick (the tempo needs true seconds)
        val dt = ((nowNs - lastTickNs) / 1e9).coerceIn(0.005, 0.1)
        lastTickNs = nowNs
        val c = capture
        if (c == null || !c.poll(wave)) java.util.Arrays.fill(wave, 0x80.toByte())
        val waveNew = if (c != null && c.lastWasNew) 1f else 0f
        // the same hold-back the wallpaper uses, so what you see here is what the wallpaper will do
        var source = wave
        if (settings.syncMs > 0) {
            delayBuf.push(nowNs, wave)
            if (delayBuf.get(nowNs - settings.syncMs * 1_000_000L, delayedWave)) source = delayedWave
        } else {
            delayBuf.clear()
        }
        audio.update(source, c?.samplingRateHz ?: 44100, 1.0 / dt)
        if (audio.isIdle) tempo.reset() else tempo.update(audio.bandDb, dt)
        instruments.update(audio.bandSixDb, audio.bandDb, !audio.isSounding, dt, tempo.bpm)
        val tempoFactor = tempoSmoother.step(tempo.speedFactor, dt)
        // the sync bar flashes on every hit (a click, a kick) the delayed picture sees
        val maxBandDb = maxOf(audio.bandDb[0], audio.bandDb[1], audio.bandDb[2])
        val syncLoud = maxBandDb > -30.0
        val syncHit = !audio.isIdle && (tempo.lastOnset >= 4.0 || (!prevSyncLoud && syncLoud))
        prevSyncLoud = syncLoud
        flashLevel = if (syncHit) 1f else flashLevel * 0.82f
        flashView.alpha = 0.15f + 0.85f * flashLevel
        val bass = RoyalSettings.react(audio.bass, settings.bassPct)
        val mid = RoyalSettings.react(audio.mid, settings.midPct)
        val treb = RoyalSettings.react(audio.treb, settings.trebPct)
        val bassAtt = RoyalSettings.react(audio.bassAtt, settings.bassPct)
        time += dt
        preset.frame(time, bass, mid, treb, bassAtt)
        val lineSpeed = preset.limitedLevel(bassAtt) * settings.waveSpeedPct / 100.0
        if (ReactionRecorder.recording) {
            val v = recordValues
            v[ReactionRecorder.V_DB_BASS] = audio.bandDb[0].toFloat(); v[ReactionRecorder.V_DB_MID] = audio.bandDb[1].toFloat(); v[ReactionRecorder.V_DB_TREB] = audio.bandDb[2].toFloat()
            v[ReactionRecorder.V_BASS] = bass.toFloat(); v[ReactionRecorder.V_MID] = mid.toFloat(); v[ReactionRecorder.V_TREB] = treb.toFloat()
            v[ReactionRecorder.V_BASS_ATT] = bassAtt.toFloat(); v[ReactionRecorder.V_BEAT] = preset.q3.toFloat(); v[ReactionRecorder.V_LINE_SPEED] = lineSpeed.toFloat()
            v[ReactionRecorder.V_ONSET] = tempo.lastOnset.toFloat(); v[ReactionRecorder.V_BPM] = tempo.bpm.toFloat()
            v[ReactionRecorder.V_RAW_BPM] = tempo.rawBpm.toFloat(); v[ReactionRecorder.V_CONFIDENCE] = tempo.confidence.toFloat()
            v[ReactionRecorder.V_TEMPO_FACTOR] = tempoFactor.toFloat()
            v[ReactionRecorder.V_FRAME_MS] = (dt * 1000.0).toFloat(); v[ReactionRecorder.V_WAVE_NEW] = waveNew
            instruments.fillRecord(v, audio.bandSixDb)
            ReactionRecorder.offer(ReactionRecorder.SOURCE_SOUND_CHECK, nowNs, audio.isSounding, v)
        }
        ticks++
        if (ticks % 2L != 0L) return
        setDb("ebass", audio.bandDb[0]); setDb("emid", audio.bandDb[1]); setDb("etreb", audio.bandDb[2])
        set("bass", bass.toFloat())
        set("mid", mid.toFloat())
        set("treb", treb.toFloat())
        set("beat", preset.q3.toFloat())
        set("speed", lineSpeed.toFloat(), "x normal")
        setTempo(tempoFactor)
        setPlain("kick", instruments.kick.toFloat()); setPlain("snare", instruments.snare.toFloat())
        setPlain("hats", instruments.hats.toFloat())
        setPlain("lbass", instruments.bass.toFloat()); setPlain("lmids", instruments.mids.toFloat())
        setPlain("lhighs", instruments.highs.toFloat()); setPlain("lenergy", instruments.energy.toFloat())
        setPlain("build", instruments.buildUp.toFloat()); setPlain("drop", instruments.drop.toFloat())
        instText.text = String.format(
            Locale.US, "Hits since this screen opened: kick %d, snare %d, hi-hats %d, drops %d",
            instruments.kickHits, instruments.snareHits, instruments.hatHits, instruments.dropHits
        )
        if (ticks % 10L == 0L) updateRecordUi()
        stateText.text = when {
            audio.isIdle -> "Quiet: the wallpaper shows its slow, dim idle look"
            audio.silentSeconds > 0.35 -> "Getting quiet..."
            else -> "Sound: the wallpaper follows it"
        }
    }

    // ---- recording ----

    private fun toggleRecording() {
        if (!ReactionRecorder.recording) {
            ReactionRecorder.start()
            savedUri = null
            shareButton.visibility = View.GONE
            updateRecordUi()
            return
        }
        ReactionRecorder.stop()
        val rows = ReactionRecorder.rows
        val seconds = ReactionRecorder.keptSeconds
        if (rows == 0) {
            recordStatus.text = "Stopped. No music was heard, so there is nothing to save. Play something and try again."
            updateRecordUi()
            return
        }
        recordButton.isEnabled = false
        recordStatus.text = "Saving the file..."
        val meta = recordingMeta(rows, seconds)
        val name = "prysm-reaction-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".csv"
        Thread {
            val text = ReactionRecorder.csv(meta)
            val saved = ReactionExport.save(applicationContext, name, text)
            handler.post {
                recordButton.isEnabled = true
                if (saved == null) {
                    recordStatus.text = "Could not save the file. Open Help & diagnostics and copy the log, then tell me."
                } else {
                    savedUri = saved.uri
                    recordStatus.text = String.format(Locale.US, "Saved %.0f seconds of music (%d rows) to %s", seconds, rows, saved.where)
                    shareButton.visibility = if (saved.uri != null) View.VISIBLE else View.GONE
                }
                updateRecordUi()
            }
        }.start()
    }

    private fun recordingMeta(rows: Int, seconds: Double): List<String> {
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "?" } catch (e: Exception) { "?" }
        val s = settings
        return listOf(
            "Prysm reaction recording, app version $version",
            "Saved ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}, ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}",
            String.format(Locale.US, "Rows: %d (%.0f s of music, about 50 rows per second, last 5 minutes at most)", rows, seconds),
            "Sampling rate of the capture: ${capture?.samplingRateHz ?: 0} Hz, capture status: ${capture?.status ?: "not running"}",
            "Aurora settings: bass ${s.bassPct}, mid ${s.midPct}, treb ${s.trebPct}, punch ${s.punchPct}, line speed ${s.waveSpeedPct}, loud limit ${s.loudPct}, sync delay ${s.syncMs} ms, " +
                "overall speed ${s.motionPct}, trails ${s.trailsPct}, glow ${s.glowPct}, mirror ${s.mirrorPct}, brightness ${s.brightPct}, idle speed ${s.idleSpeedPct}, idle brightness ${s.idleBrightPct}, fps ${s.fps}, quality ${s.quality}"
        )
    }

    private fun updateRecordUi() {
        if (!::recordButton.isInitialized) return
        if (ReactionRecorder.recording) {
            recordButton.text = "Stop and save the file"
            val kept = ReactionRecorder.keptSeconds
            val playing = audio.isSounding
            recordStatus.text = String.format(
                Locale.US, "Recording: %d:%02d of music kept (the last 5:00 are kept). %s",
                (kept / 60).toInt(), (kept % 60).toInt(),
                if (playing) "Music is playing." else "Waiting for music (silence is skipped)."
            )
        } else {
            recordButton.text = "Start recording"
        }
    }

    private fun shareSaved() {
        val uri = savedUri ?: return
        try {
            val send = Intent(Intent.ACTION_SEND).setType("text/csv")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, "Share the recording"))
        } catch (e: Exception) {
            RoyalLog.error("sharing the recording failed", e)
            recordStatus.text = recordStatus.text.toString() + "\nSharing did not work: open the Files app and look in Downloads/Prysm."
        }
    }

    private fun changeSync(delta: Int) {
        settings = settings.copy(syncMs = (settings.syncMs + delta).coerceIn(0, 400))
        RoyalSettings.write(this, settings)
        updateSyncText()
    }

    private fun updateSyncText() {
        if (!::syncText.isInitialized) return
        syncText.text = if (settings.syncMs == 0) "Sync delay: off (0 ms)" else "Sync delay: ${settings.syncMs} ms"
    }

    private fun setTempo(factor: Double) {
        val bpm = tempo.bpm
        val (m1, t1) = meters["tempo"] ?: return
        val (m2, t2) = meters["tempospeed"] ?: return
        m1.level = bpm.toFloat()
        t1.text = if (bpm > 0.0) String.format(Locale.US, "%.0f BPM", bpm) else "none"
        m2.level = factor.toFloat()
        t2.text = String.format(Locale.US, "%.2fx", factor)
        tempoText.text = when {
            audio.isIdle -> "Quiet: no tempo"
            bpm > 0.0 && tempo.confidence >= TempoTracker.HOLD_CONFIDENCE ->
                String.format(Locale.US, "Beat found: %.0f BPM (clearness %.0f%%)", bpm, tempo.confidence * 100)
            bpm > 0.0 ->
                String.format(Locale.US, "Holding %.0f BPM (listening...)", bpm)
            tempo.listenedSeconds < 4.0 -> "Listening for the beat..."
            else -> "No clear beat yet: the speed stays normal"
        }
    }

    private fun setDb(key: String, db: Double) {
        val (meter, text) = meters[key] ?: return
        meter.level = (db + 90.0).toFloat()       // -90 dB .. 0 dB mapped to 0 .. 90
        text.text = if (db <= -89.0) "silent" else String.format(Locale.US, "%.0f dB", db)
    }

    private fun setPlain(key: String, value: Float) {
        val (meter, text) = meters[key] ?: return
        meter.level = value
        text.text = String.format(Locale.US, "%.2f", value)
    }

    private fun set(key: String, value: Float, suffix: String = "x") {
        val (meter, text) = meters[key] ?: return
        meter.level = value
        text.text = String.format(Locale.US, "%.1f%s", value, suffix)
    }

    // ---- test sounds ----

    private fun toggle(test: TestTones.Test) {
        if (playing == test) { stopTest(); return }
        stopTest()
        tempo.reset()
        tempoSmoother.reset()
        prevSyncLoud = false
        playing = test
        expectText.text = test.expect
        if (test != TestTones.Test.SILENCE) startTrack(TestTones.render(test))
        refreshButtons()
    }

    private fun startTrack(data: ShortArray) {
        try {
            val t = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(TestTones.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(data.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            t.write(data, 0, data.size)
            t.setLoopPoints(0, data.size, -1)
            t.play()
            track = t
        } catch (e: Exception) {
            RoyalLog.error("test sound failed", e)
            expectText.text = "Could not play the test sound: ${e.message}"
        }
    }

    private fun stopTest() {
        track?.let { try { it.stop() } catch (ignored: Exception) {}; it.release() }
        track = null
        playing = null
        if (testButtons.isNotEmpty()) refreshButtons()
    }

    private fun refreshButtons() {
        for ((t, b) in testButtons) {
            val active = playing == t
            b.text = if (active) "Stop: ${t.label}" else t.label
            if (active) {
                b.setTextColor(Ui.ON_ACCENT)
                b.background = rippleRounded(Ui.ACCENT, 14, rippleColor = android.graphics.Color.parseColor("#33000000"))
            } else {
                b.setTextColor(Ui.TEXT)
                b.background = rippleRounded(android.graphics.Color.TRANSPARENT, 14, Ui.LINE)
            }
        }
    }
}

/** A thin horizontal level bar with a marker at "normal" (1.0x). */
class MeterView(
    context: Context,
    private val accent: Int,
    private val max: Float,
    /** Where the "normal" marker sits (1.0x meters), or null for no marker. */
    private val normalAt: Float? = if (max <= 10f) 1f else null
) : View(context) {
    var level = 0f
        set(v) { field = v; invalidate() }
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.CARD2 }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TEXT; strokeWidth = 2f * resources.displayMetrics.density }
    private val rect = RectF()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (16 * resources.displayMetrics.density).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); val r = h / 2
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, track)
        val filled = (level / max).coerceIn(0f, 1f) * w
        if (filled > 0f) { rect.set(0f, 0f, maxOf(filled, h), h); canvas.drawRoundRect(rect, r, r, fill) }
        normalAt?.let {                         // the "normal" marker only makes sense for the 1.0x meters
            val x = (it / max) * w
            canvas.drawLine(x, 0f, x, h, mark)
        }
    }
}
