package com.autoresponder.fb.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.autoresponder.fb.BuildConfig
import com.autoresponder.fb.data.AiReplier
import com.autoresponder.fb.data.DataAnswerEngine
import com.autoresponder.fb.data.Platform
import com.autoresponder.fb.data.PlatformActivity
import com.autoresponder.fb.data.ReplySendMode
import com.autoresponder.fb.data.Rule
import com.autoresponder.fb.data.RuleRepository
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.data.StatsRepository
import com.autoresponder.fb.data.StockSource
import com.autoresponder.fb.data.StrictGate
import com.autoresponder.fb.data.aiConfig
import com.autoresponder.fb.match.DeviceConditionChecker
import com.autoresponder.fb.match.ReplyOrchestrator
import com.autoresponder.fb.match.RuleEvaluator
import com.autoresponder.fb.match.MatcherConfig
import com.autoresponder.fb.match.RuleConditionEvaluator
import com.autoresponder.fb.match.RuleMatcher
import com.autoresponder.fb.match.ruleAppliesToContact
import com.autoresponder.fb.match.ruleAppliesToScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val AI_MIN_GAP_MILLIS = 8_000L
private const val OWN_REPLY_TTL_MILLIS = 3 * 60_000L
private const val MAX_QUEUED_PER_CONTACT = 3
// Above this many remembered contacts, idle per-contact state is dropped to keep memory flat.
private const val MAX_TRACKED_CONTACTS = 300
private const val TAG = "MessengerListener"
private const val PRIORITY_CHANNEL_ID = "autoresponder_priority"

class MessengerNotificationListenerService : NotificationListenerService() {

    private lateinit var repository: RuleRepository
    private lateinit var settings: SettingsPrefs
    private lateinit var conditionChecker: DeviceConditionChecker
    private lateinit var statsRepository: StatsRepository
    // SupervisorJob: one failed child (even an Error that slips past a catch) can no longer cancel
    // the shared scope and silently stop every later auto-reply until the OS recreates the service.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // Avoid re-processing the exact same (notification key, message text) pair repeatedly —
    // NOT just the notification key, since apps like WhatsApp reuse one stable key per
    // conversation and simply update its text for every new incoming message. Deduping on
    // key alone would silently swallow every message after the first in that thread.
    // LinkedHashSet (not HashSet) so insertion order is preserved for the size cap below —
    // without a cap this grows forever for a message whose app never posts a matching
    // onNotificationRemoved (memory leak on a service that's meant to live indefinitely).
    private val handledMessageKeys = LinkedHashSet<String>()
    private val maxHandledKeys = 500

    // Serializes reply processing per contact so two notifications arriving close together for
    // the SAME contact can't both read pause/repeat-guard/loop-guard state before either has
    // committed its result (a real TOCTOU: those checks run before the reply delay, but the
    // pause/repeat-guard/loop-guard state they gate on is only written AFTER the delay+send).
    // A second notification for a contact already being processed is skipped outright rather
    // than raced — see [handleNotificationPosted].
    private val contactLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
    private val contactQueued = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()

    override fun onCreate() {
        super.onCreate()
        repository = RuleRepository(applicationContext)
        settings = SettingsPrefs(applicationContext)
        conditionChecker = DeviceConditionChecker(applicationContext)
        statsRepository = StatsRepository(applicationContext)
        createPriorityChannel()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Stops any in-flight delayed replies from a dying instance from still firing (and
        // writing pause/stats state) after the system has already moved on to a new instance.
        scope.cancel()
    }

    // The system calls this when notification access is revoked while the app is running — e.g.
    // an OEM task-killer (Transsion's HiOS on itel/Infinix/Tecno is especially aggressive about
    // this) pulling the permission mid-session, not just after a reboot. BootReceiver only checks
    // at boot, so without this the user would have no idea auto-reply silently died until a
    // message went unanswered. Fires immediately instead of waiting for the next reboot check.
    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "Notification listener access revoked (OEM task-killer or user action)")
        // The system also unbinds listeners under memory pressure or a system-server restart while
        // access is still granted. Ask to be bound again then, instead of staying dead until reboot;
        // warn only when access really is gone.
        if (isNotificationAccessGranted(applicationContext)) {
            runCatching { requestRebind(android.content.ComponentName(applicationContext, javaClass)) }
        } else {
            showAccessRevokedNotification(applicationContext)
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        try {
            handleNotificationPosted(sbn)
        } catch (e: Exception) {
            // A parsing/matching failure for one platform (e.g. WhatsApp) must never take
            // down the listener for the others (e.g. Messenger) sharing this same service.
            Log.e(TAG, "Failed to process notification from ${sbn.packageName}", e)
        }
    }

