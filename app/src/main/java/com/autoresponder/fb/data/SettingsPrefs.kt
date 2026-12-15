package com.autoresponder.fb.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import com.autoresponder.fb.BuildConfig
import com.autoresponder.fb.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val PREFS_NAME = "autoresponder_settings"
private const val KEY_MASTER_ENABLED = "master_enabled"
private const val KEY_VERSION_MODE = "messenger_version_mode"
private const val KEY_CUSTOM_PACKAGES = "custom_package_names"
private const val KEY_LAST_TRIGGER_AT = "last_any_rule_trigger_at"
private const val KEY_SIMILARITY_THRESHOLD = "similarity_threshold_percent"
private const val KEY_REPLY_HEADER = "reply_header"
private const val KEY_REPLY_FOOTER = "reply_footer"
private const val KEY_IGNORE_ACCENTS = "ignore_accents"
private const val KEY_BLACKLIST_PATTERN = "blacklist_pattern"
private const val KEY_DEFAULT_RECIPIENT_SCOPE = "default_recipient_scope"
private const val KEY_DEFAULT_SPECIFIC_CONTACTS = "default_specific_contacts"
private const val KEY_DEFAULT_IGNORED_CONTACTS = "default_ignored_contacts"
private const val KEY_DEFAULT_DELAY_MIN = "default_delay_min"
private const val KEY_DEFAULT_DELAY_MAX = "default_delay_max"
private const val KEY_SCREEN_ON_WHEN_REPLYING = "screen_on_when_replying"
private const val KEY_CUSTOM_REPLACEMENTS = "custom_replacements"
private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
private const val KEY_PREVENT_REPEATING_ENABLED = "prevent_repeating_enabled"
private const val KEY_PREVENT_REPEATING_SECONDS = "prevent_repeating_seconds"
private const val KEY_AUTOMATION_IGNORE_COMMAND = "automation_ignore_command"
private const val KEY_AUTOMATION_UNIGNORE_COMMAND = "automation_unignore_command"
private const val KEY_GLOBAL_IGNORED_CONTACTS = "global_ignored_contacts"
private const val KEY_KNOWN_MESSENGER_PACKAGES = "known_messenger_packages"
private const val KEY_DISABLED_MESSENGER_PACKAGES = "disabled_messenger_packages"
private const val KEY_SNOOZED_UNTIL = "snoozed_until"
private const val KEY_TYPING_SIMULATION_ENABLED = "typing_simulation_enabled"
private const val KEY_LOOP_GUARD_ENABLED = "loop_guard_enabled"
private const val KEY_LOOP_GUARD_MAX_REPLIES = "loop_guard_max_replies"
private const val KEY_LOOP_GUARD_WINDOW_MINUTES = "loop_guard_window_minutes"
private const val KEY_TOS_ACCEPTED = "tos_accepted"
private const val KEY_ACTIVATION_VERIFIED = "activation_verified"
private const val KEY_GITHUB_TOKEN = "github_token"
private const val KEY_GITHUB_REPO = "github_repo"
private const val KEY_GITHUB_FILE_PATH = "github_file_path"

// No token is ever bundled in the app (a decompiled APK would expose it). Backup (write) needs a
// token the user types in; Restore (read) works without one because the repo is public.
private const val DEFAULT_GITHUB_REPO = BuildConfig.RELEASE_REPO

// Matches the sender-name and received-message placeholder tokens so applyCustomReplacements()
// can split the template around them structurally instead of treating them as replaceable text.
private val PLACEHOLDER_PATTERN = Regex("\\{nama\\}|\\{name\\}|\\{pesan\\}", RegexOption.IGNORE_CASE)

private const val ORIGINAL_PACKAGE = "com.facebook.orca"
private val WHATSAPP_PACKAGES = setOf("com.whatsapp", "com.whatsapp.w4b")
private val TELEGRAM_PACKAGES = setOf(
    "org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"
)
private const val INSTAGRAM_PACKAGE = "com.instagram.android"

enum class MessengerVersionMode {
    ANY,
    ORIGINAL,
    CUSTOM
}

