package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationTest {
    @Test fun scriptLinesParse() {
        val steps = RoutineScript.parse("open: WhatsApp\ntap: Updates|Status\nwait 2")
        assertEquals(listOf(Step.Open("WhatsApp"), Step.Tap(listOf("Updates", "Status")), Step.Wait(2000)), steps)
    }

    @Test fun spokenChainSplits() {
        val steps = RoutineScript.parse("WhatsApp kholo aur Rahul par click karo")
        assertEquals(2, steps.size)
        assertTrue(steps[0] is Step.Open)
        assertTrue(steps[1] is Step.Tap)
    }

    @Test fun typedTextWithAurStaysWhole() {
        assertEquals(1, RoutineScript.parse("hi aur kaise ho likho").size)
    }

    @Test fun scriptRoundTrip() {
        val steps = listOf(Step.Open("WhatsApp"), Step.Tap(listOf("Rahul")), Step.TypeText("Hello Rahul", false), Step.Back)
        val script = RoutineScript.toScript(steps)
        assertNotNull(script)
        assertEquals(steps, RoutineScript.parse(script!!))
    }

    @Test fun quickPlanOnlyForKnownSteps() {
        assertNotNull(QuickPlan.plan("WhatsApp kholo aur Rahul par click karo"))
        assertNull(QuickPlan.plan("ek joke sunao"))
    }

    @Test fun routineVoiceCommands() {
        assertEquals(
            RoutineCommand.Save("subah", "WhatsApp kholo, phir YouTube kholo"),
            RoutineCommand.parse("routine banao subah: WhatsApp kholo, phir YouTube kholo")
        )
        assertEquals(RoutineCommand.Run("subah"), RoutineCommand.parse("Zoya, subah routine chalao"))
        assertEquals(RoutineCommand.Run("gym"), RoutineCommand.parse("routine chalao gym"))
        assertEquals(RoutineCommand.Delete("gym"), RoutineCommand.parse("routine gym delete karo"))
        assertEquals(RoutineCommand.ListAll, RoutineCommand.parse("routines dikhao"))
        assertNull(RoutineCommand.parse("ek joke sunao"))
    }

    @Test fun memoryRelevanceAndSecrets() {
        val items = listOf("Meri mummy ka naam Sunita hai", "Mujhe chai pasand hai")
        assertEquals(listOf("Meri mummy ka naam Sunita hai"), MemoryRank.top("mummy ko call karo", items))
        assertTrue(MemoryRank.isSensitive("mera pin 1234 hai"))
        assertFalse(MemoryRank.isSensitive("mujhe chai pasand hai"))
    }
}
