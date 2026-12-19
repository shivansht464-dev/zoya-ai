package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentBrainTest {
    @Test fun readsPlan() {
        val p = ZoyaPhoneAgent.parsePlan("""```json
{"steps":["Open WhatsApp","Search Rahul","Open his chat"],"done_when":"Rahul's chat is open"}
```""")!!
        assertEquals(listOf("Open WhatsApp", "Search Rahul", "Open his chat"), p.first)
        assertEquals("Rahul's chat is open", p.second)
        assertNull(ZoyaPhoneAgent.parsePlan("no json"))
        assertNull(ZoyaPhoneAgent.parsePlan("""{"steps":[]}"""))
    }

    @Test fun readsVerdict() {
        assertEquals(false to "chat not open", ZoyaPhoneAgent.parseVerdict("""{"achieved":false,"missing":"chat not open"}"""))
        assertEquals(true to "", ZoyaPhoneAgent.parseVerdict("""{"achieved":true}"""))
        assertNull(ZoyaPhoneAgent.parseVerdict("""{"ok":1}"""))
    }
}
