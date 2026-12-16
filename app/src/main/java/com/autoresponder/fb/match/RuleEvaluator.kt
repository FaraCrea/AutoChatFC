package com.autoresponder.fb.match

import com.autoresponder.fb.data.Platform
import com.autoresponder.fb.data.Rule
import com.autoresponder.fb.data.RuleRepository
import com.autoresponder.fb.data.SettingsPrefs

/**
 * Outcome of looking at the user's rules for one incoming message.
 *
 * [blockedByPause] = a rule that WOULD match this message exists but is currently held back (paused,
 * repeat-guarded, or outside its schedule/condition). Whoever answers instead (the AI) must stay
 * silent then: a pause means "don't answer this contact for a while".
 */
data class RuleEvaluation(
    val rule: Rule?,
    val matchedTrigger: String?,
    val noMatchReason: String,
    val blockedByPause: Boolean
)

/**
 * The single place that decides "which rule (if any) answers this message". Used by the live
 * notification service AND by the AI-page chat simulator, so a simulation can never drift from what the
 * real pipeline would do. Read-only: it never records triggers, pauses or history.
 */
class RuleEvaluator(
    private val repository: RuleRepository,
    private val settings: SettingsPrefs,
    private val conditionChecker: DeviceConditionChecker
) {
    suspend fun evaluate(
        platform: Platform,
        senderName: String,
        isGroup: Boolean,
        messageText: String,
        isFirstMessage: Boolean,
        stateKey: String,
        chainedRule: Rule?,
        isMarketplace: Boolean = false
    ): RuleEvaluation {
        // A chain-continuation rule fires because a prior rule armed it, not because the contact typed a
        // matching phrase — so there is no "matched trigger" to report.
        if (chainedRule != null) return RuleEvaluation(chainedRule, "(lanjutan conversation flow)", "", false)

        val applicable = repository.getEnabledRules().filter { rule ->
            rule.appliesToPlatform(platform) &&
                ruleAppliesToContact(rule, senderName) &&
                ruleAppliesToScope(rule, isGroup, isMarketplace)
        }
        val candidates = applicable.filter { rule ->
            !repository.isRulePausedForContact(rule, stateKey) &&
                !repository.isBlockedByRepeatGuard(
                    rule, stateKey, settings.preventRepeatingRulesEnabled, settings.preventRepeatingRulesSeconds
                ) &&
                RuleConditionEvaluator.evaluate(rule, conditionChecker, settings.lastAnyRuleTriggerAt).passed
        }
        val matcherConfig = MatcherConfig(
            similarityThresholdPercent = settings.similarityThresholdPercent,
            ignoreAccents = settings.ignoreAccents
        )
        val detailed = RuleMatcher.findMatchDetailed(messageText, candidates, isFirstMessage, matcherConfig)
        if (detailed != null) return RuleEvaluation(detailed.rule, detailed.matchedTrigger, "", false)

        // No usable rule matched. Would a rule that is merely held back have matched?
        val held = applicable - candidates.toSet()
        val heldWouldMatch = held.isNotEmpty() &&
            RuleMatcher.findMatchDetailed(messageText, held, isFirstMessage, matcherConfig) != null
        val reason = when {
            heldWouldMatch -> "Rule yang cocok sedang dijeda / kena repeat-guard / di luar jadwal"
            applicable.isEmpty() -> "Tidak ada rule untuk platform/kontak ini"
            else -> "Tidak ada rule yang cocok dengan isi pesan"
        }
        return RuleEvaluation(null, null, reason, heldWouldMatch)
    }
}
