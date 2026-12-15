package com.autoresponder.fb.match

import com.autoresponder.fb.data.MatchType
import com.autoresponder.fb.data.Rule
import java.text.Normalizer

data class MatcherConfig(
    val similarityThresholdPercent: Int = 50,
    val ignoreAccents: Boolean = true
)

/** [matchedTrigger] is the specific trigger pattern (from [Rule.triggerVariants]) that actually
 * matched — a WELCOME match has no trigger text, reported as null. Used so stats/activity-log
 * entries reflect which phrasing a contact actually used, not just always the rule's first
 * configured variant. */
data class RuleMatch(val rule: Rule, val matchedTrigger: String?)

/**
 * Wildcard "*" is translated to regex ".*"; everything else is escaped literally.
 * Similarity match uses a normalized Levenshtein ratio against a configurable threshold.
 */
object RuleMatcher {

    fun findMatch(
        incomingText: String,
        rules: List<Rule>,
        isFirstMessageFromSender: Boolean,
        config: MatcherConfig = MatcherConfig()
    ): Rule? = findMatchDetailed(incomingText, rules, isFirstMessageFromSender, config)?.rule

    fun findMatchDetailed(
        incomingText: String,
        rules: List<Rule>,
        isFirstMessageFromSender: Boolean,
        config: MatcherConfig = MatcherConfig()
    ): RuleMatch? {
        for (rule in rules) {
            val outcome = matchOutcome(incomingText, rule, isFirstMessageFromSender, config)
            if (outcome is MatchOutcome.Matched) return RuleMatch(rule, outcome.trigger)
        }
        return null
    }

    fun matches(
        incomingText: String,
        rule: Rule,
        isFirstMessageFromSender: Boolean,
        config: MatcherConfig = MatcherConfig()
    ): Boolean = matchOutcome(incomingText, rule, isFirstMessageFromSender, config) is MatchOutcome.Matched

    // A sealed type (not a string sentinel) so "no match" can never be confused with a real
    // match whose trigger text happens to equal whatever sentinel value was chosen — a prior
    // version of this file used a literal string as the "no match" marker, which broke matching
    // for any rule whose trigger text happened to equal that exact literal.
    private sealed class MatchOutcome {
        object NoMatch : MatchOutcome()
        data class Matched(val trigger: String?) : MatchOutcome()
    }

    private fun matchOutcome(
        incomingText: String,
        rule: Rule,
        isFirstMessageFromSender: Boolean,
        config: MatcherConfig
    ): MatchOutcome {
        if (rule.matchType == MatchType.WELCOME) {
            return if (isFirstMessageFromSender) MatchOutcome.Matched(null) else MatchOutcome.NoMatch
        }

        var text = if (rule.caseSensitive) incomingText else incomingText.lowercase()
        if (config.ignoreAccents) text = stripAccents(text)
        val textTrimmed = text.trim()

        // A rule matches if ANY of its alternative trigger patterns matches — lets one rule
        // cover several phrasings (e.g. "harga?//berapa?//brp") instead of needing one rule per phrase.
        val matchedRawTrigger = rule.triggerVariants.filter { it.isNotBlank() }.firstOrNull { rawTrigger ->
            var trigger = if (rule.caseSensitive) rawTrigger else rawTrigger.lowercase()
            if (config.ignoreAccents) trigger = stripAccents(trigger)
            when (rule.matchType) {
                MatchType.EXACT -> textTrimmed == trigger.trim()
                MatchType.WILDCARD -> wildcardToRegex(trigger).matches(text)
                MatchType.REGEX -> {
                    // Use RegexOption.IGNORE_CASE instead of lowercasing the pattern string —
                    // lowercasing would corrupt character classes like "[A-Z]". Accent-stripping
                    // is still safe to apply to both the pattern and the subject text.
                    val options = if (rule.caseSensitive) emptySet() else setOf(RegexOption.IGNORE_CASE)
                    val subject = if (config.ignoreAccents) stripAccents(incomingText) else incomingText
                    val pattern = if (config.ignoreAccents) stripAccents(rawTrigger) else rawTrigger
                    runCatching { Regex(pattern, options).containsMatchIn(subject) }.getOrDefault(false)
                }
                MatchType.SIMILARITY ->
                    similarityRatio(textTrimmed, trigger.trim()) >= config.similarityThresholdPercent / 100.0
                MatchType.WELCOME -> isFirstMessageFromSender
            }
        }
        return matchedRawTrigger?.let { MatchOutcome.Matched(it) } ?: MatchOutcome.NoMatch
    }

    private fun stripAccents(text: String): String {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFD)
        return normalized.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private fun wildcardToRegex(pattern: String): Regex {
        val sb = StringBuilder()
        for (c in pattern) {
            when (c) {
                '*' -> sb.append(".*")
                '?' -> sb.append(".")
                else -> sb.append(Regex.escape(c.toString()))
            }
        }
        return Regex(sb.toString(), RegexOption.DOT_MATCHES_ALL)
    }

    private fun similarityRatio(a: String, b: String): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        val distance = levenshtein(a, b)
        val maxLen = maxOf(a.length, b.length)
        return 1.0 - distance.toDouble() / maxLen
    }

    private fun levenshtein(a: String, b: String): Int {
        val dp = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) dp[i][0] = i
        for (j in 0..b.length) dp[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[i][j] = minOf(
                    dp[i - 1][j] + 1,
                    dp[i][j - 1] + 1,
                    dp[i - 1][j - 1] + cost
                )
            }
        }
        return dp[a.length][b.length]
    }
}
