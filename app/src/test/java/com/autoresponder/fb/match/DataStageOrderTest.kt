package com.autoresponder.fb.match

import com.autoresponder.fb.data.AiReplier.Outcome
import com.autoresponder.fb.data.MatchType
import com.autoresponder.fb.data.Rule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where the data engine sits relative to the rules and the AI (an ADDITION: rule/AI order stays as chosen). */
class DataStageOrderTest {

    private val rule = Rule(id = 1, triggerVariants = listOf("masih ada"), matchType = MatchType.WILDCARD, replyVariants = listOf("unit ready ya"))
    private val matched = RuleEvaluation(rule, "masih ada", "", false)
    private val none = RuleEvaluation(null, null, "Tidak ada rule yang cocok", false)
    private val held = RuleEvaluation(null, null, "dijeda", true)

    private val dataReply = Outcome.Reply("Halo kak, Kursi READY ya", ReplyOrchestrator.DATA_LABEL, false, "kode K102")
    private val aiReply = Outcome.Reply("jawaban AI", "Akun 1", false)

    private class Counter<T>(private val value: T) {
        var calls = 0
        suspend fun get(): T { calls++; return value }
    }

    private fun plan(
        eval: RuleEvaluation, aiFirst: Boolean, dataFirst: Boolean,
        data: Counter<Outcome.Reply?>?, ai: Counter<Outcome?>, chained: Boolean = false
    ) = runBlocking {
        ReplyOrchestrator.plan(
            eval, aiFirst, chained, 1_000,
            data = data?.let { d -> { d.get() } },
            dataFirst = dataFirst
        ) { ai.get() }
    }

    @Test
    fun dataFirst_beatsMatchingRule_andAiIsNeverAsked() {
        val data = Counter<Outcome.Reply?>(dataReply); val ai = Counter<Outcome?>(aiReply)
        val p = plan(matched, aiFirst = false, dataFirst = true, data = data, ai = ai) as ReplyOrchestrator.Plan.UseAi
        assertEquals(dataReply, p.outcome)
        assertTrue(p.overridesRule)
        assertEquals(0, ai.calls)
    }

    @Test
    fun dataFirst_cannotAnswer_fallsBackToTheChosenOrder() {
        val data = Counter<Outcome.Reply?>(null)
        val ruleFirst = plan(matched, false, true, data, Counter(aiReply))
        assertTrue(ruleFirst is ReplyOrchestrator.Plan.UseRule)
        val noRule = plan(none, false, true, Counter<Outcome.Reply?>(null), Counter(aiReply)) as ReplyOrchestrator.Plan.UseAi
        assertEquals(aiReply, noRule.outcome)
    }

    @Test
    fun dataAfterRule_ruleStillWinsInRuleFirstMode() {
        val data = Counter<Outcome.Reply?>(dataReply); val ai = Counter<Outcome?>(aiReply)
        val p = plan(matched, aiFirst = false, dataFirst = false, data = data, ai = ai)
        assertTrue(p is ReplyOrchestrator.Plan.UseRule)
        assertEquals(0, data.calls)
        assertEquals(0, ai.calls)
    }

    @Test
    fun dataAfterRule_noRule_dataAnswersBeforeTheAiIsCalled() {
        val data = Counter<Outcome.Reply?>(dataReply); val ai = Counter<Outcome?>(aiReply)
        val p = plan(none, aiFirst = false, dataFirst = false, data = data, ai = ai) as ReplyOrchestrator.Plan.UseAi
        assertEquals(dataReply, p.outcome)
        assertEquals("AI tidak perlu dipanggil", 0, ai.calls)
    }

    @Test
    fun dataAfterRule_dataSilent_aiIsAskedNext() {
        val data = Counter<Outcome.Reply?>(null); val ai = Counter<Outcome?>(aiReply)
        val p = plan(none, aiFirst = false, dataFirst = false, data = data, ai = ai) as ReplyOrchestrator.Plan.UseAi
        assertEquals(aiReply, p.outcome)
        assertEquals(1, data.calls)
        assertEquals(1, ai.calls)
    }

    @Test
    fun aiFirstMode_dataStandsInForTheAi_andBeatsRule() {
        val data = Counter<Outcome.Reply?>(dataReply); val ai = Counter<Outcome?>(aiReply)
        val p = plan(matched, aiFirst = true, dataFirst = false, data = data, ai = ai) as ReplyOrchestrator.Plan.UseAi
        assertEquals(dataReply, p.outcome)
        assertEquals(0, ai.calls)
    }

    @Test
    fun dataIsAskedAtMostOnce() {
        val data = Counter<Outcome.Reply?>(null); val ai = Counter<Outcome?>(Outcome.Reply("x", "a", true))
        plan(none, aiFirst = true, dataFirst = false, data = data, ai = ai)
        assertEquals(1, data.calls)
    }

    @Test
    fun pauseAndConversationFlow_keepPriorityOverData() {
        val data = Counter<Outcome.Reply?>(dataReply)
        assertTrue(plan(held, false, true, data, Counter(aiReply)) is ReplyOrchestrator.Plan.NoReply)
        assertEquals(0, data.calls)
        val chained = plan(matched, false, true, data, Counter(aiReply), chained = true)
        assertTrue(chained is ReplyOrchestrator.Plan.UseRule)
        assertFalse(data.calls > 0)
    }

    @Test
    fun featureOff_behavesExactlyLikeBefore() {
        val ai = Counter<Outcome?>(aiReply)
        assertTrue(plan(matched, false, true, null, ai) is ReplyOrchestrator.Plan.UseRule)
        assertEquals(0, ai.calls)
        val p = plan(none, false, true, null, ai) as ReplyOrchestrator.Plan.UseAi
        assertEquals(aiReply, p.outcome)
    }
}
