package com.autoresponder.fb.data

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** The time filter chips of Aktivitas Terakhir. */
enum class LogRange(val label: String) { ALL("Semua waktu"), TODAY("Hari ini"), WEEK("7 hari") }

/** What kind of line an Aktivitas Terakhir entry is. Replied kinds say WHO answered. */
enum class LogKind { RULE, AI, DATA, TEMPLATE, NOT_REPLIED, SYSTEM }

/** The filter chips. [matches] says which kinds each chip shows. */
enum class LogFilter(val label: String) {
    ALL("Semua"),
    REPLIED("Dibalas"),
    RULE("Rule"),
    AI("AI"),
    DATA("Data"),
    TEMPLATE("Template"),
    NOT_REPLIED("Tidak dibalas"),
    SYSTEM("Sistem");

    fun matches(kind: LogKind): Boolean = when (this) {
        ALL -> true
        REPLIED -> kind == LogKind.RULE || kind == LogKind.AI || kind == LogKind.DATA || kind == LogKind.TEMPLATE
        RULE -> kind == LogKind.RULE
        AI -> kind == LogKind.AI
        DATA -> kind == LogKind.DATA
        TEMPLATE -> kind == LogKind.TEMPLATE
        NOT_REPLIED -> kind == LogKind.NOT_REPLIED
        SYSTEM -> kind == LogKind.SYSTEM
    }
}

/** The top chips of Aktivitas Terakhir: did the message get an answer? (Rule/AI/Data/Template are refined in the filter sheet.) */
enum class LogResult(val label: String) {
    ALL("Semua"), OK("Berhasil"), FAIL("Gagal"), SYSTEM("Sistem");

    fun matches(kind: LogKind): Boolean = when (this) {
        ALL -> true
        OK -> kind == LogKind.RULE || kind == LogKind.AI || kind == LogKind.DATA || kind == LogKind.TEMPLATE
        FAIL -> kind == LogKind.NOT_REPLIED
        SYSTEM -> kind == LogKind.SYSTEM
    }
}

/**
 * Pure classification + formatting of [MessageEvent]s for the activity log screen, so the filters are
 * unit-tested instead of string-splitting inside the UI.
 *
 * - Replied lines carry a tag in [MessageEvent.matchedTriggerText]: "[AI/...]", "[DATA/...]", "[TEMPLATE/...]";
 *   no tag = a rule answered.
 * - Unreplied lines are "SYSTEM" when the app skipped them on purpose (no reply button, a reply to the same
 *   contact still in progress, small talk, ignore list, blacklist, loop guard) and "NOT_REPLIED" when a real
 *   message got no answer — the ones worth looking at.
 */
object LogClassifier {

    private val SYSTEM_REASONS = listOf(
        "tombol balas", "masih diproses", "basa-basi", "di-ignore", "ignore", "blacklist", "proteksi loop", "mode ketat"
    )

    fun kindOf(e: MessageEvent): LogKind {
        val replied = e.matchedTriggerText
        if (replied != null) {
            return when {
                replied.startsWith("[DATA") -> LogKind.DATA
                replied.startsWith("[TEMPLATE") -> LogKind.TEMPLATE
                replied.startsWith("[AI") -> LogKind.AI
                else -> LogKind.RULE
            }
        }
        val reason = (e.skipReason ?: "").lowercase(Locale.ROOT)
        return if (SYSTEM_REASONS.any { reason.contains(it) }) LogKind.SYSTEM else LogKind.NOT_REPLIED
    }

    fun platformLabel(p: Platform): String = when (p) {
        Platform.FACEBOOK -> "Facebook"
        Platform.WHATSAPP -> "WhatsApp"
        Platform.TELEGRAM -> "Telegram"
        Platform.INSTAGRAM -> "Instagram"
    }

    fun kindLabel(k: LogKind): String = when (k) {
        LogKind.RULE -> "Rule"
        LogKind.AI -> "AI"
        LogKind.DATA -> "Data"
        LogKind.TEMPLATE -> "Template"
        LogKind.NOT_REPLIED -> "Tidak dibalas"
        LogKind.SYSTEM -> "Sistem"
    }

    fun header(e: MessageEvent, timeFormat: SimpleDateFormat): String =
        "${timeFormat.format(e.timestamp)} · ${platformLabel(e.platform)} · ${e.contactKey}"

    fun status(e: MessageEvent): String =
        if (e.matchedTriggerText != null) "✓ Dibalas: \"${e.matchedTriggerText}\""
        else "✗ Tidak dibalas: ${e.skipReason ?: "Tidak ada rule yang cocok"}"