    private fun handleNotificationPosted(sbn: StatusBarNotification) {
        val platform = settings.resolvePlatform(sbn.packageName) ?: return
        if (!settings.masterEnabled) return
        if (settings.isSnoozed()) return

        // Group summaries ("5 pesan dari 2 chat") and ongoing notifications are never a customer
        // message and carry no reply button; they only filled Aktivitas with "tidak ada tombol balas".
        if (sbn.isOngoing || (sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = sbn.notification.extras
        val messageText = extractMessageText(extras) ?: return
        // postTime changes on every genuine post/update, even when the message text happens to
        // repeat (e.g. testing with the same trigger word twice in a row) — text alone isn't
        // enough to tell "the same message re-delivered" apart from "a new, identical message".
        // Prefer the message's own timestamp (MessagingStyle "time"): it stays the same when the app
        // re-posts the conversation after our inline reply, so the same customer message is not
        // answered twice. postTime is the fallback for apps that don't use MessagingStyle.
        val messageTime = lastMessagingStyleTime(extras) ?: sbn.postTime
        if (!addHandledKey("${sbn.key}::$messageText::$messageTime")) return
        val senderName = extractSenderName(extras, platform) ?: "unknown"
        // Our own reply shown back in the re-posted notification must never be treated as a new
        // incoming message (it could match a wildcard/AI rule and start a self-reply loop).
        if (isEchoOfOwnReply(contactStateKey(platform, senderName), messageText)) return
        // Best-effort only: Messenger doesn't reliably expose a Marketplace flag
        // via the notification, so we approximate "not a 1:1 chat" using the
        // standard group-conversation extra. This may misclassify some chats.
        // Facebook flags Marketplace threads ("Buyer to Seller · Product") as group chats, but they are 1:1
        // buyer chats and must be answered, so those titles are never treated as a group.
        val isGroupConversation = extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false) &&
            !(platform == Platform.FACEBOOK && PlatformActivity.isMarketplaceTitle(extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()))
        // Debug-only: this logs the FULL private message text and sender identity in plaintext.
        // isMinifyEnabled=false means Log.d calls are never stripped from a release build the way
        // R8/ProGuard would, so without this guard every user's chat content would be readable
        // via `adb logcat` (or by another app holding log-read access) on every commercial install.
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "Notif diterima: platform=$platform sender=\"$senderName\" group=$isGroupConversation text=\"$messageText\"")
        }

        val replyAction = findReplyAction(sbn.notification)
        val stateKey = contactStateKey(platform, senderName)

        // Reserve this contact before launching — if another notification for the same contact
        // is already mid-pipeline (still inside its configured delay, pause/repeat-guard state
        // not committed yet), skip this one instead of letting both race past the same checks.
        // Messages for one contact are queued and answered one after another (the lock below), so a
        // quick "halo" + "ada?" + "harga?" burst is not dropped. Only a burst longer than
        // MAX_QUEUED_PER_CONTACT is cut, and that is logged.
        pruneIdleContactState()
        val queued = contactQueued.getOrPut(stateKey) { java.util.concurrent.atomic.AtomicInteger(0) }
        if (queued.incrementAndGet() > MAX_QUEUED_PER_CONTACT) {
            queued.decrementAndGet()
            if (BuildConfig.DEBUG) Log.i(TAG, "Skipping notification for $senderName — queue for this contact is full")
            // Logged like every other skip reason so it shows up in Aktivitas Terakhir instead
            // of looking like the message was simply never received.
            scope.launch {
                try {
                    statsRepository.logEvent(
                        senderName, isGroupConversation, null, platform,
                        "Pesan lain dari kontak ini masih diproses, pesan ini dilewati"
                    )
                } catch (e: Exception) {
                    // Must not propagate: scope's Job is a plain (non-supervisor) Job shared by
                    // every notification this service ever processes — an uncaught exception
                    // here would cancel it and silently stop ALL future auto-replies, not just
                    // this log entry, until the OS recreates the service.
                    Log.e(TAG, "Failed to log skipped-notification event", e)
                }
            }
            return
        }

