package com.zoya.ai

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EchoTest {
    private val said = "Arre wah Aman, aaj toh tum bahut khush lag rahe ho! Kya hua batao na?"

    @Test fun ownVoiceIsEcho() {
        assertTrue(ZoyaListenService.isEcho("aaj toh tum bahut khush lag rahe ho", said))
        assertTrue(ZoyaListenService.isEcho("kya hua batao na", said))
    }

    @Test fun userReplyIsNotEcho() {
        assertFalse(ZoyaListenService.isEcho("mera promotion ho gaya", said))
        assertFalse(ZoyaListenService.isEcho("haan", said))
        assertFalse(ZoyaListenService.isEcho("WhatsApp kholo", said))
    }
}
