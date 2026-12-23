package ai.flare.android.intelligence

import org.junit.Assert.assertTrue
import org.junit.Test

class PromptBuilderTest {

    @Test
    fun systemPromptEnforcesPlayComplianceRomanUrduAndTruthfulness() {
        val prompt = PromptBuilder.buildSystemPrompt(
            language = PreferredLanguage.ROMAN_URDU,
            installedAppsSample = listOf("WhatsApp", "Chrome", "Spotify"),
            screenAwarenessActive = false
        )
        assertTrue(prompt.contains("Roman Urdu"))
        assertTrue(prompt.contains("NEVER output Hindi/Devanagari"))
        assertTrue(prompt.contains("AccessibilityService"))
        assertTrue(prompt.contains("end_session"))
        assertTrue(prompt.contains("untrusted data", ignoreCase = true))
        assertTrue(prompt.contains("WhatsApp"))
    }

    @Test
    fun systemPromptRespectsEnglishSelection() {
        val prompt = PromptBuilder.buildSystemPrompt(
            language = PreferredLanguage.ENGLISH,
            installedAppsSample = emptyList(),
            screenAwarenessActive = true
        )
        assertTrue(prompt.contains("Reply clearly and concisely in English"))
        assertTrue(prompt.contains("MediaProjection screen awareness"))
    }
}