        val lock = contactLocks.getOrPut(stateKey) { kotlinx.coroutines.sync.Mutex() }
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        scope.launch {
            try {
                lock.withLock {
                    processMatchedNotification(sbn, platform, messageText, senderName, isGroupConversation, replyAction, stateKey, title)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to handle matched notification from ${sbn.packageName}", e)
            } finally {
                queued.decrementAndGet()
            }
        }
    }

    private val lastAiReplyAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /**
     * The per-contact maps used to grow by one entry for every contact ever seen while the
     * service ran (weeks, on a busy shop account). Drop entries for contacts with nothing in
     * flight. Runs on the same thread that adds entries (onNotificationPosted), and an entry is
     * only removed when its queue count is 0 and its lock is free, so no running work is
     * affected.
     */
    private fun pruneIdleContactState() {
        if (contactQueued.size < MAX_TRACKED_CONTACTS && lastAiReplyAt.size < MAX_TRACKED_CONTACTS) return
        val now = System.currentTimeMillis()
        val idle = contactQueued.filter { (key, count) ->
            count.get() == 0 && contactLocks[key]?.isLocked != true
        }.keys
        idle.forEach { key ->
            contactQueued.remove(key)
            contactLocks.remove(key)
        }
        lastAiReplyAt.entries.removeIf { now - it.value > AI_MIN_GAP_MILLIS * 4 }
    }

    // Last few texts this app itself sent per contact (with time), to recognise our own reply when
    // the chat app re-posts the conversation. Bounded: at most 3 per contact, 3-minute lifetime.
    private val ownReplies = java.util.concurrent.ConcurrentHashMap<String, ArrayDeque<Pair<Long, String>>>()

    private fun rememberOwnReply(stateKey: String, text: String) {
        val now = System.currentTimeMillis()
        val dq = ownReplies.getOrPut(stateKey) { ArrayDeque() }
        synchronized(dq) {
            dq.addLast(now to text.trim())
            while (dq.size > 3) dq.removeFirst()
        }
        // Drop stale contacts so this map can't grow with every contact ever answered.
        if (ownReplies.size > 200) {
            ownReplies.entries.removeIf { e -> synchronized(e.value) { e.value.all { now - it.first > OWN_REPLY_TTL_MILLIS } } }
        }
    }

    private fun isEchoOfOwnReply(stateKey: String, messageText: String): Boolean {
        val dq = ownReplies[stateKey] ?: return false
        val now = System.currentTimeMillis()
        val text = messageText.trim()
        if (text.isEmpty()) return false
        return synchronized(dq) {
            dq.any { (at, sent) -> now - at <= OWN_REPLY_TTL_MILLIS && sent.isNotEmpty() && (text == sent || text.endsWith(sent)) }
        }
    }

    /** Timestamp of the newest MessagingStyle message, or null when the app doesn't provide one. */
    private fun lastMessagingStyleTime(extras: Bundle): Long? =
        (extras.getParcelableArray("android.messages") ?: emptyArray())
            .filterIsInstance<Bundle>().lastOrNull()?.getLong("time", 0L)?.takeIf { it > 0L }

    private fun addHandledKey(key: String): Boolean {
        if (!handledMessageKeys.add(key)) return false
        if (handledMessageKeys.size > maxHandledKeys) {
            val iterator = handledMessageKeys.iterator()
            repeat(handledMessageKeys.size - maxHandledKeys) {
                if (iterator.hasNext()) {
                    iterator.next()
                    iterator.remove()
                }
            }
        }
        return true
    }

