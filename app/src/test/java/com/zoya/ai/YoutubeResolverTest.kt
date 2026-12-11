package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YoutubeResolverTest {
    @Test
    fun extractsFirstVideoId() {
        val html = """{"videoId":"dQw4w9WgXcQ","title":"never"}"""
        assertEquals("dQw4w9WgXcQ", YoutubeResolver.firstVideoId(html))
    }

    @Test
    fun returnsNullWhenMissing() {
        assertNull(YoutubeResolver.firstVideoId("""{"x":1}"""))
        assertNull(YoutubeResolver.firstVideoId(null))
        assertNull(YoutubeResolver.firstVideoId(""))
    }

    @Test
    fun watchAndSearchUrls() {
        assertEquals(
            "https://www.youtube.com/watch?v=abc12345678",
            YoutubeResolver.watchUrl("abc12345678")
        )
        assertTrue(YoutubeResolver.searchUrl("Kesariya song").contains("Kesariya+song"))
    }
}
