package com.autoresponder.fb.ui

import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.RadioButton
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.autoresponder.fb.R
import com.autoresponder.fb.data.DYNAMIC_PLACEHOLDERS
import com.autoresponder.fb.data.MatchType
import com.autoresponder.fb.data.PauseUnit
import com.autoresponder.fb.data.Platform
import com.autoresponder.fb.data.RecipientScope
import com.autoresponder.fb.data.ReplySendMode
import com.autoresponder.fb.data.Rule
import com.autoresponder.fb.data.RuleRepository
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.databinding.ActivityRuleEditBinding
import kotlinx.coroutines.launch

private const val KEY_FORM_POPULATED = "form_populated"

class RuleEditActivity : LockProtectedActivity() {

    private lateinit var binding: ActivityRuleEditBinding
    private lateinit var repository: RuleRepository
    private lateinit var settings: SettingsPrefs
    private var existingRule: Rule? = null

    private val pauseUnits = PauseUnit.values()
    private lateinit var matchTypeRadios: List<RadioButton>
    private var otherRules: List<Rule> = emptyList()

    // Whether bindRule()/applyDefaultsForNewRule() has actually run for this rule yet. Persisted
    // across recreation (NOT the same thing as `savedInstanceState == null`): the DB fetch this
    // form's population depends on is async, so a rotation that lands BEFORE that fetch resolves
    // still produces a non-null savedInstanceState on the next onCreate() — but the form was
    // never actually filled in, so gating solely on "is this a recreation" would permanently skip
    // population and leave the user staring at a blank form for a rule that has real saved data.
    private var formPopulated = false
    private lateinit var formGuard: FormGuard

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRuleEditBinding.inflate(layoutInflater)
        setContentView(binding.root)
        title = if (intent.getLongExtra(EXTRA_RULE_ID, -1L) != -1L) "Edit Rule" else "Rule Baru"
        formGuard = FormGuard(this, binding.root) { save() }
        val wasFormPopulated = savedInstanceState?.getBoolean(KEY_FORM_POPULATED, false) ?: false

        repository = RuleRepository(applicationContext)
        settings = SettingsPrefs(applicationContext)

        // These RadioButtons live inside their own row (next to an info icon), so they
        // are NOT direct children of a RadioGroup and Android won't auto-enforce
        // mutual exclusivity. We manage "only one checked" ourselves.
        matchTypeRadios = listOf(
            binding.radioExact,
            binding.radioWildcard,
            binding.radioSimilarity,
            binding.radioRegex,
            binding.radioWelcome
        )
        matchTypeRadios.forEach { radio ->
            radio.setOnClickListener { setExclusiveMatchType(radio) }
        }

        binding.spinnerPauseUnit.adapter = ArrayAdapter(
            this,
            R.layout.spinner_item,
            pauseUnits.map { unitLabel(it) }
        ).apply { setDropDownViewResource(R.layout.spinner_item) }

        // Individual/Grup/Both distinguishes a 1:1 chat from a group or Marketplace thread —
        // meaningful for Facebook (Marketplace/group) and WhatsApp (group chat), both of which
        // expose EXTRA_IS_GROUP_CONVERSATION on the notification. Telegram/Instagram grouping
        // isn't verified yet, so leave it forced to "Both" for those.
        val scopeListener = { _: android.widget.CompoundButton, _: Boolean -> updateRecipientScopeEnabled() }
        binding.checkPlatformFacebook.setOnCheckedChangeListener(scopeListener)
        binding.checkPlatformWhatsapp.setOnCheckedChangeListener(scopeListener)
        updateRecipientScopeEnabled()

        binding.buttonInsertPlaceholder.setOnClickListener { showPlaceholderPicker() }

        binding.switchReplyPerLine.setOnCheckedChangeListener { _, _ -> updateReplyModeUi() }
        updateReplyModeUi()

