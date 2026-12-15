package com.autoresponder.fb.ui

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.autoresponder.fb.data.EmptyImportException
import com.autoresponder.fb.data.GitHubBackupClient
import com.autoresponder.fb.data.MessengerVersionMode
import com.autoresponder.fb.data.Platform
import com.autoresponder.fb.data.StrictGate
import com.autoresponder.fb.data.RecipientScope
import com.autoresponder.fb.data.RuleExport
import com.autoresponder.fb.data.RuleRepository
import com.autoresponder.fb.data.SettingsExport
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.data.applyImport
import com.autoresponder.fb.data.toExport
import com.autoresponder.fb.data.toExportList
import com.autoresponder.fb.data.toRule
import com.autoresponder.fb.databinding.ActivitySettingsBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

class SettingsActivity : LockProtectedActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settings: SettingsPrefs
    private lateinit var repository: RuleRepository

    // Guards against two AlertDialogs ending up stacked on screen at once (e.g. a stray
    // double-tap landing on both "Kelola Versi" and "Hapus Daftar" in quick succession).
    private var currentDialog: AlertDialog? = null

    private fun showDialogExclusive(builder: AlertDialog.Builder) {
        // Dismiss (not skip) any dialog still showing: a button callback that opens a follow-up
        // dialog (e.g. "Ganti Semua" -> confirmReplaceAllRestore()) runs WHILE its own dialog is
        // still isShowing==true — Android dismisses the dialog only after the onClick callback
        // returns. Skipping here (the old behavior) silently dropped that follow-up dialog: the
        // "Ganti Semua" confirm step never appeared and the restore never ran, indistinguishable
        // from the button doing nothing at all.
        currentDialog?.dismiss()
        val dialog = builder.create()
        dialog.setOnDismissListener { currentDialog = null }
        currentDialog = dialog
        dialog.show()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Otherwise rotating the screen (or any other Activity destruction) while a dialog
        // built via showDialogExclusive() is open leaks its window (WindowLeaked).
        currentDialog?.dismiss()
        if (::formGuard.isInitialized) formGuard.dismiss()
    }

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private val exportSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { exportSettingsTo(it) } }

    private val importSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { importSettingsFrom(it) } }

    private val importStrictKeywordsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let {
            val text = runCatching {
                contentResolver.openInputStream(it)?.bufferedReader()?.use { r -> r.readText() }
            }.getOrNull()
            if (text.isNullOrBlank()) {
                Toast.makeText(this, "File kosong atau tidak terbaca", Toast.LENGTH_SHORT).show()
            } else {
                val merged = StrictGate.parseKeywords(binding.editStrictKeywords.text.toString() + "\n" + text)
                binding.editStrictKeywords.setText(merged.joinToString("\n"))
                Toast.makeText(this, "${merged.size} kata kunci (belum disimpan)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settings = SettingsPrefs(applicationContext)
        repository = RuleRepository(applicationContext)

        populateFromSettings()

        binding.buttonExportSettings.setOnClickListener { exportSettingsLauncher.launch("autoresponder_settings.json") }
        binding.buttonImportSettings.setOnClickListener { importSettingsLauncher.launch(arrayOf("application/json")) }

        binding.editGithubToken.setText(settings.githubToken)
        binding.editGithubRepo.setText(settings.githubRepo)
        binding.editGithubFilePath.setText(settings.githubFilePath)
        binding.buttonGithubBackup.setOnClickListener { backupRulesToGithub() }
        binding.buttonGithubRestore.setOnClickListener { restoreRulesFromGithub() }

        binding.buttonAbout.setOnClickListener { startActivity(Intent(this, AboutActivity::class.java)) }
        binding.buttonSaveSettings.setOnClickListener { save() }

        // Warns before leaving with unsaved changes (the form is long; Back used to drop it all silently).
        formGuard = FormGuard(this, binding.root) { save() }
        binding.root.post { formGuard.markClean() }
    }

    private lateinit var formGuard: FormGuard

    private fun saveGithubFields() {
        settings.githubToken = binding.editGithubToken.text.toString().trim()
        // Strip a leading/trailing "/" some users paste by habit (e.g. "/owner/repo") — the
        // GitHub API expects a bare "owner/repo" path segment, and a leading slash there would
        // otherwise silently 404 instead of matching the intended repo.
        settings.githubRepo = binding.editGithubRepo.text.toString().trim().trim('/')
        settings.githubFilePath = binding.editGithubFilePath.text.toString().trim().ifEmpty { "autochatfc-rules-backup.json" }
    }

    private fun backupRulesToGithub() {
        saveGithubFields()
        binding.textGithubStatus.text = "Mengunggah ke GitHub..."
        binding.buttonGithubBackup.isEnabled = false
        binding.buttonGithubRestore.isEnabled = false
        lifecycleScope.launch {
            val rules = repository.getAllOnce()
            val content = json.encodeToString(rules.toExportList())
            val result = withContext(Dispatchers.IO) {
                GitHubBackupClient.backup(settings.githubToken, settings.githubRepo, settings.githubFilePath, content)
            }
            binding.buttonGithubBackup.isEnabled = true
            binding.buttonGithubRestore.isEnabled = true
            binding.textGithubStatus.text = when (result) {
                is GitHubBackupClient.Result.Success -> "${result.content} (${rules.size} rule)"
                is GitHubBackupClient.Result.Failure -> result.message
            }
        }
    }

    private fun restoreRulesFromGithub() {
        saveGithubFields()
        showDialogExclusive(
            AlertDialog.Builder(this)
                .setTitle("Mode Restore")
                .setMessage(
                    "Tambahkan: rule yang identik (pola pemicu sama persis) ditimpa isinya, rule baru ditambahkan. Rule lain yang sudah ada di HP ini tetap dipertahankan.\n\n" +
                        "Ganti Semua: SEMUA rule yang ada di HP ini dihapus dulu, lalu diganti total dengan hasil restore."
                )
                .setPositiveButton("Tambahkan") { _, _ -> performGithubRestore(replaceAll = false) }
                .setNegativeButton("Ganti Semua") { _, _ -> confirmReplaceAllRestore() }
                .setNeutralButton("Batal", null)
        )
    }

    private fun confirmReplaceAllRestore() {
        showDialogExclusive(
            AlertDialog.Builder(this)
                .setTitle("Yakin ganti semua rule?")
                .setMessage("Semua rule yang ada sekarang di HP ini akan DIHAPUS PERMANEN, lalu diganti dengan hasil restore dari GitHub. Tindakan ini tidak bisa dibatalkan.")
                .setPositiveButton("Ganti Semua") { _, _ -> performGithubRestore(replaceAll = true) }
                .setNegativeButton("Batal", null)
        )
    }

    private fun performGithubRestore(replaceAll: Boolean) {
        binding.textGithubStatus.text = "Mengambil dari GitHub..."
        binding.buttonGithubBackup.isEnabled = false
        binding.buttonGithubRestore.isEnabled = false
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                GitHubBackupClient.restore(settings.githubToken, settings.githubRepo, settings.githubFilePath)
            }
            // Buttons stay disabled through the DB write below too (not just the network
            // fetch) — re-enabling them right after the fetch left a window where tapping
            // Backup/Restore again queued a second concurrent restore while the first one's
            // (suspend, transactional) DB write was still in flight.
            binding.textGithubStatus.text = when (result) {
                is GitHubBackupClient.Result.Success -> runCatching {
                    val imported: List<RuleExport> = json.decodeFromString(result.content)
                    if (replaceAll) {
                        repository.replaceAllFromExport(imported) { it.toRule() }
                        "${imported.size} rule berhasil di-restore (ganti semua) dari GitHub"
                    } else {
                        val (added, overwritten) = repository.mergeFromExport(
                            imported, { it.toRule() }, ::normalizeTriggerKey
                        )
                        "$added rule baru ditambahkan, $overwritten rule ditimpa"
                    }
                }.getOrElse {
                    if (it is EmptyImportException) "Restore dibatalkan: file backup berisi 0 rule"
                    else "Restore gagal: isi file tidak valid"
                }
                is GitHubBackupClient.Result.Failure -> result.message
            }
            binding.buttonGithubBackup.isEnabled = true
            binding.buttonGithubRestore.isEnabled = true
        }
    }

    // Case- and order-insensitive so a merge-restore recognizes "Halo/Hai" as the same rule as
    // "hai/HALO" instead of creating a duplicate — matches how a user would judge "identical".
    private fun normalizeTriggerKey(patterns: List<String>): List<String> =
        patterns.map { it.trim().lowercase() }.sorted()

    private fun exportSettingsTo(uri: Uri) {
        runCatching {
            val text = json.encodeToString(settings.toExport())
            contentResolver.openOutputStream(uri)?.use { out -> out.write(text.toByteArray()) }
            Toast.makeText(this, "Pengaturan diekspor", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Export gagal", Toast.LENGTH_SHORT).show()
        }
    }

    private fun importSettingsFrom(uri: Uri) {
        runCatching {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: return@runCatching
            val imported: SettingsExport = json.decodeFromString(text)
            settings.applyImport(imported)
            populateFromSettings()
            // The imported values are already saved, so the form is back in sync with storage.
            if (::formGuard.isInitialized) formGuard.markClean()
            Toast.makeText(this, "Pengaturan diimpor", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "Import gagal: file tidak valid", Toast.LENGTH_SHORT).show()
        }
    }

    private fun populateFromSettings() {
        when (settings.messengerVersionMode) {
            MessengerVersionMode.ANY -> binding.radioVersionAny.isChecked = true
            MessengerVersionMode.ORIGINAL -> binding.radioVersionOriginal.isChecked = true
            MessengerVersionMode.CUSTOM -> binding.radioVersionCustom.isChecked = true
        }
        binding.editCustomPackages.setText(settings.customPackageNames)
        updateCustomFieldVisibility()
        binding.radioVersionMode.setOnCheckedChangeListener { _, _ -> updateCustomFieldVisibility() }

        binding.seekSimilarityThreshold.progress = settings.similarityThresholdPercent
        binding.textSimilarityValue.text = "${settings.similarityThresholdPercent}%"
        binding.seekSimilarityThreshold.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.textSimilarityValue.text = "$progress%"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
        binding.checkIgnoreAccents.isChecked = settings.ignoreAccents
        binding.editBlacklistPattern.setText(settings.blacklistPattern)

        binding.editReplyHeader.setText(settings.replyHeader)
        binding.editReplyFooter.setText(settings.replyFooter)
        binding.editCustomReplacements.setText(settings.customReplacements)

        when (settings.defaultRecipientScope) {
            RecipientScope.INDIVIDUAL -> binding.radioDefaultIndividual.isChecked = true
            RecipientScope.MARKETPLACE -> binding.radioDefaultMarketplace.isChecked = true
            RecipientScope.BOTH -> binding.radioDefaultBoth.isChecked = true
        }
        binding.editDefaultSpecificContacts.setText(settings.defaultSpecificContacts)
        binding.editDefaultIgnoredContacts.setText(settings.defaultIgnoredContacts)
        binding.editDefaultDelayMin.setText(settings.defaultDelayMin.toString())
        binding.editDefaultDelayMax.setText(settings.defaultDelayMax.toString())

        binding.checkTypingSimulation.isChecked = settings.typingSimulationEnabled
        binding.checkScreenOnWhenReplying.isChecked = settings.screenOnWhenReplying
        binding.checkAppLock.isChecked = settings.appLockEnabled

        val strict = StrictGate.parsePlatforms(settings.strictPlatformsCsv)
        binding.checkStrictFacebook.isChecked = Platform.FACEBOOK.name in strict
        binding.checkStrictWhatsapp.isChecked = Platform.WHATSAPP.name in strict
        binding.checkStrictTelegram.isChecked = Platform.TELEGRAM.name in strict
        binding.checkStrictInstagram.isChecked = Platform.INSTAGRAM.name in strict
        binding.editStrictKeywords.setText(settings.strictKeywords)
        binding.textStrictImportInfo.setOnClickListener {
            showDialogExclusive(
                AlertDialog.Builder(this)
                    .setTitle("Impor kata kunci dari file .txt")
                    .setMessage(
                        "Cara membuat file:\n" +
                            "1. Buka aplikasi catatan/editor teks di HP atau PC.\n" +
                            "2. Tulis SATU kata kunci per baris (frasa boleh, mis. \"kursi gaming\"). Koma juga bisa memisahkan kata.\n" +
                            "3. Simpan sebagai file teks biasa berekstensi .txt, lalu taruh di HP (Download/Dokumen).\n\n" +
                            "Cara mengimpor:\n" +
                            "1. Ketuk \"Impor dari file .txt\" lalu pilih file itu.\n" +
                            "2. Isinya DITAMBAHKAN ke kotak kata kunci (yang sudah ada tidak dihapus; duplikat dibuang otomatis).\n" +
                            "3. Periksa hasilnya, lalu tekan Simpan di bawah. Sebelum Simpan, daftar belum berlaku.\n\n" +
                            "Catatan: pencocokan tidak membedakan huruf besar/kecil. Kode produk dari data stok TIDAK perlu dimasukkan; itu dikenali otomatis."
                    )
                    .setPositiveButton("Mengerti", null)
            )
        }
        binding.buttonImportStrictKeywords.setOnClickListener {
            importStrictKeywordsLauncher.launch(arrayOf("text/plain", "text/*"))
        }

        binding.checkPreventRepeating.isChecked = settings.preventRepeatingRulesEnabled
        binding.editPreventRepeatingSeconds.setText(settings.preventRepeatingRulesSeconds.toString())
        binding.checkLoopGuard.isChecked = settings.loopGuardEnabled
        binding.editLoopGuardMaxReplies.setText(settings.loopGuardMaxReplies.toString())
        binding.editLoopGuardWindowMinutes.setText(settings.loopGuardWindowMinutes.toString())
        binding.editAutomationIgnoreCommand.setText(settings.automationIgnoreCommand)
        binding.editAutomationUnignoreCommand.setText(settings.automationUnignoreCommand)

        binding.buttonOpenNotificationSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            })
        }

        binding.buttonIgnoreBatteryOptimization.setOnClickListener { requestIgnoreBatteryOptimization() }

        binding.buttonManageVersions.setOnClickListener { showManageVersionsDialog() }
        binding.buttonClearVersions.setOnClickListener {
            showDialogExclusive(
                AlertDialog.Builder(this)
                    .setTitle("Hapus daftar versi?")
                    .setMessage("Daftar package Messenger yang pernah terdeteksi akan dikosongkan (termasuk yang di-disable).")
                    .setPositiveButton("Hapus") { _, _ ->
                        settings.clearKnownMessengerPackages()
                        Toast.makeText(this, "Daftar versi dihapus", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Batal", null)
            )
        }
    }

    private fun requestIgnoreBatteryOptimization() {
        val powerManager = getSystemService(PowerManager::class.java)
        if (powerManager != null && powerManager.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Optimasi baterai sudah dimatikan untuk app ini", Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
        )
    }

    private fun showManageVersionsDialog() {
        settings.scanInstalledMessengerPackages()
        val packages = settings.knownMessengerPackageList()
        if (packages.isEmpty()) {
            Toast.makeText(this, "Belum ada versi Messenger yang terdeteksi", Toast.LENGTH_SHORT).show()
            return
        }
        // AlertDialog.Builder can't combine setMessage() with setMultiChoiceItems() — one
        // silently hides the other — so the explanation + checklist are built as one custom view.
        val pad = (16 * resources.displayMetrics.density).toInt()
        val container = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val explanation = android.widget.TextView(this).apply {
            text = "Centang = versi ini ikut diproses auto-reply. Hilangkan centang untuk menonaktifkan versi tertentu. Perubahan langsung tersimpan begitu ditap, tidak perlu tombol simpan."
            setTextColor(getColor(com.autoresponder.fb.R.color.text_primary))
            textSize = 13f
            setPadding(0, 0, 0, pad)
        }
        container.addView(explanation)
        packages.forEach { pkg ->
            val checkBox = android.widget.CheckBox(this).apply {
                text = pkg
                isChecked = !settings.isMessengerPackageDisabled(pkg)
                setTextColor(getColor(com.autoresponder.fb.R.color.text_primary))
                setOnCheckedChangeListener { _, isChecked ->
                    settings.setMessengerPackageDisabled(pkg, !isChecked)
                }
            }
            container.addView(checkBox)
        }
        showDialogExclusive(
            AlertDialog.Builder(this)
                .setTitle("Versi Messenger Terdeteksi")
                .setView(container)
                .setPositiveButton("Tutup", null)
        )
    }

    private fun updateCustomFieldVisibility() {
        val isCustom = binding.radioVersionCustom.isChecked
        val visibility = if (isCustom) View.VISIBLE else View.GONE
        binding.inputLayoutCustomPackages.visibility = visibility
        binding.textCustomHint.visibility = visibility
    }

    private fun save() {
        val mode = when (binding.radioVersionMode.checkedRadioButtonId) {
            binding.radioVersionOriginal.id -> MessengerVersionMode.ORIGINAL
            binding.radioVersionCustom.id -> MessengerVersionMode.CUSTOM
            else -> MessengerVersionMode.ANY
        }
        settings.messengerVersionMode = mode
        settings.customPackageNames = binding.editCustomPackages.text.toString().trim()

        settings.similarityThresholdPercent = binding.seekSimilarityThreshold.progress
        settings.ignoreAccents = binding.checkIgnoreAccents.isChecked
        settings.blacklistPattern = binding.editBlacklistPattern.text.toString().trim()

        settings.replyHeader = binding.editReplyHeader.text.toString().trim()
        settings.replyFooter = binding.editReplyFooter.text.toString().trim()
        settings.customReplacements = binding.editCustomReplacements.text.toString().trim()

        settings.defaultRecipientScope = when (binding.radioDefaultRecipientScope.checkedRadioButtonId) {
            binding.radioDefaultIndividual.id -> RecipientScope.INDIVIDUAL
            binding.radioDefaultMarketplace.id -> RecipientScope.MARKETPLACE
            else -> RecipientScope.BOTH
        }
        settings.defaultSpecificContacts = binding.editDefaultSpecificContacts.text.toString().trim()
        settings.defaultIgnoredContacts = binding.editDefaultIgnoredContacts.text.toString().trim()
        settings.defaultDelayMin = binding.editDefaultDelayMin.text.toString().toIntOrNull() ?: 0
        settings.defaultDelayMax = binding.editDefaultDelayMax.text.toString().toIntOrNull() ?: 0

        settings.typingSimulationEnabled = binding.checkTypingSimulation.isChecked
        settings.screenOnWhenReplying = binding.checkScreenOnWhenReplying.isChecked
        settings.appLockEnabled = binding.checkAppLock.isChecked

        settings.strictPlatformsCsv = listOf(
            Platform.FACEBOOK to binding.checkStrictFacebook,
            Platform.WHATSAPP to binding.checkStrictWhatsapp,
            Platform.TELEGRAM to binding.checkStrictTelegram,
            Platform.INSTAGRAM to binding.checkStrictInstagram
        ).filter { it.second.isChecked }.joinToString(",") { it.first.name }
        settings.strictKeywords = StrictGate.parseKeywords(binding.editStrictKeywords.text.toString()).joinToString("\n")

        settings.preventRepeatingRulesEnabled = binding.checkPreventRepeating.isChecked
        settings.preventRepeatingRulesSeconds = binding.editPreventRepeatingSeconds.text.toString().toIntOrNull() ?: 0
        settings.loopGuardEnabled = binding.checkLoopGuard.isChecked
        settings.loopGuardMaxReplies = binding.editLoopGuardMaxReplies.text.toString().toIntOrNull() ?: 20
        settings.loopGuardWindowMinutes = binding.editLoopGuardWindowMinutes.text.toString().toIntOrNull() ?: 60
        settings.automationIgnoreCommand = binding.editAutomationIgnoreCommand.text.toString().trim()
        settings.automationUnignoreCommand = binding.editAutomationUnignoreCommand.text.toString().trim()
        saveGithubFields()

        Toast.makeText(this, "Pengaturan disimpan", Toast.LENGTH_SHORT).show()
        finish()
    }
}
