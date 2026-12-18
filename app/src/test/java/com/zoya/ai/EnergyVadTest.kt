package com.zoya.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyVadTest {

    @Test
    fun emptyFrameIsNotSpeech() {
        val vad = EnergyVad()
        assertFalse(vad.isSpeech(shortArrayOf(), 0))
    }

    @Test
    fun loudFrameIsClassifiedAsSpeech() {
        val vad = EnergyVad(multiplier = 2.0, initialNoiseFloor = 100.0)
        val frame = ShortArray(480) { 1200 }
        assertTrue(vad.isSpeech(frame, frame.size))
    }

    @Test
    fun quietFramesAdaptNoiseFloor() {
        val vad = EnergyVad(multiplier = 1.1, initialNoiseFloor = 300.0)
        val quiet = ShortArray(480) { 20 }
        repeat(20) { assertFalse(vad.isSpeech(quiet, quiet.size)) }

        // After the floor adapts downward, moderate speech should be detected.
        val moderate = ShortArray(480) { 250 }
        assertTrue(vad.isSpeech(moderate, moderate.size))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsLengthOutsideArray() {
        EnergyVad().isSpeech(shortArrayOf(1, 2), 3)
    }
}
