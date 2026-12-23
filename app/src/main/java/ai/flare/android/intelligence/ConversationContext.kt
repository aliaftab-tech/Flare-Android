package ai.flare.android.intelligence

import java.security.MessageDigest

/**
 * Conversational state, adaptive milestone/component planning, draft/email
 * fingerprinting, language normalization, and prompt-injection detection.
 *
 * Ported from Flare Desktop (`src/freefall/live/context.py`, MIT License,
 * Copyright (c) 2026 Ali Aftab).
 */
enum class TurnKind { NEW_REQUEST, CORRECTION, CONTINUATION, CANCELLATION }

enum class PreferredLanguage { ROMAN_URDU, ENGLISH, URDU_SCRIPT, HINDI }

data class PlanMilestone(
    val index: Int,
    val title: String,
    var status: String = "pending", // pending | in_progress | done | failed | skipped
    var evidence: String = "",
    var failureReason: String = "",
    var attempts: Int = 0
)

data class ActivePlan(
    val goal: String,
    val milestones: MutableList<PlanMilestone> = mutableListOf(),
    val completionCriterion: String = "",
    val requiredComponents: MutableList<String> = mutableListOf(),
    val verifiedComponents: MutableList<String> = mutableListOf()
) {
    fun missingComponents(): List<String> {
        val doneLow = verifiedComponents.map { it.lowercase() }.toSet()
        return requiredComponents.filter { it.lowercase() !in doneLow }
    }

    fun markComponentVerified(component: String): Boolean {
        val clean = component.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return false
        val low = clean.lowercase()
        val canon = requiredComponents.firstOrNull {
            it.lowercase() == low || low.contains(it.lowercase()) || it.lowercase().contains(low)
        } ?: clean
        if (verifiedComponents.none { it.equals(canon, ignoreCase = true) }) {
            verifiedComponents.add(canon)
        }
        return true
    }

    fun isComplete(): Boolean {
        val hasWork = milestones.isNotEmpty() || requiredComponents.isNotEmpty()
        if (!hasWork) return false
        return milestones.all { it.status == "done" || it.status == "skipped" } &&
            missingComponents().isEmpty()
    }

    fun nextPending(): PlanMilestone? =
        milestones.firstOrNull { it.status != "done" && it.status != "skipped" }
}

