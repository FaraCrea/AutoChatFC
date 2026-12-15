package com.autoresponder.fb.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface ContactLastRuleDao {

    @Query("SELECT * FROM contact_last_rule WHERE contactKey = :contactKey")
    suspend fun get(contactKey: String): ContactLastRule?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ContactLastRule)

    @Query("DELETE FROM contact_last_rule WHERE ruleId = :ruleId")
    suspend fun clearForRule(ruleId: Long)

    @Query("DELETE FROM contact_last_rule")
    suspend fun deleteAll()
}
