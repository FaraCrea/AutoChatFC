package com.autoresponder.fb.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** Time filter, day headers, inactive-platform hiding and the "platform active" rule. */
class LogViewTest {

    private val now: Long = Calendar.getInstance().apply {
        set(2026, Calendar.OCTOBER, 28, 14, 30, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun daysAgo(d: Int, hour: Int = 10): Long = Calendar.getInstance().apply {
        timeInMillis = now; add(Calendar.DAY_OF_YEAR, -d); set(Calendar.HOUR_OF_DAY, hour)
    }.timeInMillis

    private fun ev(ts: Long, platform: Platform = Platform.FACEBOOK, replied: Boolean = false) = MessageEvent(
        timestamp = ts, contactKey = "Budi", isGroupConversation = false, platform = platform,
        matchedTriggerText = if (replied) "halo" else null, skipReason = if (replied) null else "x"
    )

    @Test
    fun dayLabel_todayYesterdayAndDate() {
        assertEquals("Hari ini", LogClassifier.dayLabel(daysAgo(0, 8), now))
        assertEquals("Kemarin", LogClassifier.dayLabel(daysAgo(1, 23), now))
        assertTrue(LogClassifier.dayLabel(daysAgo(3), now).contains("2026"))
    }

    @Test
    fun range_todayAndWeek() {
        val today = ev(daysAgo(0, 8))
        val d3 = ev(daysAgo(3))
        val d6 = ev(daysAgo(6, 1))
        val d7 = ev(daysAgo(7))
        val all = listOf(today, d3, d6, d7)
        assertEquals(listOf(today), LogClassifier.withinRange(all, LogRange.TODAY, now))
        assertEquals(listOf(today, d3, d6), LogClassifier.withinRange(all, LogRange.WEEK, now))
        assertEquals(all, LogClassifier.withinRange(all, LogRange.ALL, now))
    }

    @Test
    fun hideInactive_dropsOnlyUnrepliedOfInactivePlatforms() {
        val waSkip = ev(now, Platform.WHATSAPP)
        val waReplied = ev(now, Platform.WHATSAPP, replied = true)
        val fbSkip = ev(now, Platform.FACEBOOK)
        val out = LogClassifier.hideInactive(listOf(waSkip, waReplied, fbSkip), setOf(Platform.WHATSAPP))
        assertEquals(listOf(waReplied, fbSkip), out)
    }

    private fun rule(platforms: String = "", enabled: Boolean = true) =
        Rule(matchType = MatchType.EXACT, platforms = platforms, enabled = enabled)

    @Test
    fun platformActive_byRule() {
        val ai = AiConfig(templateEnabled = false)
        assertTrue(PlatformActivity.isActive(Platform.WHATSAPP, listOf(rule("WHATSAPP")), ai))
        assertTrue(PlatformActivity.isActive(Platform.TELEGRAM, listOf(rule("")), ai))
        assertFalse(PlatformActivity.isActive(Platform.TELEGRAM, listOf(rule("WHATSAPP")), ai))
        assertFalse(PlatformActivity.isActive(Platform.WHATSAPP, listOf(rule("WHATSAPP", enabled = false)), ai))
    }

    @Test
    fun platformActive_byAiTemplateOrData() {
        val tmpl = AiConfig(templateEnabled = true, platforms = listOf("FACEBOOK"))
        assertTrue(PlatformActivity.isActive(Platform.FACEBOOK, emptyList(), tmpl))
        assertFalse(PlatformActivity.isActive(Platform.WHATSAPP, emptyList(), tmpl))
        val data = AiConfig(templateEnabled = false, platforms = listOf("WHATSAPP"), data = DataAnswerConfig(enabled = true))
        assertTrue(PlatformActivity.isActive(Platform.WHATSAPP, emptyList(), data))
        val nothing = AiConfig(templateEnabled = false, platforms = listOf("WHATSAPP"))
        assertFalse(PlatformActivity.isActive(Platform.WHATSAPP, emptyList(), nothing))
        assertEquals(setOf(Platform.WHATSAPP), PlatformActivity.inactivePlatforms(listOf(rule("FACEBOOK,TELEGRAM,INSTAGRAM")), nothing))
    }
}
