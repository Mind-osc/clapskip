package com.clapskip.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Detects a double clap in a stream of 16-bit mono PCM frames.
 *
 * A clap = sudden loud onset (well above the running noise floor), with lots of
 * high-frequency energy, that dies out quickly. Sustained sounds (music, speech)
 * don't die out fast, so they are rejected.
 * Double clap = two claps 120–700 ms apart.
 */
class ClapDetector(
    private val sampleRate: Int,
    private val onClap: () -> Unit,
    private val onDoubleClap: () -> Unit,
) {
    /** 1 (strict) .. 10 (very sensitive) */
    @Volatile var sensitivity: Int = 6

    private var noiseFloor = 300.0
    private var candidateRms = 0.0
    private var candidateTimeMs = -1L
    private var lastClapMs = -10_000L
    private var lastTriggerMs = -10_000L
    private var lastOnsetMs = -10_000L
    private var clockMs = 0L

    /** last frame level 0..1 for the UI meter */
    @Volatile var level: Float = 0f

    fun process(buf: ShortArray, n: Int) {
        if (n <= 0) return
        val frameMs = n * 1000L / sampleRate
        clockMs += frameMs

        var sum = 0.0
        var diffSum = 0.0
        var peak = 0
        var prev = buf[0].toInt()
        for (i in 0 until n) {
            val s = buf[i].toInt()
            sum += s.toDouble() * s
            val d = s - prev
            diffSum += d.toDouble() * d
            prev = s
            val a = abs(s)
            if (a > peak) peak = a
        }
        val rms = sqrt(sum / n)
        val diffRms = sqrt(diffSum / n)
        level = (rms / 8000.0).coerceIn(0.0, 1.0).toFloat()

        // Confirm a pending candidate: the sound must have died down quickly.
        if (candidateTimeMs >= 0) {
            val age = clockMs - candidateTimeMs
            if (rms < candidateRms * 0.45) {
                candidateTimeMs = -1
                registerClap()
            } else if (age > 110) {
                candidateTimeMs = -1 // too long -> not a clap
            }
        }

        val s = sensitivity.coerceIn(1, 10)
        val factor = 14.0 - s          // 13x (strict) .. 4x (sensitive) above floor
        val minAbs = 4200.0 - s * 300  // 3900 .. 1200
        val minPeak = 16000 - s * 1000 // 15000 .. 6000

        val isOnset = rms > max(minAbs, noiseFloor * factor) &&
            peak > minPeak &&
            diffRms > rms * 0.35 &&       // broadband / sharp (claps are bright)
            clockMs - lastOnsetMs > 90

        if (isOnset && candidateTimeMs < 0) {
            candidateTimeMs = clockMs
            candidateRms = rms
            lastOnsetMs = clockMs
        }

        // Update noise floor only with non-onset frames (slow attack, faster release).
        if (!isOnset) {
            noiseFloor = if (rms > noiseFloor) noiseFloor * 0.97 + rms * 0.03
            else noiseFloor * 0.85 + rms * 0.15
            noiseFloor = max(noiseFloor, 80.0)
        }
    }

    private fun registerClap() {
        val now = clockMs
        if (now - lastTriggerMs < 1200) return // cooldown after a skip
        onClap()
        val gap = now - lastClapMs
        if (gap in 120..700) {
            lastTriggerMs = now
            lastClapMs = -10_000L
            onDoubleClap()
        } else {
            lastClapMs = now
        }
    }
}
