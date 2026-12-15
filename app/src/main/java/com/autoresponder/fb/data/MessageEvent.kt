package com.autoresponder.fb.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// Two separate indices, not one shared: the composite (contactKey, platform, timestamp) backs
// the loop-guard lookup (countRepliesSince), which runs on the hot path for every incoming
// message when Loop Guard is enabled. It can't also serve deleteOlderThan()'s retention-prune
// query (`WHERE timestamp < ?`, no contactKey/platform equality prefix) — per SQLite's leftmost-
// prefix rule a composite index is unusable without a match on its leading column(s) — so that
// DELETE would otherwise still be a full table scan holding the single write connection, capable
// of stalling every other contact's concurrent DB write for the scan's duration. The standalone
// timestamp index gives the prune query its own efficient path.
@Entity(
    tableName = "message_events",
    indices = [
        Index(value = ["contactKey", "platform", "timestamp"]),
        Index(value = ["timestamp"])
    ]
)
data class MessageEvent(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val timestamp: Long,
    val contactKey: String,
    val isGroupConversation: Boolean,
    val matchedRuleId: Long? = null,
    val matchedTriggerText: String? = null,
    val platform: Platform = Platform.FACEBOOK,
    // Human-readable reason this message was NOT replied to (null when matchedTriggerText != null).
    val skipReason: String? = null
)
