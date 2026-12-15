package com.autoresponder.fb.data

import kotlinx.serialization.Serializable

@Serializable
data class SettingsExport(
    val messengerVersionMode: String = "ANY",
    val customPackageNames: String = "",
    val similarityThresholdPercent: Int = 50,
    val replyHeader: String = "",
    val replyFooter: String = "",
    val ignoreAccents: Boolean = true,
    val blacklistPattern: String = "",
    val defaultRecipientScope: String = "BOTH",
    val defaultSpecificContacts: String = "",
    val defaultIgnoredContacts: String = "",
    val defaultDelayMin: Int = 0,
    val defaultDelayMax: Int = 0,
    val screenOnWhenReplying: Boolean = false,
    val customReplacements: String = "",
    val appLockEnabled: Boolean = false,
    val preventRepeatingRulesEnabled: Boolean = false,
    val preventRepeatingRulesSeconds: Int = 0,
    val automationIgnoreCommand: String = "",
    val automationUnignoreCommand: String = "",
    val globalIgnoredContacts: String = "",
    val knownMessengerPackages: String = "",
    val disabledMessengerPackages: String = "",
    val loopGuardEnabled: Boolean = true,
    val loopGuardMaxReplies: Int = 20,
    val loopGuardWindowMinutes: Int = 60,
    val typingSimulationEnabled: Boolean = false
)

fun SettingsPrefs.toExport(): SettingsExport = SettingsExport(
    messengerVersionMode = messengerVersionMode.name,
    customPackageNames = customPackageNames,
    similarityThresholdPercent = similarityThresholdPercent,
    replyHeader = replyHeader,
    replyFooter = replyFooter,
    ignoreAccents = ignoreAccents,
    blacklistPattern = blacklistPattern,
    defaultRecipientScope = defaultRecipientScope.name,
    defaultSpecificContacts = defaultSpecificContacts,
    defaultIgnoredContacts = defaultIgnoredContacts,
    defaultDelayMin = defaultDelayMin,
    defaultDelayMax = defaultDelayMax,
    screenOnWhenReplying = screenOnWhenReplying,
    customReplacements = customReplacements,
    appLockEnabled = appLockEnabled,
    preventRepeatingRulesEnabled = preventRepeatingRulesEnabled,
    preventRepeatingRulesSeconds = preventRepeatingRulesSeconds,
    automationIgnoreCommand = automationIgnoreCommand,
    automationUnignoreCommand = automationUnignoreCommand,
    globalIgnoredContacts = globalIgnoredContacts,
    knownMessengerPackages = knownMessengerPackages,
    disabledMessengerPackages = disabledMessengerPackages,
    loopGuardEnabled = loopGuardEnabled,
    loopGuardMaxReplies = loopGuardMaxReplies,
    loopGuardWindowMinutes = loopGuardWindowMinutes,
    typingSimulationEnabled = typingSimulationEnabled
)

fun SettingsPrefs.applyImport(export: SettingsExport) {
    messengerVersionMode = runCatching { MessengerVersionMode.valueOf(export.messengerVersionMode) }
        .getOrDefault(MessengerVersionMode.ANY)
    customPackageNames = export.customPackageNames
    similarityThresholdPercent = export.similarityThresholdPercent
    replyHeader = export.replyHeader
    replyFooter = export.replyFooter
    ignoreAccents = export.ignoreAccents
    blacklistPattern = export.blacklistPattern
    defaultRecipientScope = runCatching { RecipientScope.valueOf(export.defaultRecipientScope) }
        .getOrDefault(RecipientScope.BOTH)
    defaultSpecificContacts = export.defaultSpecificContacts
    defaultIgnoredContacts = export.defaultIgnoredContacts
    defaultDelayMin = export.defaultDelayMin
    defaultDelayMax = export.defaultDelayMax
    screenOnWhenReplying = export.screenOnWhenReplying
    customReplacements = export.customReplacements
    appLockEnabled = export.appLockEnabled
    preventRepeatingRulesEnabled = export.preventRepeatingRulesEnabled
    preventRepeatingRulesSeconds = export.preventRepeatingRulesSeconds
    automationIgnoreCommand = export.automationIgnoreCommand
    automationUnignoreCommand = export.automationUnignoreCommand
    globalIgnoredContacts = export.globalIgnoredContacts
    knownMessengerPackages = export.knownMessengerPackages
    disabledMessengerPackages = export.disabledMessengerPackages
    loopGuardEnabled = export.loopGuardEnabled
    loopGuardMaxReplies = export.loopGuardMaxReplies
    loopGuardWindowMinutes = export.loopGuardWindowMinutes
    typingSimulationEnabled = export.typingSimulationEnabled
}
