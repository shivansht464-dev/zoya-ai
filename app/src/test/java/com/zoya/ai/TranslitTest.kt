package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslitTest {
    @Test fun hindiNamesMatchEnglishLabels() {
        assertTrue(ScreenMatch.score("Rahul", "राहुल") >= 60)
        assertTrue(ScreenMatch.score("Rohit Sharma", "रोहित") >= 60)
        assertTrue(ScreenMatch.score("Mummy", "मम्मी") >= 60)
        assertTrue(ScreenMatch.score("Settings", "सेटिंग्स") >= 60)
        assertTrue(ScreenMatch.score("Subscribe", "सब्सक्राइब") >= 60)
        assertTrue(ScreenMatch.score("Rohith", "rohit") >= 60)
        assertEquals(0, ScreenMatch.score("Ramesh", "राहुल"))
        assertEquals(0, ScreenMatch.score("Archived", "राहुल"))
        assertEquals(100, ScreenMatch.score("Login", "login"))
    }

    @Test fun toLatin() {
        assertEquals("raahul", Translit.toLatin("राहुल"))
        assertEquals("fon", Translit.toLatin("फ़ोन"))
    }
}

class MessageSenderTest {
    @Test fun whatsappNumbers() {
        assertEquals("919876543210", MessageSender.waNumber("98765 43210"))
        assertEquals("919876543210", MessageSender.waNumber("09876543210"))
        assertEquals("919876543210", MessageSender.waNumber("+91 98765-43210"))
    }
}
