package com.autoresponder.fb.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface KnownSenderDao {

    @Query("SELECT * FROM known_senders WHERE senderKey = :senderKey")
    suspend fun get(senderKey: String): KnownSender?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(sender: KnownSender)

    @Query("DELETE FROM known_senders")
    suspend fun deleteAll()

    /**
     * Records the sender as seen if this is the first time, returning true
     * when this call was the one that created the record (i.e. a "welcome"
     * moment for that sender).
     */
    suspend fun recordAndCheckFirstSeen(senderKey: String): Boolean {
        val existing = get(senderKey)
        if (existing != null) return false
        insert(KnownSender(senderKey, System.currentTimeMillis()))
        return true
    }
}
