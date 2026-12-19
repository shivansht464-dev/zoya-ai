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
    @Test fun messages() {
        assertEquals(ScreenCommand.SendMessage("rahul", "kal milte hain"), p("Rahul ko message karo ki kal milte hain"))
        assertEquals(ScreenCommand.SendMessage("mummy", "main aa raha hoon"), p("Zoya mummy ko message bhejo main aa raha hoon"))
        assertEquals(ScreenCommand.SendMessage("rahul", "hello"), p("rahul ko hello bhejo"))
        assertEquals(ScreenCommand.SendMessage("rahul", "hi bhai"), p("whatsapp par rahul ko message karo hi bhai"))
        assertEquals(ScreenCommand.SendMessage("राहुल", "मैं आ रहा हूं"), p("ज़ोया राहुल को मैसेज करो कि मैं आ रहा हूं"))
        assertEquals(ScreenCommand.SendMessage("मम्मी", "खाना खा लिया"), p("मम्मी को खाना खा लिया भेज दो"))
        assertEquals(ScreenCommand.SendMessage(null, "ok done"), p("message bhejo ok done"))
        assertEquals(ScreenCommand.SendMessage(null, "good night"), p("good night likh kar bhejo"))
        assertNull((p("rahul ko call karo") as? ScreenCommand.SendMessage))
    }

    @Test fun searchOpenAndOpenIn() {
        assertEquals(ScreenCommand.SearchOpen("arijit singh"), p("arijit singh likh ke open karo"))
        assertEquals(ScreenCommand.SearchOpen("lofi"), p("lofi search karke chalao"))
        assertEquals(ScreenCommand.SearchOpen("lofi"), p("लोफी सर्च करके चलाओ".replace("लोफी", "lofi")))
        assertEquals(ScreenCommand.SearchOpen("lofi"), p("search karo lofi aur kholo"))
        assertEquals(ScreenCommand.OpenIn("whatsapp", "rahul"), p("WhatsApp mein Rahul ki chat kholo"))
        assertEquals(ScreenCommand.OpenIn("settings", "wifi"), p("settings mein wifi par click karo"))
        assertEquals(ScreenCommand.Click("login"), p("login par click karo"))
        assertEquals(ScreenCommand.ReadScreen, p("screen par kya hai"))
    }

    @Test fun calls() {
        assertEquals(ScreenCommand.Call("rahul"), p("Rahul ko call karo"))
        assertEquals(ScreenCommand.Call("mummy"), p("Zoya mummy ko phone lagao"))
        assertEquals(ScreenCommand.Call("राहुल"), p("राहुल को कॉल करो"))
        assertEquals(ScreenCommand.Call("rahul", true), p("rahul ko video call karo"))
        assertEquals(ScreenCommand.Call("papa"), p("call papa"))
        assertEquals(ScreenCommand.Call("9876543210"), p("9876543210 par call karo"))
    }

    @Test fun appSearch() {
        assertEquals(ScreenCommand.AppSearch("youtube", "arijit ke gaane", true), p("YouTube par Arijit ke gaane chalao"))
        assertEquals(ScreenCommand.AppSearch("youtube", "lofi", true), p("lofi youtube pe lagao"))
        assertEquals(ScreenCommand.AppSearch("youtube", "comedy video", false), p("youtube kholo aur comedy video search karo"))
        assertEquals(ScreenCommand.AppSearch("google", "aaj ka mausam", false), p("google pe aaj ka mausam search karo"))
        assertEquals(ScreenCommand.AppSearch("youtube", "kesariya", true), p("यूट्यूब पर kesariya चलाओ"))
        assertEquals(ScreenCommand.AppSearch("youtube", "cricket", false), p("youtube par search karo cricket"))
    }

    @Test fun messagesStillWork() {
        assertEquals(ScreenCommand.SendMessage("rahul", "main aa raha hoon"), p("Rahul ko message bhejo ki main aa raha hoon"))
        assertEquals(ScreenCommand.SendMessage("rahul", "kal milte hain"), p("whatsapp par rahul ko message karo ki kal milte hain"))
    }

    // Exact lines from a phone test video (Hindi recognizer output).
    @Test fun phoneVideoCommands() {
        assertEquals(ScreenCommand.ClickNth(1), p("फर्स्ट चैट ओपन करो"))
        assertEquals(ScreenCommand.OpenApp("youtube"), p("ठीक है यूट्यूब ओपन कर दो"))
        assertEquals(ScreenCommand.OpenApp("whatsapp"), p("ok zoya whatsapp kholo"))
        assertEquals(ScreenCommand.AppSearch("youtube", "मिस्टर इंडियन हैकर", true), p("मिस्टर इंडियन हैकर सर्च करके प्ले करो फर्स्ट वीडियो"))
        assertEquals(ScreenCommand.AppSearch("youtube", "Mr Indian Hacker", true), p("Mr Indian Hacker search karke play karo first video"))
        assertEquals(ScreenCommand.ClickNth(1), p("पहला वीडियो चलाओ"))
        assertEquals(ScreenCommand.Call("rahul", false), p("acha rahul ko call karo"))
        assertNull(p("theek hai"))
    }
}
