package com.zoya.ai

import kotlin.math.sqrt

/**
 * Lightweight RMS energy classifier. This is a starter classifier, not a
 * replacement for WebRTC VAD or Silero VAD in noisy production environments.
 */
class EnergyVad(
    private val multiplier: Double = 3.0,
    initialNoiseFloor: Double = 300.0,
    private val adaptRate: Double = 0.02
) {
    private var noiseFloor = initialNoiseFloor

    init {
        require(multiplier > 0.0) { "multiplier must be positive" }
        require(initialNoiseFloor > 0.0) { "initialNoiseFloor must be positive" }
        require(adaptRate in 0.0..1.0) { "adaptRate must be between 0 and 1" }
    }

    /**
     * Learns the background level quickly, without classifying. Used while
     * Zoya herself is talking, so her own voice from the speaker becomes the
     * "background" and only a louder, closer voice (the user) counts.
     */
    fun learn(samples: ShortArray, length: Int) {
        if (length <= 0) return
        var sumSq = 0.0
        for (i in 0 until length) { val s = samples[i].toDouble(); sumSq += s * s }
        val rms = sqrt(sumSq / length)
        // Lean towards the loud parts of her voice, not the gaps between words.
        noiseFloor = if (rms > noiseFloor) noiseFloor * 0.7 + rms * 0.3 else noiseFloor * 0.97 + rms * 0.03
        noiseFloor = noiseFloor.coerceAtLeast(50.0)
    }

    val floor: Double get() = noiseFloor

    fun isSpeech(samples: ShortArray, length: Int): Boolean {
        require(length in 0..samples.size) { "length must be within the samples array" }
        if (length == 0) return false

        var sumSq = 0.0
        for (i in 0 until length) {
            val sample = samples[i].toDouble()
            sumSq += sample * sample
        }
        val rms = sqrt(sumSq / length)

        val speech = rms > noiseFloor * multiplier
        if (!speech) {
            // Adapt only during frames currently classified as non-speech.
            noiseFloor = (noiseFloor * (1.0 - adaptRate) + rms * adaptRate)
                .coerceAtLeast(50.0)
        }
        return speech
    }
}
