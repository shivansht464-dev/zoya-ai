package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class VadStateMachineTest {

    @Test
    fun shortNoiseBlipDoesNotTriggerSpeech() {
        val events = mutableListOf<VadEvent>()
        val vad = VadStateMachine(
            VadConfig(frameMs = 30, minSpeechMs = 150, hangoverMs = 300)
        ) { events += it }

        repeat(2) { vad.process(true) }
        repeat(5) { vad.process(false) }

        assertEquals(emptyList<VadEvent>(), events)
        assertEquals(VadState.SILENCE, vad.state)
    }

    @Test
    fun speechStartAndEndAreEmittedCorrectly() {
        val events = mutableListOf<VadEvent>()
        val vad = VadStateMachine(
            VadConfig(frameMs = 30, minSpeechMs = 90, hangoverMs = 90)
        ) { events += it }

        repeat(3) { vad.process(true) }
        repeat(3) { vad.process(false) }

        assertEquals(
            listOf(VadEvent.SpeechStart, VadEvent.SpeechEnd),
            events
        )
    }

    @Test
    fun briefPauseInsideSpeechIsBridgedByHangover() {
        val events = mutableListOf<VadEvent>()
        val vad = VadStateMachine(
            VadConfig(frameMs = 30, minSpeechMs = 60, hangoverMs = 300)
        ) { events += it }

        repeat(2) { vad.process(true) }
        repeat(3) { vad.process(false) }
        vad.process(true)
        repeat(12) { vad.process(false) }

        assertEquals(
            listOf(VadEvent.SpeechStart, VadEvent.SpeechEnd),
            events
        )
    }

    @Test
    fun resetReturnsStateToSilenceWithoutEmittingEnd() {
        val events = mutableListOf<VadEvent>()
        val vad = VadStateMachine(VadConfig(minSpeechMs = 30)) { events += it }

        vad.process(true)
        vad.reset()

        assertEquals(VadState.SILENCE, vad.state)
        assertEquals(listOf(VadEvent.SpeechStart), events)
    }
}
