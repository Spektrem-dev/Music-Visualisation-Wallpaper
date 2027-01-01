package com.example.spectrum

/**
 * Pure-Kotlin automatic resolution governor for Aurora.
 *
 * Watches measured frame intervals against the active frame budget (`1000 / targetFps`) and optional
 * thermal throttling. If frames run consistently over budget on a hot or busy phone, steps
 * [effectiveQuality] down one notch (`2 = 75% -> 1 = 50% -> 0 = 35%`) to protect frame pacing and
 * reduce GPU load. Once frames stay comfortably on budget for [UP_HOLD_SEC], steps back up one notch
 * at a time, never exceeding [targetQuality].
 *
 * Heavy hysteresis ([WARMUP_SEC], [DOWN_HOLD_SEC], [UP_HOLD_SEC]) prevents FBO resize thrashing.
 */
class QualityGovernor(initialQuality: Int = MAX_QUALITY) {

    companion object {
        const val MIN_QUALITY = 0
        const val MAX_QUALITY = 2
        /** Ignore frames for this long after reset, resume, or a target fps/quality change. */
        const val WARMUP_SEC = 1.0
        /** Continuous overload duration required before stepping quality down. */
        const val DOWN_HOLD_SEC = 3.0
        /** Continuous smooth duration required before stepping quality back up. */
        const val UP_HOLD_SEC = 12.0
        /** Fraction above frame budget that counts as overload (e.g. > 20 ms at 60 fps, > 13.3 ms at 90 fps). */
        const val OVERLOAD_RATIO = 1.20
        /** Fraction of frame budget considered comfortably smooth for recovery. */
        const val HEALTHY_RATIO = 1.08
        /** Ignore huge single-frame stalls (screen unlock, pause, debugger) above this threshold. */
        const val MAX_VALID_FRAME_MS = 150.0
        private const val EMA_ALPHA = 0.15
    }

    var targetQuality: Int = initialQuality.coerceIn(MIN_QUALITY, MAX_QUALITY)
        private set

    var effectiveQuality: Int = targetQuality
        private set

    var avgFrameMs: Double = 1000.0 / 60.0
        private set

    private var lastFps: Int = 60
    private var warmupSec: Double = WARMUP_SEC
    private var overloadSec: Double = 0.0
    private var healthySec: Double = 0.0

    /** Resets timers and restores [effectiveQuality] to [quality] (e.g. on visibility resume or toggle). */
    fun reset(quality: Int = targetQuality, fps: Int = lastFps) {
        targetQuality = quality.coerceIn(MIN_QUALITY, MAX_QUALITY)
        effectiveQuality = targetQuality
        lastFps = fps.coerceIn(15, 144)
        avgFrameMs = 1000.0 / lastFps
        warmupSec = WARMUP_SEC
        overloadSec = 0.0
        healthySec = 0.0
    }

    /**
     * Advances the governor by one rendered frame.
     *
     * @param enabled whether automatic quality scaling is turned on.
     * @param desiredQuality the user's chosen ceiling (`0..2`).
     * @param targetFps active target frame rate (`30`, `60`, or `90`).
     * @param frameMs measured wall-clock time since the previous frame in milliseconds.
     * @param dt clamped frame step in seconds (`0..0.1`).
     * @param thermalThrottled true when Android reports severe thermal throttling.
     * @return the effective quality (`0..2`) to render at.
     */
    fun update(
        enabled: Boolean,
        desiredQuality: Int,
        targetFps: Int,
        frameMs: Double,
        dt: Double,
        thermalThrottled: Boolean = false
    ): Int {
        val clampedTarget = desiredQuality.coerceIn(MIN_QUALITY, MAX_QUALITY)
        val safeFps = targetFps.coerceIn(15, 144)
        val safeDt = if (dt.isFinite()) dt.coerceIn(0.0, 0.1) else 0.0

        if (!enabled) {
            targetQuality = clampedTarget
            effectiveQuality = clampedTarget
            lastFps = safeFps
            avgFrameMs = 1000.0 / safeFps
            overloadSec = 0.0
            healthySec = 0.0
            return effectiveQuality
        }

        if (clampedTarget != targetQuality) {
            targetQuality = clampedTarget
            // Never exceed the new user ceiling; if user raised it, start at their new choice with a fresh warmup.
            effectiveQuality = clampedTarget
            avgFrameMs = 1000.0 / safeFps
            warmupSec = WARMUP_SEC
            overloadSec = 0.0
            healthySec = 0.0
        }

        if (safeFps != lastFps) {
            lastFps = safeFps
            avgFrameMs = 1000.0 / safeFps
            warmupSec = WARMUP_SEC
            overloadSec = 0.0
            healthySec = 0.0
        }

        if (!frameMs.isFinite() || frameMs <= 0.0 || frameMs > MAX_VALID_FRAME_MS) {
            return effectiveQuality
        }

        val budgetMs = 1000.0 / safeFps
        if (warmupSec > 0.0) {
            warmupSec = (warmupSec - safeDt).coerceAtLeast(0.0)
            avgFrameMs = budgetMs
            return effectiveQuality
        }

        avgFrameMs += (frameMs - avgFrameMs) * EMA_ALPHA
        val overloaded = thermalThrottled || avgFrameMs > budgetMs * OVERLOAD_RATIO
        val healthy = !thermalThrottled && avgFrameMs <= budgetMs * HEALTHY_RATIO

        if (overloaded) {
            overloadSec += safeDt
            healthySec = 0.0
            if (overloadSec >= DOWN_HOLD_SEC && effectiveQuality > MIN_QUALITY) {
                effectiveQuality--
                overloadSec = 0.0
                healthySec = 0.0
                warmupSec = WARMUP_SEC
                avgFrameMs = budgetMs
            }
        } else if (healthy) {
            overloadSec = 0.0
            if (effectiveQuality < targetQuality) {
                healthySec += safeDt
                if (healthySec >= UP_HOLD_SEC) {
                    effectiveQuality++
                    healthySec = 0.0
                    warmupSec = WARMUP_SEC
                    avgFrameMs = budgetMs
                }
            } else {
                healthySec = 0.0
            }
        } else {
            // Middle deadband: neither overloaded nor comfortably clear; slowly bleed timers without flapping.
            overloadSec = (overloadSec - safeDt * 0.5).coerceAtLeast(0.0)
            healthySec = 0.0
        }

        return effectiveQuality
    }
}
