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
            "स्टॉप" to "stop", "रीसेंट" to "recent", "स्क्रीन" to "screen"
        )

        fun normalize(raw: String): String {
            var t = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase().trim()
            for ((k, v) in devanagari) t = t.replace(k, v)
            t = t.replace(Regex("[।,!?.]+"), " ").replace(Regex("\\s+"), " ").trim()
            t = t.replace(Regex("^(hey |ok |hi )?zoya\\s+"), "")
                .replace(Regex("\\s*please$"), "").replace(Regex("^please\\s*"), "").trim()
            return t
        }

        private const val DO = "(?:\\s+(?:karo|kar do|kardo|kar|jao|chalo|do))?"
        private val ordinals = mapOf(
            "pehla" to 1, "pehle" to 1, "first" to 1, "1st" to 1, "ek" to 1, "1" to 1,
            "doosra" to 2, "doosre" to 2, "dusra" to 2, "dusre" to 2, "second" to 2, "2nd" to 2, "do" to 2, "2" to 2,
            "teesra" to 3, "teesre" to 3, "tisra" to 3, "tisre" to 3, "third" to 3, "3rd" to 3, "teen" to 3, "3" to 3,
            "chautha" to 4, "chauthe" to 4, "fourth" to 4, "4th" to 4, "char" to 4, "4" to 4
        )
        private const val CLICK = "(?:click|tap|dabao|press|touch)"

        fun parse(raw: String?): ScreenCommand? {
            val s = normalize(raw ?: "")
            if (s.isEmpty()) return null
            var m: MatchResult?

            if (Regex("^(?:screen control\\s+|listening\\s+|sunna\\s+)?(?:band karo|band kar do|band|ruk jao|stop|stop listening|chup ho jao)$").matches(s)) return Stop
            if (Regex("^(?:go\\s+)?(?:peeche|wapas|back)$DO$").matches(s)) return Back
            if (Regex("^(?:go\\s+)?home(?:\\s+screen)?(?:\\s+par)?$DO$").matches(s)) return Home
            if (Regex("^recent(?:s| apps)?$DO$").matches(s)) return Recents

            // Scroll: "neeche scroll karo", "scroll down", "aur neeche", "upar jao"
            if (s.contains("scroll") || Regex("^(?:aur\\s+|thoda\\s+)*(?:neeche|upar)$DO$").matches(s)) {
                val dir = when {
                    Regex("\\b(upar|up|top)\\b").containsMatchIn(s) -> Dir.UP
                    Regex("\\b(left|baaye|baye)\\b").containsMatchIn(s) -> Dir.LEFT
                    Regex("\\b(right|daaye|daye)\\b").containsMatchIn(s) -> Dir.RIGHT
                    else -> Dir.DOWN
                }
                if (Regex("^(?:aur\\s+|thoda\\s+)*(?:(?:neeche|upar|up|down|left|right)\\s+)?scroll(?:\\s+(?:neeche|upar|up|down|left|right))?$DO$").matches(s) ||
                    Regex("^(?:aur\\s+|thoda\\s+)*(?:neeche|upar)$DO$").matches(s)) return Scroll(dir)
            }

            // Ordinal click: "pehle video par click karo", "doosra result kholo"
            m = Regex("^(\\S+)\\s+(?:wala|wale|wali|number|no)?\\s*(?:video|result|option|link|item|post|wala|wale)?\\s*(?:(?:par|pe|ko)\\s+)?(?:$CLICK|kholo|open)$DO$").find(s)
            if (m != null) ordinals[m.groupValues[1]]?.let { return ClickNth(it) }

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
