package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenGateTest {
    @Test fun activeWindow() {
        val now = 1_000_000L
        assertTrue(ZoyaListenService.conversationActive(now, now + 5, 0, 0, 0))
        assertTrue(ZoyaListenService.conversationActive(now, 0, now - 5_000, 0, 0))
        assertTrue(ZoyaListenService.conversationActive(now, 0, 0, now - 19_000, 0))
        assertTrue(ZoyaListenService.conversationActive(now, 0, 0, 0, now + 3_000))
        assertFalse(ZoyaListenService.conversationActive(now, 0, now - 60_000, now - 21_000, 0))
    }

    @Test fun clippedWake() {
        assertEquals("zoya व्हाट्सएप खोलो", ZoyaListenService.restoreClippedWake("या व्हाट्सएप खोलो"))
        assertEquals("zoya whatsapp kholo", ZoyaListenService.restoreClippedWake("oya, whatsapp kholo"))
        assertEquals("यार क्या हाल", ZoyaListenService.restoreClippedWake("यार क्या हाल"))
        assertEquals("yaar kya haal", ZoyaListenService.restoreClippedWake("yaar kya haal"))
    }
}