    /** The reply text without the "[AI/Akun 1]" style tag — the part a person wants to read. */
    fun replyText(e: MessageEvent): String? =
        e.matchedTriggerText?.replace(Regex("^\\[[^\\]]*\\]\\s*"), "")

    /** One readable line for the card body: the reply, or the reason nothing was sent. */
    fun body(e: MessageEvent): String =
        replyText(e)?.let { "Balasan: $it" } ?: (e.skipReason ?: "Tidak ada rule yang cocok")

    /** Events matching platform + search text (kind filter NOT applied, so chip counts stay meaningful). */
    fun narrow(events: List<MessageEvent>, platform: Platform?, query: String): List<MessageEvent> {
        val q = query.trim().lowercase(Locale.ROOT)
        return events.filter { e ->
            (platform == null || e.platform == platform) &&
                (q.isEmpty() ||
                    e.contactKey.lowercase(Locale.ROOT).contains(q) ||
                    (e.skipReason ?: "").lowercase(Locale.ROOT).contains(q) ||
                    (e.matchedTriggerText ?: "").lowercase(Locale.ROOT).contains(q))
        }
    }

    /** Drops lines of platforms with nothing switched on (never meant to be answered); replied lines always stay. */
    fun hideInactive(events: List<MessageEvent>, inactive: Set<Platform>): List<MessageEvent> =
        events.filterNot { it.platform in inactive && it.matchedTriggerText == null }

    fun startOfDay(millis: Long): Long = Calendar.getInstance().apply {
        timeInMillis = millis
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun inRange(e: MessageEvent, range: LogRange, now: Long): Boolean = when (range) {
        LogRange.ALL -> true
        LogRange.TODAY -> e.timestamp >= startOfDay(now)
        LogRange.WEEK -> e.timestamp >= Calendar.getInstance().apply {
            timeInMillis = startOfDay(now); add(Calendar.DAY_OF_YEAR, -6)
        }.timeInMillis
    }

    fun withinRange(events: List<MessageEvent>, range: LogRange, now: Long): List<MessageEvent> =
        events.filter { inRange(it, range, now) }

    /** "Hari ini", "Kemarin", or e.g. "Selasa, 27 Okt 2026" — the header above each day's lines. */
    fun dayLabel(timestamp: Long, now: Long): String {
        val day = startOfDay(timestamp)
        val today = startOfDay(now)
        val yesterday = Calendar.getInstance().apply { timeInMillis = today; add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
        return when (day) {
            today -> "Hari ini"
            yesterday -> "Kemarin"
            else -> SimpleDateFormat("EEEE, d MMM yyyy", Locale("id", "ID")).format(timestamp)
        }
    }

    /** Everything about one line, for the detail dialog. */
    fun detail(e: MessageEvent, timeFormat: SimpleDateFormat): String = buildString {
        append("Waktu: ").append(timeFormat.format(e.timestamp)).append('\n')
        append("Platform: ").append(platformLabel(e.platform)).append('\n')
        append("Kontak: ").append(e.contactKey).append('\n')
        append("Jenis: ").append(kindLabel(kindOf(e))).append("\n\n")
        val reply = replyText(e)
        if (e.matchedTriggerText != null) {
            append(if (kindOf(e) == LogKind.RULE) "Rule cocok dengan pemicu:\n" else "Balasan yang dikirim:\n")
            append(if (kindOf(e) == LogKind.RULE) e.matchedTriggerText else reply)
        } else {
            append("Tidak dibalas. Alasan:\n").append(e.skipReason ?: "Tidak ada rule yang cocok")
        }
    }

    /** How many of [events] each chip would show. */
    fun counts(events: List<MessageEvent>): Map<LogFilter, Int> {
        val kinds = events.map(::kindOf)
        return LogFilter.values().associateWith { f -> kinds.count { f.matches(it) } }
    }

    fun apply(events: List<MessageEvent>, filter: LogFilter): List<MessageEvent> =
        events.filter { filter.matches(kindOf(it)) }

    fun resultCounts(events: List<MessageEvent>): Map<LogResult, Int> {
        val kinds = events.map(::kindOf)
        return LogResult.values().associateWith { r -> kinds.count { r.matches(it) } }
    }

    fun applyResult(events: List<MessageEvent>, result: LogResult): List<MessageEvent> =
        events.filter { result.matches(kindOf(it)) }

    /** Only the lines of the calendar day that starts at [dayStart]. */
    fun onDay(events: List<MessageEvent>, dayStart: Long): List<MessageEvent> {
        val next = Calendar.getInstance().apply { timeInMillis = dayStart; add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
        return events.filter { it.timestamp in dayStart until next }
    }
}
