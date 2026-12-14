package com.zoya.ai

import java.text.Normalizer

/**
 * Devanagari -> Roman letters, so "रोहित" spoken in Hindi matches "Rohit"
 * written on screen or in contacts. Pure Kotlin; unit tested.
 */
object Translit {
    private val vowels = mapOf(
        'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo", 'ऋ' to "ri",
        'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o", 'ऍ' to "e"
    )
    private val matras = mapOf(
        'ा' to "aa", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo", 'ृ' to "ri",
        'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au", 'ॉ' to "o", 'ॅ' to "e"
    )
    private val consonants = mapOf(
        'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n", 'च' to "ch", 'छ' to "chh",
        'ज' to "j", 'झ' to "jh", 'ञ' to "n", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh",
        'ण' to "n", 'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n", 'प' to "p",
        'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m", 'य' to "y", 'र' to "r", 'ल' to "l",
        'व' to "v", 'श' to "sh", 'ष' to "sh", 'स' to "s", 'ह' to "h", 'ळ' to "l"
    )
    private const val NUKTA = '\u093C'
    private const val HALANT = '\u094D'

    fun hasDevanagari(s: String) = s.any { it in '\u0900'..'\u097F' }

    fun toLatin(raw: String): String {
        if (!hasDevanagari(raw)) return raw.lowercase()
        // NFD splits क़/ज़/फ़ into letter + nukta.
        val s = Normalizer.normalize(raw, Normalizer.Form.NFD)
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            val cons = consonants[c]
            if (cons != null) {
                var roman = cons
                var j = i + 1
                if (j < s.length && s[j] == NUKTA) {
                    roman = when (c) { 'ज' -> "z"; 'फ' -> "f"; 'क' -> "q"; 'ड' -> "r"; 'ढ' -> "rh"; else -> cons }
                    j++
                }
                sb.append(roman)
                val next = s.getOrNull(j)
                when {
                    next == HALANT -> j++
                    next != null && matras.containsKey(next) -> { sb.append(matras[next]); j++ }
                    // Inherent "a" between letters; none at the end of a word (राहुल -> raahul, not raahula).
                    next != null && (consonants.containsKey(next) || next == '\u0902' || next == '\u0901' || next == '\u0903') -> sb.append('a')
                    else -> { }
                }
                i = j
                continue
            }
            when {
                vowels.containsKey(c) -> sb.append(vowels[c])
                matras.containsKey(c) -> sb.append(matras[c])
                c == '\u0902' || c == '\u0901' -> sb.append('n')
                c == '\u0903' -> sb.append('h')
                c in '०'..'९' -> sb.append('0' + (c - '०'))
                c == NUKTA || c == HALANT -> { }
                c == '।' -> sb.append(' ')
                else -> sb.append(c.lowercaseChar())
            }
            i++
        }
        return sb.toString()
    }

    /** Spelling-tolerant form: "Rohit", "rohith", "रोहित" -> "rht". */
    fun skeleton(raw: String): String {
        var s = toLatin(raw).lowercase()
        s = s.replace(Regex("[^a-z0-9 ]"), " ")
        s = s.replace("ph", "f").replace("w", "v").replace("z", "j").replace("q", "k")
            .replace("x", "ks").replace(Regex("c(?!h)"), "k").replace("ck", "k").replace("sh", "s")
            .replace(Regex("([kgcjtdpbsr])h"), "$1")
        val words = s.split(Regex("\\s+")).filter { it.isNotEmpty() }.map { w ->
            val first = w.first()
            val rest = w.drop(1).replace(Regex("[aeiouy]"), "")
            (first + rest).replace(Regex("(.)\\1+"), "$1")
        }
        return words.joinToString(" ")
    }
}

/** Pure text matching for "X par click karo" and contact names; unit tested. */
object ScreenMatch {
    private fun direct(l: String, w: String): Int = when {
        w.isEmpty() || l.isEmpty() -> 0
        l == w -> 100
        l.startsWith(w) -> 80
        Regex("\\b" + Regex.escape(w) + "\\b").containsMatchIn(l) -> 60
        l.contains(w) -> 40
        w.split(" ").filter { it.length > 2 }.let { words -> words.isNotEmpty() && words.all { l.contains(it) } } -> 30
        else -> 0
    }

    fun score(label: String, want: String): Int {
        val l = label.lowercase().trim()
        val w = want.lowercase().trim()
        if (w.isEmpty() || l.isEmpty()) return 0
        var best = direct(l, w)
        if (best >= 100) return best
        if (Translit.hasDevanagari(l) || Translit.hasDevanagari(w)) {
            best = maxOf(best, direct(Translit.toLatin(l), Translit.toLatin(w)))
        }
        // Sound-alike match (Rohit / Rohith / रोहित, Pooja / Puja).
        val sl = Translit.skeleton(l)
        val sw = Translit.skeleton(w)
        if (sw.isNotEmpty() && sl.isNotEmpty() && (sw.length >= 2 || w.length >= 3)) {
            val fuzzy = when {
                sl == sw -> 70
                sw.length < 2 -> 0
                sl.startsWith("$sw ") -> 65
                (" $sl ").contains(" $sw ") -> 55
                sw.length >= 3 && sl.contains(sw) -> 35
                else -> 0
            }
            best = maxOf(best, fuzzy)
        }
        return best
    }
}