    private suspend fun processMatchedNotification(
        sbn: StatusBarNotification,
        platform: Platform,
        messageText: String,
        senderName: String,
        isGroupConversation: Boolean,
        replyAction: Notification.Action?,
        stateKey: String,
        conversationTitle: String? = null
    ) {
        // Automation commands: silently manage the global ignore list, no rule evaluation.
        val ignoreCmd = settings.automationIgnoreCommand.trim()
        val unignoreCmd = settings.automationUnignoreCommand.trim()
        if (ignoreCmd.isNotEmpty() && messageText.equals(ignoreCmd, ignoreCase = true)) {
            settings.addGlobalIgnoredContact(senderName)
            if (BuildConfig.DEBUG) Log.i(TAG, "Contact $senderName added to global ignore list via automation command")
            return
        }
        if (unignoreCmd.isNotEmpty() && messageText.equals(unignoreCmd, ignoreCase = true)) {
            settings.removeGlobalIgnoredContact(senderName)
            if (BuildConfig.DEBUG) Log.i(TAG, "Contact $senderName removed from global ignore list via automation command")
            return
        }

        // Nothing is switched on for this platform (no enabled rule, no AI/data/template): not a missed
        // message, so it is neither processed nor logged. Aktivitas Terakhir explains this per platform.
        if (!PlatformActivity.isActive(platform, repository.getEnabledRules(), settings.aiConfig)) return

        if (settings.isGloballyIgnored(senderName)) {
            statsRepository.logEvent(senderName, isGroupConversation, null, platform, "Kontak di-ignore (global ignore list)")
            return
        }

        if (settings.isBlacklisted(messageText)) {
            Log.i(TAG, "Message matched blacklist pattern, skipping")
            statsRepository.logEvent(senderName, isGroupConversation, null, platform, "Pesan cocok pola blacklist")
            return
        }

        if (replyAction == null) {
            Log.w(TAG, "No reply action found for notification ${sbn.key}")
            statsRepository.logEvent(senderName, isGroupConversation, null, platform, "Notifikasi tidak ada tombol balas (RemoteInput)")
            return
        }

        // Safety net: if the contact on the other end is ALSO running an auto-responder, each
        // side's reply triggers the other's, forever. Cap total replies to this contact+platform
        // within a rolling window regardless of which rule fires — unlike "Prevent Repeating
        // Rules" (Settings), which only blocks the SAME rule from repeating, not two different
        // rules ping-ponging.
        if (settings.loopGuardEnabled) {
            val windowMillis = settings.loopGuardWindowMinutes.toLong() * 60_000L
            val recentReplies = statsRepository.countRecentReplies(senderName, platform, System.currentTimeMillis() - windowMillis)
            if (recentReplies >= settings.loopGuardMaxReplies) {
                Log.w(
                    TAG,
                    "Loop guard: blocking further auto-reply to $senderName on $platform " +
                        "($recentReplies replies in last ${settings.loopGuardWindowMinutes} min)"
                )
                statsRepository.logEvent(
                    senderName, isGroupConversation, null, platform,
                    "Diblokir proteksi loop (sudah $recentReplies balasan dalam ${settings.loopGuardWindowMinutes} menit)"
                )
                return
            }
        }

        // "Mode ketat" (Pengaturan Umum): on a strict platform nothing answers without a product keyword.
        val strictPlatforms = StrictGate.parsePlatforms(settings.strictPlatformsCsv)
        if (StrictGate.isStrict(strictPlatforms, platform)) {
            val hasStockCode = withContext(Dispatchers.IO) {
                StockSource.matchItems(settings.aiConfig, conversationTitle, messageText)?.items?.isNotEmpty() == true
            }
            if (!StrictGate.allows(
                    strictPlatforms, platform, hasStockCode,
                    StrictGate.parseKeywords(settings.strictKeywords), conversationTitle, messageText
                )
            ) {
                statsRepository.logEvent(
                    senderName, isGroupConversation, null, platform,
                    StrictGate.REASON + " (teks diterima: \"${messageText.take(60)}\")" + titleNote(conversationTitle)
                )
                return
            }
        }

        val isFirstMessage = repository.isFirstMessageFromSender(stateKey)

        // Conversation flow: if a previous rule chained to a specific next rule for
        // this contact, that rule takes priority over normal matching (one-shot hop).
        val chainedRule = repository.consumeActiveChainRule(stateKey)

        // The shared decision pipeline: RuleEvaluator picks the matching rule (read-only), and
        // ReplyOrchestrator decides rule-vs-AI according to the user's chosen order. The AI chat
        // simulator on the AI page runs exactly these two pieces, so tests there mirror real behaviour.
        val isMarketplace = platform == Platform.FACEBOOK && PlatformActivity.isMarketplaceTitle(conversationTitle)
        val eval = RuleEvaluator(repository, settings, conditionChecker).evaluate(
            platform, senderName, isGroupConversation, messageText, isFirstMessage, stateKey, chainedRule,
            isMarketplace
        )

        // Ticks down message-based pauses for THIS message only after the pause check above has
        // already read the pre-decrement count — decrementing first (as a prior version of this
        // code did) meant a pause configured for e.g. 1 message consumed its own budget on the
        // very message it was supposed to still be blocking, so isRulePausedForContact() would
        // find nothing left and let that same message straight through. A pause for N messages
        // must still block N of them, not N-1.
        repository.decrementMessagePausesForContact(stateKey)

        val aiConfig = settings.aiConfig
        val plan = ReplyOrchestrator.plan(
            eval, aiConfig.aiFirst, chainedRule != null,
            data = if (aiConfig.data.enabled) {
                { computeDataOutcome(platform, messageText, senderName, isGroupConversation, conversationTitle) }
            } else null,
            dataFirst = aiConfig.data.dataFirst
        ) {
            computeAiOutcome(platform, messageText, senderName, isGroupConversation, conversationTitle)
        }
        val chosen = when (plan) {
            is ReplyOrchestrator.Plan.UseAi -> {
                deliverAiOutcome(plan.outcome, replyAction, platform, messageText, senderName, isGroupConversation)
                return
            }
            is ReplyOrchestrator.Plan.NoReply -> {
                // Raw received text included so a "no match" can be told apart from a notification
                // whose EXTRA_TEXT was not the actual message (e.g. an update/echo post).
                // The exact reason, not a guess: which switch / platform / guard kept AI and template out.
                val why = AiReplier.whyNoReply(settings.aiConfig, platform, isGroupConversation)
                    ?: if (messageText.trim().length < 2) "pesan terlalu pendek / hanya gema notifikasi" else null
                statsRepository.logEvent(
                    senderName, isGroupConversation, null, platform,
                    plan.eval.noMatchReason + (why?.let { " · alasan: $it" } ?: "") +
                        " (teks diterima: \"${messageText.take(80)}\")" + titleNote(conversationTitle)
                )
                return
            }
            is ReplyOrchestrator.Plan.UseRule -> plan.eval
        }
        val match = chosen.rule ?: return
        val matchedTriggerText: String? = chosen.matchedTrigger

        val configuredDelaySeconds = if (match.maxDelaySeconds > 0) {
            randomDelaySeconds(match.minDelaySeconds, match.maxDelaySeconds)
        } else 0L
        val typingDelaySeconds = if (settings.typingSimulationEnabled) {
            simulateTypingDelaySeconds(match.replyText.length)
        } else 0L
        val totalDelaySeconds = configuredDelaySeconds + typingDelaySeconds
        if (totalDelaySeconds > 0) {
            delay(totalDelaySeconds * 1000L)
        }

        if (settings.screenOnWhenReplying) wakeScreenBriefly()

        if (!sendReplies(replyAction, match, senderName, messageText, platform)) {
            statsRepository.logEvent(
                senderName, isGroupConversation, null, platform,
                "GAGAL kirim balasan (notifikasi kedaluwarsa/dibatalkan), rule \"${match.triggerText.take(40)}\""
            )
            return
        }
        repository.recordTrigger(match.id)
        repository.startPause(match, stateKey)
        repository.armNextRuleChain(match, stateKey)
        settings.lastAnyRuleTriggerAt = System.currentTimeMillis()
        statsRepository.logEvent(
            senderName, isGroupConversation, match, platform,
            matchedTriggerText = matchedTriggerText ?: match.triggerText
        )
        if (settings.preventRepeatingRulesEnabled) {
            repository.recordRuleFiredForRepeatGuard(match.id, stateKey)
        }

        if (match.priorityNotification) {
            showPriorityNotification(senderName, match)
        }
    }

