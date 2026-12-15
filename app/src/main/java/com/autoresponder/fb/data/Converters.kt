package com.autoresponder.fb.data

import androidx.room.TypeConverter
import org.json.JSONArray

class Converters {
    @TypeConverter
    fun fromMatchType(value: MatchType): String = value.name

    // Every other string->enum conversion in this codebase (RuleExport, SettingsExport,
    // SettingsPrefs) already wraps valueOf() in runCatching{}.getOrDefault(...) — these five were
    // the one place still calling it unguarded. fallbackToDestructiveMigration() only wipes data
    // on a DB *version* bump; renaming/removing an enum constant in a future release doesn't
    // require one (the column stays TEXT either way), so an old row's stored string would
    // otherwise throw IllegalArgumentException on the very first read — crashing the notification
    // listener's rule queries (called on every incoming message) and the main rule list alike.
    @TypeConverter
    fun toMatchType(value: String): MatchType =
        runCatching { MatchType.valueOf(value) }.getOrDefault(MatchType.EXACT)

    @TypeConverter
    fun fromSendMode(value: ReplySendMode): String = value.name

    @TypeConverter
    fun toSendMode(value: String): ReplySendMode =
        runCatching { ReplySendMode.valueOf(value) }.getOrDefault(ReplySendMode.FIRST)

    @TypeConverter
    fun fromRecipientScope(value: RecipientScope): String = value.name

    @TypeConverter
    fun toRecipientScope(value: String): RecipientScope =
        runCatching { RecipientScope.valueOf(value) }.getOrDefault(RecipientScope.BOTH)

    @TypeConverter
    fun fromPauseUnit(value: PauseUnit): String = value.name

    @TypeConverter
    fun toPauseUnit(value: String): PauseUnit =
        runCatching { PauseUnit.valueOf(value) }.getOrDefault(PauseUnit.MINUTES)

    @TypeConverter
    fun fromPlatform(value: Platform): String = value.name

    @TypeConverter
    fun toPlatform(value: String): Platform =
        runCatching { Platform.valueOf(value) }.getOrDefault(Platform.FACEBOOK)

    // JSON-encoded so a variant's own text can never be misread as a separator, and an empty
    // list round-trips as an empty list instead of silently becoming listOf(""). No format
    // dispatch/prefix trick here on purpose: an earlier version of this converter tried to
    // detect "old delimiter-joined format" vs "new JSON format" via a one-letter prefix, which
    // silently corrupted any legacy value that happened to start with that same letter. Since
    // this app has no shipped installs with legacy delimiter-encoded data (schema version bumps
    // wipe local data pre-release, see AppDatabase's fallbackToDestructiveMigration), there is no
    // legacy format to stay compatible with — always encode/decode as plain JSON, unconditionally.
    @TypeConverter
    fun fromReplyVariants(value: List<String>): String = JSONArray(value).toString()

    @TypeConverter
    fun toReplyVariants(value: String): List<String> {
        if (value.isEmpty()) return emptyList()
        return runCatching {
            val array = JSONArray(value)
            List(array.length()) { array.getString(it) }
        }.getOrDefault(emptyList())
    }
}
