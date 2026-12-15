package com.autoresponder.fb.data

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

data class MergeRestoreResult(val added: Int, val overwritten: Int)

class EmptyImportException : Exception("Import/restore file berisi 0 rule")

class RuleRepository(context: Context) {

    private val db = AppDatabase.getInstance(context)
    private val dao = db.ruleDao()
    private val knownSenderDao = db.knownSenderDao()
    private val pauseDao = db.ruleContactPauseDao()
    private val conversationStateDao = db.conversationStateDao()
    private val contactLastRuleDao = db.contactLastRuleDao()

    /** Shared by the live listener service and the Test Rule simulator so both agree on whether
     * "Prevent Repeating Rules" would block [rule] from firing again for [stateKey] — a rule that
     * looks like a match in Test Rule but would actually be suppressed in production (or vice
     * versa) was a real source of confusing false confidence. */
    suspend fun isBlockedByRepeatGuard(rule: Rule, stateKey: String, enabled: Boolean, durationSeconds: Int): Boolean {
        if (!enabled) return false
        val last = contactLastRuleDao.get(stateKey) ?: return false
        if (last.ruleId != rule.id) return false
        if (durationSeconds <= 0) return true // no time limit: blocked until a different rule fires
        val elapsedSeconds = (System.currentTimeMillis() - last.firedAt) / 1000
        return elapsedSeconds < durationSeconds
    }

    suspend fun recordRuleFiredForRepeatGuard(ruleId: Long, stateKey: String) {
        contactLastRuleDao.upsert(ContactLastRule(stateKey, ruleId, System.currentTimeMillis()))
    }

    fun observeAll(): Flow<List<Rule>> = dao.observeAll()

    suspend fun getAllOnce(): List<Rule> = dao.getAllOnce()

    suspend fun getEnabledRules(): List<Rule> = dao.getEnabledRules()

    suspend fun getById(id: Long): Rule? = dao.getById(id)

    suspend fun save(rule: Rule): Long = dao.upsert(rule)

    suspend fun update(rule: Rule) = dao.update(rule)

    // Deleting a rule leaves behind any per-contact pause/conversation-chain/last-fired state
    // that referenced its id — clean those up too, otherwise (with autoGenerate ids, which SQLite
    // recycles once a table is emptied) a LATER unrelated rule can silently inherit a stale pause
    // or chain-in-progress that was never meant for it.
    // Wrapped in a DB transaction so a process death/crash between the rule delete and its
    // cleanup queries can't leave the cleanup half-done — without this, a crash right after
    // dao.delete(rule) would commit the delete but skip the orphan cleanup, reopening the exact
    // stale-state-inherited-by-a-recycled-id bug this cleanup exists to prevent.
    suspend fun delete(rule: Rule) {
        db.withTransaction {
            dao.delete(rule)
            dao.clearChainReferencesTo(rule.id)
            pauseDao.clearForRule(rule.id)
            conversationStateDao.clearForRule(rule.id)
            contactLastRuleDao.clearForRule(rule.id)
        }
    }

    suspend fun deleteAll() {
        db.withTransaction {
            dao.deleteAll()
            pauseDao.deleteAll()
            conversationStateDao.deleteAll()
            contactLastRuleDao.deleteAll()
            // Without this, every contact who ever messaged before stays permanently recorded as
            // "already seen" — any WELCOME rule created after wiping/replacing the rule set would
            // silently never fire for them again, with no way for the user to tell why.
            knownSenderDao.deleteAll()
        }
    }

    /** Atomically replaces the ENTIRE rule set: deletes everything, inserts [exports] (each
     * converted via [toRule]), then resolves conversation-chain links — all in one DB
     * transaction. Used by GitHub/local "Ganti Semua" restore so a crash, process death, or the
     * user leaving the screen mid-restore can't leave old data wiped but new data only partially
     * inserted (previously: deleteAll() and the insert loop ran as separate, non-atomic steps —
     * a failure partway through the loop silently left the user with an incomplete rule set and
     * a generic "restore gagal" toast, with no way to tell how much data was actually lost). */
    suspend fun replaceAllFromExport(exports: List<RuleExport>, toRule: (RuleExport) -> Rule): List<Rule> {
        // A truncated/corrupted/wrong backup file decoding to an empty list would otherwise
        // silently wipe every existing rule via the deleteAll() below with nothing to show for
        // it — refuse before touching anything rather than "successfully" leaving zero rules.
        if (exports.isEmpty()) throw EmptyImportException()
        return db.withTransaction {
            dao.deleteAll()
            pauseDao.deleteAll()
            conversationStateDao.deleteAll()
            contactLastRuleDao.deleteAll()
            knownSenderDao.deleteAll()
            val inserted = exports.map { exp ->
                val rule = toRule(exp)
                rule.copy(id = dao.upsert(rule))
            }
            resolveChainLinks(exports, inserted)
            inserted
        }
    }

    /** Atomically appends [exports] as new rules (no dedupe/merge — used by the plain local
     * JSON import, which has always been additive-only) and resolves chain links, in one
     * transaction so a failure partway through can't leave a partially-imported, partially
     * chain-linked set of rules. */
    suspend fun insertAllFromExport(exports: List<RuleExport>, toRule: (RuleExport) -> Rule): List<Rule> =
        db.withTransaction {
            val inserted = exports.map { exp ->
                val rule = toRule(exp)
                rule.copy(id = dao.upsert(rule))
            }
            resolveChainLinks(exports, inserted)
            inserted
        }