        val ruleId = intent.getLongExtra(EXTRA_RULE_ID, -1L)
        lifecycleScope.launch {
            val allRules = repository.getAllOnce()
            otherRules = allRules.filter { it.id != ruleId }
            binding.spinnerNextRule.adapter = ArrayAdapter(
                this@RuleEditActivity,
                R.layout.spinner_item,
                listOf("(Tidak ada)") + otherRules.map { it.triggerText }
            ).apply { setDropDownViewResource(R.layout.spinner_item) }

            if (ruleId != -1L) {
                val rule = repository.getById(ruleId)
                if (rule != null) {
                    existingRule = rule
                    // Only populate the form from the DB the FIRST time it's ever populated for
                    // this rule. On a config-change recreation where the form was already
                    // populated before, Android has auto-restored every field's own state
                    // (EditText text, checkbox/switch/radio checked-ness) — re-running bindRule()
                    // would overwrite that restored state, including whatever the user had just
                    // typed but not yet saved, with the stale unmodified DB copy.
                    if (!wasFormPopulated) {
                        bindRule(rule)
                        formPopulated = true
                    } else {
                        binding.buttonDelete.visibility = android.view.View.VISIBLE
                    }
                }
            } else if (!wasFormPopulated) {
                applyDefaultsForNewRule()
                formPopulated = true
            }
            // Baseline for the "unsaved changes" guard — taken after the form is filled in.
            binding.root.post { formGuard.markClean() }
        }
        binding.buttonPickScheduleDays.setOnClickListener { showDayPicker() }

        binding.buttonSave.setOnClickListener { save() }
        binding.buttonDelete.setOnClickListener { delete() }