data class DynamicPlaceholder(val tag: String, val label: String)

/** Built-in placeholder tags selectable from the "Sisipkan Data" picker in the reply text field. */
val DYNAMIC_PLACEHOLDERS = listOf(
    DynamicPlaceholder("{nama}", "Nama kontak pengirim"),
    DynamicPlaceholder("{pesan}", "Isi pesan yang diterima"),
    DynamicPlaceholder("{battery}", "Level baterai HP (%)"),
    DynamicPlaceholder("{waktu}", "Jam:menit saat ini (HH:mm)"),
    DynamicPlaceholder("{tanggal}", "Tanggal saat ini (dd/MM/yyyy)"),
    DynamicPlaceholder("{hari}", "Nama hari saat ini (Senin, Selasa, ...)"),
    DynamicPlaceholder("{hari_singkat}", "Nama hari singkat (Sen, Sel, ...)"),
    DynamicPlaceholder("{tanggal_angka}", "Tanggal dalam angka (1-31)"),
    DynamicPlaceholder("{bulan}", "Nama bulan (Januari, Februari, ...)"),
    DynamicPlaceholder("{tahun}", "Tahun (4 digit)"),
    DynamicPlaceholder("{tahun_singkat}", "Tahun (2 digit)"),
    DynamicPlaceholder("{jam}", "Jam saat ini, format 24 jam (0-23)"),
    DynamicPlaceholder("{jam12}", "Jam saat ini, format 12 jam (1-12)"),
    DynamicPlaceholder("{ampm}", "AM atau PM"),
    DynamicPlaceholder("{menit}", "Menit saat ini (0-59)"),
    DynamicPlaceholder("{detik}", "Detik saat ini (0-59)"),
    DynamicPlaceholder("{minggu_ke}", "Minggu ke berapa dalam tahun ini"),
    DynamicPlaceholder("{nama_app}", "Nama aplikasi (AutoChat FC)"),
    DynamicPlaceholder("{versi_app}", "Versi aplikasi")
)

