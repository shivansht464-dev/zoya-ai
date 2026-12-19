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
    /** "Rahul ko message karo ki kal milte hain"; contact null = the chat open on screen. */
    data class SendMessage(val contact: String?, val text: String) : ScreenCommand()
    /** "arijit singh likh ke open karo": type in the search box, then open the result. */
    data class SearchOpen(val query: String) : ScreenCommand()
    /** "WhatsApp mein Rahul ki chat kholo": open the app, then tap that name. */
    data class OpenIn(val app: String, val target: String) : ScreenCommand()
    /** "Rahul ko call karo", "mummy ko phone lagao", "Rahul ko video call karo". */
    data class Call(val contact: String, val video: Boolean = false) : ScreenCommand()
    /** "YouTube par Arijit ke gaane chalao", "Google pe mausam search karo". */
    data class AppSearch(val app: String, val query: String, val play: Boolean) : ScreenCommand()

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

        private val devanagariFirst = listOf(
            "वीडियो कॉल" to "video call", "कॉल" to "call", "लगाओ" to "lagao", "लगा दो" to "lagao", "मिलाओ" to "milao",
            "गूगल" to "google", "गाने" to "gaane", "ढूंढो" to "dhoondo", "ढूँढो" to "dhoondo", "दिखाओ" to "dikhao",
            "करके" to "karke", "कर के" to "kar ke", "लिखकर" to "likhkar", "लिख कर" to "likh kar", "लिख के" to "likh ke",
            "भेज दो" to "bhej do", "भेज दीजिए" to "bhej do", "भेजो" to "bhejo", "भेजें" to "bhejo", "भेजना" to "bhejo",
            "मेसेज" to "message", "मैसेज" to "message", "मसेज" to "message", "व्हाट्सऐप" to "whatsapp", "वॉट्सऐप" to "whatsapp",
            "वाट्सएप" to "whatsapp", "वॉट्सएप" to "whatsapp", "एसएमएस" to "sms", "सेंड" to "send", "प्ले" to "play",
            "चलाओ" to "chalao", "चला दो" to "chalao", "चालू" to "chalu", "सर्च" to "search",
            "फर्स्ट" to "first", "फ़र्स्ट" to "first", "सेकंड" to "second", "सेकेंड" to "second", "थर्ड" to "third",
            "लास्ट" to "last", "आखिरी" to "aakhri", "ठीक है" to "theek hai", "ठीक हैं" to "theek hai", "अच्छा" to "acha",
            "ओके" to "ok", "हाँ" to "haan", "हां" to "haan", "जी" to "ji", "करके" to "karke"
        )
        private val devanagariWords = listOf("कि" to "ki", "के" to "ke", "में" to "mein", "मे" to "me", "लिख" to "likh", "भेज" to "bhej", "से" to "se")

        fun normalize(raw: String): String {
            var t = Normalizer.normalize(raw, Normalizer.Form.NFKC).lowercase().trim()
            for ((k, v) in devanagariFirst) t = t.replace(Normalizer.normalize(k, Normalizer.Form.NFKC), v)
            for ((k, v) in devanagari) t = t.replace(Normalizer.normalize(k, Normalizer.Form.NFKC), v)
            for ((k, v) in devanagariWords) t = t.replace(Regex("(?<![\\p{L}\\p{M}])" + Regex.escape(k) + "(?![\\p{L}\\p{M}])"), v)
            t = t.replace(Regex("[।,!?.]+"), " ").replace(Regex("\\s+"), " ").trim()
            // Fillers before the real command: "theek hai youtube open kar do", "acha zoya ...".
            t = t.replace(Regex("^(?:(?:theek hai|thik hai|theek h|ok|okay|acha|achha|accha|haan|han|haan ji|ji|arre|are|suno)\\s+)+"), "")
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

        private const val SEND = "(?:bhejo|bhej do|bhej dena|send karo|send kar do|send|likh kar bhejo|likh ke bhejo|likhkar bhejo|likh kar send karo)"

        /** Message text from the original words, so Hindi stays in Hindi script. */
        private fun rawText(raw: String, fallback: String): String {
            if (!Translit.hasDevanagari(raw)) return fallback
            val r = raw.trim()
            Regex("\\s(?:कि|ki)\\s+(.+)$").find(r)?.let { return it.groupValues[1].trim() }
            Regex("(?:को|ko)\\s+(?:मैसेज|मेसेज|message|व्हाट्सऐप|whatsapp)?\\s*(.+?)\\s+(?:भेजो|भेज दो|भेजें|send करो|सेंड करो|लिख कर भेजो|लिखकर भेजो)$").find(r)?.let { return it.groupValues[1].trim() }
            return fallback
        }

        private fun cleanContact(c: String): String =
            c.replace(Regex("^(?:whatsapp|sms)\\s+(?:par|pe|mein|me|se)\\s+"), "").replace(Regex("^(?:mere|meri|mera)\\s+"), "").trim()

        /** "Rahul ko message karo ki kal milte hain", "mummy ko hello bhejo", "message bhejo main aa raha hoon". */
        fun parseMessage(s: String, raw: String): SendMessage? {
            var m = Regex("^(.+?)\\s+ko\\s+(?:(?:whatsapp|sms)\\s+(?:par|pe)\\s+)?(?:message|msg|whatsapp|sms)(?:\\s+(?:karo|kar do|kardo|kar|bhejo|bhej do|send karo|likho|likh kar bhejo|likh ke bhejo))?(?:\\s+(?:ki|ke|that))?\\s+(.+)$").find(s)
            if (m != null) {
                val text = m.groupValues[2].replace(Regex("\\s+$SEND$"), "").trim()
                val contact = cleanContact(m.groupValues[1])
                if (text.isNotEmpty() && contact.isNotEmpty()) return SendMessage(contact, rawText(raw, text))
            }
            m = Regex("^(.+?)\\s+ko\\s+(.+?)\\s+(?:$SEND|message karo|message kar do)$").find(s)
            if (m != null) {
                val contact = cleanContact(m.groupValues[1])
                val text = m.groupValues[2].replace(Regex("^(?:message|msg)\\s+"), "").trim()
                if (text.isNotEmpty() && contact.isNotEmpty() && text !in setOf("call", "photo", "video", "location")) return SendMessage(contact, rawText(raw, text))
            }
            // The chat already open on screen.
            m = Regex("^(?:message|msg|reply)\\s+(?:bhejo|likho|send karo|karo|likh kar bhejo|likh ke bhejo|kar do)\\s+(?:ki\\s+)?(.+)$").find(s)
                ?: Regex("^(.+?)\\s+(?:likh kar bhejo|likh ke bhejo|likhkar bhejo|likh kar send karo|likh ke send karo|type karke bhejo|type kar ke bhejo|type karke send karo|type kar ke send karo|likh do aur bhej do|likh ke bhej do)$").find(s)
                ?: Regex("^send\\s+(.+)$").find(s)
            if (m != null) {
                val text = m.groupValues[1].trim()
                if (text.isNotEmpty()) return SendMessage(null, rawText(raw, text))
            }
            return null
        }

        private const val CALL_DO = "(?:\\s+(?:karo|kar do|kardo|kar|lagao|milao|karna|kariye|kijiye))?"
        private val notContact = setOf("history", "log", "logs", "back", "recording", "settings", "kholo", "app", "button", "karo", "kar do", "end", "cut", "kato")

        /** "Rahul ko call karo", "9876543210 par call karo", "call mummy". Pure; unit tested. */
        fun parseCall(s: String): Call? {
            var contact: String? = null
            var video = false
            Regex("^(.+?)\\s+(?:ko|par|pe)\\s+(video\\s+)?(?:call|phone|fon|dial)$CALL_DO$").find(s)?.let {
                contact = it.groupValues[1]; video = it.groupValues[2].isNotEmpty()
            } ?: Regex("^(video\\s+)?call\\s+(?:karo\\s+|kar do\\s+)?(\\S+(?:\\s\\S+)?)$").find(s)?.let {
                contact = it.groupValues[2]; video = it.groupValues[1].isNotEmpty()
            }
            val c = cleanContact(contact ?: return null)
            return if (c.isEmpty() || c in notContact) null else Call(c, video)
        }

        private const val SEARCH_APPS = "(youtube|you tube|google|play store|playstore|maps|google maps|chrome|spotify)"
        private const val SEARCH_VERB = "(search|dhoondo|dhundo|chalao|chalu|play|lagao|sunao|dikhao|bajao)"
        private const val VERB_TAIL = "(?:\\s+(?:karo|kar do|kardo|kar|do))?"

        /** "youtube par arijit ke gaane chalao", "lofi youtube pe lagao", "google pe mausam search karo". */
        fun parseAppSearch(s: String): AppSearch? {
            fun make(app: String, q: String, verb: String): AppSearch? {
                val query = q.trim().replace(Regex("^(?:usme|usmein|us mein|wahan|vaha|waha)\\s+"), "").trim()
                if (query.isEmpty() || query in setOf("kuch", "kuchh", "search")) return null
                val a = app.replace(" ", "").replace("googlemaps", "maps")
                return AppSearch(a, query, verb in setOf("chalao", "chalu", "play", "lagao", "sunao", "bajao"))
            }
            Regex("^$SEARCH_APPS\\s+(?:app\\s+)?(?:kholo|open karo|open kar do|open|khol kar|khol ke|kholkar)?\\s*(?:aur|phir)?\\s*(?:par|pe|mein|me|se)?\\s+(.+?)\\s+$SEARCH_VERB$VERB_TAIL$").find(s)?.let {
                return make(it.groupValues[1], it.groupValues[2], it.groupValues[3])
            }
            Regex("^(.+?)\\s+$SEARCH_APPS\\s+(?:par|pe|mein|me|se)\\s+$SEARCH_VERB$VERB_TAIL$").find(s)?.let {
                return make(it.groupValues[2], it.groupValues[1], it.groupValues[3])
            }
            Regex("^$SEARCH_APPS\\s+(?:par|pe|mein|me)\\s+(search|play)(?:\\s+karo)?\\s+(.+)$").find(s)?.let {
                return make(it.groupValues[1], it.groupValues[3], it.groupValues[2])
            }
            return null
        }

        fun parse(raw: String?): ScreenCommand? {
            val s = normalize(raw ?: "")
            if (s.isEmpty()) return null
            var m: MatchResult?

            if (Regex("^(?:screen control\\s+|listening\\s+|sunna\\s+)?(?:(?:zoya\\s+)?(?:off|off karo|off ho jao|band ho jao)|band karo|band kar do|band|ruk jao|stop|stop listening|chup ho jao)$").matches(s)) return Stop
            if (Regex("^(?:go\\s+)?(?:peeche|wapas|back)$DO$").matches(s)) return Back
            if (Regex("^(?:go\\s+)?home(?:\\s+screen)?(?:\\s+par)?$DO$").matches(s)) return Home
            if (Regex("^recent(?:s| apps)?$DO$").matches(s)) return Recents

            if (Regex("(?:screen|scrin)\\s+(?:par|pe|mein|me)\\s+kya|kiska message|kiski chat|kiska chat|kya likha hai|^(?:ye|screen)\\s+(?:padho|padh kar sunao)$|^padh kar sunao$|^screen padho$").containsMatchIn(s)) return ReadScreen

            parseCall(s)?.let { return it }
            parseAppSearch(s)?.let { return it }

            // "mr indian hacker search karke play karo first video", "arijit ke gaane search karke chalao":
            // playing means a video/song, so YouTube plays the first result.
            Regex("^(.+?)\\s+search\\s*(?:karke|kar ke|karo aur|kar aur|kar do aur|aur)\\s+(?:play|chalao|chalu|lagao|bajao)(?:\\s+(?:karo|kar do|kardo|kar|do))?(?:\\s+(?:first|pehla|pehli|pehle|top)\\s+(?:video|wala|result|gaana|song))?$").find(s)
                ?.takeIf { m0 -> Regex("\\splay(?:\\s|$)|\\s(?:first|pehla|pehli|pehle|top)\\s+(?:video|wala|result|gaana|song)$").containsMatchIn(m0.value) }
                ?.let {
                // Take the words as spoken: "हैकर" must not become "haikar".
                val spoken = Regex("^(.+?)\\s*(?:सर्च|search)", RegexOption.IGNORE_CASE)
                    .find(Normalizer.normalize(raw ?: "", Normalizer.Form.NFKC).trim())?.groupValues?.get(1)
                    ?.replace(Regex("^(?:(?:ठीक है|अच्छा|ओके|हाँ|हां|ज़ोया|जोया|theek hai|ok|acha|zoya)[\\s,]+)+", RegexOption.IGNORE_CASE), "")
                    ?.trim().orEmpty()
                val q = spoken.ifEmpty { it.groupValues[1].trim() }
                if (q.isNotEmpty()) return AppSearch("youtube", q, true)
            }
            // "pehla video chalao", "first video play karo"
            Regex("^(\\S+)\\s+(?:video|result|gaana|song|reel)\\s+(?:chalao|chalu karo|play karo|play|lagao|bajao)$").find(s)?.let {
                ordinals[it.groupValues[1]]?.let { n -> return ClickNth(n) }
            }

            parseMessage(s, raw ?: "")?.let { return it }

            // "arijit singh likh ke open karo", "lofi search karke chalao"
            m = Regex("^(.+?)\\s+(?:likh|likho|type|search)(?:\\s*(?:ke|kar|karke|kar ke|karo aur|kar do aur|kar aur|aur))?\\s+(?:open|kholo|khol do|khol|chalao|chalu|play)(?:\\s+(?:karo|kar do|kardo|kar))?$").find(s)
                ?: Regex("^(?:search|likh|likho|type)(?:\\s+(?:karo|kar))?\\s+(.+?)\\s+(?:aur|phir)\\s+(?:open|kholo|khol do|chalao|play)(?:\\s+(?:karo|kar do))?$").find(s)
            if (m != null) return SearchOpen(m.groupValues[1].trim())

            // "whatsapp mein rahul ki chat kholo", "instagram par virat ki profile kholo"
            m = Regex("^(\\S+(?:\\s\\S+)?)\\s+(?:mein|me|par|pe)\\s+(.+?)(?:\\s+(?:ki|ka|ke)\\s+(?:chat|message|msg|group|profile|video|photo|channel))?(?:\\s+(?:ko|par|pe))?\\s+(?:kholo|open karo|open kar do|open|khol do|khol|click karo|tap karo|dabao)$").find(s)
            if (m != null && m.groupValues[1] !in setOf("screen", "home", "upar", "neeche")) {
                return OpenIn(m.groupValues[1].removeSuffix(" app").trim(), m.groupValues[2].trim())
            }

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
