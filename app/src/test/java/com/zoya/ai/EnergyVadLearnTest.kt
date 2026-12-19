package com.zoya.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnergyVadLearnTest {
    private fun frame(level: Int) = ShortArray(480) { i -> if (i % 2 == 0) level.toShort() else (-level).toShort() }

    @Test fun herOwnVoiceBecomesBackground() {
        val vad = EnergyVad(multiplier = 2.6)
        // Zoya's voice from the speaker, with quiet gaps between words.
        repeat(30) { vad.learn(frame(if (it % 3 == 0) 200 else 2000), 480) }
        assertFalse(vad.isSpeech(frame(2000), 480))   // her echo: ignored
        assertFalse(vad.isSpeech(frame(2600), 480))
        assertTrue(vad.isSpeech(frame(9000), 480))    // the user talking close to the phone
    }
}
