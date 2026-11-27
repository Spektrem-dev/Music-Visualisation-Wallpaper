package com.example.spectrum

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReactionRecorderTest {

    private val values = FloatArray(ReactionRecorder.VALUES)

    private fun feed(seconds: Double, music: Boolean, fps: Int, startNs: Long, source: Int = ReactionRecorder.SOURCE_SOUND_CHECK, onset: Float = 1f): Long {
        var now = startNs
        val step = (1e9 / fps).toLong()
        val n = (seconds * fps).toInt()
        values[ReactionRecorder.V_ONSET] = onset
        repeat(n) { ReactionRecorder.offer(source, now, music, values); now += step }
        return now
    }

    @Test fun ignoresEverythingUntilStarted() {
        ReactionRecorder.start(0L); ReactionRecorder.stop()
        feed(1.0, true, 60, 1_000_000_000L)
        assertEquals(0, ReactionRecorder.rows)
    }

    @Test fun silenceAddsNoRows() {
        ReactionRecorder.start(0L)
        var t = feed(2.0, true, 60, 1_000_000_000L)
        val after = ReactionRecorder.rows
        t = feed(5.0, false, 60, t)
        assertEquals(after, ReactionRecorder.rows)
        feed(1.0, true, 60, t)
        assertTrue(ReactionRecorder.rows > after)
        ReactionRecorder.stop()
    }

    @Test fun rowsAreOnA50HzGridWhateverTheFrameRate() {
        for (fps in listOf(30, 60, 120)) {
            ReactionRecorder.start(0L)
            feed(4.0, true, fps, 1_000_000_000L)
            val rows = ReactionRecorder.rows
            if (fps == 30) assertTrue("fps=$fps rows=$rows", rows in 118..122)     // at most one row per frame
            else assertTrue("fps=$fps rows=$rows", rows in 195..205)
            val kept = ReactionRecorder.keptSeconds
            assertTrue("fps=$fps kept=$kept", kept in 3.8..4.1)                   // real seconds, not rows x 20 ms
            ReactionRecorder.stop()
        }
    }

    @Test fun onsetOfSkippedFramesIsAddedUp() {
        ReactionRecorder.start(0L)
        feed(2.0, true, 120, 1_000_000_000L, onset = 1f)                  // 120 frames/s: about 2.4 frames per row
        val text = ReactionRecorder.csv(emptyList())
        val col = text.lines().first { it.startsWith("t_wall") }.split(",").indexOf("onset")
        val onsets = text.lines().filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("t_wall") }.map { it.split(",")[col].toDouble() }
        assertTrue(onsets.sum() > 0.97 * 240 - 5.0)                       // nothing lost: ~240 frames of 1.0 in 2 s
        ReactionRecorder.stop()
    }

    @Test fun keepsOnlyTheLastFiveMinutes() {
        ReactionRecorder.start(0L)
        feed(320.0, true, 50, 1_000_000_000L)                             // 5 min 20 s of music
        assertEquals(ReactionRecorder.MAX_ROWS, ReactionRecorder.rows)
        assertTrue(ReactionRecorder.rowsSinceStart > ReactionRecorder.MAX_ROWS)
        val text = ReactionRecorder.csv(emptyList())
        val rows = text.lines().filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("t_wall") }
        assertEquals(ReactionRecorder.MAX_ROWS, rows.size)
        val first = rows.first().split(",")[1].toDouble()
        assertTrue("oldest kept row is from after the first 20 s: $first", first > 19.0)   // t_music keeps counting
        ReactionRecorder.stop()
    }

    @Test fun csvHasMetaColumnsAndRows() {
        ReactionRecorder.start(0L)
        values[ReactionRecorder.V_BPM] = 123.4f
        feed(1.0, true, 50, 1_000_000_000L)
        ReactionRecorder.stop()
        val text = ReactionRecorder.csv(listOf("hello meta"))
        val lines = text.lines()
        assertEquals("# hello meta", lines[0])
        val header = lines.first { it.startsWith("t_wall") }
        assertEquals(ReactionRecorder.VALUES + 3, header.split(",").size)
        assertTrue(header.contains("tempo_factor") && header.contains("raw_bpm") && header.contains("frame_ms") && header.contains("wave_new"))
        val row = lines.first { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("t_wall") }
        assertEquals(ReactionRecorder.VALUES + 3, row.split(",").size)
        assertTrue(row.contains("123.4"))
        values[ReactionRecorder.V_BPM] = 0f
    }

    @Test fun secondFeederIsIgnoredWhileTheFirstIsActive() {
        ReactionRecorder.start(0L)
        val t = feed(1.0, true, 50, 1_000_000_000L, ReactionRecorder.SOURCE_WALLPAPER)
        val rows = ReactionRecorder.rows
        // the sound check offers at the same time: ignored
        feed(0.2, true, 50, t - 100_000_000L, ReactionRecorder.SOURCE_SOUND_CHECK)
        assertTrue(ReactionRecorder.rows <= rows + 6)
        // after the wallpaper has been quiet for more than half a second the sound check takes over
        feed(1.0, true, 50, t + 2_000_000_000L, ReactionRecorder.SOURCE_SOUND_CHECK)
        assertTrue(ReactionRecorder.rows > rows + 40)
        ReactionRecorder.stop()
    }

    @Test fun startAgainClearsTheOldRows() {
        ReactionRecorder.start(0L)
        feed(2.0, true, 50, 1_000_000_000L)
        ReactionRecorder.start(0L)
        assertEquals(0, ReactionRecorder.rows)
        ReactionRecorder.stop()
    }

    @Test fun newWaveformsAreAddedUpLikeTheOnset() {
        ReactionRecorder.start(0L)
        values[ReactionRecorder.V_WAVE_NEW] = 1f                         // every frame brought a new waveform
        values[ReactionRecorder.V_FRAME_MS] = 16.7f
        feed(2.0, true, 120, 1_000_000_000L)
        values[ReactionRecorder.V_WAVE_NEW] = 0f
        val text = ReactionRecorder.csv(emptyList())
        val head = text.lines().first { it.startsWith("t_wall") }.split(",")
        val col = head.indexOf("wave_new")
        val frame = head.indexOf("frame_ms")
        val rows = text.lines().filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("t_wall") }
        val sum = rows.sumOf { it.split(",")[col].toDouble() }
        assertTrue("sum=$sum", sum > 0.97 * 240 - 6)                      // about 240 frames in 2 s, none lost
        assertEquals(16.7, rows.first().split(",")[frame].toDouble(), 0.01)
        ReactionRecorder.stop()
    }
}
