package com.autoresponder.fb.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface RuleDao {

    @Query("SELECT * FROM rules ORDER BY id DESC")
    fun observeAll(): Flow<List<Rule>>

    @Query("SELECT * FROM rules ORDER BY id DESC")
    suspend fun getAllOnce(): List<Rule>

    // Explicit ORDER BY matching observeAll()/getAllOnce() (newest first) — without it SQLite is
    // free to return rows in any order, so "which rule wins when two both match" would silently
    // not correspond to what the rule list on screen shows the user.
    @Query("SELECT * FROM rules WHERE enabled = 1 ORDER BY id DESC")
    suspend fun getEnabledRules(): List<Rule>

    @Query("SELECT * FROM rules WHERE id = :id")
    suspend fun getById(id: Long): Rule?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: Rule): Long

    @Update
    suspend fun update(rule: Rule)

    @Delete
    suspend fun delete(rule: Rule)

    @Query("DELETE FROM rules")
    suspend fun deleteAll()

    // Deleting a rule that other rules chain to (nextRuleId) must not leave those other rules
    // silently pointing at a dead id — with autoGenerate (non-AUTOINCREMENT) ids, SQLite can
    // reassign that exact id to a LATER unrelated new rule, which would silently inherit a chain
    // link the user never configured for it.
    @Query("UPDATE rules SET nextRuleId = NULL WHERE nextRuleId = :ruleId")
    suspend fun clearChainReferencesTo(ruleId: Long)

    @Query(
        "UPDATE rules SET triggerCount = triggerCount + 1, lastTriggeredAt = :timestamp " +
            "WHERE id = :id"
    )
    suspend fun recordTrigger(id: Long, timestamp: Long)
}