    /** Atomically merges [exports] into the existing rule set: an export whose trigger patterns
     * (per [normalizeKey]) match an existing rule updates it in place, otherwise it's inserted as
     * new — all within one DB transaction, tracking matches against a map that's updated as it
     * goes rather than a stale snapshot taken once up front. Without that, two exports in the
     * SAME import batch that both normalize to the same key (e.g. duplicate/near-duplicate
     * triggers, which nothing prevents a user from creating) would both match the SAME original
     * existing rule and silently overwrite each other, with the second one's content winning
     * but the reported count claiming two separate rules were updated. */
    suspend fun mergeFromExport(
        exports: List<RuleExport>,
        toRule: (RuleExport) -> Rule,
        normalizeKey: (List<String>) -> List<String>
    ): MergeRestoreResult = db.withTransaction {
        val existingByKey = dao.getAllOnce().associateByTo(HashMap()) { normalizeKey(it.triggerVariants) }
        var added = 0
        var overwritten = 0
        val inserted = exports.map { exp ->
            val patterns = exp.triggerVariants.ifEmpty { listOf(exp.triggerText) }
            val key = normalizeKey(patterns)
            val match = existingByKey[key]
            val rule = if (match != null) {
                val updated = toRule(exp).copy(id = match.id)
                dao.update(updated)
                overwritten++
                updated
            } else {
                val newRule = toRule(exp)
                val id = dao.upsert(newRule)
                added++
                newRule.copy(id = id)
            }
            existingByKey[key] = rule
            rule
        }
        resolveChainLinks(exports, inserted)
        MergeRestoreResult(added, overwritten)
    }

    suspend fun recordTrigger(ruleId: Long) = dao.recordTrigger(ruleId, System.currentTimeMillis())

    suspend fun isFirstMessageFromSender(senderKey: String): Boolean =
        knownSenderDao.recordAndCheckFirstSeen(senderKey)

    /** Read-only version for simulation/testing: does not mark the sender as seen. */
    suspend fun wasFirstMessageFromSender(senderKey: String): Boolean =
        knownSenderDao.get(senderKey) == null

    /** True if [rule] is currently paused for [contactKey] (should not fire yet). */
    suspend fun isRulePausedForContact(rule: Rule, contactKey: String): Boolean {
        val pause = pauseDao.get(rule.id, contactKey) ?: return false
        val timeExpired = pause.pausedUntilTimestamp?.let { it <= System.currentTimeMillis() } ?: true
        val messagesExpired = pause.remainingMessages?.let { it <= 0 } ?: true
        val stillPaused = !timeExpired || !messagesExpired
        if (!stillPaused) pauseDao.delete(pause)
        return stillPaused
    }

    /** Called after [rule] fires for [contactKey]; sets up its configured pause window. */
    suspend fun startPause(rule: Rule, contactKey: String) {
        if (rule.pauseValue <= 0) return
        val pause = when (rule.pauseUnit) {
            PauseUnit.MESSAGES -> RuleContactPause(
                ruleId = rule.id,
                contactKey = contactKey,
                remainingMessages = rule.pauseValue
            )
            else -> {
                val millis = rule.pauseValue.toLong() * unitMillis(rule.pauseUnit)
                RuleContactPause(
                    ruleId = rule.id,
                    contactKey = contactKey,
                    pausedUntilTimestamp = System.currentTimeMillis() + millis
                )
            }
        }
        pauseDao.upsert(pause)
    }

    /** Called for [contactKey] once a message reaches real rule evaluation (i.e. it wasn't
     * intercepted by the global-ignore list, blacklist, an automation ignore/unignore command,
     * missing reply action, or loop guard), regardless of whether any rule actually matches, to
     * tick down message-based pauses. Called AFTER the pause check for that same message has
     * already read the pre-decrement count — otherwise a pause configured for e.g. 1 message
     * would be consumed by the very message it was supposed to still block. Wrapped in a
     * transaction so two messages processed concurrently for the same contact (see the
     * notification service's per-contact in-flight guard — this can still race across DIFFERENT
     * contacts, or before that guard existed) can't both read the same pre-decrement count and
     * silently lose one decrement. */
    suspend fun decrementMessagePausesForContact(contactKey: String) = db.withTransaction {
        val active = pauseDao.getMessageBasedForContact(contactKey)
        for (pause in active) {
            val remaining = (pause.remainingMessages ?: 0) - 1
            if (remaining <= 0) {
                pauseDao.delete(pause)
            } else {
                pauseDao.upsert(pause.copy(remainingMessages = remaining))
            }
        }
    }

    /**
     * If [contactKey] has an active (non-expired) conversation chain pointing at an
     * enabled rule, returns that rule and clears the chain (it's a one-shot hop).
     * Otherwise returns null and leaves any expired state to be cleaned up lazily.
     */
    suspend fun consumeActiveChainRule(contactKey: String): Rule? {
        val state = conversationStateDao.get(contactKey) ?: return null
        conversationStateDao.clear(contactKey)
        if (state.expiresAt <= System.currentTimeMillis()) return null
        val rule = dao.getById(state.pendingRuleId) ?: return null
        return rule.takeIf { it.enabled }
    }

    /** Called after [rule] fires; if it chains to another rule, arms that chain for [contactKey]. */
    suspend fun armNextRuleChain(rule: Rule, contactKey: String) {
        val nextId = rule.nextRuleId ?: return
        val expiresAt = System.currentTimeMillis() + rule.nextRuleTimeoutMinutes.toLong() * 60_000L
        conversationStateDao.upsert(ConversationState(contactKey, nextId, expiresAt))
    }

    private fun unitMillis(unit: PauseUnit): Long = when (unit) {
        PauseUnit.SECONDS -> 1_000L
        PauseUnit.MINUTES -> 60_000L
        PauseUnit.HOURS -> 3_600_000L
        PauseUnit.DAYS -> 86_400_000L
        PauseUnit.MESSAGES -> 0L
    }
}
