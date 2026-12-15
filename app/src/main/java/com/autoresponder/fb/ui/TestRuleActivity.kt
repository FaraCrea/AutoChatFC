package com.autoresponder.fb.ui

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.autoresponder.fb.R
import com.autoresponder.fb.data.Platform
import com.autoresponder.fb.data.ReplySendMode
import com.autoresponder.fb.data.Rule
import com.autoresponder.fb.data.RuleRepository
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.data.StatsRepository
import com.autoresponder.fb.databinding.ActivityTestRuleBinding
import com.autoresponder.fb.match.DeviceConditionChecker
import com.autoresponder.fb.match.MatcherConfig
import com.autoresponder.fb.match.RuleConditionEvaluator
import com.autoresponder.fb.match.RuleMatcher
import com.autoresponder.fb.match.ruleAppliesToContact
import com.autoresponder.fb.match.ruleAppliesToScope
import kotlinx.coroutines.launch

class TestRuleActivity : LockProtectedActivity() {

    private lateinit var binding: ActivityTestRuleBinding
    private lateinit var repository: RuleRepository
    private lateinit var settings: SettingsPrefs
    private lateinit var conditionChecker: DeviceConditionChecker
    private lateinit var statsRepository: StatsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTestRuleBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = RuleRepository(applicationContext)
        settings = SettingsPrefs(applicationContext)
        conditionChecker = DeviceConditionChecker(applicationContext)
        statsRepository = StatsRepository(applicationContext)

        addInfoBubble(
            "Simulasi ini menjalankan matching & conditions yang SAMA seperti " +
                "notifikasi asli (pilih platform di atas), tapi tidak mengubah statistik rule atau " +
                "status pause kontak asli. Cocok untuk uji coba tanpa perlu pesan masuk beneran."
        )

        binding.buttonSimSend.setOnClickListener { simulateIncomingMessage() }

