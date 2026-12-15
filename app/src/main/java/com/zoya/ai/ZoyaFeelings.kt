package com.zoya.ai

/** Guesses Zoya's feeling from what she is about to say (Hinglish, Hindi or emoji). */
object ZoyaFeelings {
    enum class Feeling { CALM, HAPPY, LOVE, SAD, EXCITED, CARING }

    private val sad = Regex("😢|😔|😞|🥺|\\bsorry\\b|\\bmaaf|\\bdukh|\\budaa?s|bura laga|afsos|\\bro rah|दुख|उदास|माफ|अफसोस", RegexOption.IGNORE_CASE)
    private val love = Regex("❤|💕|💖|😘|🥰|😍|\\bpyaa?r|\\blove\\b|miss kar|\\bjaan\\b|प्यार|जानू", RegexOption.IGNORE_CASE)
    private val excited = Regex("🎉|🤩|🥳|\\bwow\\b|\\bwa+h\\b|arre wah|amazing|zabardast|\\bya+y\\b|congrat|badhai|बधाई|वाह|शानदार", RegexOption.IGNORE_CASE)
    private val happy = Regex("😊|😄|😁|😂|🤣|😃|\\bhaha|\\bhehe|\\bkhush|\\bmaz[ae]a?\\b|achha laga|accha laga|acha laga|खुश|मज़ा|मजा", RegexOption.IGNORE_CASE)
    private val caring = Regex("\\bdhyan|\\bkha?yaa?l|\\baaram|\\bthak|\\bfikar|\\bchinta|take care|\\bpaani pi|ध्यान|ख्याल|आराम|फिक्र|चिंता", RegexOption.IGNORE_CASE)

    fun of(text: String): Feeling = when {
        sad.containsMatchIn(text) -> Feeling.SAD
        love.containsMatchIn(text) -> Feeling.LOVE
        excited.containsMatchIn(text) -> Feeling.EXCITED
        happy.containsMatchIn(text) -> Feeling.HAPPY
        caring.containsMatchIn(text) -> Feeling.CARING
        else -> Feeling.CALM
    }
}
