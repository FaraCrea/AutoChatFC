package com.autoresponder.fb.match

import com.autoresponder.fb.data.AiReplier.Outcome
import com.autoresponder.fb.data.MatchType
import com.autoresponder.fb.data.Rule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The simulator's trace must tell the truth about who answers — checked on the user's real scenarios. */
class SimulationReportTest {

    private val ruleHarga = Rule(id = 2, triggerVariants = listOf("ongkir"), matchType = MatchType.WILDCARD, replyVariants = listOf("Ongkir tergantung kota ya kak"))
    private val matched = RuleEvaluation(ruleHarga, "ongkir", "", false)
    private val none = RuleEvaluation(null, null, "Tidak ada rule yang cocok dengan isi pesan", false)

    private fun report(eval: RuleEvaluation, aiFirst: Boolean, ai: Outcome?): List<TraceStep> {
        var raw: Outcome? = null
        val plan = runBlocking { ReplyOrchestrator.plan(eval, aiFirst, false, 500) { ai.also { raw = it } } }
        return SimulationReport.build(if (aiFirst) "AI dulu" else "Rule dulu", eval, plan, raw) { it.replyText }
    }

    private fun final(steps: List<TraceStep>) = steps.last()

    @Test
    fun scenario_apaIniMasihAda_noRule_aiAnswers() {
        val steps = report(none, aiFirst = false, ai = Outcome.Reply("Ready kak, silakan diorder 😊", "Akun 1", false, "kode K102 dikenali · ~900 token"))
        assertEquals("JAWABAN: dari AI", final(steps).title)
        assertTrue(final(steps).detail.contains("Ready kak"))
        assertTrue(steps.any { it.title == "AI menjawab" && it.detail.contains("kode K102") })
    }

    @Test
    fun scenario_otherQuestion_ruleExists_ruleAnswers_aiNotCalled() {
        val steps = report(matched, aiFirst = false, ai = Outcome.Reply("x", "Akun 1", false))
        assertEquals("JAWABAN: dari RULE", final(steps).title)
        assertEquals("Ongkir tergantung kota ya kak", final(steps).detail)
        assertTrue(steps.any { it.title == "AI tidak dipanggil" && it.detail.contains("hemat limit") })
    }

    @Test
    fun scenario_aiFirst_aiLimited_ruleAnswersImmediately() {
        val steps = report(matched, aiFirst = true, ai = Outcome.Failed("Semua API key sedang kena limit/istirahat"))
        assertEquals("JAWABAN: dari RULE", final(steps).title)
        val aiStep = steps.first { it.title.startsWith("AI gagal") }
        assertEquals(TraceStep.Kind.FAIL, aiStep.kind)
        assertTrue(aiStep.detail.contains("tanpa menunggu AI"))
    }

    @Test
    fun scenario_aiFirst_realAnswer_replacesRule() {
        val steps = report(matched, aiFirst = true, ai = Outcome.Reply("Ongkir ke Solo 20rb kak", "Akun 1", false))
        assertEquals("JAWABAN: dari AI (menggantikan rule)", final(steps).title)
    }

    @Test
    fun scenario_nothingAnswers_saysSo() {
        val steps = report(none, aiFirst = false, ai = null)
        assertEquals("TIDAK DIBALAS", final(steps).title)
    }
}
