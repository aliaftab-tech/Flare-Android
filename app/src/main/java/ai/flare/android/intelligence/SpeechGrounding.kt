package ai.flare.android.intelligence

import kotlin.math.max
import kotlin.math.min

/**
 * Contextual multilingual speech grounding ported from Flare Desktop
 * (`src/freefall/live/speech.py`, MIT License, Copyright (c) 2026 Ali Aftab).
 *
 * Resolves Pakistani Urdu, Roman Urdu, English, and code-switched utterances
 * dynamically against runtime entities (installed app labels, visible items,
 * recent context) and Android SpeechRecognizer N-best alternatives — with ZERO
 * hard-coded phrase dictionaries or app-name lookup tables.
 */
object SpeechGrounding {

    enum class Mode {
        COMMAND,
        DICTATION,
        RECIPIENT,
        ATTACHMENT,
        AMOUNT,
        CONSEQUENTIAL
    }

    data class GroundResult(
        val rawText: String,
        val normalizedText: String,
        val selectedTranscript: String,
        val resolvedEntity: String? = null,
        val score: Double = 0.0,
        val selfCorrected: Boolean = false,
        val usedAlternative: Boolean = false,
        val needsClarification: Boolean = false,
        val clarificationQuestion: String = "",
        val candidates: List<String> = emptyList()
    )

    private val wordRegex = Regex("[a-z0-9]+", RegexOption.IGNORE_CASE)

    private val fillers = setOf(
        "um", "umm", "uh", "uhh", "uhm", "er", "err", "hm", "hmm",
        "acha", "achha", "yaar", "yar", "yrr", "bhai", "matlab", "wo", "woh",
        "like", "basically", "please", "plz", "kindly", "zara", "thora"
    )

    private val commandStopWords = setOf(
        "open", "close", "click", "tap", "press", "select", "focus", "switch",
        "show", "start", "launch", "run", "go", "to", "on", "in", "at", "the",
        "a", "an", "my", "this", "that", "it", "pe", "par", "pr", "mein", "me",
        "ko", "ki", "ka", "ke", "se", "karo", "kro", "kr", "krdo", "kardo",
        "kar", "do", "de", "dena", "kholo", "khol", "band", "bhejo", "send",
        "mail", "email", "message", "msg", "chat", "file", "button", "icon",
        "tab", "window", "app", "prompt", "likho", "write", "type", "attach",
        "kam", "zyada", "thori", "thoda", "please", "with", "for", "of", "and"
    )

    private val correctionPivotRegex = Regex(
        "\\b(?:nahi\\s+nahi|nahi\\s+wait|nahi\\s+balke|nahi\\s+balkay|no\\s+wait|no\\s+no|" +
            "actually\\s+wait|wait\\s+no|sorry\\s+no|i\\s+meant|i\\s+mean|balkay|balke|instead\\s+of\\s+that)\\b",
        RegexOption.IGNORE_CASE
    )

    private val numWords =
        "(?:\\d+(?:[.,]\\d+)?|one|two|three|four|five|six|seven|eight|nine|ten|" +
            "eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen|" +
            "twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|lakh|crore|" +
            "ek|do|teen|chaar|paanch|das|pandrah|bees|tees|chalees|pachas|sau|hazaar|hazar)"

    private val ambiguousAmountRegex = Regex(
        "\\b$numWords\\s+(?:or|ya|nahi\\s+ya|maybe)\\s+$numWords\\b",
        RegexOption.IGNORE_CASE
    )

    private val highStakesModes = setOf(Mode.RECIPIENT, Mode.ATTACHMENT, Mode.AMOUNT, Mode.CONSEQUENTIAL)

    private val fileExts = setOf("pdf", "txt", "doc", "docx", "xlsx", "csv", "png", "jpg", "jpeg", "zip")

    private val digraphs = listOf(
        "igh" to "i", "ph" to "f", "gh" to "g", "kh" to "k", "sh" to "s",
        "zh" to "s", "ch" to "c", "th" to "t", "dh" to "d", "bh" to "b",
        "ck" to "k", "qu" to "kw", "wh" to "w", "ee" to "i", "ea" to "i",
        "ie" to "i", "oo" to "u", "ou" to "u", "ai" to "e", "ay" to "e",
        "ey" to "e", "aa" to "a"
    )