    /** The notification's own title (Marketplace: carries the listing and its product code), so a log line shows what was read. */
    private fun titleNote(title: String?): String =
        title?.trim()?.takeIf { it.isNotEmpty() }?.let { " · judul notifikasi: \"${it.take(120)}\"" } ?: ""

    /** The "answer from data, no AI" engine, behind the same echo/duplicate guards the AI path uses. */
    private suspend fun computeDataOutcome(
        platform: Platform,
        messageText: String,
        senderName: String,
        isGroupConversation: Boolean,
        conversationTitle: String?
    ): AiReplier.Outcome.Reply? {
        if (isEchoOrDuplicate(platform, messageText, senderName, conversationTitle)) return null
        awaitReplyGap(platform, senderName)
        val answer = withContext(Dispatchers.IO) {
            DataAnswerEngine.answerFor(settings.aiConfig, platform, isGroupConversation, conversationTitle, messageText)
        } ?: return null
        return AiReplier.Outcome.Reply(answer.text, ReplyOrchestrator.DATA_LABEL, false, answer.trace)
    }

    /** True for blank/1-char texts, notification re-posts (text == sender or listing name) and replies < 8 s apart. */
    private fun isEchoOrDuplicate(platform: Platform, messageText: String, senderName: String, conversationTitle: String?): Boolean {
        val trimmed = messageText.trim()
        val title = conversationTitle.orEmpty()
        if (trimmed.length < 2 ||
            trimmed.equals(senderName, ignoreCase = true) ||
            (title.isNotEmpty() && title.contains(trimmed, ignoreCase = true) && trimmed.length < 40)
        ) return true
        return false
    }

