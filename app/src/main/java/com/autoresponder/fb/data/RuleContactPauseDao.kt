package com.autoresponder.fb.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface RuleContactPauseDao {

    @Query("SELECT * FROM rule_contact_pause WHERE ruleId = :ruleId AND contactKey = :contactKey")
    suspend fun get(ruleId: Long, contactKey: String): RuleContactPause?

    @Query("SELECT * FROM rule_contact_pause WHERE contactKey = :contactKey AND remainingMessages IS NOT NULL")
    suspend fun getMessageBasedForContact(contactKey: String): List<RuleContactPause>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(pause: RuleContactPause)

    @Delete
    suspend fun delete(pause: RuleContactPause)

    @Query("DELETE FROM rule_contact_pause WHERE ruleId = :ruleId AND contactKey = :contactKey")
    suspend fun clear(ruleId: Long, contactKey: String)

    @Query("DELETE FROM rule_contact_pause WHERE ruleId = :ruleId")
    suspend fun clearForRule(ruleId: Long)

    @Query("DELETE FROM rule_contact_pause")
    suspend fun deleteAll()
}
