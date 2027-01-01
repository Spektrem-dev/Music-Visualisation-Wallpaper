package com.example.spectrum

/**
 * Decides how much work a wallpaper may do while nothing plays, to save battery. Pure Kotlin, no Android classes.
 *
 * The everyday case is a wallpaper that sits on the home screen with no music. Drawing and listening at full rate
 * then wastes power, so the longer it is quiet the less it does:
 *
 *  - ACTIVE / IDLE (quiet for less than [REST_AFTER_SEC], 30 s): the caller's own rules apply (full rate with music,
 *    30 fps when nothing plays) and the audio capture runs, so music is picked up at once.
 *  - RESTING (30 s to 5 min): at most [REST_FPS] (15) frames a second, the audio capture is released (it keeps an
 *    audio effect running in the system) and the caller asks Android once in a while whether music plays.
 *  - SLEEPING (over 5 min): no drawing at all, the last picture stays on the screen; the caller keeps asking
 *    Android twice a second whether music plays.
 *
 * Music, or [wake] (the wallpaper became visible again), starts again at ACTIVE. [poke] makes a sleeping or resting
 * wallpaper draw at 30 fps for [POKE_SEC] seconds without restarting the audio capture (for example when the home
 * screen page changes and the Spektrem ribbon has to turn).
 */
class RestGovernor {
    enum class Stage { ACTIVE, RESTING, SLEEPING }

    companion object {
        const val REST_AFTER_SEC = 30.0
        const val SLEEP_AFTER_SEC = 300.0
        const val REST_FPS = 15
        const val POKE_SEC = 3.0
        const val POKE_FPS = 30
    }

    /** Seconds since sound was last heard (0 while it plays). */
    var quietSec = 0.0
        private set
    private var pokeLeft = 0.0

    /** [sounding] true while sound plays (or the caller knows music is active). [dt] in seconds. */
    fun update(dt: Double, sounding: Boolean) {
        if (dt > 0.0 && dt.isFinite()) {
            if (pokeLeft > 0.0) pokeLeft = (pokeLeft - dt).coerceAtLeast(0.0)
            if (sounding) quietSec = 0.0 else quietSec += dt
        } else if (sounding) quietSec = 0.0
    }

    /** Music started or the wallpaper became visible: back to full rate. */
    fun wake() { quietSec = 0.0 }

    /** Draw for a few seconds even if resting or sleeping (no audio capture is started). */
    fun poke() { pokeLeft = POKE_SEC }

    val stage: Stage
        get() = when {
            quietSec < REST_AFTER_SEC -> Stage.ACTIVE
            quietSec < SLEEP_AFTER_SEC -> Stage.RESTING
            else -> Stage.SLEEPING
        }

    /** Should the audio capture run? Only while music may start at any moment (not when resting or sleeping). */
    val captureWanted: Boolean get() = stage == Stage.ACTIVE

    /** Should frames be drawn at all? False only while sleeping (and not poked). */
    val drawWanted: Boolean get() = stage != Stage.SLEEPING || pokeLeft > 0.0

    /** Highest frame rate allowed now, given the rate the caller would use otherwise (0 = unlimited). */
    fun fpsLimit(wanted: Int): Int = when {
        stage == Stage.ACTIVE -> wanted
        pokeLeft > 0.0 -> if (wanted in 1..POKE_FPS) wanted else POKE_FPS
        else -> if (wanted in 1..REST_FPS) wanted else REST_FPS
    }

    /** True while the caller must ask Android whether music plays (capture off, so it cannot tell by listening). */
    val shouldAskIfMusicPlays: Boolean get() = stage != Stage.ACTIVE
}
