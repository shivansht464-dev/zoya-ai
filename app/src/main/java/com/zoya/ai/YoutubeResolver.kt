package com.zoya.ai

import java.net.URLEncoder

/**
 * Pure YouTube resolution helpers (no Android framework types), so the
 * search-result parsing and URL building are JVM-unit-testable.
 */
object YoutubeResolver {
    private val videoIdRegex = Regex("\"videoId\":\"([A-Za-z0-9_-]{11})\"")

    fun firstVideoId(html: String?): String? =
        html?.let { videoIdRegex.find(it)?.groupValues?.get(1) }

    fun watchUrl(videoId: String): String =
        "https://www.youtube.com/watch?v=$videoId"

    fun searchUrl(query: String): String =
        "https://www.youtube.com/results?search_query=" +
            URLEncoder.encode(query, "UTF-8")
}
