package com.autoresponder.fb.data

import androidx.room.Entity

@Entity(tableName = "rule_contact_pause", primaryKeys = ["ruleId", "contactKey"])
data class RuleContactPause(
    val ruleId: Long,
    val contactKey: String,
    // Set for time-based pauses (SECONDS/MINUTES/HOURS/DAYS); null for message-based.
    val pausedUntilTimestamp: Long? = null,
    // Set for message-based pauses; null for time-based.
    val remainingMessages: Int? = null
)
