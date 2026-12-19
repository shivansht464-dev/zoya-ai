package com.zoya.ai

import java.net.URLEncoder

/**
 * Pure YouTube resolution helpers (no Android framework types), so the
 * search-result parsing and URL building are JVM-unit-testable.
 */
object YoutubeResolver {
    /** Real search results (not ads/shorts shelves) on desktop and mobile pages. */
    private val rendererRegex =
        Regex("\"(?:videoRenderer|videoWithContextRenderer|compactVideoRenderer)\":\\{\"videoId\":\"([A-Za-z0-9_-]{11})\"")
    private val videoIdRegex = Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"")

    /** m.youtube.com escapes its JSON as \\x22 / \\x7b; undo that first. */
    fun unescape(html: String): String =
        html.replace("\\x22", "\"").replace("\\x7b", "{").replace("\\x7d", "}")
            .replace("\\x3a", ":").replace("\\x2c", ",")

    fun firstVideoId(html: String?): String? {
        if (html.isNullOrEmpty()) return null
        val text = unescape(html)
        return rendererRegex.find(text)?.groupValues?.get(1)
            ?: videoIdRegex.find(text)?.groupValues?.get(1)
    }

    fun watchUrl(videoId: String): String =
        "https://www.youtube.com/watch?v=$videoId"

    fun searchUrl(query: String): String =
        "https://www.youtube.com/results?search_query=" +
            URLEncoder.encode(query, "UTF-8")

    /** Desktop page with English UI: stable JSON layout and no consent redirect. */
    fun fetchUrl(query: String): String = searchUrl(query) + "&hl=en&gl=IN"

    const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
}
