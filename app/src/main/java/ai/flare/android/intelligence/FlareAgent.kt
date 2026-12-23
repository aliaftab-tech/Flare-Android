package ai.flare.android.intelligence

import ai.flare.android.capabilities.CapabilityExecutor
import ai.flare.android.providers.ChatMessage
import ai.flare.android.providers.LlmProvider
import ai.flare.android.safety.ApprovalRequest
import ai.flare.android.safety.GateDecision
import ai.flare.android.safety.SafetyGate
import kotlin.concurrent.Volatile

/**
 * Core Android Flare agent loop:
 *  - Grounds multilingual Urdu-English speech (including STT N-best alternatives)
 *  - Distinguishes action-only stop from voice-controlled `end_session`
 *  - Enforces explicit user approvals & duplicate-send prevention via SafetyGate
 *  - Blocks all late actions once `end_session` has fired (idempotent teardown)
 *  - Never claims success without verified tool evidence
 */
data class AgentTurnResult(
    val replyText: String,
    val outcomes: List<ActionOutcome> = emptyList(),
    val pendingApproval: ApprovalRequest? = null,
    val sessionEnded: Boolean = false,
    val actionStoppedOnly: Boolean = false,
    val latencyMs: Long = 0L
)

class FlareAgent(
    private val providerFactory: () -> LlmProvider,
    private val capabilities: CapabilityExecutor,
    private val safetyGate: SafetyGate = SafetyGate(),
    val context: ConversationContext = ConversationContext(),
    private val onSessionEnd: () -> Unit = {}
) {
    private val history: MutableList<ChatMessage> = mutableListOf()

    @Volatile
    var sessionEnded: Boolean = false
        private set

    @Volatile
    private var cancelledCurrentTurn: Boolean = false

    fun resetForFreshSession() {
        sessionEnded = false
        cancelledCurrentTurn = false
        history.clear()
        context.activePlan = null
    }

    /** Action-only stop (distinct from ending the voice session — keeps listening alive!). */
    fun stopCurrentActionOnly(): AgentTurnResult {
        cancelledCurrentTurn = true
        return AgentTurnResult(
            replyText = context.normalizeReplyScript("Theek hai, current action rok diya hai. Main abhi bhi sun raha hoon."),
            actionStoppedOnly = true
        )
    }

    /** Idempotent voice-controlled session end — releases mic, cancels pending work, blocks late actions. */
    fun endVoiceSession(reason: String = "user ended voice session", farewell: String = ""): ActionOutcome {
        if (sessionEnded) {
            return ActionOutcome(
                ok = true,
                subtaskVerified = true,
                objectiveComplete = true,
                doNotClaimDone = false,
                summary = "Voice session already ended.",
                sessionEnded = true,
                metadata = mapOf("already_ended" to true, "app_running" to true)
            )
        }
        sessionEnded = true
        cancelledCurrentTurn = true
        onSessionEnd()
        val msg = farewell.trim().ifEmpty { "Voice session band kar diya hai. Jab zaroorat ho dobara start kar lein." }
        return ActionOutcome(
            ok = true,
            subtaskVerified = true,
            objectiveComplete = true,
            doNotClaimDone = false,
            summary = context.normalizeReplyScript(msg),
            sessionEnded = true,
            metadata = mapOf("already_ended" to false, "app_running" to true, "reason" to reason)
        )
    }

    suspend fun handleUserTurn(
        transcript: String,
        alternatives: List<String> = emptyList(),
        screenJpeg: ByteArray? = null
    ): AgentTurnResult {
        val t0 = System.nanoTime()
        if (sessionEnded) {
            return AgentTurnResult(
                replyText = "Voice session ended. Start a new session to continue.",
                sessionEnded = true,
                latencyMs = (System.nanoTime() - t0) / 1_000_000L
            )
        }
        cancelledCurrentTurn = false

        val cleanRaw = transcript.trim()
        if (cleanRaw.isEmpty()) {
            return AgentTurnResult(replyText = "", latencyMs = (System.nanoTime() - t0) / 1_000_000L)
        }

        // Action-only stop ("stop", "bas", "ruko") keeps voice session alive!
        if (ConversationContext.isActionStopOnly(cleanRaw)) {
            return stopCurrentActionOnly().copy(latencyMs = (System.nanoTime() - t0) / 1_000_000L)
        }

        val installedApps = capabilities.listInstalledAppNames()
        val grounding = SpeechGrounding.groundTranscript(
            transcript = cleanRaw,
            visibleEntities = installedApps,
            alternatives = alternatives,
            mode = SpeechGrounding.Mode.COMMAND,
            recentContext = listOfNotNull(context.lastOpenedApp.takeIf { it.isNotBlank() })
        )
        context.lastGrounding = grounding
        context.recordUtterance(grounding.normalizedText.ifBlank { cleanRaw })

        if (grounding.needsClarification) {
            return AgentTurnResult(
                replyText = context.normalizeReplyScript(grounding.clarificationQuestion),
                latencyMs = (System.nanoTime() - t0) / 1_000_000L
            )
        }

        val userPrompt = buildString {
            append(grounding.normalizedText.ifBlank { cleanRaw })
            if (grounding.resolvedEntity != null) {
                append(" [context match: ").append(grounding.resolvedEntity).append("]")
            }
        }
        history.add(ChatMessage(role = "user", content = userPrompt))
        trimHistory()

        val systemPrompt = PromptBuilder.buildSystemPrompt(
            language = context.preferredLanguage,
            installedAppsSample = installedApps,
            screenAwarenessActive = screenJpeg != null
        )

        val provider = providerFactory()
        val resp = provider.complete(
            systemPrompt = systemPrompt,
            messages = history.toList(),
            tools = ActionSchema.tools,
            screenJpeg = screenJpeg
        )

        if (sessionEnded || cancelledCurrentTurn) {
            return AgentTurnResult(
                replyText = "",
                sessionEnded = sessionEnded,
                actionStoppedOnly = !sessionEnded && cancelledCurrentTurn,
                latencyMs = (System.nanoTime() - t0) / 1_000_000L
            )
        }

        if (resp.error != null) {
            return AgentTurnResult(
                replyText = context.normalizeReplyScript("Provider error: ${resp.error}"),
                latencyMs = (System.nanoTime() - t0) / 1_000_000L
            )
        }

        val outcomes = mutableListOf<ActionOutcome>()
        for (call in resp.toolCalls) {
            if (sessionEnded) {
                outcomes.add(
                    ActionOutcome(
                        ok = false,
                        summary = "Refused late action '${call.name}': voice session has ended.",
                        sessionEnded = true
                    )
                )
                break
            }
            if (call.name == "end_session") {
                val endOut = endVoiceSession(
                    reason = (call.args["reason"] as? String).orEmpty(),
                    farewell = (call.args["farewell"] as? String).orEmpty()
                )
                outcomes.add(endOut)
                return AgentTurnResult(
                    replyText = endOut.summary,
                    outcomes = outcomes,
                    sessionEnded = true,
                    latencyMs = (System.nanoTime() - t0) / 1_000_000L
                )
            }
            when (val decision = safetyGate.evaluate(call, context)) {
                is GateDecision.Deny -> {
                    outcomes.add(
                        ActionOutcome(
                            ok = false,
                            summary = decision.reason,
                            metadata = mapOf("duplicate_send_blocked" to decision.duplicateSendBlocked)
                        )
                    )
                }
                is GateDecision.RequireApproval -> {
                    return AgentTurnResult(
                        replyText = context.normalizeReplyScript(decision.request.summary),
                        outcomes = outcomes,
                        pendingApproval = decision.request,
                        latencyMs = (System.nanoTime() - t0) / 1_000_000L
                    )
                }
                GateDecision.Allow -> {
                    val outcome = dispatchTool(call)
                    outcomes.add(outcome)
                    history.add(ChatMessage(role = "tool", content = outcome.summary, toolCallId = call.id, toolName = call.name))
                }
            }
        }

        val reply = resp.text.ifBlank {
            outcomes.lastOrNull()?.summary ?: "Done."
        }
        val cleanReply = context.normalizeReplyScript(reply)
        history.add(ChatMessage(role = "assistant", content = cleanReply))
        trimHistory()

        return AgentTurnResult(
            replyText = cleanReply,
            outcomes = outcomes,
            sessionEnded = sessionEnded,
            latencyMs = (System.nanoTime() - t0) / 1_000_000L
        )
    }

    /** Execute a consequential action ONLY after the user taps Approve in the UI. */
    suspend fun executeApprovedAction(request: ApprovalRequest): AgentTurnResult {
        val t0 = System.nanoTime()
        if (sessionEnded) {
            return AgentTurnResult(
                replyText = "Voice session already ended; approved action was cancelled.",
                sessionEnded = true,
                latencyMs = (System.nanoTime() - t0) / 1_000_000L
            )
        }
        val outcome = dispatchTool(request.toolCall)
        if (outcome.ok) {
            safetyGate.markCompleted(request.toolCall, context)
        }
        val reply = context.normalizeReplyScript(outcome.summary)
        history.add(ChatMessage(role = "assistant", content = reply))
        trimHistory()
        return AgentTurnResult(
            replyText = reply,
            outcomes = listOf(outcome),
            latencyMs = (System.nanoTime() - t0) / 1_000_000L
        )
    }

    private suspend fun dispatchTool(call: ToolCall): ActionOutcome {
        return when (call.name) {
            "manage_plan" -> handleManagePlan(call.args)
            else -> {
                val res = capabilities.execute(call)
                if (call.name == "open_app" && res.ok) {
                    (call.args["app_name"] as? String)?.let { context.lastOpenedApp = it }
                }
                res
            }
        }
    }

    private fun handleManagePlan(args: Map<String, Any?>): ActionOutcome {
        val act = (args["action"] as? String)?.trim()?.lowercase().orEmpty()
        return when (act) {
            "start" -> {
                val goal = (args["goal"] as? String).orEmpty()
                val ms = (args["milestones"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
                val comps = (args["required_components"] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
                val crit = (args["completion_criterion"] as? String).orEmpty()
                val plan = context.startPlan(goal, ms, crit, comps)
                ActionOutcome(
                    ok = true,
                    subtaskVerified = false,
                    objectiveComplete = false,
                    doNotClaimDone = true,
                    summary = "Plan started: ${plan.goal} (${plan.milestones.size} steps, ${plan.requiredComponents.size} components)."
                )
            }
            "complete" -> {
                val idx = (args["index"] as? Number)?.toInt() ?: context.activePlan?.nextPending()?.index ?: -1
                val ev = (args["evidence"] as? String).orEmpty()
                val ok = context.completeMilestone(idx, ev)
                val complete = context.activePlan?.isComplete() == true
                ActionOutcome(
                    ok = ok,
                    subtaskVerified = ok,
                    objectiveComplete = complete,
                    doNotClaimDone = !complete,
                    summary = if (complete) "All plan milestones verified complete." else "Milestone $idx verified; remaining steps pending."
                )
            }
            "fail" -> {
                val idx = (args["index"] as? Number)?.toInt() ?: context.activePlan?.nextPending()?.index ?: -1
                val reason = (args["reason"] as? String).orEmpty()
                val ok = context.recordMilestoneFailure(idx, reason)
                ActionOutcome(
                    ok = ok,
                    subtaskVerified = false,
                    objectiveComplete = false,
                    doNotClaimDone = true,
                    summary = "Recorded stall on step $idx ($reason); completed milestones preserved."
                )
            }
            "clear" -> {
                context.activePlan = null
                ActionOutcome(ok = true, subtaskVerified = true, objectiveComplete = true, doNotClaimDone = false, summary = "Plan cleared.")
            }
            else -> {
                val p = context.activePlan
                ActionOutcome(
                    ok = true,
                    objectiveComplete = p?.isComplete() == true,
                    doNotClaimDone = p?.isComplete() != true,
                    summary = if (p == null) "No active plan." else "Plan '${p.goal}': complete=${p.isComplete()}"
                )
            }
        }
    }

    private fun trimHistory() {
        while (history.size > 16) {
            history.removeAt(0)
        }
    }
}
