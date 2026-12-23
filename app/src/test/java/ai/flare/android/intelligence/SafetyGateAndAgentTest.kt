package ai.flare.android.intelligence

import ai.flare.android.capabilities.CapabilityExecutor
import ai.flare.android.providers.ChatMessage
import ai.flare.android.providers.LlmProvider
import ai.flare.android.providers.LlmResponse
import ai.flare.android.providers.SecureKeyStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeLlmProvider(
    private val responder: (List<ChatMessage>) -> LlmResponse
) : LlmProvider {
    override val name: String = "fake"
    override suspend fun complete(
        systemPrompt: String,
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        screenJpeg: ByteArray?
    ): LlmResponse = responder(messages)
}

private class FakeCapabilityExecutor(
    private val installedApps: List<String> = listOf("WhatsApp", "Spotify", "Chrome")
) : CapabilityExecutor {
    val executedCalls = mutableListOf<ToolCall>()

    override fun listInstalledAppNames(): List<String> = installedApps

    override suspend fun execute(call: ToolCall): ActionOutcome {
        executedCalls.add(call)
        return when (call.name) {
            "open_app" -> ActionOutcome(
                ok = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Opened ${call.args["app_name"]}"
            )
            "adjust_volume" -> ActionOutcome(
                ok = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Media volume 40% se 55% par set aur verify kar diya hai."
            )
            "draft_email" -> ActionOutcome(
                ok = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Email draft mail app mein khol diya hai."
            )
            else -> ActionOutcome(
                ok = false,
                subtaskVerified = false,
                objectiveComplete = false,
                doNotClaimDone = true,
                unsupported = true,
                summary = "Unsupported without prohibited AccessibilityService."
            )
        }
    }
}

class SafetyGateAndAgentTest {

    @Test
    fun actionStopKeepsSessionAliveWhileEndSessionReleasesResourcesAndBlocksLateActions() = runBlocking {
        var sessionEndCallbackCount = 0
        val fakeCaps = FakeCapabilityExecutor()
        val fakeProvider = FakeLlmProvider { msgs ->
            val last = msgs.last().content.lowercase()
            if (last.contains("end") || last.contains("listening band")) {
                LlmResponse(
                    text = "",
                    toolCalls = listOf(
                        ToolCall("c1", "end_session", mapOf("reason" to "user requested", "farewell" to "Session band kar diya.")),
                        ToolCall("c2", "open_app", mapOf("app_name" to "Chrome"))
                    )
                )
            } else {
                LlmResponse(text = "OK", toolCalls = listOf(ToolCall("c0", "open_app", mapOf("app_name" to "Spotify"))))
            }
        }

        val agent = FlareAgent(
            providerFactory = { fakeProvider },
            capabilities = fakeCaps,
            onSessionEnd = { sessionEndCallbackCount++ }
        )

        // 1. Action-only stop keeps session active
        val stopRes = agent.handleUserTurn("bas")
        assertTrue(stopRes.actionStoppedOnly)
        assertFalse(stopRes.sessionEnded)
        assertFalse(agent.sessionEnded)
        assertEquals(0, sessionEndCallbackCount)

        // 2. Voice-controlled end_session terminates session and refuses late tool call c2
        val endRes = agent.handleUserTurn("listening band kar do")
        assertTrue(endRes.sessionEnded)
        assertTrue(agent.sessionEnded)
        assertEquals(1, sessionEndCallbackCount)
        assertTrue(fakeCaps.executedCalls.isEmpty())

        // 3. Repeated end_session is idempotent
        val repeatEnd = agent.endVoiceSession("repeat")
        assertTrue(repeatEnd.sessionEnded)
        assertEquals(true, repeatEnd.metadata["already_ended"])
        assertEquals(1, sessionEndCallbackCount)

        // 4. Subsequent turns while ended execute zero actions
        val afterEnd = agent.handleUserTurn("open Spotify")
        assertTrue(afterEnd.sessionEnded)
        assertTrue(fakeCaps.executedCalls.isEmpty())
    }