        binding.infoExact.setOnClickListener { showInfoDialog(MatchType.EXACT) }
        binding.infoWildcard.setOnClickListener { showInfoDialog(MatchType.WILDCARD) }
        binding.infoSimilarity.setOnClickListener { showInfoDialog(MatchType.SIMILARITY) }
        binding.infoRegex.setOnClickListener { showInfoDialog(MatchType.REGEX) }
        binding.infoWelcome.setOnClickListener { showInfoDialog(MatchType.WELCOME) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_FORM_POPULATED, formPopulated)
    }

    // Tracks whichever dialog this Activity most recently showed (match-type info OR the
    // placeholder picker) — only one is ever open at a time, dismissed in onDestroy() so
    // rotating the screen (or otherwise destroying this Activity) while it's open can't leak
    // its window.
    private var currentInfoDialog: android.app.Dialog? = null

    private fun showInfoDialog(type: MatchType) {
        // Dismiss any dialog already showing before tracking the new one — otherwise a rapid
        // near-simultaneous tap on two different info icons (e.g. multi-touch) could leave the
        // FIRST dialog's reference overwritten and unreachable while still on screen, so
        // onDestroy() would never dismiss it and it could still leak.
        currentInfoDialog?.dismiss()
        currentInfoDialog = MatchTypeInfo.show(this, type)
    }

    override fun onDestroy() {
        super.onDestroy()
        currentInfoDialog?.dismiss()
        if (::formGuard.isInitialized) formGuard.dismiss()
    }

    /** Tick-the-days picker, so nobody has to know that Monday is typed "MON". */
    private fun showDayPicker() {
        val codes = arrayOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
        val names = arrayOf("Senin", "Selasa", "Rabu", "Kamis", "Jumat", "Sabtu", "Minggu")
        val current = binding.editScheduleDays.text.toString().split(",")
            .map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        val checked = BooleanArray(codes.size) { codes[it] in current }
        currentInfoDialog?.dismiss()
        currentInfoDialog = AlertDialog.Builder(this)
            .setTitle("Pilih hari aktif")
            .setMultiChoiceItems(names, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Pakai") { _, _ ->
                val picked = codes.filterIndexed { i, _ -> checked[i] }
                // Every day ticked is the same as none ticked ("all days"), so keep the field empty.
                binding.editScheduleDays.setText(if (picked.size == codes.size) "" else picked.joinToString(","))
            }
            .setNeutralButton("Semua hari") { _, _ -> binding.editScheduleDays.setText("") }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun showPlaceholderPicker() {
        val labels = DYNAMIC_PLACEHOLDERS.map { "${it.tag} — ${it.label}" }.toTypedArray()
        currentInfoDialog?.dismiss()
        currentInfoDialog = AlertDialog.Builder(this)
            .setTitle("Sisipkan data")
            .setItems(labels) { _, which ->
                val tag = DYNAMIC_PLACEHOLDERS[which].tag
                val editText = binding.editReply
                val start = editText.selectionStart.coerceAtLeast(0)
                val end = editText.selectionEnd.coerceAtLeast(0)
                editText.text?.replace(minOf(start, end), maxOf(start, end), tag)
            }
            .show()
    }

    /**
     * "1 baris 1 balasan" (ON, default) keeps each line of [binding.editReply] as its own
     * reply variant — the original behavior, needed so 1/All/Random still has multiple
     * variants to pick from. "Balas full 1 kolom" (OFF) sends the whole box as a single
     * message with its line breaks intact (e.g. a multi-line price list) — with only one
     * variant, 1/All/Random would all behave identically, so that RadioGroup is disabled.
     */
    private fun updateReplyModeUi() {
        val perLine = binding.switchReplyPerLine.isChecked
        binding.textReplyModeHint.text = if (perLine) "1 baris 1 balasan" else "Balas full 1 kolom"
        binding.radioSendFirst.isEnabled = perLine
        binding.radioSendAll.isEnabled = perLine
        binding.radioSendRandom.isEnabled = perLine
    }

    private fun updateRecipientScopeEnabled() {
        val enabled = binding.checkPlatformFacebook.isChecked || binding.checkPlatformWhatsapp.isChecked
        binding.radioIndividual.isEnabled = enabled
        binding.radioMarketplace.isEnabled = enabled
        binding.radioBoth.isEnabled = enabled
        if (!enabled) binding.radioBoth.isChecked = true
    }

    private fun setExclusiveMatchType(selected: RadioButton) {
        matchTypeRadios.forEach { it.isChecked = it === selected }
    }

    private fun applyDefaultsForNewRule() {
        // A new rule starts on every platform — one less thing to figure out before the first Save.
        binding.checkPlatformFacebook.isChecked = true
        binding.checkPlatformWhatsapp.isChecked = true
        binding.checkPlatformTelegram.isChecked = true
        binding.checkPlatformInstagram.isChecked = true
        binding.editSpecificContacts.setText(settings.defaultSpecificContacts)
        binding.editIgnoredContacts.setText(settings.defaultIgnoredContacts)
        binding.editDelayMin.setText(settings.defaultDelayMin.toString())
        binding.editDelayMax.setText(settings.defaultDelayMax.toString())
        when (settings.defaultRecipientScope) {
            RecipientScope.INDIVIDUAL -> binding.radioIndividual.isChecked = true
            RecipientScope.MARKETPLACE -> binding.radioMarketplace.isChecked = true
            RecipientScope.BOTH -> binding.radioBoth.isChecked = true
        }
    }

    private fun unitLabel(unit: PauseUnit): String = when (unit) {
        PauseUnit.SECONDS -> "Detik"
        PauseUnit.MINUTES -> "Menit"
        PauseUnit.HOURS -> "Jam"
        PauseUnit.DAYS -> "Hari"
        PauseUnit.MESSAGES -> "Pesan"
    }

    private fun bindRule(rule: Rule) {
        binding.editTrigger.setText(rule.triggerVariants.joinToString("\n"))
        binding.editReply.setText(rule.replyVariants.joinToString("\n"))
        binding.switchReplyPerLine.isChecked = rule.replyPerLineMode
        updateReplyModeUi()
        binding.checkEnabled.isChecked = rule.enabled
        binding.checkCaseSensitive.isChecked = rule.caseSensitive
        binding.checkPriorityNotification.isChecked = rule.priorityNotification
        binding.editDelayMin.setText(rule.minDelaySeconds.toString())
        binding.editDelayMax.setText(rule.maxDelaySeconds.toString())
        binding.editSpecificContacts.setText(rule.specificContacts)
        binding.editIgnoredContacts.setText(rule.ignoredContacts)
        val selectedPlatforms = rule.platforms.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        // An empty platform list means "every platform" (Rule.appliesToPlatform) — show it as all
        // ticked, otherwise an older/imported rule could not be saved until the user guessed why.
        val allPlatforms = selectedPlatforms.isEmpty()
        binding.checkPlatformFacebook.isChecked = allPlatforms || selectedPlatforms.contains(Platform.FACEBOOK.name)
        binding.checkPlatformWhatsapp.isChecked = allPlatforms || selectedPlatforms.contains(Platform.WHATSAPP.name)
        binding.checkPlatformTelegram.isChecked = allPlatforms || selectedPlatforms.contains(Platform.TELEGRAM.name)
        binding.checkPlatformInstagram.isChecked = allPlatforms || selectedPlatforms.contains(Platform.INSTAGRAM.name)

        binding.checkSchedule.isChecked = rule.scheduleEnabled
        binding.editScheduleDays.setText(rule.scheduleDays)
        binding.editScheduleStartHour.setText(rule.scheduleStartHour.toString())
        binding.editScheduleEndHour.setText(rule.scheduleEndHour.toString())
        binding.checkCooldown.isChecked = rule.cooldownEnabled
        binding.editCooldownSeconds.setText(rule.cooldownSeconds.toString())
        binding.checkProbability.isChecked = rule.probabilityEnabled
        binding.editProbabilityPercent.setText(rule.probabilityPercent.toString())
        binding.checkScreenOffLocked.isChecked = rule.conditionScreenOffLocked
        binding.checkCharging.isChecked = rule.conditionCharging
        binding.checkRingerSilent.isChecked = rule.conditionRingerSilent
        binding.checkDnd.isChecked = rule.conditionDnd
        binding.checkCarMode.isChecked = rule.conditionCarMode
        binding.editPauseValue.setText(rule.pauseValue.toString())
        binding.spinnerPauseUnit.setSelection(pauseUnits.indexOf(rule.pauseUnit).coerceAtLeast(0))

        binding.checkNextRule.isChecked = rule.nextRuleId != null
        binding.editNextRuleTimeout.setText(rule.nextRuleTimeoutMinutes.toString())
        val nextRuleIndex = otherRules.indexOfFirst { it.id == rule.nextRuleId }
        binding.spinnerNextRule.setSelection(if (nextRuleIndex >= 0) nextRuleIndex + 1 else 0)

        val selectedMatchRadio = when (rule.matchType) {
            MatchType.EXACT -> binding.radioExact
            MatchType.WILDCARD -> binding.radioWildcard
            MatchType.SIMILARITY -> binding.radioSimilarity
            MatchType.REGEX -> binding.radioRegex
            MatchType.WELCOME -> binding.radioWelcome
        }
        setExclusiveMatchType(selectedMatchRadio)

        when (rule.sendMode) {
            ReplySendMode.FIRST -> binding.radioSendFirst.isChecked = true
            ReplySendMode.ALL -> binding.radioSendAll.isChecked = true
            ReplySendMode.RANDOM -> binding.radioSendRandom.isChecked = true
        }
        when (rule.recipientScope) {
            RecipientScope.INDIVIDUAL -> binding.radioIndividual.isChecked = true
            RecipientScope.MARKETPLACE -> binding.radioMarketplace.isChecked = true
            RecipientScope.BOTH -> binding.radioBoth.isChecked = true
        }

        binding.buttonDelete.visibility = android.view.View.VISIBLE
    }

    private fun selectedMatchType(): MatchType = when {
        binding.radioWildcard.isChecked -> MatchType.WILDCARD
        binding.radioSimilarity.isChecked -> MatchType.SIMILARITY
        binding.radioRegex.isChecked -> MatchType.REGEX
        binding.radioWelcome.isChecked -> MatchType.WELCOME
        else -> MatchType.EXACT
    }

    private fun selectedSendMode(): ReplySendMode = when (binding.radioSendMode.checkedRadioButtonId) {
        binding.radioSendAll.id -> ReplySendMode.ALL
        binding.radioSendRandom.id -> ReplySendMode.RANDOM
        else -> ReplySendMode.FIRST
    }

    private fun selectedRecipientScope(): RecipientScope = when (binding.radioRecipientScope.checkedRadioButtonId) {
        binding.radioIndividual.id -> RecipientScope.INDIVIDUAL
        binding.radioMarketplace.id -> RecipientScope.MARKETPLACE
        else -> RecipientScope.BOTH
    }

    private fun selectedPlatforms(): String {
        val selected = mutableListOf<String>()
        if (binding.checkPlatformFacebook.isChecked) selected.add(Platform.FACEBOOK.name)
        if (binding.checkPlatformWhatsapp.isChecked) selected.add(Platform.WHATSAPP.name)
        if (binding.checkPlatformTelegram.isChecked) selected.add(Platform.TELEGRAM.name)
        if (binding.checkPlatformInstagram.isChecked) selected.add(Platform.INSTAGRAM.name)
        return selected.joinToString(",")
    }

    private fun anyPlatformChecked(): Boolean =
        binding.checkPlatformFacebook.isChecked || binding.checkPlatformWhatsapp.isChecked ||
            binding.checkPlatformTelegram.isChecked || binding.checkPlatformInstagram.isChecked

    private fun selectedNextRuleId(): Long? {
        if (!binding.checkNextRule.isChecked) return null
        val position = binding.spinnerNextRule.selectedItemPosition
        return otherRules.getOrNull(position - 1)?.id
    }

    private fun save() {
        val welcome = binding.radioWelcome.isChecked
        val triggerVariants = binding.editTrigger.text.toString()
            .split("\n")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            // "Welcome" ignores the trigger text entirely, so don't make the user invent one.
            .ifEmpty { if (welcome) listOf("Pesan pertama (kontak baru)") else emptyList() }
        val rawReply = binding.editReply.text.toString()
        val replyVariants = if (binding.switchReplyPerLine.isChecked) {
            rawReply.split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        } else {
            listOf(rawReply.trim()).filter { it.isNotEmpty() }
        }
        if (triggerVariants.isEmpty()) {
            binding.editTrigger.error = "Wajib diisi"
            binding.editTrigger.requestFocus()
            Toast.makeText(this, "Isi teks pemicu — belum disimpan", Toast.LENGTH_LONG).show()
            binding.scrollRuleEdit.post { binding.scrollRuleEdit.smoothScrollTo(0, binding.editTrigger.top) }
            return
        }
        if (replyVariants.isEmpty()) {
            binding.editReply.error = "Wajib diisi"
            binding.editReply.requestFocus()
            Toast.makeText(this, "Isi teks balasan — belum disimpan", Toast.LENGTH_LONG).show()
            binding.scrollRuleEdit.post { binding.scrollRuleEdit.smoothScrollTo(0, binding.editReply.top) }
            return
        }
        if (!anyPlatformChecked()) {
            Toast.makeText(this, "Pilih minimal 1 platform — belum disimpan", Toast.LENGTH_LONG).show()
            binding.scrollRuleEdit.post { binding.scrollRuleEdit.smoothScrollTo(0, binding.checkPlatformFacebook.top) }
            return
        }

        val minDelay = binding.editDelayMin.text.toString().toIntOrNull() ?: 0
        val maxDelay = binding.editDelayMax.text.toString().toIntOrNull() ?: 0
        val startHour = (binding.editScheduleStartHour.text.toString().toIntOrNull() ?: 0).coerceIn(0, 24)
        val endHour = (binding.editScheduleEndHour.text.toString().toIntOrNull() ?: 24).coerceIn(0, 24)
        val cooldownSeconds = (binding.editCooldownSeconds.text.toString().toIntOrNull() ?: 0).coerceAtLeast(0)
        val probabilityPercent = (binding.editProbabilityPercent.text.toString().toIntOrNull() ?: 100).coerceIn(0, 100)
        val pauseValue = binding.editPauseValue.text.toString().toIntOrNull() ?: 0
        val pauseUnit = pauseUnits.getOrElse(binding.spinnerPauseUnit.selectedItemPosition) { PauseUnit.MINUTES }
        // A negative value here computes an already-past expiry in armNextRuleChain(), silently
        // disabling the "next rule" conversation-flow feature the instant it fires.
        val nextRuleTimeout = (binding.editNextRuleTimeout.text.toString().toIntOrNull() ?: 10).coerceAtLeast(0)

        val rule = (existingRule ?: Rule(triggerVariants = listOf(""), matchType = MatchType.EXACT)).copy(
            triggerVariants = triggerVariants,
            matchType = selectedMatchType(),
            replyVariants = replyVariants,
            replyPerLineMode = binding.switchReplyPerLine.isChecked,
            sendMode = selectedSendMode(),
            enabled = binding.checkEnabled.isChecked,
            caseSensitive = binding.checkCaseSensitive.isChecked,
            minDelaySeconds = minDelay,
            maxDelaySeconds = maxOf(minDelay, maxDelay),
            recipientScope = selectedRecipientScope(),
            specificContacts = binding.editSpecificContacts.text.toString().trim(),
            ignoredContacts = binding.editIgnoredContacts.text.toString().trim(),
            priorityNotification = binding.checkPriorityNotification.isChecked,
            scheduleEnabled = binding.checkSchedule.isChecked,
            scheduleDays = binding.editScheduleDays.text.toString().trim(),
            scheduleStartHour = startHour,
            scheduleEndHour = endHour,
            cooldownEnabled = binding.checkCooldown.isChecked,
            cooldownSeconds = cooldownSeconds,
            probabilityEnabled = binding.checkProbability.isChecked,
            probabilityPercent = probabilityPercent,
            conditionScreenOffLocked = binding.checkScreenOffLocked.isChecked,
            conditionCharging = binding.checkCharging.isChecked,
            conditionRingerSilent = binding.checkRingerSilent.isChecked,
            conditionDnd = binding.checkDnd.isChecked,
            conditionCarMode = binding.checkCarMode.isChecked,
            pauseValue = pauseValue,
            pauseUnit = pauseUnit,
            nextRuleId = selectedNextRuleId(),
            nextRuleTimeoutMinutes = nextRuleTimeout,
            platforms = selectedPlatforms()
        )

        lifecycleScope.launch {
            if (existingRule == null) {
                repository.save(rule)
            } else {
                repository.update(rule)
            }
            Toast.makeText(this@RuleEditActivity, "Rule disimpan", Toast.LENGTH_SHORT).show()
            formGuard.dismiss()
            finish()
        }
    }

    private fun delete() {
        val rule = existingRule ?: return
        currentInfoDialog?.dismiss()
        currentInfoDialog = AlertDialog.Builder(this)
            .setTitle("Hapus rule ini?")
            .setMessage("Rule \"${rule.triggerText}\" akan dihapus permanen dan tidak bisa dikembalikan.")
            .setPositiveButton("Hapus") { _, _ ->
                lifecycleScope.launch {
                    repository.delete(rule)
                    Toast.makeText(this@RuleEditActivity, "Rule dihapus", Toast.LENGTH_SHORT).show()
                    formGuard.dismiss()
                    finish()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }
}
