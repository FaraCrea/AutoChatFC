package com.autoresponder.fb.data

import androidx.room.Entity

@Entity(tableName = "known_senders", primaryKeys = ["senderKey"])
data class KnownSender(
    val senderKey: String,
    val firstSeenAt: Long
)