    fun phoneticKey(token: String): String {
        var s = token.lowercase().replace(Regex("[^a-z0-9]"), "")
        if (s.isEmpty()) return ""
        for ((src, dst) in digraphs) {
            s = s.replace(src, dst)
        }
        val out = StringBuilder(s.length)
        for (i in s.indices) {
            val ch = s[i]
            val nxt = if (i + 1 < s.length) s[i + 1] else '\u0000'
            val mapped = when {
                ch == 'v' -> "w"
                ch == 'q' -> "k"
                ch == 'z' -> "s"
                ch == 'x' -> "ks"
                ch == 'c' -> if (nxt in charArrayOf('e', 'i', 'y')) "s" else "k"
                ch == 'y' && i > 0 -> "i"
                ch == 'h' && i > 0 && out.isNotEmpty() && out.last() !in charArrayOf('a', 'e', 'i', 'o', 'u') -> ""
                else -> ch.toString()
            }
            for (mc in mapped) {
                if (out.isEmpty() || out.last() != mc) {
                    out.append(mc)
                }
            }
        }
        return out.toString()
    }

    fun consonantSkeleton(token: String): String {
        val pk = phoneticKey(token)
        if (pk.isEmpty()) return ""
        val vowels = setOf('a', 'e', 'i', 'o', 'u')
        val sb = StringBuilder()
        for (i in pk.indices) {
            val ch = pk[i]
            if (ch !in vowels || (i == 0 && pk.length <= 4)) {
                sb.append(ch)
            }
        }
        return sb.toString().ifEmpty { pk }
    }