        // Grup/Marketplace is meaningful for Facebook (group/Marketplace) and WhatsApp (group
        // chat) — both expose EXTRA_IS_GROUP_CONVERSATION on the real notification.
        binding.radioSimPlatform.setOnCheckedChangeListener { _, _ -> updateSimulateGroupEnabled() }
        updateSimulateGroupEnabled()
    }

    private fun updateSimulateGroupEnabled() {
        val enabled = binding.radioSimFacebook.isChecked || binding.radioSimWhatsapp.isChecked
        binding.checkSimulateGroup.isEnabled = enabled
        if (!enabled) binding.checkSimulateGroup.isChecked = false
    }

    private fun simulateIncomingMessage() {
        val messageText = binding.editSimMessage.text.toString().trim()
        if (messageText.isEmpty()) return
        val senderName = binding.editContactName.text.toString().trim().ifEmpty { "Test Contact" }
        val isGroup = binding.checkSimulateGroup.isChecked
        val platform = when {
            binding.radioSimWhatsapp.isChecked -> Platform.WHATSAPP
            binding.radioSimTelegram.isChecked -> Platform.TELEGRAM
            binding.radioSimInstagram.isChecked -> Platform.INSTAGRAM
            else -> Platform.FACEBOOK
        }

        addIncomingBubble(messageText, senderName)
        binding.editSimMessage.setText("")

        // Same check order as the real service (global-ignore, THEN blacklist) — a message that
        // matches both used to report the wrong reason here, since the order was swapped.
        if (settings.isGloballyIgnored(senderName)) {
            addInfoBubble("Kontak ini ada di daftar ignore global (Pengaturan) — tidak ada rule yang dievaluasi.")
            return
        }

        if (settings.isBlacklisted(messageText)) {
            addInfoBubble("Pesan mengandung pola blacklist di Pengaturan — tidak ada rule yang dievaluasi.")
            return
        }

        // "TEST::" namespace keeps this fully isolated from the live listener's state — same
        // format ("${platform}::$senderName") is used for REAL contacts, so without this prefix
        // testing with a real customer's name would consume/arm their actual conversation-chain
        // state, contradicting this screen's own promise not to touch real pause/chain data.
        val stateKey = "TEST::${platform.name}::$senderName"

        lifecycleScope.launch {
            // Read-only, against the REAL contact name (not the TEST:: key) — matches exactly
            // what the live service checks, so a contact currently loop-guard-blocked for real
            // shows the same result here. Doesn't write anything, so it can't demonstrate the
            // guard TRIPPING from simulated sends alone (that would mean writing fake events into
            // the real Statistics/Activity Log for this contact, contradicting this screen's own
            // promise not to touch real data) — only whether it's ALREADY blocked right now.
            if (settings.loopGuardEnabled) {
                val windowMillis = settings.loopGuardWindowMinutes.toLong() * 60_000L
                val recentReplies = statsRepository.countRecentReplies(senderName, platform, System.currentTimeMillis() - windowMillis)
                if (recentReplies >= settings.loopGuardMaxReplies) {
                    addInfoBubble(
                        "Diblokir proteksi loop untuk kontak ini di dunia nyata " +
                            "(sudah $recentReplies balasan dalam ${settings.loopGuardWindowMinutes} menit terakhir) — tidak ada rule yang dievaluasi."
                    )
                    return@launch
                }
            }

            // Mutates (marks this TEST:: key as seen) rather than a read-only check — safe since
            // the key is already fully isolated from real contacts, and needed so a WELCOME rule
            // behaves like production (matches only the true first simulated message for this
            // test contact, not every message in the session).
            val isFirstMessage = repository.isFirstMessageFromSender(stateKey)

            val chainedRule = repository.consumeActiveChainRule(stateKey)
            if (chainedRule != null) {
                addInfoBubble("Lanjutan conversation flow: rule \"${chainedRule.triggerText}\" langsung dipakai (skip matching biasa).")
            }

            val pausedRules = mutableListOf<String>()
            val conditionFailedRules = mutableListOf<Pair<String, String>>()
            val match = chainedRule ?: run {
                val allEnabled = repository.getEnabledRules()
                val candidateRules = allEnabled.filter { rule ->
                    rule.appliesToPlatform(platform) &&
                        ruleAppliesToContact(rule, senderName) &&
                        ruleAppliesToScope(rule, isGroup)
                }
                val eligibleRules = candidateRules.filter { rule ->
                    if (repository.isRulePausedForContact(rule, stateKey)) {
                        pausedRules.add(rule.triggerText)
                        return@filter false
                    }
                    if (repository.isBlockedByRepeatGuard(
                            rule, stateKey, settings.preventRepeatingRulesEnabled, settings.preventRepeatingRulesSeconds
                        )
                    ) {
                        pausedRules.add("${rule.triggerText} (repeat-guard)")
                        return@filter false
                    }
                    val result = RuleConditionEvaluator.evaluate(rule, conditionChecker, settings.lastAnyRuleTriggerAt)
                    if (!result.passed) {
                        conditionFailedRules.add(rule.triggerText to (result.reason ?: "Condition tidak terpenuhi"))
                        return@filter false
                    }
                    true
                }
                val matcherConfig = MatcherConfig(
                    similarityThresholdPercent = settings.similarityThresholdPercent,
                    ignoreAccents = settings.ignoreAccents
                )
                RuleMatcher.findMatch(messageText, eligibleRules, isFirstMessage, matcherConfig)
            }

            // Only after the pause check above has read the pre-decrement count — matches the
            // fix in MessengerNotificationListenerService (decrementing first let a pause
            // configured for e.g. 1 message consume its own budget on the very message it was
            // supposed to still block).
            repository.decrementMessagePausesForContact(stateKey)

            if (match == null) {
                val detail = StringBuilder("Tidak ada rule yang cocok/lolos.")
                if (pausedRules.isNotEmpty()) {
                    detail.append("\n\nSedang di-pause: ${pausedRules.joinToString(", ")}")
                }
                if (conditionFailedRules.isNotEmpty()) {
                    detail.append("\n\nGagal condition:")
                    conditionFailedRules.forEach { (trigger, reason) -> detail.append("\n- $trigger: $reason") }
                }
                addInfoBubble(detail.toString())
                return@launch
            }

            val variants = match.replyVariants.filter { it.isNotBlank() }.ifEmpty { listOf(match.replyText) }
            val toSend = when (match.sendMode) {
                ReplySendMode.FIRST -> listOf(variants.first())
                ReplySendMode.RANDOM -> listOf(variants.random())
                ReplySendMode.ALL -> variants
            }

            if (match.maxDelaySeconds > 0) {
                addInfoBubble("Rule \"${match.triggerText}\" cocok. Delay ${match.minDelaySeconds}-${match.maxDelaySeconds} detik sebelum kirim.")
            } else {
                addInfoBubble("Rule \"${match.triggerText}\" cocok (${match.matchType}).")
            }
            toSend.forEach { addReplyBubble(applyTextTransforms(it, senderName, messageText)) }
            repository.armNextRuleChain(match, stateKey)
            // Safe to actually arm here (unlike loop-guard above) since it only writes to the
            // TEST::-namespaced pause table, not real contact data — without this, a rule
            // configured with a per-contact Pause could never be demonstrated/verified in the
            // simulator, since isRulePausedForContact would always read back false.
            repository.startPause(match, stateKey)
            if (settings.preventRepeatingRulesEnabled) {
                repository.recordRuleFiredForRepeatGuard(match.id, stateKey)
            }
        }
    }

    private fun applyTextTransforms(text: String, senderName: String, messageText: String): String {
        val withReplacements = settings.applyCustomReplacements(text, senderName, messageText)
        val parts = mutableListOf<String>()
        settings.replyHeader.trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        parts.add(withReplacements)
        settings.replyFooter.trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        return parts.joinToString("\n")
    }

    private fun addIncomingBubble(text: String, senderName: String) {
        addBubble("$senderName: $text", R.drawable.bubble_incoming, Gravity.START)
    }

    private fun addReplyBubble(text: String) {
        addBubble(text, R.drawable.bubble_reply, Gravity.END)
    }

    private fun addInfoBubble(text: String) {
        addBubble(text, R.drawable.bubble_info, Gravity.CENTER_HORIZONTAL)
    }

    private fun addBubble(text: String, backgroundRes: Int, gravity: Int) {
        val row = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
            this.gravity = gravity
        }
        val bubble = TextView(this).apply {
            this.text = text
            setTextColor(getColor(R.color.text_primary))
            setBackgroundResource(backgroundRes)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        row.addView(bubble)
        binding.chatContainer.addView(row)
        binding.scrollChat.post { binding.scrollChat.fullScroll(android.view.View.FOCUS_DOWN) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
