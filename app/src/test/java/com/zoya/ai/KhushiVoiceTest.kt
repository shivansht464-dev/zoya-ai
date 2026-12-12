package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KhushiVoiceTest {
    @Test
    fun splitsSentencesAndMergesShortOnes() {
        val parts = KhushiVoice.splitSentences("Haan jaan. Main abhi Rahul ko message bhej rahi hoon! Tum chinta mat karo.")
        assertTrue(parts.isNotEmpty())
        assertTrue(parts.first().startsWith("Haan jaan."))
        assertEquals(2, parts.size)
    }

    @Test
    fun removesActionTagsAndMarkdown() {
        val parts = KhushiVoice.splitSentences("**Theek hai** [EMOTION:happy] gaana chala rahi hoon.")
        assertEquals(listOf("Theek hai gaana chala rahi hoon."), parts)
    }

    @Test
    fun emptyTextGivesNothing() {
        assertTrue(KhushiVoice.splitSentences("   ").isEmpty())
    }
}
