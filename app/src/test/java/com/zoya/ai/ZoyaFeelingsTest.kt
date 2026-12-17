package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class ZoyaFeelingsTest {
    @Test fun readsFeelings() {
        assertEquals(ZoyaFeelings.Feeling.SAD, ZoyaFeelings.of("Sorry yaar, mujhe bura laga sunke"))
        assertEquals(ZoyaFeelings.Feeling.LOVE, ZoyaFeelings.of("Main tumhe bahut miss kar rahi thi ❤"))
        assertEquals(ZoyaFeelings.Feeling.EXCITED, ZoyaFeelings.of("Arre wah! Zabardast news hai"))
        assertEquals(ZoyaFeelings.Feeling.HAPPY, ZoyaFeelings.of("Haha, tum bhi na 😄"))
        assertEquals(ZoyaFeelings.Feeling.CARING, ZoyaFeelings.of("Apna dhyan rakhna, thoda aaram karo"))
        assertEquals(ZoyaFeelings.Feeling.CALM, ZoyaFeelings.of("YouTube khol rahi hoon"))
        assertEquals(ZoyaFeelings.Feeling.HAPPY, ZoyaFeelings.of("मुझे बहुत खुशी हुई"))
        assertEquals(ZoyaFeelings.Feeling.ANGRY, ZoyaFeelings.of("Hmph, mujhe tum par gussa aa raha hai 😠"))
        assertEquals(ZoyaFeelings.Feeling.ANGRY, ZoyaFeelings.ofUser("kya bakwas hai yaar"))
        assertEquals(null, ZoyaFeelings.ofUser("aaj mausam kaisa hai"))
    }
}
