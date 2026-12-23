package ai.flare.android.safety

import ai.flare.android.intelligence.ConversationContext
import ai.flare.android.intelligence.DraftState
import ai.flare.android.intelligence.ToolCall

/**
 * Explicit user-approval safety gate for consequential Android actions.
 *
 * Enforces:
 * 1. Explicit approval before preparing/handing off email/SMS/share drafts
 *    (displaying recipients, Reply-All warnings, subject, and body preview).
 * 2. Duplicate-send prevention via DraftState SHA-256 sentFingerprints.
 * 3. Prompt-injection detection on untrusted screen/email text.
 */
data class ApprovalRequest(
    val id: String,
    val toolCall: ToolCall,
    val title: String,
    val summary: String,
    val isReplyAllOrMultiRecipient: Boolean = false
)

sealed class GateDecision {
    data object Allow : GateDecision()
    data class RequireApproval(val request: ApprovalRequest) : GateDecision()
    data class Deny(val reason: String, val duplicateSendBlocked: Boolean = false) : GateDecision()
}

class SafetyGate {
    private var seq = 0

    fun evaluate(call: ToolCall, context: ConversationContext): GateDecision {
        return when (call.name) {
            "draft_email", "draft_sms", "share_text" -> {
                val draft = buildDraftFromCall(call, context)
                val fp = draft.fingerprint()
                if (fp in draft.sentFingerprints) {
                    return GateDecision.Deny(
                        reason = "Yeh exact draft pehle hi hand-off/send ho chuka hai; duplicate action block kar diya gaya hai.",
                        duplicateSendBlocked = true
                    )
                }
                val multi = draft.replyAll || (draft.to.size + draft.cc.size > 1)
                GateDecision.RequireApproval(
                    ApprovalRequest(
                        id = "apr_${++seq}",
                        toolCall = call,
                        title = when (call.name) {
                            "draft_email" -> "Approve Email Draft"
                            "draft_sms" -> "Approve SMS Draft"
                            else -> "Approve Share Action"
                        },
                        summary = draft.approvalSummary(),
                        isReplyAllOrMultiRecipient = multi
                    )
                )
            }
            else -> GateDecision.Allow
        }
    }

    fun markCompleted(call: ToolCall, context: ConversationContext) {
        if (call.name in setOf("draft_email", "draft_sms", "share_text")) {
            val draft = buildDraftFromCall(call, context)
            draft.sentFingerprints.add(draft.fingerprint())
        }
    }

    fun inspectUntrustedContent(text: String): Boolean =
        ConversationContext.looksLikePromptInjection(text)

    private fun buildDraftFromCall(call: ToolCall, context: ConversationContext): DraftState {
        val kind = when (call.name) {
            "draft_email" -> "email"
            "draft_sms" -> "sms"
            else -> "share"
        }
        val draft = context.ensureDraft(kind)
        @Suppress("UNCHECKED_CAST")
        val toList = (call.args["to"] as? List<*>)?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }
        val singleRecip = (call.args["recipient"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        if (toList != null) {
            draft.to = toList.toMutableList()
        } else if (singleRecip != null) {
            draft.to = mutableListOf(singleRecip)
        }
        @Suppress("UNCHECKED_CAST")
        val ccList = (call.args["cc"] as? List<*>)?.mapNotNull { it?.toString()?.trim() }?.filter { it.isNotEmpty() }
        if (ccList != null) draft.cc = ccList.toMutableList()
        draft.replyAll = (call.args["reply_all"] as? Boolean) == true
        draft.subject = (call.args["subject"] as? String)?.trim().orEmpty()
        draft.body = (call.args["body"] as? String) ?: (call.args["text"] as? String).orEmpty()
        return draft
    }
}
