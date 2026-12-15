package com.autoresponder.fb.data

import android.content.Context
import java.util.Calendar

data class StatsSnapshot(
    val totalReplies: Int,
    val messagesReceived: Int,
    val responseRatePercent: Int,
    val repliesToday: Int,
    val uniqueContacts: Int,
    val activeRules: Int,
    val dayStreak: Int,
    val bestDay: DayCount?,
    val timeSavedSeconds: Int,
    val repliesPerDay: List<DayCount>,
    val repliesByDayOfWeek: List<DayCount>,
    val repliesByHour: List<HourCount>,
    val topContacts: List<ContactCount>,
    val topRules: List<RuleCount>,
    val individualCount: Int,
    val groupCount: Int,
    val repliesByPlatform: List<PlatformCount>
)

const val AI_RULE_ID = -1L
private const val SECONDS_SAVED_PER_REPLY = 30
// A full year, not a short window — the Statistics screen has an "all-time" view (rangeDays =
// null), so retention needs to comfortably outlast what a real user would expect "all time" to
// mean, while still bounding growth for an install that's been running for years.
private const val RETENTION_MILLIS = 365L * 24 * 60 * 60 * 1000

class StatsRepository(context: Context) {

    private val db = AppDatabase.getInstance(context)
    private val eventDao = db.messageEventDao()
    private val ruleDao = db.ruleDao()

    suspend fun logEvent(
        contactKey: String,
        isGroupConversation: Boolean,
        matchedRule: Rule?,
        platform: Platform,
        skipReason: String? = null,
        // The specific trigger variant that actually matched (from RuleMatch.matchedTrigger) —
        // falls back to the rule's primary/first variant only when the caller doesn't have that
        // detail (e.g. a WELCOME match, which has no trigger text at all).
        matchedTriggerText: String? = matchedRule?.triggerText,
        // AI replies have no Rule; they get the sentinel id -1 so they still count as "replied"
        // everywhere (stats, loop guard) which all key off matchedRuleId IS NOT NULL.
        aiReply: Boolean = false
    ) {
        eventDao.insert(
            MessageEvent(
                timestamp = System.currentTimeMillis(),
                contactKey = contactKey,
                isGroupConversation = isGroupConversation,
                matchedRuleId = if (aiReply) AI_RULE_ID else matchedRule?.id,
                matchedTriggerText = matchedTriggerText,
                platform = platform,
                skipReason = if (matchedRule == null && !aiReply) skipReason else null
            )
        )
        // No scheduled job exists to prune old events, and running a DELETE on every single
        // insert would be wasteful — prune opportunistically instead (roughly every ~50 events),
        // keeping the last RETENTION_MILLIS (365 days, see above). Otherwise a phone auto-replying
        // for months/years grows this table without bound: larger DB file, slower loop-guard/
        // stats queries over time. Note this makes the Statistics "all time" view no longer
        // strictly cumulative once an install passes a year of history — accepted tradeoff.
        if (kotlin.random.Random.nextInt(50) == 0) {
            eventDao.deleteOlderThan(System.currentTimeMillis() - RETENTION_MILLIS)
        }
    }

    suspend fun reset() = eventDao.clearAll()

    /** Count of auto-replies sent to [contactKey] on [platform] since [sinceMillis], for loop-guard. */
    suspend fun countRecentReplies(contactKey: String, platform: Platform, sinceMillis: Long): Int =
        eventDao.countRepliesSince(contactKey, platform, sinceMillis)

    /** Last [limit] processed messages (replied or not) for the in-app diagnostic log. */
    suspend fun recentEvents(limit: Int): List<MessageEvent> = eventDao.recentEvents(limit)

    /** [rangeDays] null means all-time. */
    suspend fun snapshot(rangeDays: Int?): StatsSnapshot {
        val since = if (rangeDays == null) 0L else System.currentTimeMillis() - rangeDays.toLong() * 86_400_000L
        val startOfToday = startOfTodayMillis()

        val totalReplies = eventDao.countReplied(since)
        val messagesReceived = eventDao.countReceived(since)
        val responseRate = if (messagesReceived > 0) totalReplies * 100 / messagesReceived else 0
        val repliesToday = eventDao.countReplied(startOfToday)
        val uniqueContacts = eventDao.countUniqueContacts(since)
        val activeRules = ruleDao.getEnabledRules().size
        val repliesPerDay = eventDao.repliesPerDay(since)
        val bestDay = repliesPerDay.maxByOrNull { it.cnt }
        val dayStreak = computeDayStreak()
        val groupCounts = eventDao.repliesByGroupFlag(since)
        val individualCount = groupCounts.firstOrNull { !it.isGroupConversation }?.cnt ?: 0
        val groupCount = groupCounts.firstOrNull { it.isGroupConversation }?.cnt ?: 0

        return StatsSnapshot(
            totalReplies = totalReplies,
            messagesReceived = messagesReceived,
            responseRatePercent = responseRate,
            repliesToday = repliesToday,
            uniqueContacts = uniqueContacts,
            activeRules = activeRules,
            dayStreak = dayStreak,
            bestDay = bestDay,
            timeSavedSeconds = totalReplies * SECONDS_SAVED_PER_REPLY,
            repliesPerDay = repliesPerDay,
            repliesByDayOfWeek = eventDao.repliesByDayOfWeek(since),
            repliesByHour = eventDao.repliesByHour(since),
            topContacts = eventDao.topContacts(since, 5),
            topRules = eventDao.topRules(since, 5),
            individualCount = individualCount,
            groupCount = groupCount,
            repliesByPlatform = eventDao.repliesByPlatform(since)
        )
    }

    private suspend fun computeDayStreak(): Int {
        val days = eventDao.allReplyDaysDesc().map { it.day }.toSet()
        if (days.isEmpty()) return 0
        var streak = 0
        val cal = Calendar.getInstance()
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        while (true) {
            val dayStr = fmt.format(cal.time)
            if (days.contains(dayStr)) {
                streak++
                cal.add(Calendar.DAY_OF_YEAR, -1)
            } else {
                break
            }
        }
        return streak
    }

    private fun startOfTodayMillis(): Long {
        val cal = Calendar.getInstance()
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }
}
