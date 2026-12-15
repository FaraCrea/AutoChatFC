package com.autoresponder.fb.data

/**
 * Encrypted backup of the WHOLE AI page (keys, model, order, store form, fallback, stock/info URLs). Separate
 * from the rules/settings backup in Settings, but reuses its GitHub token/repo — no extra credentials. Blocking; call from a background dispatcher.
 */
object AiBackup {

    const val PATH = "autochatfc-ai-backup.enc"

    fun backup(settings: SettingsPrefs): GitHubBackupClient.Result {
        val pass = settings.aiBackupPassphrase
        if (pass.length < 6) return GitHubBackupClient.Result.Failure("Passphrase backup AI belum diisi (min. 6 karakter)")
        val encrypted = AiCrypto.encrypt(settings.aiConfig.toJson(), pass)
        return GitHubBackupClient.backup(settings.githubToken, settings.githubRepo, PATH, encrypted)
    }

    /** Returns (config or null, human status). Does not touch settings itself. */
    fun fetch(settings: SettingsPrefs): Pair<AiConfig?, String> {
        val pass = settings.aiBackupPassphrase
        if (pass.isEmpty()) return null to "Passphrase backup AI belum diisi"
        return when (val r = GitHubBackupClient.restore(settings.githubToken, settings.githubRepo, PATH)) {
            is GitHubBackupClient.Result.Failure -> null to r.message
            is GitHubBackupClient.Result.Success -> runCatching {
                val config = parseAiConfig(AiCrypto.decrypt(r.content, pass))
                if (config == null) null to "Isi backup AI tidak valid" else config to "OK"
            }.getOrElse { null to (it.message ?: "Restore AI gagal") }
        }
    }
}
