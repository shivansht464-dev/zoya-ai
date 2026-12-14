package com.zoya.ai

import java.text.Normalizer

/**
 * Voice commands for screen control ("neeche scroll karo", "login par click
 * karo", "peeche jao", "hello likho"). Pure Kotlin so it is unit tested.
 */
sealed class ScreenCommand {
    enum class Dir { UP, DOWN, LEFT, RIGHT }
    data class Scroll(val dir: Dir) : ScreenCommand()
    data class Click(val target: String) : ScreenCommand()
    data class ClickNth(val index: Int) : ScreenCommand()
    data class Type(val text: String) : ScreenCommand()
    data class Search(val query: String) : ScreenCommand()
    data class OpenApp(val name: String) : ScreenCommand()
    object Back : ScreenCommand()
    object Home : ScreenCommand()
    object Recents : ScreenCommand()
    object Stop : ScreenCommand()
    /** "screen par kya hai", "kiska message khula hai", "ye padho" */
    object ReadScreen : ScreenCommand()

    companion object {
        private val devanagari = listOf(
            "स्क्रॉल" to "scroll", "स्क्रोल" to "scroll", "नीचे" to "neeche", "निचे" to "neeche",
            "ऊपर" to "upar", "उपर" to "upar", "क्लिक" to "click", "टैप" to "tap", "दबाओ" to "dabao",
            "दबा दो" to "dabao", "पीछे" to "peeche", "वापस" to "wapas", "बैक" to "back", "होम" to "home",
            "लिखो" to "likho", "लिख दो" to "likho", "टाइप" to "type", "सर्च" to "search", "खोलो" to "kholo",
            "ओपन" to "open", "बंद" to "band", "रुको" to "ruko", "रुक" to "ruk", "जाओ" to "jao",
            "करो" to "karo", "कर दो" to "kar do", "कर" to "kar", "पर" to "par", "पे" to "pe", "को" to "ko",
            "दाएं" to "right", "दाईं" to "right", "बाएं" to "left", "बाईं" to "left", "राइट" to "right",
            "लेफ्ट" to "left", "पहले" to "pehle", "पहला" to "pehla", "दूसरे" to "doosre", "दूसरा" to "doosra",
            "तीसरे" to "teesre", "तीसरा" to "teesra", "चौथे" to "chauthe", "चौथा" to "chautha",
            "वाले" to "wale", "वाला" to "wala", "वीडियो" to "video", "रिजल्ट" to "result",
            "ज़ोया" to "zoya", "जोया" to "zoya", "प्लीज" to "please", "और" to "aur", "थोड़ा" to "thoda",
            "स्टॉप" to "stop", "रीसेंट" to "recent", "स्क्रीन" to "screen",
            "किसका" to "kiska", "किसकी" to "kiski", "मैसेज" to "message", "खुला" to "khula", "खुली" to "khuli",
            "क्या" to "kya", "लिखा" to "likha", "पढ़ो" to "padho", "पढ़ कर" to "padh kar", "सुनाओ" to "sunao",
            "मेरे" to "mere", "सामने" to "saamne", "ये" to "ye", "यह" to "ye", "है" to "hai", "चैट" to "chat",
            "व्हाट्सएप" to "whatsapp", "व्हाट्सऐप" to "whatsapp", "यूट्यूब" to "youtube", "इंस्टाग्राम" to "instagram",
            "फेसबुक" to "facebook", "क्रोम" to "chrome", "कैमरा" to "camera", "गैलरी" to "gallery",
            "सेटिंग्स" to "settings", "सेटिंग" to "settings", "प्ले स्टोर" to "play store", "मैप्स" to "maps",
            "मैप" to "maps", "टेलीग्राम" to "telegram", "जीमेल" to "gmail", "कैलकुलेटर" to "calculator",
            "फोन" to "phone", "फ़ोन" to "phone", "स्नैपचैट" to "snapchat", "स्पॉटिफाई" to "spotify",
            "खोल दो" to "kholo", "खोलो" to "kholo", "खोलोगे" to "kholo", "खोल" to "khol", "पढ़" to "padh", "पढ" to "padh",
            "पहली" to "pehli", "दूसरी" to "doosri", "तीसरी" to "teesri", "चौथी" to "chauthi", "पांचवा" to "paanchva", "पाँचवा" to "paanchva",
            "वाली" to "wali", "की" to "ki", "का" to "ka", "फोटो" to "photo", "गाना" to "gaana", "रील" to "reel", "बटन" to "button"
        )

        fun normalize(raw: String): String {
            var t = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase().trim()
            for ((k, v) in devanagari) t = t.replace(Normalizer.normalize(k, Normalizer.Form.NFKC), v)
            t = t.replace(Regex("[।,!?.]+"), " ").replace(Regex("\\s+"), " ").trim()
            t = t.replace(Regex("^(hey |ok |hi )?zoya\\s+"), "")
                .replace(Regex("\\s*please$"), "").replace(Regex("^please\\s*"), "").trim()
            t = t.replace(Regex("\\b(?:open karoge|open kar doge|open kardo|open kar do|open kar dijiye|open karo na|khol do|khol dijiye|khologe|khol dena)$"), "kholo")
            return t
        }

        private const val DO = "(?:\\s+(?:karo|kar do|kardo|kar|jao|chalo|do))?"
        private val ordinals = mapOf(
            "pehla" to 1, "pehle" to 1, "first" to 1, "1st" to 1, "ek" to 1, "1" to 1,
            "doosra" to 2, "doosre" to 2, "dusra" to 2, "dusre" to 2, "second" to 2, "2nd" to 2, "do" to 2, "2" to 2,
            "teesra" to 3, "teesre" to 3, "tisra" to 3, "tisre" to 3, "third" to 3, "3rd" to 3, "teen" to 3, "3" to 3,
            "chautha" to 4, "chauthe" to 4, "fourth" to 4, "4th" to 4, "char" to 4, "4" to 4,
            "pehli" to 1, "pahli" to 1, "pahla" to 1, "pahle" to 1, "doosri" to 2, "dusri" to 2, "teesri" to 3, "tisri" to 3,
            "chauthi" to 4, "paanchva" to 5, "panchva" to 5, "paanchvi" to 5, "fifth" to 5, "5th" to 5, "paanch" to 5, "5" to 5,
            "last" to -1, "aakhri" to -1, "akhri" to -1
        )
        private const val NOUN = "(?:video|videos|result|option|link|item|post|chat|chats|message|msg|contact|photo|image|pic|song|gaana|gana|reel|button|row|card|channel|app|story|email|mail|notification|group)"
        private const val CLICK = "(?:click|tap|dabao|press|touch)"

        fun parse(raw: String?): ScreenCommand? {
            val s = normalize(raw ?: "")
            if (s.isEmpty()) return null
            var m: MatchResult?

            if (Regex("^(?:screen control\\s+|listening\\s+|sunna\\s+)?(?:band karo|band kar do|band|ruk jao|stop|stop listening|chup ho jao)$").matches(s)) return Stop
            if (Regex("^(?:go\\s+)?(?:peeche|wapas|back)$DO$").matches(s)) return Back
            if (Regex("^(?:go\\s+)?home(?:\\s+screen)?(?:\\s+par)?$DO$").matches(s)) return Home
            if (Regex("^recent(?:s| apps)?$DO$").matches(s)) return Recents

            if (Regex("(?:screen|scrin)\\s+(?:par|pe|mein|me)\\s+kya|kiska message|kiski chat|kiska chat|kya likha hai|^(?:ye|screen)\\s+(?:padho|padh kar sunao)$|^padh kar sunao$|^screen padho$").containsMatchIn(s)) return ReadScreen

            // Scroll: "neeche scroll karo", "scroll down", "aur neeche", "upar jao"
            if (s.contains("scroll") || Regex("^(?:aur\\s+|thoda\\s+)*(?:neeche|upar)$DO$").matches(s)) {
                val dir = when {
                    Regex("\\b(upar|up|top)\\b").containsMatchIn(s) -> Dir.UP
                    Regex("\\b(left|baaye|baye)\\b").containsMatchIn(s) -> Dir.LEFT
                    Regex("\\b(right|daaye|daye)\\b").containsMatchIn(s) -> Dir.RIGHT
                    else -> Dir.DOWN
                }
                if (s.split(" ").size <= 6 ||
                    Regex("^(?:aur\\s+|thoda\\s+)*(?:neeche|upar)$DO$").matches(s)) return Scroll(dir)
            }

            // Ordinal click: "pehle video par click karo", "doosra result kholo"
            m = Regex("^(\\S+)\\s+(?:(?:wala|wale|wali|number|no|nambar)\\s+)?(?:$NOUN\\s+)?(?:(?:wala|wale|wali)\\s+)?(?:(?:par|pe|ko|on)\\s+)?(?:$CLICK|kholo|open|khol)$DO$").find(s)
            if (m != null) ordinals[m.groupValues[1]]?.let { return ClickNth(it) }
            // "click on first chat", "open the second video"
            m = Regex("^(?:$CLICK|open)(?:\\s+(?:karo|kar do))?\\s+(?:on\\s+)?(?:the\\s+)?(\\S+)\\s+(?:$NOUN|wala|wale|wali|one)$").find(s)
            if (m != null) ordinals[m.groupValues[1]]?.let { return ClickNth(it) }
            // "Rahul ki chat kholo", "Mummy ka message kholo" -> tap that name
            m = Regex("^(.+?)\\s+(?:ki|ka|ke)\\s+(?:chat|message|msg|group|profile|video|photo)\\s+(?:(?:par|pe|ko)\\s+)?(?:kholo|open|khol|$CLICK)$DO$").find(s)
            if (m != null) return Click(m.groupValues[1].trim())

            // Click by text: "login par click karo", "click on login", "subscribe dabao"
            m = Regex("^(.+?)\\s+(?:par|pe|ko|on)\\s+$CLICK$DO$").find(s)
                ?: Regex("^$CLICK(?:\\s+(?:karo|kar do))?\\s+(?:on\\s+)?(.+)$").find(s)
                ?: Regex("^(.+?)\\s+(?:dabao|tap karo|click karo)$").find(s)
            if (m != null) {
                val target = m.groupValues[1].trim()
                if (target.isNotEmpty()) return Click(target)
            }

            m = Regex("^(?:likho|type karo|type)\\s+(.+)$").find(s) ?: Regex("^(.+?)\\s+(?:likho|type karo|type kar do)$").find(s)
            if (m != null) return Type(m.groupValues[1].trim())

            m = Regex("^(.+?)\\s+search(?:\\s+(?:karo|kar do|kardo))?$").find(s) ?: Regex("^search(?:\\s+karo)?\\s+(.+)$").find(s)
            if (m != null) return Search(m.groupValues[1].trim())

            m = Regex("^(.+?)\\s+(?:kholo|open karo|open kar do|chalu karo)$").find(s) ?: Regex("^open\\s+(.+)$").find(s)
            if (m != null) {
                val name = m.groupValues[1].removeSuffix(" app").trim()
                if (name.isNotEmpty() && name != "screen control") return OpenApp(name)
            }
            return null
        }
    }
}