    /** Spaces automatic replies to one contact at least 8 s apart by waiting, not by dropping the message. */
    private suspend fun awaitReplyGap(platform: Platform, senderName: String) {
        val last = lastAiReplyAt[contactStateKey(platform, senderName)] ?: return
        val wait = AI_MIN_GAP_MILLIS - (System.currentTimeMillis() - last)
        if (wait > 0) delay(wait)
    }

    /** Runs the guards + the AI request. Null = the AI should stay out of this message. */
    private suspend fun computeAiOutcome(
        platform: Platform,
        messageText: String,
        senderName: String,
        isGroupConversation: Boolean,
        conversationTitle: String?
    ): AiReplier.Outcome? {
        if (isEchoOrDuplicate(platform, messageText, senderName, conversationTitle)) return null
        awaitReplyGap(platform, senderName)
        val outcome = AiReplier(settings).fallbackAnswer(platform, isGroupConversation, conversationTitle, messageText)
        return if (outcome is AiReplier.Outcome.NotApplicable) null else outcome
    }

    /** Sends / logs the AI outcome. @return true when the message is now handled (caller must stop). */
    private suspend fun deliverAiOutcome(
        outcome: AiReplier.Outcome,
        replyAction: Notification.Action,
        platform: Platform,
        messageText: String,
        senderName: String,
        isGroupConversation: Boolean
    ): Boolean {
        val aiKey = contactStateKey(platform, senderName)
        when (outcome) {
            is AiReplier.Outcome.NotApplicable -> return false
            is AiReplier.Outcome.Gated -> {
                // Logged so a message the gate held back still shows in Aktivitas Terakhir with its
                // reason, instead of vanishing without a trace.
                statsRepository.logEvent(senderName, isGroupConversation, null, platform, outcome.reason)
                return false
            }
            is AiReplier.Outcome.Skipped -> {
                statsRepository.logEvent(senderName, isGroupConversation, null, platform, outcome.reason)
                return true
            }
            is AiReplier.Outcome.Failed -> {
                statsRepository.logEvent(
                    senderName, isGroupConversation, null, platform,
                    "AI gagal: ${outcome.reason} (teks diterima: \"${messageText.take(60)}\")"
                )
                return true
            }
            is AiReplier.Outcome.Reply -> {
                val delaySeconds = if (settings.defaultDelayMax > 0) {
                    randomDelaySeconds(settings.defaultDelayMin, settings.defaultDelayMax)
                } else 0L
                val total = delaySeconds + if (settings.typingSimulationEnabled) simulateTypingDelaySeconds(outcome.text.length) else 0L
                if (total > 0) delay(total * 1000L)
                if (settings.screenOnWhenReplying) wakeScreenBriefly()
                val sent = sendReply(replyAction, applyTextTransforms(outcome.text, senderName, messageText))
                if (!sent) {
                    statsRepository.logEvent(
                        senderName, isGroupConversation, null, platform,
                        "GAGAL kirim balasan AI (notifikasi kedaluwarsa/dibatalkan)"
                    )
                    return true
                }
                lastAiReplyAt[aiKey] = System.currentTimeMillis()
                rememberOwnReply(aiKey, applyTextTransforms(outcome.text, senderName, messageText))
                val tag = when {
                    outcome.keyLabel == ReplyOrchestrator.DATA_LABEL -> "DATA"
                    outcome.keyLabel == AiReplier.TEMPLATE_LABEL -> "TEMPLATE"
                    outcome.usedFallback -> "AI→admin"
                    else -> "AI"
                }
                statsRepository.logEvent(
                    senderName, isGroupConversation, null, platform,
                    matchedTriggerText = "[$tag/${outcome.keyLabel}] ${outcome.text.take(70)}",
                    aiReply = true
                )
                return true
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        handledMessageKeys.removeAll { it.startsWith("${sbn.key}::") }
    }

    /** Scopes pause/welcome/repeat-guard/chain state to a specific platform + contact name. */
    private fun contactStateKey(platform: Platform, senderName: String): String =
        "${platform.name}::$senderName"

    private fun randomDelaySeconds(min: Int, max: Int): Long {
        val lo = min.coerceAtLeast(0)
        val hi = max.coerceAtLeast(lo)
        return if (hi == lo) lo.toLong() else (lo..hi).random().toLong()
    }

    /** Rough "typing speed" estimate (~4 chars/sec) with jitter, capped so a very long reply
     * doesn't stack an absurd extra wait on top of its configured delay. Cosmetic only. */
    private fun simulateTypingDelaySeconds(replyLength: Int): Long {
        val charsPerSecond = 4.0
        val jitter = kotlin.random.Random.nextDouble(0.8, 1.2)
        val seconds = (replyLength / charsPerSecond * jitter).toLong()
        return seconds.coerceIn(1L, 12L)
    }

    private fun extractMessageText(extras: Bundle): String? {
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        if (text != null) return text
        // Some chat apps leave EXTRA_TEXT empty and carry the message only in the messaging-style list
        // or the expanded text; without this the message was never even seen.
        val last = (extras.getParcelableArray("android.messages") ?: emptyArray())
            .filterIsInstance<Bundle>().lastOrNull()?.getCharSequence("text")?.toString()?.trim()
        if (!last.isNullOrEmpty()) return last
        return extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.lines()
            ?.lastOrNull { it.isNotBlank() }?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extractSenderName(extras: Bundle, platform: Platform): String? {
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() } ?: return null
        // The " to "/" · "/": " parsing below exists ONLY to un-garble Facebook Marketplace's
        // two known notification-title formats — applying it unconditionally to every platform
        // meant an ordinary WhatsApp/Telegram/Instagram contact or group name that innocently
        // CONTAINS one of those substrings (e.g. a business name like "Made to Order - Toko ABC",
        // or "Toko Baju · Bandung") got silently truncated to a fragment of itself, corrupting
        // the contact identity used for pause/repeat-guard/chain state and specific-contact
        // filtering — two unrelated contacts could collapse onto the same mangled identity.
        return if (platform == Platform.FACEBOOK) cleanMarketplaceSenderName(title) else title
    }

    /**
     * A normal 1:1 chat notification's title is already just the sender's name. Facebook
     * Marketplace listing conversations instead embed the listing name alongside it, in two
     * different, inconsistent layouts observed on real devices via logcat:
     *   "Budi Santoso to Budi · Kursi Gaming Kuca Baru"           -> "Budi Santoso"
     *   "Andi · Kursi Gaming Titan Throne: Andi Wijaya"   -> "Andi Wijaya"
     * Left unparsed, the garbled full string was being used as the contact's identity for
     * pause/welcome/repeat-guard state and specific-contact rule filtering.
     */
    private fun cleanMarketplaceSenderName(title: String): String {
        val cleaned = extractCleanedSenderName(title)
        // Guards a degenerate case (e.g. a title ending in ": " with nothing after it) from
        // ever producing an empty contact identity — better to keep the noisy-but-non-empty
        // original than silently key pause/repeat-guard state off "".
        return cleaned.takeIf { it.isNotEmpty() } ?: title
    }

    private fun extractCleanedSenderName(title: String): String {
        val toIndex = title.indexOf(" to ")
        val dotIndex = title.indexOf(" · ")
        // The documented Marketplace pattern is "Name to Name · Listing" — BOTH markers present
        // together. Requiring only " to " (as a prior version of this check did, via
        // `dotIndex >= 0 else Int.MAX_VALUE`) fired for any ordinary Facebook Page/business title
        // that innocently contains that two-letter-word phrase with no dot marker at all — e.g.
        // "Ready to Ship - Toko Amanah" truncated down to "Ready", corrupting that contact's
        // identity for pause/repeat-guard/specific-contact state. Requiring both markers together
        // is a much stronger signal this is genuinely the Marketplace title format.
        if (dotIndex >= 0 && toIndex in 0 until dotIndex) {
            return title.substring(0, toIndex).trim()
        }
        val lastColonIndex = title.lastIndexOf(": ")
        if (dotIndex >= 0 && lastColonIndex > dotIndex) {
            return title.substring(lastColonIndex + 2).trim()
        }
        if (dotIndex >= 0) {
            return title.substring(0, dotIndex).trim()
        }
        return title
    }

    private fun findReplyAction(notification: Notification): Notification.Action? {
        val actions = notification.actions ?: return null
        // Notification.Action.getSemanticAction() only exists from API 28 (Pie) onward — calling
        // it unconditionally on this minSdk=26 app threw NoSuchMethodError on Android 8.0/8.1 for
        // every notification that reached this check (i.e. nearly every chat notification),
        // crashing the listener on every incoming message on those OS versions. The check was
        // also redundant even where it DID run: it's OR'd with `action.remoteInputs != null`,
        // which the outer `remoteInputs?.isNotEmpty() == true` already guarantees true — the
        // semantic-action comparison never actually changed the result, only added a crash risk.
        return actions.firstOrNull { action -> action.remoteInputs?.isNotEmpty() == true }
    }

    /** @return true only if every reply was actually handed to the app (not cancelled/expired). */
    private fun sendReplies(action: Notification.Action, rule: Rule, senderName: String, messageText: String, platform: Platform): Boolean {
        val variants = rule.replyVariants.filter { it.isNotBlank() }
            .ifEmpty { listOf(rule.replyText).filter { it.isNotBlank() } }
        // A rule saved with no reply text must not send an empty message; reported as a failed send.
        if (variants.isEmpty()) return false
        val toSend = when (rule.sendMode) {
            ReplySendMode.FIRST -> listOf(variants.first())
            ReplySendMode.RANDOM -> listOf(variants.random())
            ReplySendMode.ALL -> variants
        }
        var allSent = true
        val key = contactStateKey(platform, senderName)
        for (text in toSend) {
            val finalText = applyTextTransforms(text, senderName, messageText)
            if (!sendReply(action, finalText)) allSent = false else rememberOwnReply(key, finalText)
        }
        return allSent
    }

    private fun applyTextTransforms(text: String, senderName: String, messageText: String): String {
        val withReplacements = settings.applyCustomReplacements(text, senderName, messageText)
        val parts = mutableListOf<String>()
        settings.replyHeader.trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        parts.add(withReplacements)
        settings.replyFooter.trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        return parts.joinToString("\n")
    }

    private fun wakeScreenBriefly() {
        val pm = getSystemService(PowerManager::class.java) ?: return
        @Suppress("DEPRECATION")
        val wakeLock = pm.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP or PowerManager.ON_AFTER_RELEASE,
            "AutoResponderFB:ReplyWakeLock"
        )
        wakeLock.acquire(5000L)
    }

    private fun sendReply(action: Notification.Action, replyText: String): Boolean {
        val remoteInputs = action.remoteInputs ?: return false
        val intent = Intent()
        val bundle = Bundle()
        for (remoteInput in remoteInputs) {
            bundle.putCharSequence(remoteInput.resultKey, replyText)
        }
        RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)

        try {
            action.actionIntent.send(applicationContext, 0, intent)
            if (BuildConfig.DEBUG) Log.i(TAG, "Auto-reply sent: $replyText")
            TaskerEventBroadcaster.broadcastReply(applicationContext, replyText)
        } catch (e: PendingIntent.CanceledException) {
            Log.e(TAG, "Failed to send auto-reply", e)
            return false
        }
        return true
    }

    private fun createPriorityChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                PRIORITY_CHANNEL_ID,
                "Auto-reply terkirim",
                NotificationManager.IMPORTANCE_HIGH
            )
        )
    }

    private fun showPriorityNotification(senderName: String, rule: Rule) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val notification = Notification.Builder(this, PRIORITY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Auto-reply ke $senderName")
            .setContentText(rule.replyText)
            .build()
        nm.notify(rule.id.toInt(), notification)
    }
}
