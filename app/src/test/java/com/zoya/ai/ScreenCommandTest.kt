package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenCommandTest {
    private fun p(s: String) = ScreenCommand.parse(s)

    @Test fun scroll() {
        assertEquals(ScreenCommand.Scroll(ScreenCommand.Dir.DOWN), p("neeche scroll karo"))
        assertEquals(ScreenCommand.Scroll(ScreenCommand.Dir.DOWN), p("नीचे स्क्रॉल करो"))
        assertEquals(ScreenCommand.Scroll(ScreenCommand.Dir.UP), p("upar scroll karo"))
        assertEquals(ScreenCommand.Scroll(ScreenCommand.Dir.UP), p("ऊपर जाओ"))
        assertEquals(ScreenCommand.Scroll(ScreenCommand.Dir.DOWN), p("Zoya scroll down"))
        assertEquals(ScreenCommand.Scroll(ScreenCommand.Dir.DOWN), p("aur neeche"))
    }

    @Test fun click() {
        assertEquals(ScreenCommand.Click("wikipedia"), p("Wikipedia par click karo"))
        assertEquals(ScreenCommand.Click("subscribe"), p("सब्सक्राइब पर क्लिक करो".replace("सब्सक्राइब", "subscribe")))
        assertEquals(ScreenCommand.Click("login"), p("click on login"))
        assertEquals(ScreenCommand.ClickNth(1), p("pehle video par click karo"))
        assertEquals(ScreenCommand.ClickNth(2), p("doosra result kholo"))
        assertEquals(ScreenCommand.ClickNth(1), p("पहले वाले पर क्लिक करो"))
    }

    @Test fun ordinalChatsAndNames() {
        assertEquals(ScreenCommand.ClickNth(1), p("first chat ko click karo"))
        assertEquals(ScreenCommand.ClickNth(1), p("pehli chat kholo"))
        assertEquals(ScreenCommand.ClickNth(1), p("पहली चैट पर क्लिक करो"))
        assertEquals(ScreenCommand.ClickNth(2), p("doosri chat par tap karo"))
        assertEquals(ScreenCommand.ClickNth(1), p("click on first chat"))
        assertEquals(ScreenCommand.ClickNth(3), p("teesra video kholo"))
        assertEquals(ScreenCommand.ClickNth(-1), p("last message par click karo"))
        assertEquals(ScreenCommand.Click("rahul"), p("Rahul ki chat kholo"))
        assertEquals(ScreenCommand.Click("mummy"), p("mummy ka message kholo"))
    }

    @Test fun navigationAndText() {
        assertEquals(ScreenCommand.Back, p("peeche jao"))
        assertEquals(ScreenCommand.Back, p("वापस जाओ"))
        assertEquals(ScreenCommand.Home, p("home screen par jao"))
        assertEquals(ScreenCommand.Stop, p("band karo"))
        assertEquals(ScreenCommand.Type("hello bhai"), p("likho hello bhai"))
        assertEquals(ScreenCommand.Search("doomsday cast"), p("doomsday cast search karo"))
        assertEquals(ScreenCommand.OpenApp("chrome"), p("Chrome kholo"))
    }

    @Test fun looseScrollAndAppsAndReading() {
        assertEquals(ScreenCommand.Scroll(ScreenCommand.Dir.DOWN), p("थोड़ा स्क्रोल karo नीचे"))
        assertEquals(ScreenCommand.Back, p("बैक karo"))
        assertEquals(ScreenCommand.OpenApp("whatsapp"), p("व्हाट्सएप open karoge"))
        assertEquals(ScreenCommand.OpenApp("whatsapp"), p("व्हाट्सएप खोलो"))
        assertEquals(ScreenCommand.OpenApp("settings"), p("settings khol do"))
        assertEquals(ScreenCommand.ReadScreen, p("मेरे सामने किसका मैसेज खुला है"))
        assertEquals(ScreenCommand.ReadScreen, p("screen par kya hai"))
        assertEquals(ScreenCommand.ReadScreen, p("ये पढ़ कर सुनाओ"))
    }

    @Test fun ignoresNormalTalk() {
        assertNull(p("aaj mausam kaisa hai"))
        assertNull(p(""))
        assertNull(p("main theek hoon"))
    }
}
