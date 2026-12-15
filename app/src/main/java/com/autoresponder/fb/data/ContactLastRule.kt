package com.autoresponder.fb.data

import androidx.room.Entity

@Entity(tableName = "contact_last_rule", primaryKeys = ["contactKey"])
data class ContactLastRule(
    val contactKey: String,
    val ruleId: Long,
    val firedAt: Long
)
