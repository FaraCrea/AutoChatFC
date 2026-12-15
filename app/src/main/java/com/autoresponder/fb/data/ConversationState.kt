package com.autoresponder.fb.data

import androidx.room.Entity

@Entity(tableName = "conversation_state", primaryKeys = ["contactKey"])
data class ConversationState(
    val contactKey: String,
    val pendingRuleId: Long,
    val expiresAt: Long
)