class SettingsPrefs(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    var masterEnabled: Boolean
        get() = prefs.getBoolean(KEY_MASTER_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_MASTER_ENABLED, value).apply()

    /** Timestamp (millis) until which auto-reply is temporarily paused. 0 = not snoozed. */
    var snoozedUntil: Long
        get() = prefs.getLong(KEY_SNOOZED_UNTIL, 0L)
        set(value) = prefs.edit().putLong(KEY_SNOOZED_UNTIL, value).apply()

    fun isSnoozed(): Boolean = snoozedUntil > System.currentTimeMillis()

    /** Whether the user has accepted the Terms of Service shown on first launch. */
    var tosAccepted: Boolean
        get() = prefs.getBoolean(KEY_TOS_ACCEPTED, false)
        set(value) = prefs.edit().putBoolean(KEY_TOS_ACCEPTED, value).apply()

    /** Whether the one-time activation code (shown right after ToS acceptance) was entered correctly. */
    var activationVerified: Boolean
        get() = prefs.getBoolean(KEY_ACTIVATION_VERIFIED, false)
        set(value) = prefs.edit().putBoolean(KEY_ACTIVATION_VERIFIED, value).apply()

    /**
     * Adds a delay proportional to reply length on top of each rule's configured delay, so a
     * long reply doesn't arrive just as instantly as a short one — closer to how long someone
     * would actually take to type it. Purely cosmetic/UX; not a claim about evading any
     * platform's automation detection, which happens server-side and is out of this app's reach.
     */
    var typingSimulationEnabled: Boolean
        get() = prefs.getBoolean(KEY_TYPING_SIMULATION_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_TYPING_SIMULATION_ENABLED, value).apply()

    /**
     * Safety net against runaway auto-reply loops (e.g. the contact on the other end is ALSO
     * running an auto-responder, so each side's reply triggers the other's, forever). Caps total
     * auto-replies to the same contact+platform within a rolling time window, regardless of
     * which rule keeps firing — "Prevent Repeating Rules" only blocks the SAME rule repeating,
     * not two different rules ping-ponging.
     */
    var loopGuardEnabled: Boolean
        get() = prefs.getBoolean(KEY_LOOP_GUARD_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_LOOP_GUARD_ENABLED, value).apply()

    var loopGuardMaxReplies: Int
        get() = prefs.getInt(KEY_LOOP_GUARD_MAX_REPLIES, 20)
        set(value) = prefs.edit().putInt(KEY_LOOP_GUARD_MAX_REPLIES, value.coerceAtLeast(1)).apply()

    var loopGuardWindowMinutes: Int
        get() = prefs.getInt(KEY_LOOP_GUARD_WINDOW_MINUTES, 60)
        set(value) = prefs.edit().putInt(KEY_LOOP_GUARD_WINDOW_MINUTES, value.coerceAtLeast(1)).apply()

    var messengerVersionMode: MessengerVersionMode
        get() = runCatching {
            MessengerVersionMode.valueOf(prefs.getString(KEY_VERSION_MODE, null) ?: "ANY")
        }.getOrDefault(MessengerVersionMode.ANY)
        set(value) = prefs.edit().putString(KEY_VERSION_MODE, value.name).apply()

    var customPackageNames: String
        get() = prefs.getString(KEY_CUSTOM_PACKAGES, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CUSTOM_PACKAGES, value).apply()

    /**
     * Whether [packageName] should be treated as a Messenger (or Messenger clone)
     * notification source, per the user's "Choose Messenger version" setting.
     *
     * ANY: matches the original package plus common clone/dual-app package name
     * variants under Facebook's own "com.facebook.orc*" namespace — this covers not
     * just "orca" but sibling clone packages some cloning tools generate by
     * incrementing the last letter (orca, orcb, orcc, ...), plus suffixed variants
     * like "orca.clone1". This does NOT reach into OS-level multi-user profiles
     * (e.g. Samsung Secure Folder / Knox) - a notification listener cannot see
     * another user profile's notifications without a system-level permission
     * ordinary apps don't have. Samsung's Dual Messenger, however, has been observed
     * to create genuinely separate packages under the SAME user profile (e.g.
     * "com.facebook.orcb"), which this pattern does catch.
     */
    fun matchesMessengerPackage(packageName: String): Boolean {
        if (isMessengerPackageDisabled(packageName)) return false
        val matches = when (messengerVersionMode) {
            MessengerVersionMode.ORIGINAL -> packageName == ORIGINAL_PACKAGE
            MessengerVersionMode.CUSTOM -> parsedCustomPackages().contains(packageName)
            MessengerVersionMode.ANY ->
                packageName == ORIGINAL_PACKAGE || packageName.startsWith("com.facebook.orc", ignoreCase = true)
        }
        if (matches) recordKnownMessengerPackage(packageName)
        return matches
    }

    /** Package names ever seen matching, for the "Disable specific versions" management screen. */
    var knownMessengerPackages: String
        get() = prefs.getString(KEY_KNOWN_MESSENGER_PACKAGES, "") ?: ""
        set(value) = prefs.edit().putString(KEY_KNOWN_MESSENGER_PACKAGES, value).apply()

    var disabledMessengerPackages: String
        get() = prefs.getString(KEY_DISABLED_MESSENGER_PACKAGES, "") ?: ""
        set(value) = prefs.edit().putString(KEY_DISABLED_MESSENGER_PACKAGES, value).apply()

    fun knownMessengerPackageList(): List<String> =
        knownMessengerPackages.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    fun isMessengerPackageDisabled(packageName: String): Boolean =
        disabledMessengerPackages.split(",").map { it.trim() }.any { it.equals(packageName, ignoreCase = true) }

    fun setMessengerPackageDisabled(packageName: String, disabled: Boolean) {
        val current = disabledMessengerPackages.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
        if (disabled) current.add(packageName) else current.removeAll { it.equals(packageName, ignoreCase = true) }
        disabledMessengerPackages = current.joinToString(",")
    }

    fun clearKnownMessengerPackages() {
        knownMessengerPackages = ""
        disabledMessengerPackages = ""
    }

    private fun recordKnownMessengerPackage(packageName: String) {
        val current = knownMessengerPackageList().toMutableSet()
        if (current.add(packageName)) {
            knownMessengerPackages = current.joinToString(",")
        }
    }

    /**
     * Proactively looks through every installed app for Messenger/Messenger-clone package names,
     * so "Kelola Versi Terdeteksi" doesn't require a real notification to have already arrived.
     * Reactive detection (via [matchesMessengerPackage]) still runs on top of this as a safety net
     * for clone naming patterns this scan doesn't recognize.
     */
    fun scanInstalledMessengerPackages() {
        val pm = appContext.packageManager
        val installed = runCatching { pm.getInstalledApplications(0) }.getOrDefault(emptyList())
        installed.filter { app ->
            // Most clone/dual-app tools keep a package name variant of the original (e.g.
            // "com.facebook.orca.clone1"), but some repackage under an unrelated package name
            // while keeping a recognizable app label ("Messenger", "Messenger Clone") — check both.
            app.packageName == ORIGINAL_PACKAGE ||
                app.packageName.startsWith("com.facebook.orc", ignoreCase = true) ||
                runCatching { pm.getApplicationLabel(app).toString() }
                    .getOrDefault("").contains("messenger", ignoreCase = true)
        }.forEach { recordKnownMessengerPackage(it.packageName) }
    }

    /** Timestamp (millis) of the most recent successful auto-reply, across all rules. */
    var lastAnyRuleTriggerAt: Long
        get() = prefs.getLong(KEY_LAST_TRIGGER_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_LAST_TRIGGER_AT, value).apply()

    /** 0-100. Minimum confidence score for MatchType.SIMILARITY to count as a match. */
    var similarityThresholdPercent: Int
        get() = prefs.getInt(KEY_SIMILARITY_THRESHOLD, 50)
        set(value) = prefs.edit().putInt(KEY_SIMILARITY_THRESHOLD, value.coerceIn(0, 100)).apply()

    /** Text prepended to every outgoing reply, on its own line. Blank = disabled. */
    var replyHeader: String
        get() = prefs.getString(KEY_REPLY_HEADER, "") ?: ""
        set(value) = prefs.edit().putString(KEY_REPLY_HEADER, value).apply()

    /** Text appended to every outgoing reply, on its own line. Blank = disabled. */
    var replyFooter: String
        get() = prefs.getString(KEY_REPLY_FOOTER, "") ?: ""
        set(value) = prefs.edit().putString(KEY_REPLY_FOOTER, value).apply()

    /** When true, matching ignores accents/diacritics (e.g. "café" == "cafe"). */
    var ignoreAccents: Boolean
        get() = prefs.getBoolean(KEY_IGNORE_ACCENTS, true)
        set(value) = prefs.edit().putBoolean(KEY_IGNORE_ACCENTS, value).apply()

    /** Comma-separated substrings; if an incoming message contains any of them, no rule fires. */
    var blacklistPattern: String
        get() = prefs.getString(KEY_BLACKLIST_PATTERN, "") ?: ""
        set(value) = prefs.edit().putString(KEY_BLACKLIST_PATTERN, value).apply()

    fun isBlacklisted(messageText: String): Boolean {
        val entries = blacklistPattern.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        return entries.any { messageText.contains(it, ignoreCase = true) }
    }

    var defaultRecipientScope: RecipientScope
        get() = runCatching {
            RecipientScope.valueOf(prefs.getString(KEY_DEFAULT_RECIPIENT_SCOPE, null) ?: "BOTH")
        }.getOrDefault(RecipientScope.BOTH)
        set(value) = prefs.edit().putString(KEY_DEFAULT_RECIPIENT_SCOPE, value.name).apply()

    var defaultSpecificContacts: String
        get() = prefs.getString(KEY_DEFAULT_SPECIFIC_CONTACTS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_DEFAULT_SPECIFIC_CONTACTS, value).apply()

    var defaultIgnoredContacts: String
        get() = prefs.getString(KEY_DEFAULT_IGNORED_CONTACTS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_DEFAULT_IGNORED_CONTACTS, value).apply()

    var defaultDelayMin: Int
        get() = prefs.getInt(KEY_DEFAULT_DELAY_MIN, 0)
        set(value) = prefs.edit().putInt(KEY_DEFAULT_DELAY_MIN, value).apply()

    var defaultDelayMax: Int
        get() = prefs.getInt(KEY_DEFAULT_DELAY_MAX, 0)
        set(value) = prefs.edit().putInt(KEY_DEFAULT_DELAY_MAX, value).apply()

    /** Briefly wakes the screen before sending a reply; some Messenger builds only deliver replies while awake. */
    var screenOnWhenReplying: Boolean
        get() = prefs.getBoolean(KEY_SCREEN_ON_WHEN_REPLYING, false)
        set(value) = prefs.edit().putBoolean(KEY_SCREEN_ON_WHEN_REPLYING, value).apply()

    /** One "cari=ganti" pair per line, applied to every outgoing reply (case-insensitive). */
    var customReplacements: String
        get() = prefs.getString(KEY_CUSTOM_REPLACEMENTS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_CUSTOM_REPLACEMENTS, value).apply()

    /** Requires the device's own PIN/pattern/biometric confirmation when the app cold-starts. */
    var appLockEnabled: Boolean
        get() = prefs.getBoolean(KEY_APP_LOCK_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_APP_LOCK_ENABLED, value).apply()

    /**
     * Applies the {nama}/{name} sender placeholder, the {pesan} received-message placeholder,
     * built-in dynamic tags (battery, time/date, app info), and any user-defined find=replace
     * pairs from [customReplacements] to [text].
     */
    fun applyCustomReplacements(text: String, senderName: String, messageText: String = ""): String {
        // {nama}/{name}/{pesan} are handled STRUCTURALLY (split out by position) rather than as
        // text a later step could re-match — dynamic tags and the user's own find=replace pairs
        // only ever run against the LITERAL segments between placeholder occurrences, and
        // senderName/messageText are spliced in directly, never passed through another .replace()
        // call. A previous version guarded the tokens with marker strings instead, which turned
        // out to have the same class of problem one level removed: a plain, ordinary find=replace
        // pattern (e.g. "chat=obrolan", matching a substring of the marker itself) could corrupt
        // the guard marker before the final un-guard step ran, and the two un-guard substitutions
        // were chained (not independent), so text inserted by the first could be re-matched by
        // the second. Splitting the template around the placeholders' actual positions has no
        // such text-collision surface at all — nothing the user or a contact types can ever be
        // mistaken for a placeholder boundary, because boundaries are never represented as text.
        val builder = StringBuilder()
        var lastEnd = 0
        for (match in PLACEHOLDER_PATTERN.findAll(text)) {
            builder.append(applyToLiteralSegment(text.substring(lastEnd, match.range.first)))
            builder.append(if (match.value.equals("{pesan}", ignoreCase = true)) messageText else senderName)
            lastEnd = match.range.last + 1
        }
        builder.append(applyToLiteralSegment(text.substring(lastEnd)))
        return builder.toString()
    }

    private fun applyToLiteralSegment(segment: String): String {
        var result = applyDynamicPlaceholders(segment)
        customReplacements.split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.contains("=") }
            .forEach { line ->
                val idx = line.indexOf("=")
                val find = line.substring(0, idx).trim()
                val replace = line.substring(idx + 1).trim()
                if (find.isNotEmpty()) {
                    result = result.replace(find, replace, ignoreCase = true)
                }
            }
        return result
    }

    /** Blocks a contact from re-triggering the SAME rule consecutively (resets when a different rule fires). */
    var preventRepeatingRulesEnabled: Boolean
        get() = prefs.getBoolean(KEY_PREVENT_REPEATING_ENABLED, false)
        set(value) = prefs.edit().putBoolean(KEY_PREVENT_REPEATING_ENABLED, value).apply()

    /** 0 = block indefinitely until a different rule fires for that contact. */
    var preventRepeatingRulesSeconds: Int
        get() = prefs.getInt(KEY_PREVENT_REPEATING_SECONDS, 0)
        set(value) = prefs.edit().putInt(KEY_PREVENT_REPEATING_SECONDS, value).apply()

    /** Incoming message text that, when received, adds that sender to the global ignore list. Blank = disabled. */
    var automationIgnoreCommand: String
        get() = prefs.getString(KEY_AUTOMATION_IGNORE_COMMAND, "") ?: ""
        set(value) = prefs.edit().putString(KEY_AUTOMATION_IGNORE_COMMAND, value).apply()

    /** Incoming message text that removes that sender from the global ignore list. Blank = disabled. */
    var automationUnignoreCommand: String
        get() = prefs.getString(KEY_AUTOMATION_UNIGNORE_COMMAND, "") ?: ""
        set(value) = prefs.edit().putString(KEY_AUTOMATION_UNIGNORE_COMMAND, value).apply()

    var globalIgnoredContacts: String
        get() = prefs.getString(KEY_GLOBAL_IGNORED_CONTACTS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_GLOBAL_IGNORED_CONTACTS, value).apply()

    /** GitHub Personal Access Token used for online rule backup/restore — stored locally only,
     * never bundled into the app itself (bring-your-own-repo, no shared backend). */
    var githubToken: String
        // Older builds shipped a hardcoded default token and saved it into prefs on first Settings
        // visit — treat that leaked value (prefix check, so it is not repeated here) as "empty".
        get() = (prefs.getString(KEY_GITHUB_TOKEN, "") ?: "").let { if (it.startsWith("ghp_fG6OQ")) "" else it }
        set(value) = prefs.edit().putString(KEY_GITHUB_TOKEN, value).apply()

    /** Format "owner/repo", e.g. "owner/autochatfc-backup". */
    var githubRepo: String
        // Old default pointed at a private repo that anonymous restore cannot read.
        get() = (prefs.getString(KEY_GITHUB_REPO, DEFAULT_GITHUB_REPO) ?: DEFAULT_GITHUB_REPO)
            .let { if (it == "FaraCrea/Reponder") DEFAULT_GITHUB_REPO else it }
        set(value) = prefs.edit().putString(KEY_GITHUB_REPO, value).apply()

    /** Comma-separated Platform names in "Mode ketat" (see StrictGate). Blank = no platform strict. */
    var strictPlatformsCsv: String
        get() = prefs.getString("strict_platforms", "") ?: ""
        set(value) = prefs.edit().putString("strict_platforms", value).apply()

    /** Extra keywords for "Mode ketat", one per line or comma-separated (product codes come from stock data). */
    var strictKeywords: String
        get() = prefs.getString("strict_keywords", "") ?: ""
        set(value) = prefs.edit().putString("strict_keywords", value).apply()

    /** AI auto-reply config as JSON (see AiConfig). Lives in this prefs file, which is excluded
     * from Android cloud backup, so API keys never leave the device except via explicit,
     * encrypted AI backup. */
    var aiConfigJson: String
        get() = prefs.getString("ai_config_json", "") ?: ""
        set(value) = prefs.edit().putString("ai_config_json", value).apply()

    /** Passphrase for the encrypted AI backup. Local only — never exported/backed up itself. */
    var aiBackupPassphrase: String
        get() = prefs.getString("ai_backup_passphrase", "") ?: ""
        set(value) = prefs.edit().putString("ai_backup_passphrase", value).apply()

    /** Runtime-only "key -> exhausted until epoch millis" JSON map; deliberately NOT exported. */
    var aiKeyCooldownsJson: String
        get() = prefs.getString("ai_key_cooldowns_json", "{}") ?: "{}"
        set(value) = prefs.edit().putString("ai_key_cooldowns_json", value).apply()

    /** Epoch millis of the last in-app update check, to throttle the silent auto-check. */
    var lastUpdateCheckAt: Long
        get() = prefs.getLong("last_update_check_at", 0L)
        set(value) = prefs.edit().putLong("last_update_check_at", value).apply()

    var githubFilePath: String
        get() = prefs.getString(KEY_GITHUB_FILE_PATH, "autochatfc-rules-backup.json") ?: "autochatfc-rules-backup.json"
        set(value) = prefs.edit().putString(KEY_GITHUB_FILE_PATH, value).apply()

    fun isGloballyIgnored(senderName: String): Boolean =
        globalIgnoredContacts.split(",").map { it.trim() }.any { it.equals(senderName, ignoreCase = true) }

    fun addGlobalIgnoredContact(senderName: String) {
        val current = globalIgnoredContacts.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
        current.add(senderName)
        globalIgnoredContacts = current.joinToString(",")
    }

    fun removeGlobalIgnoredContact(senderName: String) {
        val current = globalIgnoredContacts.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
        current.removeAll { it.equals(senderName, ignoreCase = true) }
        globalIgnoredContacts = current.joinToString(",")
    }

    private fun parsedCustomPackages(): List<String> =
        customPackageNames.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    /**
     * None of WhatsApp/Telegram/Instagram have a separate master toggle: whether a
     * platform actually fires anything is entirely up to each rule's own platform selection
     * (see [com.autoresponder.fb.data.Rule.platforms]), same as Facebook.
     */
    fun matchesWhatsAppPackage(packageName: String): Boolean =
        WHATSAPP_PACKAGES.contains(packageName)

    fun matchesTelegramPackage(packageName: String): Boolean =
        TELEGRAM_PACKAGES.contains(packageName)

    fun matchesInstagramPackage(packageName: String): Boolean =
        packageName == INSTAGRAM_PACKAGE

    /** Substitutes built-in dynamic tags (see [DYNAMIC_PLACEHOLDERS]) with their live values. */
    private fun applyDynamicPlaceholders(text: String): String {
        if (!DYNAMIC_PLACEHOLDERS.any { it.tag != "{nama}" && it.tag != "{pesan}" && text.contains(it.tag, ignoreCase = true) }) {
            return text
        }
        val id = Locale("id", "ID")
        val now = Date()
        return text
            .replace("{battery}", batteryLevelPercent().toString(), ignoreCase = true)
            .replace("{waktu}", SimpleDateFormat("HH:mm", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{tanggal}", SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{hari_singkat}", SimpleDateFormat("EEE", id).format(now), ignoreCase = true)
            .replace("{hari}", SimpleDateFormat("EEEE", id).format(now), ignoreCase = true)
            .replace("{tanggal_angka}", SimpleDateFormat("d", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{bulan}", SimpleDateFormat("MMMM", id).format(now), ignoreCase = true)
            .replace("{tahun_singkat}", SimpleDateFormat("yy", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{tahun}", SimpleDateFormat("yyyy", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{jam12}", SimpleDateFormat("h", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{jam}", SimpleDateFormat("H", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{ampm}", SimpleDateFormat("a", id).format(now), ignoreCase = true)
            .replace("{menit}", SimpleDateFormat("m", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{detik}", SimpleDateFormat("s", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{minggu_ke}", SimpleDateFormat("w", Locale.getDefault()).format(now), ignoreCase = true)
            .replace("{nama_app}", appContext.getString(R.string.app_name), ignoreCase = true)
            .replace("{versi_app}", BuildConfig.VERSION_NAME, ignoreCase = true)
    }

    private fun batteryLevelPercent(): Int {
        val status = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull() ?: return -1
        val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return -1
        return (level * 100) / scale
    }

    /** Which [Platform] a notification package belongs to, or null if unsupported/disabled. */
    fun resolvePlatform(packageName: String): Platform? = when {
        matchesMessengerPackage(packageName) -> Platform.FACEBOOK
        matchesWhatsAppPackage(packageName) -> Platform.WHATSAPP
        matchesTelegramPackage(packageName) -> Platform.TELEGRAM
        matchesInstagramPackage(packageName) -> Platform.INSTAGRAM
        else -> null
    }
}
