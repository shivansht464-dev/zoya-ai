package com.zoya.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAgentTest {
    @Test fun explicitAgentPrefix() {
        assertEquals("whatsapp kholo aur rahul ko hi bhejo", AgentTrigger.explicitGoal("Zoya agent whatsapp kholo aur rahul ko hi bhejo"))
        assertEquals("youtube par lofi chalao", AgentTrigger.explicitGoal("phone par youtube par lofi chalao"))
    }

    @Test fun plainCommandIsNotAgent() {
        assertNull(AgentTrigger.explicitGoal("neeche scroll karo"))
        assertFalse(AgentTrigger.looksLikeMultiStep("ek joke sunao"))
        assertFalse(AgentTrigger.looksLikeMultiStep("ek kavita likho aur translate karo"))
    }

    @Test fun multiStepWithOpen() {
        assertTrue(AgentTrigger.looksLikeMultiStep("youtube kholo aur arijit ke gaane chalao"))
        assertTrue(AgentTrigger.looksLikeMultiStep("instagram open karo phir reels dikhao"))
    }

    @Test fun paymentsAlwaysBlocked() {
        assertNotNull(PhoneAgentSafety.tapBlockReason("Pay now", "pizza order karo aur pay karo"))
        assertTrue(PhoneAgentSafety.isBlockedPackage("com.phonepe.app"))
        assertTrue(PhoneAgentSafety.isBlockedPackage("com.example.mybank"))
        assertFalse(PhoneAgentSafety.isBlockedPackage("com.whatsapp"))
    }

    @Test fun sendNeedsIntent() {
        assertNotNull(PhoneAgentSafety.tapBlockReason("Send", "whatsapp kholo"))
        assertNull(PhoneAgentSafety.tapBlockReason("Send", "rahul ko hi bhejo"))
        assertNull(PhoneAgentSafety.tapBlockReason("Search", "lofi search karo"))
    }

    @Test fun ballTapActions() {
        assertTrue(AgentTrigger.looksLikeAction("wifi on karo"))
        assertTrue(AgentTrigger.looksLikeAction("instagram pe reels dikhao aur like karo"))
        assertTrue(AgentTrigger.looksLikeAction("volume badhao"))
        assertTrue(AgentTrigger.looksLikeAction("subah 6 baje ka alarm lagao"))
        assertFalse(AgentTrigger.looksLikeAction("aaj kya date hai"))
        assertFalse(AgentTrigger.looksLikeAction("ek joke sunao"))
        assertFalse(AgentTrigger.looksLikeAction("tum kaisi ho"))
    }
}