    private fun similarityRatio(a: String, b: String): Double {
        if (a == b) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        // Normalized Levenshtein similarity (fast, deterministic, pure Kotlin)
        val n = a.length
        val m = b.length
        var prev = IntArray(m + 1) { it }
        var curr = IntArray(m + 1)
        for (i in 1..n) {
            curr[0] = i
            for (j in 1..m) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
            }
            val tmp = prev
            prev = curr
            curr = tmp
        }
        val dist = prev[m]
        return 1.0 - dist.toDouble() / max(n, m).toDouble()
    }

    fun phoneticSimilarity(a: String, b: String): Double {
        val sa = a.lowercase().replace(Regex("[^a-z0-9]"), "")
        val sb = b.lowercase().replace(Regex("[^a-z0-9]"), "")
        if (sa.isEmpty() || sb.isEmpty()) return 0.0
        if (sa == sb) return 1.0
        val pka = phoneticKey(sa)
        val pkb = phoneticKey(sb)
        if (pka == pkb && pka.length >= 3) return 0.96
        val rawR = similarityRatio(sa, sb)
        val pkR = similarityRatio(pka, pkb)
        val ska = consonantSkeleton(sa)
        val skb = consonantSkeleton(sb)
        val skR = if (ska.isNotEmpty() && skb.isNotEmpty()) similarityRatio(ska, skb) else pkR
        val lenRatio = min(sa.length, sb.length).toDouble() / max(sa.length, sb.length).toDouble()
        if (lenRatio < 0.45 && min(ska.length, skb.length) < 3) {
            return rawR * 0.7
        }
        if (ska == skb && ska.length >= 3 && lenRatio >= 0.60) {
            return max(0.90, 0.35 * rawR + 0.35 * pkR + 0.30 * skR)
        }
        if (pka.length >= 4 && pkb.length >= 4 && (pkb.startsWith(pka) || pka.startsWith(pkb))) {
            return max(0.84, 0.30 * rawR + 0.40 * pkR + 0.30 * skR)
        }
        return 0.30 * rawR + 0.40 * pkR + 0.30 * skR
    }

    fun resolveSelfCorrection(text: String): Pair<String, Boolean> {
        val raw = text.trim().replace(Regex("\\s+"), " ")
        if (raw.isEmpty()) return "" to false
        val matches = correctionPivotRegex.findAll(raw).toList()
        if (matches.isEmpty()) return raw to false
        val after = raw.substring(matches.last().range.last + 1).trim(' ', ',', '.', ';', ':', '-')
        return if (after.isNotEmpty()) after to true else raw to false
    }

    fun stripHesitationFillers(text: String): String {
        val toks = text.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
        while (toks.isNotEmpty() && toks.first().trim(',', '.', '!', '?').lowercase() in fillers) {
            toks.removeAt(0)
        }
        return toks.joinToString(" ")
    }

    private fun entityScore(utterance: String, entity: String): Double {
        val eRaw = entity.trim()
        if (eRaw.isEmpty()) return 0.0
        val uLow = utterance.lowercase()
        val eLow = eRaw.lowercase()
        if (Regex("(?<!\\w)${Regex.escape(eLow)}(?!\\w)").containsMatchIn(uLow)) {
            return 1.0
        }
        val uAll = wordRegex.findAll(uLow).map { it.value }.toList()
        val eToks = wordRegex.findAll(eLow).map { it.value }.toList()
        if (uAll.isEmpty() || eToks.isEmpty()) return 0.0

        val eSet = eToks.toSet()
        val uToks = if (eSet.any { it in commandStopWords || it in fillers }) {
            uAll.filter { it !in fillers || it in eSet }
        } else {
            uAll.filter { it !in commandStopWords && it !in fillers }
        }.ifEmpty { uAll }

        val uSpans = buildList {
            addAll(uToks)
            for (i in 0 until uToks.size - 1) {
                add(uToks[i] + uToks[i + 1])
            }
        }
        val eJoined = eToks.joinToString("")
        if (eToks.size == 1) {
            return uSpans.maxOf { phoneticSimilarity(it, eToks[0]) }
        }
        val joinedBest = uSpans.maxOf { phoneticSimilarity(it, eJoined) }
        val meaningful = eToks.filter { it !in fileExts }.ifEmpty { eToks }
        val perTok = meaningful.map { et -> uSpans.maxOf { phoneticSimilarity(it, et) } }
        val matchedToks = perTok.count { it >= 0.72 }
        val avgAll = perTok.average()
        val topTok = perTok.maxOrNull() ?: 0.0
        return when {
            matchedToks == meaningful.size -> max(joinedBest, min(0.99, avgAll + 0.06))
            matchedToks >= 2 -> max(
                joinedBest,
                0.86 * perTok.sortedDescending().take(matchedToks).average()
            )
            matchedToks == 1 && meaningful.size >= 2 -> max(joinedBest, topTok * 0.82)
            else -> max(joinedBest, avgAll)
        }
    }

    fun groundTranscript(
        transcript: String,
        visibleEntities: List<String> = emptyList(),
        alternatives: List<String> = emptyList(),
        mode: Mode = Mode.COMMAND,
        recentContext: List<String> = emptyList()
    ): GroundResult {
        val raw = transcript.trim()
        if (raw.isEmpty()) return GroundResult("", "", "")

        if (mode == Mode.DICTATION) {
            return GroundResult(
                rawText = raw,
                normalizedText = raw,
                selectedTranscript = raw,
                needsClarification = false
            )
        }

        if ((mode == Mode.AMOUNT || ambiguousAmountRegex.containsMatchIn(raw)) &&
            ambiguousAmountRegex.containsMatchIn(raw)
        ) {
            return GroundResult(
                rawText = raw,
                normalizedText = raw,
                selectedTranscript = raw,
                needsClarification = true,
                clarificationQuestion = "Exact amount confirm kar dein taake ghalti na ho."
            )
        }

        val altList = buildList {
            add(raw)
            for (a in alternatives) {
                val s = a.trim()
                if (s.isNotEmpty() && s !in this) add(s)
            }
        }

        val entities = buildList {
            val seen = mutableSetOf<String>()
            for (ent in visibleEntities + recentContext) {
                val clean = ent.trim().replace(Regex("\\s+"), " ")
                if (clean.isNotEmpty() && seen.add(clean.lowercase())) add(clean)
            }
        }

        var bestAltIdx = 0
        var bestAltClean = raw
        var bestAltCorrected = false
        var bestScored: List<Pair<Double, String>> = emptyList()
        var bestRank = Triple(-1.0, 0, -1.0)

        for ((idx, candTxt) in altList.withIndex()) {
            val (revised, selfCorr) = resolveSelfCorrection(candTxt)
            val cleaned = stripHesitationFillers(revised)
            if (entities.isEmpty()) {
                if (idx == 0) {
                    bestAltClean = cleaned
                    bestAltCorrected = selfCorr
                }
                continue
            }
            val lowClean = cleaned.lowercase()
            val scored = entities.map { ent -> entityScore(cleaned, ent) to ent }
                .sortedWith(
                    compareByDescending<Pair<Double, String>> { it.first }
                        .thenByDescending { (_, ent) ->
                            val p = lowClean.indexOf(ent.lowercase())
                            if (p >= 0) -p else -10_000
                        }
                )
            val topS = scored.firstOrNull()?.first ?: 0.0
            val strongHits = scored.count { it.first >= 0.85 }
            val strongSum = scored.filter { it.first >= 0.72 }.sumOf { it.first }
            val adjTop = if (idx == 0) topS else if (strongHits <= 1) topS - 0.02 else topS
            val rank = Triple(adjTop, strongHits, strongSum)
            if (rank.first > bestRank.first ||
                (rank.first == bestRank.first && rank.second > bestRank.second) ||
                (rank.first == bestRank.first && rank.second == bestRank.second && rank.third > bestRank.third)
            ) {
                bestRank = rank
                bestAltIdx = idx
                bestAltClean = cleaned
                bestAltCorrected = selfCorr
                bestScored = scored
            }
        }

        if (bestScored.isEmpty() || bestScored[0].first < 0.65) {
            return GroundResult(
                rawText = raw,
                normalizedText = bestAltClean,
                selectedTranscript = altList[bestAltIdx],
                selfCorrected = bestAltCorrected,
                usedAlternative = bestAltIdx > 0
            )
        }

        val (topScore, topEnt) = bestScored[0]
        val (secondScore, secondEnt) = if (bestScored.size > 1) bestScored[1] else (0.0 to "")
        val margin = topScore - secondScore
        val highStakes = mode in highStakesModes

        if (highStakes && secondScore >= 0.62 && (margin <= 0.18 || secondScore >= 0.78)) {
            val close = bestScored.filter { it.first >= max(0.62, topScore - 0.18) }.take(4).map { it.second }
            if (close.size >= 2) {
                val opts = if (close.size == 2) "${close[0]} ya ${close[1]}" else close.joinToString(", ")
                return GroundResult(
                    rawText = raw,
                    normalizedText = bestAltClean,
                    selectedTranscript = altList[bestAltIdx],
                    score = topScore,
                    selfCorrected = bestAltCorrected,
                    usedAlternative = bestAltIdx > 0,
                    needsClarification = true,
                    clarificationQuestion = "Konsa select karoon: $opts?",
                    candidates = close
                )
            }
        }

        val lowSel = bestAltClean.lowercase()
        val bothExplicit = topEnt.isNotEmpty() && secondEnt.isNotEmpty() &&
            lowSel.contains(topEnt.lowercase()) && lowSel.contains(secondEnt.lowercase()) &&
            !topEnt.equals(secondEnt, ignoreCase = true)

        if (!highStakes && !bothExplicit && secondScore >= 0.72 && margin < 0.05) {
            val close = bestScored.filter { it.first >= topScore - 0.05 }.take(4).map { it.second }
            if (close.size >= 2) {
                return GroundResult(
                    rawText = raw,
                    normalizedText = bestAltClean,
                    selectedTranscript = altList[bestAltIdx],
                    score = topScore,
                    selfCorrected = bestAltCorrected,
                    usedAlternative = bestAltIdx > 0,
                    needsClarification = true,
                    clarificationQuestion = "Konsa: ${close[0]} ya ${close[1]}?",
                    candidates = close
                )
            }
        }

        return GroundResult(
            rawText = raw,
            normalizedText = bestAltClean,
            selectedTranscript = altList[bestAltIdx],
            resolvedEntity = topEnt,
            score = topScore,
            selfCorrected = bestAltCorrected,
            usedAlternative = bestAltIdx > 0,
            needsClarification = false
        )
    }
}
