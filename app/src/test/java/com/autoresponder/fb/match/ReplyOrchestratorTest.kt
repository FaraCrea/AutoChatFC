package com.autoresponder.fb.match

import com.autoresponder.fb.data.AiReplier
import com.autoresponder.fb.data.AiReplier.Outcome
import com.autoresponder.fb.data.MatchType
import com.autoresponder.fb.data.Rule
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rule-vs-AI ordering, including the "AI is rate-limited / slow" cases the user cares about. */
class ReplyOrchestratorTest {

    private val rule = Rule(id = 1, triggerVariants = listOf("harga"), matchType = MatchType.WILDCARD, replyVariants = listOf("Harga sesuai iklan"))
    private val matched = RuleEvaluation(rule, "harga", "", false)
    private val none = RuleEvaluation(null, null, "Tidak ada rule yang cocok dengan isi pesan", false)
    private val held = RuleEvaluation(null, null, "Rule yang cocok sedang dijeda", true)

    private val realAnswer = Outcome.Reply("Ready kak, masih ada 😊", "Akun 1", false)
    private val adminFallback = Outcome.Reply("Nanti dibantu cek admin via WA ya kak", "Akun 1", true)

    private class FakeAi(private val outcome: Outcome?, private val delayMillis: Long = 0) {
        var calls = 0
        suspend fun ask(): Outcome? {
            calls++
            if (delayMillis > 0) delay(delayMillis)
            return outcome
        }
    }

    private fun plan(eval: RuleEvaluation, aiFirst: Boolean, ai: FakeAi, chained: Boolean = false, timeout: Long = 2_000) =
        runBlocking { ReplyOrchestrator.plan(eval, aiFirst, chained, timeout) { ai.ask() } }

    // ---- Rule first (default) ----

    @Test
    fun ruleFirst_matchingRule_answers_andAiIsNeverAsked() {
        val ai = FakeAi(realAnswer)
        val p = plan(matched, aiFirst = false, ai = ai)
        assertTrue(p is ReplyOrchestrator.Plan.UseRule)
        assertEquals(0, ai.calls)
    }

    @Test
    fun ruleFirst_noRule_aiFillsTheGap_askedOnce() {
        val ai = FakeAi(realAnswer)
        val p = plan(none, aiFirst = false, ai = ai) as ReplyOrchestrator.Plan.UseAi
        assertEquals(realAnswer, p.outcome)
        assertFalse(p.overridesRule)
        assertEquals(1, ai.calls)
    }

    @Test
    fun ruleFirst_noRule_aiFailure_isSurfacedForLogging() {
        val ai = FakeAi(Outcome.Failed("Semua API key sedang kena limit"))
        val p = plan(none, aiFirst = false, ai = ai) as ReplyOrchestrator.Plan.UseAi
        assertTrue(p.outcome is Outcome.Failed)
    }

    @Test
    fun ruleFirst_noRule_aiStaysOut_meansNoReply() {
        val ai = FakeAi(null) // guards said: not applicable / echo / group
        val p = plan(none, aiFirst = false, ai = ai)
        assertTrue(p is ReplyOrchestrator.Plan.NoReply)
    }

    // ---- AI first ----

    @Test
    fun aiFirst_realAnswer_beatsAMatchingRule() {
        val ai = FakeAi(realAnswer)
        val p = plan(matched, aiFirst = true, ai = ai) as ReplyOrchestrator.Plan.UseAi
        assertTrue(p.overridesRule)
        assertEquals(1, ai.calls)
    }

    @Test
    fun aiFirst_adminFallback_letsTheRuleAnswer_notTheFallbackText() {
        val ai = FakeAi(adminFallback)
        val p = plan(matched, aiFirst = true, ai = ai)
        assertTrue("rule harus menjawab, bukan teks 'cek admin'", p is ReplyOrchestrator.Plan.UseRule)
        assertEquals(1, ai.calls)
    }

    @Test
    fun aiFirst_aiRateLimited_ruleAnswersImmediately() {
        val ai = FakeAi(Outcome.Failed("Semua API key sedang kena limit/istirahat"))
        val p = plan(matched, aiFirst = true, ai = ai) as ReplyOrchestrator.Plan.UseRule
        assertTrue(p.aiTried is Outcome.Failed)
    }

    @Test
    fun aiFirst_aiTooSlow_ruleAnswersWithoutWaiting() {
        val ai = FakeAi(realAnswer, delayMillis = 30_000)
        val started = System.currentTimeMillis()
        val p = plan(matched, aiFirst = true, ai = ai, timeout = 150)
        val tookMillis = System.currentTimeMillis() - started
        assertTrue(p is ReplyOrchestrator.Plan.UseRule)
        assertTrue("harus menyerah cepat, bukan menunggu AI (${tookMillis}ms)", tookMillis < 3_000)
        assertTrue((p as ReplyOrchestrator.Plan.UseRule).aiTried.toString().contains("terlalu lama"))
    }

    @Test
    fun aiFirst_aiNotApplicable_ruleAnswers() {
        val ai = FakeAi(null)
        assertTrue(plan(matched, aiFirst = true, ai = ai) is ReplyOrchestrator.Plan.UseRule)
    }

    @Test
    fun aiFirst_noRule_aiAnswersOnceOnly_evenThoughTwoStagesCouldAsk() {
        val ai = FakeAi(adminFallback)
        val p = plan(none, aiFirst = true, ai = ai) as ReplyOrchestrator.Plan.UseAi
        assertEquals("fallback 'cek admin' tetap dikirim bila rule juga tidak ada", adminFallback, p.outcome)
        assertEquals("AI hanya boleh dipanggil sekali per pesan", 1, ai.calls)
    }

    @Test
    fun aiFirst_noRule_aiTimesOut_logsFailure_noSecondWait() {
        val ai = FakeAi(realAnswer, delayMillis = 30_000)
        val started = System.currentTimeMillis()
        val p = plan(none, aiFirst = true, ai = ai, timeout = 150) as ReplyOrchestrator.Plan.UseAi
        assertTrue(p.outcome is Outcome.Failed)
        assertTrue(System.currentTimeMillis() - started < 3_000)
        assertEquals(1, ai.calls)
    }

    // ---- Things the AI must never override ----

    @Test
    fun pause_keepsContactSilent_inBothOrders() {
        for (aiFirst in listOf(false, true)) {
            val ai = FakeAi(realAnswer)
            val p = plan(held, aiFirst = aiFirst, ai = ai)
            assertTrue("aiFirst=$aiFirst", p is ReplyOrchestrator.Plan.NoReply)
            assertEquals(0, ai.calls)
        }
    }

    @Test
    fun conversationFlowRule_alwaysWins_evenInAiFirst() {
        val ai = FakeAi(realAnswer)
        val p = plan(matched, aiFirst = true, ai = ai, chained = true)
        assertTrue(p is ReplyOrchestrator.Plan.UseRule)
        assertEquals(0, ai.calls)
    }

    @Test
    fun goesFirstHelper_matchesTheTable() {
        assertTrue(AiReplier.goesFirst(true, hasChainedRule = false, blockedByPause = false))
        assertFalse(AiReplier.goesFirst(false, false, false))
    }
}
