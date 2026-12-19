package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AckLineTest {
    @Test fun variesAndNamesTheApp() {
        assertEquals("Lo, Whatsapp khol diya.", ZoyaQuickReply.ackLine("open", "whatsapp", 0))
        assertNotEquals(ZoyaQuickReply.ackLine("open", "youtube", 0), ZoyaQuickReply.ackLine("open", "youtube", 1))
        assertNull(ZoyaQuickReply.ackLine("unknown", "", 0))
        for (k in listOf("open", "click", "back", "play", "fail")) for (i in 0..5) {
            val l = ZoyaQuickReply.ackLine(k, "x", i)!!
            assertTrue(l.length <= 80 && !l.contains("madad"))
        }
    }

    @Test fun fillersAreShortAndVaried() {
        val all = (0..5).map { ZoyaQuickReply.fillerLine(it) }.toSet()
        assertEquals(6, all.size)
        assertTrue(all.all { it.length <= 22 })
    }
}