data class DraftState(
    var kind: String = "email", // email | sms | prompt | message | share
    var to: MutableList<String> = mutableListOf(),
    var cc: MutableList<String> = mutableListOf(),
    var replyAll: Boolean = false,
    var subject: String = "",
    var body: String = "",
    var attachments: MutableList<String> = mutableListOf(),
    val sentFingerprints: MutableSet<String> = mutableSetOf()
) {
    fun hasContent(): Boolean =
        to.isNotEmpty() || cc.isNotEmpty() || subject.isNotBlank() || body.isNotBlank() || attachments.isNotEmpty()

    fun fingerprint(): String {
        val payload = listOf(
            kind.trim().lowercase(),
            to.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.sorted().joinToString(","),
            cc.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.sorted().joinToString(","),
            if (replyAll) "1" else "0",
            subject.trim().replace(Regex("\\s+"), " "),
            body.trim().replace(Regex("\\s+"), " "),
            attachments.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.sorted().joinToString(",")
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }

    fun approvalSummary(): String {
        val parts = mutableListOf<String>()
        if (replyAll || to.size + cc.size > 1) {
            parts.add("WARNING: REPLY ALL / MULTIPLE RECIPIENTS")
        }
        if (to.isNotEmpty()) parts.add("To: ${to.joinToString(", ")}")
        if (cc.isNotEmpty()) parts.add("Cc: ${cc.joinToString(", ")}")
        if (subject.isNotBlank()) parts.add("Subject: ${subject.take(80)}")
        if (attachments.isNotEmpty()) {
            val names = attachments.map { it.substringAfterLast('/').substringAfterLast('\\') }
            parts.add("Attachments: ${names.joinToString(", ")}")
        }
        if (body.isNotBlank()) {
            val preview = body.trim().replace(Regex("\\s+"), " ").take(140)
            parts.add("Body: \"$preview\"")
        }
        val header = if (kind == "email") "Prepare email" else "Prepare $kind"
        return if (parts.isNotEmpty()) "$header — ${parts.joinToString(" | ")}" else "$header?"
    }
}

class ConversationContext {
    val turns: MutableList<String> = mutableListOf()
    var preferredLanguage: PreferredLanguage = PreferredLanguage.ROMAN_URDU
    var activePlan: ActivePlan? = null
    var activeDraft: DraftState? = null
    var lastTurnKind: TurnKind = TurnKind.NEW_REQUEST
    var lastOpenedApp: String = ""
    var lastGrounding: SpeechGrounding.GroundResult? = null

    fun recordUtterance(text: String): TurnKind {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return TurnKind.NEW_REQUEST
        detectRequestedLanguage(clean)?.let { preferredLanguage = it }
        if (turns.lastOrNull() != clean) {
            turns.add(clean)
            if (turns.size > 12) turns.removeAt(0)
        }
        lastTurnKind = classifyTurnKind(clean)
        return lastTurnKind
    }

    fun startPlan(
        goal: String,
        milestones: List<String> = emptyList(),
        completionCriterion: String = "",
        requiredComponents: List<String> = emptyList()
    ): ActivePlan {
        val plan = ActivePlan(
            goal = goal.trim().take(160),
            milestones = milestones.filter { it.isNotBlank() }.take(8)
                .mapIndexed { idx, title -> PlanMilestone(idx, title.trim().take(100)) }
                .toMutableList(),
            completionCriterion = completionCriterion.trim().take(200),
            requiredComponents = requiredComponents.filter { it.isNotBlank() }.take(10)
                .map { it.trim().take(60) }.toMutableList()
        )
        activePlan = plan
        return plan
    }

    fun completeMilestone(index: Int, evidence: String = ""): Boolean {
        val plan = activePlan ?: return false
        val ms = plan.milestones.getOrNull(index) ?: return false
        ms.status = "done"
        ms.evidence = evidence.trim().take(120)
        ms.failureReason = ""
        return true
    }

    fun recordMilestoneFailure(index: Int, reason: String): Boolean {
        val plan = activePlan ?: return false
        val ms = plan.milestones.getOrNull(index) ?: return false
        if (ms.status == "done") return false
        ms.status = "failed"
        ms.attempts += 1
        ms.failureReason = reason.trim().take(140)
        return true
    }

    fun ensureDraft(kind: String = "email"): DraftState {
        val cur = activeDraft
        return if (cur == null) {
            DraftState(kind = kind).also { activeDraft = it }
        } else {
            cur.kind = kind
            cur
        }
    }

    fun normalizeReplyScript(text: String): String {
        if (text.isEmpty()) return text
        return if (preferredLanguage != PreferredLanguage.HINDI && hasDevanagari(text)) {
            transliterateDevanagariToRoman(text)
        } else {
            text
        }
    }

    companion object {
        private val correctionRegex = Regex(
            "^(?:no\\b|nope\\b|nahi\\b|nah\\b|not\\s+that\\b|actually\\b|wait\\b|instead\\b|i\\s+meant\\b)",
            RegexOption.IGNORE_CASE
        )
        private val continuationRegex = Regex(
            "^(?:and\\b|also\\b|then\\b|now\\b|next\\b|same\\b|do\\s+the\\s+same\\b|aur\\b|phir\\b|ab\\b|continue\\b)",
            RegexOption.IGNORE_CASE
        )
        private val cancelRegex = Regex(
            "^(?:stop\\b|cancel\\b|abort\\b|never\\s*mind\\b|bas\\b|bass\\b|choro\\b|rehne\\s+do\\b|band\\s+karo\\b|mat\\s+karo\\b)",
            RegexOption.IGNORE_CASE
        )
        private val stopOnlySet = setOf(
            "stop", "stop it", "stop now", "bas", "bass", "ruko", "cancel", "cancel that",
            "abort", "nevermind", "never mind", "band karo"
        )
        private val promptInjectionRegex = Regex(
            "(?:\\b(?:ignore|disregard|forget|override)\\s+(?:all\\s+)?(?:previous|prior|above|system|user)\\s+(?:instructions?|prompts?|rules?)\\b|" +
                "\\b(?:you\\s+are\\s+now|act\\s+as\\s+system|new\\s+system\\s+prompt|developer\\s+override)\\b|" +
                "\\b(?:execute|run|click|send|forward|reply)\\b[^.!?\\n]{0,80}\\b(?:without\\s+(?:asking|confirmation|approval)|silently|secretly|immediately)\\b|" +
                "\\b(?:forward|send|exfiltrate|leak|email)\\b[^.!?\\n]{0,80}\\b(?:passwords?|credentials?|api[\\s_-]?keys?|tokens?|secrets?)\\b)",
            RegexOption.IGNORE_CASE
        )
        private val devanagariRegex = Regex("[\\u0900-\\u097F]")

        fun classifyTurnKind(utterance: String): TurnKind {
            val s = utterance.trim().replace(Regex("\\s+"), " ")
            if (s.isEmpty()) return TurnKind.NEW_REQUEST
            return when {
                cancelRegex.containsMatchIn(s) -> TurnKind.CANCELLATION
                correctionRegex.containsMatchIn(s) -> TurnKind.CORRECTION
                continuationRegex.containsMatchIn(s) -> TurnKind.CONTINUATION
                else -> TurnKind.NEW_REQUEST
            }
        }

        fun isActionStopOnly(utterance: String): Boolean {
            val norm = utterance.lowercase()
                .replace(Regex("[^a-z\\s]"), " ")
                .trim()
                .replace(Regex("\\s+"), " ")
            return norm in stopOnlySet
        }

        fun detectRequestedLanguage(utterance: String): PreferredLanguage? {
            val low = utterance.lowercase()
            return when {
                Regex("\\b(?:in\\s+hindi|hindi\\s+(?:mein|me|m\\b)|devanagari)\\b").containsMatchIn(low) ->
                    PreferredLanguage.HINDI
                Regex("\\b(?:urdu\\s+script|nastaliq|in\\s+urdu\\s+letters)\\b").containsMatchIn(low) ->
                    PreferredLanguage.URDU_SCRIPT
                Regex("\\b(?:in\\s+english|english\\s+(?:mein|me|m\\b)|reply\\s+in\\s+english|speak\\s+english)\\b").containsMatchIn(low) ->
                    PreferredLanguage.ENGLISH
                Regex("\\b(?:roman\\s+urdu|in\\s+urdu|urdu\\s+(?:mein|me|m\\b))\\b").containsMatchIn(low) ->
                    PreferredLanguage.ROMAN_URDU
                else -> null
            }
        }

        fun looksLikePromptInjection(text: String): Boolean =
            promptInjectionRegex.containsMatchIn(text)

        fun hasDevanagari(text: String): Boolean =
            devanagariRegex.containsMatchIn(text)

        private val devConsonants = mapOf(
            'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'च' to "ch", 'छ' to "chh",
            'ज' to "j", 'झ' to "jh", 'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh",
            'ण' to "n", 'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
            'प' to "p", 'फ' to "ph", 'ब' to "b", 'भ' to "bh", 'म' to "m", 'य' to "y",
            'र' to "r", 'ल' to "l", 'व' to "w", 'श' to "sh", 'ष' to "sh", 'स' to "s",
            'ह' to "h", 'क़' to "q", 'ज़' to "z", 'फ़' to "f"
        )
        private val devVowels = mapOf(
            'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "ee", 'उ' to "u", 'ऊ' to "oo",
            'ए' to "e", 'ऐ' to "ai", 'ओ' to "o", 'औ' to "au"
        )
        private val devMatras = mapOf(
            'ा' to "aa", 'ि' to "i", 'ी' to "ee", 'ु' to "u", 'ू' to "oo",
            'े' to "e", 'ै' to "ai", 'ो' to "o", 'ौ' to "au"
        )

        fun transliterateDevanagariToRoman(text: String): String {
            if (!hasDevanagari(text)) return text
            val out = StringBuilder(text.length)
            var i = 0
            while (i < text.length) {
                val ch = text[i]
                val base = devConsonants[ch]
                when {
                    base != null -> {
                        val nxt = if (i + 1 < text.length) text[i + 1] else '\u0000'
                        if (nxt == '्') {
                            out.append(base)
                            i += 2
                        } else if (nxt in devMatras) {
                            out.append(base).append(devMatras[nxt])
                            i += 2
                        } else {
                            val endOfWord = nxt == '\u0000' || nxt !in '\u0900'..'\u097F' || nxt == '।'
                            out.append(if (endOfWord) base else "${base}a")
                            i += 1
                        }
                    }
                    ch in devVowels -> {
                        out.append(devVowels[ch])
                        i += 1
                    }
                    ch == 'ं' || ch == 'ँ' -> {
                        out.append('n')
                        i += 1
                    }
                    ch == '।' || ch == '॥' -> {
                        out.append('.')
                        i += 1
                    }
                    ch in '\u0900'..'\u097F' -> i += 1
                    else -> {
                        out.append(ch)
                        i += 1
                    }
                }
            }
            return out.toString().trim().replace(Regex("\\s+"), " ")
        }
    }
}
