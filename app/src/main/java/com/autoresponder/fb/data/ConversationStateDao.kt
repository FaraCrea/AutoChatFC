package com.autoresponder.fb.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ConversationStateDao {

    @Query("SELECT * FROM conversation_state WHERE contactKey = :contactKey")
    suspend fun get(contactKey: String): ConversationState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(state: ConversationState)

    @Query("DELETE FROM conversation_state WHERE contactKey = :contactKey")
    suspend fun clear(contactKey: String)

    @Query("DELETE FROM conversation_state WHERE pendingRuleId = :ruleId")
    suspend fun clearForRule(ruleId: Long)

    @Query("DELETE FROM conversation_state")
    suspend fun deleteAll()
}
