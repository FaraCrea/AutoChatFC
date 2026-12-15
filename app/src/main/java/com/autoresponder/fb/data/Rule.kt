package com.autoresponder.fb.data

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class MatchType {
    EXACT,
    WILDCARD,
    SIMILARITY,
    REGEX,
    WELCOME
}

enum class ReplySendMode {
    FIRST,
    ALL,
    RANDOM
}

enum class RecipientScope {
    INDIVIDUAL,
    MARKETPLACE,
    BOTH
}

enum class PauseUnit {
    SECONDS,
    MINUTES,
    HOURS,
    DAYS,
    MESSAGES
}

enum class Platform {
    FACEBOOK,
    WHATSAPP,
    TELEGRAM,
    INSTAGRAM
}

@Entity(tableName = "rules")
data class Rule(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    // Multiple alternative trigger patterns (one rule matches if ANY variant matches) — lets
    // one rule cover several phrasings, e.g. imported from apps that support "pattern1//pattern2".
    val triggerVariants: List<String> = listOf(""),
    val matchType: MatchType,
    val replyVariants: List<String> = listOf(""),
    // Explicit UI state for the "1 baris 1 balasan" switch in RuleEditActivity — stored instead
    // of inferred from replyVariants shape, since a single-variant block reply that happens to
    // be one line was indistinguishable from per-line mode under the old inference heuristic.
    val replyPerLineMode: Boolean = true,
    val sendMode: ReplySendMode = ReplySendMode.FIRST,
    val enabled: Boolean = true,
    val caseSensitive: Boolean = false,
    val minDelaySeconds: Int = 0,
    val maxDelaySeconds: Int = 0,
    val recipientScope: RecipientScope = RecipientScope.BOTH,
    val specificContacts: String = "",
    val ignoredContacts: String = "",
    val priorityNotification: Boolean = false,
    val triggerCount: Int = 0,
    val lastTriggeredAt: Long? = null,

    // --- Conditions ---
    val scheduleEnabled: Boolean = false,
    // Comma-separated 3-letter day codes, e.g. "MON,TUE,WED"
    val scheduleDays: String = "",
    val scheduleStartHour: Int = 0,
    val scheduleEndHour: Int = 24,
    val cooldownEnabled: Boolean = false,
    val cooldownSeconds: Int = 0,
    val probabilityEnabled: Boolean = false,
    val probabilityPercent: Int = 100,
    val conditionScreenOffLocked: Boolean = false,
    val conditionCharging: Boolean = false,
    val conditionRingerSilent: Boolean = false,
    val conditionDnd: Boolean = false,
    val conditionCarMode: Boolean = false,

    // --- Pause per contact after this rule fires ---
    val pauseValue: Int = 0,
    val pauseUnit: PauseUnit = PauseUnit.MINUTES,

    // --- Conversation flow: after this rule fires, prioritize this rule for the contact's next message ---
    val nextRuleId: Long? = null,
    val nextRuleTimeoutMinutes: Int = 10,

    // Comma-separated Platform names this rule applies to. Blank = every enabled platform
    // (keeps rules created before multi-platform support behaving exactly as before).
    val platforms: String = ""
) {
    // Backward-compatible convenience accessor for the primary reply text.
    val replyText: String
        get() = replyVariants.firstOrNull() ?: ""

    // Convenience accessor for the primary trigger pattern (list display, dialogs, etc.)
    val triggerText: String
        get() = triggerVariants.firstOrNull() ?: ""

    fun appliesToPlatform(platform: Platform): Boolean {
        val selected = platforms.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return selected.isEmpty() || selected.contains(platform.name)
    }
}
