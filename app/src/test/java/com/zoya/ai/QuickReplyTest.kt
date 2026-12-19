package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickReplyTest {
    @Test fun cleansTagsAndMarkdown() {
        assertEquals("Haan bolo!", ZoyaQuickReply.clean("**Haan** bolo! [EMOTION:Cheerful]"))
    }
    @Test fun screenQuestions() {
        assertTrue(ZoyaQuickReply.aboutScreen("screen par kya likha hai"))
        assertTrue(ZoyaQuickReply.aboutScreen("isme kya chal raha hai"))
        assertFalse(ZoyaQuickReply.aboutScreen("tum kaisi ho"))
    }
    @Test fun voiceOff() {
        assertTrue(ScreenCommand.parse("zoya off") is ScreenCommand.Stop)
        assertTrue(ScreenCommand.parse("band karo") is ScreenCommand.Stop)
    }
}
