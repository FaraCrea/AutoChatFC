package com.autoresponder.fb.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

data class DayCount(val day: String, val cnt: Int)
data class HourCount(val hour: String, val cnt: Int)
data class ContactCount(val contactKey: String, val cnt: Int)
data class RuleCount(
    val matchedRuleId: Long?,
    val matchedTriggerText: String?,
    val cnt: Int,
    val latestTimestamp: Long = 0
)
data class GroupCount(val isGroupConversation: Boolean, val cnt: Int)
data class PlatformCount(val platform: Platform, val cnt: Int)

@Dao
interface MessageEventDao {

    @Insert
    suspend fun insert(event: MessageEvent)

    @Query("DELETE FROM message_events")
    suspend fun clearAll()

    // No scheduled job exists to prune this table, so StatsRepository.logEvent() calls this
    // opportunistically on every insert — otherwise a phone auto-replying for months/years would
    // grow this table without bound (larger DB file, slower loop-guard/stats queries over time).
    @Query("DELETE FROM message_events WHERE timestamp < :beforeTimestamp")
    suspend fun deleteOlderThan(beforeTimestamp: Long)

    @Query("SELECT COUNT(*) FROM message_events WHERE timestamp >= :since")
    suspend fun countReceived(since: Long): Int

    @Query("SELECT COUNT(*) FROM message_events WHERE timestamp >= :since AND matchedRuleId IS NOT NULL")
    suspend fun countReplied(since: Long): Int

    @Query("SELECT COUNT(DISTINCT contactKey) FROM message_events WHERE timestamp >= :since")
    suspend fun countUniqueContacts(since: Long): Int

    @Query(
        "SELECT date(timestamp / 1000, 'unixepoch', 'localtime') as day, COUNT(*) as cnt " +
            "FROM message_events WHERE timestamp >= :since AND matchedRuleId IS NOT NULL " +
            "GROUP BY day ORDER BY day"
    )
    suspend fun repliesPerDay(since: Long): List<DayCount>

    @Query(
        "SELECT strftime('%w', timestamp / 1000, 'unixepoch', 'localtime') as day, COUNT(*) as cnt " +
            "FROM message_events WHERE timestamp >= :since AND matchedRuleId IS NOT NULL " +
            "GROUP BY day ORDER BY day"
    )
    suspend fun repliesByDayOfWeek(since: Long): List<DayCount>

    @Query(
        "SELECT strftime('%H', timestamp / 1000, 'unixepoch', 'localtime') as hour, COUNT(*) as cnt " +
            "FROM message_events WHERE timestamp >= :since AND matchedRuleId IS NOT NULL " +
            "GROUP BY hour ORDER BY hour"
    )
    suspend fun repliesByHour(since: Long): List<HourCount>

    @Query(
        "SELECT contactKey, COUNT(*) as cnt FROM message_events " +
            "WHERE timestamp >= :since AND matchedRuleId IS NOT NULL " +
            "GROUP BY contactKey ORDER BY cnt DESC LIMIT :limit"
    )
    suspend fun topContacts(since: Long, limit: Int): List<ContactCount>

    // matchedTriggerText is a bare (non-aggregated) column alongside a single MAX() aggregate in
    // a grouped query — per SQLite's documented behavior this deterministically takes the value
    // from the row with the latest timestamp within each matchedRuleId group (i.e. the most
    // recently used trigger phrasing), instead of an arbitrary/implementation-defined pick a
    // bare column would otherwise get from a GROUP BY with no such aggregate to anchor it.
    @Query(
        "SELECT matchedRuleId, matchedTriggerText, COUNT(*) as cnt, MAX(timestamp) as latestTimestamp " +
            "FROM message_events " +
            "WHERE timestamp >= :since AND matchedRuleId IS NOT NULL " +
            "GROUP BY matchedRuleId ORDER BY cnt DESC LIMIT :limit"
    )
    suspend fun topRules(since: Long, limit: Int): List<RuleCount>

    @Query(
        "SELECT isGroupConversation, COUNT(*) as cnt FROM message_events " +
            "WHERE timestamp >= :since AND matchedRuleId IS NOT NULL " +
            "GROUP BY isGroupConversation"
    )
    suspend fun repliesByGroupFlag(since: Long): List<GroupCount>

    @Query(
        "SELECT date(timestamp / 1000, 'unixepoch', 'localtime') as day, COUNT(*) as cnt " +
            "FROM message_events WHERE matchedRuleId IS NOT NULL " +
            "GROUP BY day ORDER BY day DESC"
    )
    suspend fun allReplyDaysDesc(): List<DayCount>

    @Query(
        "SELECT platform, COUNT(*) as cnt FROM message_events " +
            "WHERE timestamp >= :since AND matchedRuleId IS NOT NULL " +
            "GROUP BY platform ORDER BY cnt DESC"
    )
    suspend fun repliesByPlatform(since: Long): List<PlatformCount>

    @Query(
        "SELECT COUNT(*) FROM message_events WHERE contactKey = :contactKey AND platform = :platform " +
            "AND matchedRuleId IS NOT NULL AND timestamp >= :since"
    )
    suspend fun countRepliesSince(contactKey: String, platform: Platform, since: Long): Int

    @Query(
        "SELECT * FROM message_events ORDER BY timestamp DESC LIMIT :limit"
    )
    suspend fun recentEvents(limit: Int): List<MessageEvent>
}
