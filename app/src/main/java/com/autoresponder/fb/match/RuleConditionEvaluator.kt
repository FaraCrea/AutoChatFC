package com.autoresponder.fb.match

import com.autoresponder.fb.data.RecipientScope
import com.autoresponder.fb.data.Rule

data class ConditionResult(val passed: Boolean, val reason: String? = null)

/** True if [senderName] isn't excluded by [Rule.ignoredContacts] and (when [Rule.specificContacts]
 * is non-empty) is included in it. Shared by the live listener service and the Test Rule
 * simulator — a prior version had this logic duplicated byte-for-byte in both files, which risked
 * the two silently drifting apart on a future edit to only one copy. */
fun ruleAppliesToContact(rule: Rule, senderName: String): Boolean {
    val ignored = rule.ignoredContacts.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    if (ignored.any { it.equals(senderName, ignoreCase = true) }) return false

    val specific = rule.specificContacts.split(",").map { it.trim() }.filter { it.isNotEmpty() }
    if (specific.isNotEmpty() && specific.none { it.equals(senderName, ignoreCase = true) }) return false

    return true
}

/** Whether [rule]'s [Rule.recipientScope] allows firing for a group/individual conversation.
 * [isMarketplace]: a Facebook Marketplace buyer thread. The listener reports those as NOT a group
 * (so AI/data answer them), which meant a rule scoped "Grup/Marketplace" never fired on the very
 * Marketplace chats its label promises. Individual scope is unchanged. */
fun ruleAppliesToScope(rule: Rule, isGroupConversation: Boolean, isMarketplace: Boolean = false): Boolean = when (rule.recipientScope) {
    RecipientScope.BOTH -> true
    RecipientScope.INDIVIDUAL -> !isGroupConversation
    RecipientScope.MARKETPLACE -> isGroupConversation || isMarketplace
}

/**
 * Evaluates a rule's Conditions (schedule/cooldown/probability/device-state)
 * against current state. Shared by the live listener service and the
 * in-app Test Rule simulator so both behave identically.
 */
object RuleConditionEvaluator {

    fun evaluate(
        rule: Rule,
        checker: DeviceConditionChecker,
        lastAnyRuleTriggerAt: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): ConditionResult {
        if (rule.scheduleEnabled &&
            !checker.isWithinSchedule(rule.scheduleDays, rule.scheduleStartHour, rule.scheduleEndHour)
        ) {
            return ConditionResult(false, "Di luar jadwal")
        }

        if (rule.cooldownEnabled) {
            val elapsedSeconds = (nowMillis - lastAnyRuleTriggerAt) / 1000
            if (lastAnyRuleTriggerAt <= 0 || elapsedSeconds > rule.cooldownSeconds) {
                return ConditionResult(false, "Tidak ada rule lain yang trigger dalam ${rule.cooldownSeconds} detik terakhir")
            }
        }

        if (rule.probabilityEnabled) {
            val roll = (0 until 100).random()
            if (roll >= rule.probabilityPercent) {
                return ConditionResult(false, "Gagal roll probabilitas (${rule.probabilityPercent}%)")
            }
        }

        if (rule.conditionScreenOffLocked && !checker.isScreenOffOrLocked()) {
            return ConditionResult(false, "Layar sedang menyala/tidak terkunci")
        }
        if (rule.conditionCharging && !checker.isCharging()) {
            return ConditionResult(false, "Device tidak sedang charging")
        }
        if (rule.conditionRingerSilent && !checker.isRingerSilent()) {
            return ConditionResult(false, "Ringer tidak silent")
        }
        if (rule.conditionDnd && !checker.isDndActive()) {
            return ConditionResult(false, "Do Not Disturb tidak aktif")
        }
        if (rule.conditionCarMode && !checker.isCarModeActive()) {
            return ConditionResult(false, "Car mode tidak aktif")
        }

        return ConditionResult(true)
    }
}
