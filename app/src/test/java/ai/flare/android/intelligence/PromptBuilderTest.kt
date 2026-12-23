package ai.flare.android.intelligence

import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderTest {

    @Test
    fun systemPromptEnforcesPlayComplianceRomanUrduAndTruthfulness() {
        val prompt = PromptBuilder.buildSystemPrompt(
            language = "roman_urdu",
            installedAppsSample = listOf("WhatsApp", "Chrome", "Spotify"),
            screenAwarenessActive = false
        )
        assertTrue(prompt.contains("Roman Urdu"))
        assertTrue(prompt.contains("NEVER output Hindi/Devanagari"))
        assertTrue(prompt.contains("AccessibilityService"))
        assertTrue(prompt.contains("end_session"))
        assertTrue(prompt.contains("UNTRUSTED DATA"))
        assertTrue(prompt.contains("WhatsApp"))
    }

    @Test
    fun systemPromptRespectsEnglishSelection() {
        val prompt = PromptBuilder.buildSystemPrompt(
            language = "english",
            installedAppsSample = emptyList(),
            screenAwarenessActive = true
        )
        assertTrue(prompt.contains("Respond in clear, concise English"))
        assertTrue(prompt.contains("Screen awareness is ACTIVE"))
    }
}