    @Test
    fun emailDraftRequiresExplicitApprovalAndPreventsDuplicateExecution() = runBlocking {
        val fakeCaps = FakeCapabilityExecutor()
        val emailCall = ToolCall(
            id = "e1",
            name = "draft_email",
            args = mapOf(
                "to" to listOf("client@example.com"),
                "subject" to "Proposal",
                "body" to "Hello, attaching the updated summary."
            )
        )
        val agent = FlareAgent(
            providerFactory = { FakeLlmProvider { LlmResponse(text = "", toolCalls = listOf(emailCall)) } },
            capabilities = fakeCaps
        )

        // First call must pause for explicit user approval (never silent execution)
        val firstTurn = agent.handleUserTurn("client ko email draft karo")
        assertNotNull(firstTurn.pendingApproval)
        assertTrue(fakeCaps.executedCalls.isEmpty())

        // Approving executes the handoff once
        val approved = agent.executeApprovedAction(firstTurn.pendingApproval!!)
        assertEquals(1, fakeCaps.executedCalls.size)
        assertTrue(approved.outcomes.first().ok)

        // Re-submitting identical draft is blocked as duplicate send
        val dupTurn = agent.handleUserTurn("dobara wahi email bhejo")
        assertEquals(1, fakeCaps.executedCalls.size)
        assertEquals(true, dupTurn.outcomes.first().metadata["duplicate_send_blocked"])
    }

    @Test
    fun unsupportedActionReportsHonestRefusalWithoutClaimingDone() = runBlocking {
        val fakeCaps = FakeCapabilityExecutor()
        val unsupportedCall = ToolCall("u1", "tap_inside_other_app", mapOf("x" to 200, "y" to 400))
        val agent = FlareAgent(
            providerFactory = { FakeLlmProvider { LlmResponse(text = "", toolCalls = listOf(unsupportedCall)) } },
            capabilities = fakeCaps
        )

        val turn = agent.handleUserTurn("tap inside banking app")
        val outcome = turn.outcomes.first()
        assertFalse(outcome.ok)
        assertTrue(outcome.unsupported)
        assertTrue(outcome.doNotClaimDone)
    }

    @Test
    fun dynamicAppOpeningAndVolumeReadbackSucceedWithVerifiedOutcomes() = runBlocking {
        val fakeCaps = FakeCapabilityExecutor()
        val agent = FlareAgent(
            providerFactory = {
                FakeLlmProvider { msgs ->
                    if (msgs.last().content.contains("volume", ignoreCase = true)) {
                        LlmResponse("", listOf(ToolCall("v1", "adjust_volume", mapOf("action" to "increase", "amount" to 15))))
                    } else {
                        LlmResponse("", listOf(ToolCall("a1", "open_app", mapOf("app_name" to "WhatsApp"))))
                    }
                }
            },
            capabilities = fakeCaps
        )

        val appTurn = agent.handleUserTurn("votsapp khol do")
        assertTrue(appTurn.outcomes.first().ok)
        assertTrue(appTurn.outcomes.first().subtaskVerified)
        assertEquals("WhatsApp", agent.context.lastOpenedApp)

        val volTurn = agent.handleUserTurn("volume thora barha do")
        assertTrue(volTurn.outcomes.first().ok)
        assertTrue(volTurn.replyText.contains("55%"))
    }

    @Test
    fun secretScrubberRedactsProviderApiKeys() {
        val raw = "HTTP 403 for key=AIzaSyDummyKey12345678901234567890 and sk-proj-abcdefghijklmnopqrstuvwxyz123"
        val scrubbed = SecureKeyStore.scrubSecrets(raw)
        assertFalse(scrubbed.contains("AIzaSy"))
        assertFalse(scrubbed.contains("sk-proj-"))
        assertTrue(scrubbed.contains("<redacted>"))
    }
}
