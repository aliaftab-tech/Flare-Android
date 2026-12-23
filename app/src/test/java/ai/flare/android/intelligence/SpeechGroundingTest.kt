package ai.flare.android.intelligence

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechGroundingTest {

    @Test
    fun urduEnglishPhoneticAppMatchingResolvesWithoutHardcoding() {
        val visibleApps = listOf("WhatsApp", "YouTube", "Obsidian", "Spotify", "Chrome")
        val res = SpeechGrounding.groundTranscript(
            transcript = "votsapp open kar do",
            visibleEntities = visibleApps
        )
        assertEquals("WhatsApp", res.resolvedEntity)
        assertFalse(res.needsClarification)

        val obs = SpeechGrounding.groundTranscript(
            transcript = "obsidiyan kholo",
            visibleEntities = visibleApps
        )
        assertEquals("Obsidian", obs.resolvedEntity)
        assertFalse(obs.needsClarification)
    }

    @Test
    fun nBestAlternativesOverrideNoisyPrimaryTranscript() {
        val visibleApps = listOf("Spotify", "Settings", "Calculator")
        val res = SpeechGrounding.groundTranscript(
            transcript = "sporty pie open karo",
            visibleEntities = visibleApps,
            alternatives = listOf("Spotify open karo", "sporty pie open")
        )
        assertEquals("Spotify", res.resolvedEntity)
        assertTrue(res.usedAlternative)
        assertFalse(res.needsClarification)
    }

    @Test
    fun midUtteranceSelfCorrectionKeepsCorrectedClause() {
        val (corrected, changed) = SpeechGrounding.resolveSelfCorrection("open Chrome nahi nahi Firefox kholo")
        assertTrue(changed)
        assertTrue(corrected.contains("Firefox", ignoreCase = true))
        assertFalse(corrected.contains("Chrome", ignoreCase = true))
    }

    @Test
    fun highStakesAmbiguityAsksShortClarificationInsteadOfGuessing() {
        val contacts = listOf("Ahsan Khan", "Hassan Khan")
        val res = SpeechGrounding.groundTranscript(
            transcript = "email bhejo hasan khan ko",
            visibleEntities = contacts,
            mode = SpeechGrounding.Mode.RECIPIENT
        )
        assertTrue(res.needsClarification)
        assertTrue(res.clarificationQuestion.contains("Ahsan Khan"))
        assertTrue(res.clarificationQuestion.contains("Hassan Khan"))
    }

    @Test
    fun dictationModePreservesExactUserWording() {
        val exact = "Please meet Dr. Ahsan at 4:30 PM regarding Q3 budget."
        val res = SpeechGrounding.groundTranscript(
            transcript = exact,
            visibleEntities = listOf("Hassan Khan", "Chrome"),
            mode = SpeechGrounding.Mode.DICTATION
        )
        assertEquals(exact, res.normalizedText)
        assertFalse(res.needsClarification)
    }
}
