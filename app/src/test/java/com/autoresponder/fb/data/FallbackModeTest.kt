package com.autoresponder.fb.data

import com.autoresponder.fb.data.AiReplier.Outcome
import com.autoresponder.fb.match.ReplyOrchestrator
import com.autoresponder.fb.match.RuleEvaluation
import com.autoresponder.fb.match.SimulationReport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** AI switch and Template switch are independent; with both on, no chat is left unanswered. */
class FallbackModeTest {

    private val template = "Halo kak, untuk info itu nanti dibantu cek admin via WA ya kak."
    private val both = AiConfig(
        enabled = true, templateEnabled = true, platforms = listOf("FACEBOOK"),
        keys = listOf(AiKey("a", "k")), fallbackText = template
    )
    private val realAi = Outcome.Reply("Ready kak 😊", "Akun 1", false)
    private val aiSaysAskAdmin = Outcome.Reply(template, "Akun 1", true)

    private fun combine(cfg: AiConfig, ai: Outcome, platform: Platform = Platform.FACEBOOK, group: Boolean = false, msg: String = "itu dilem brarti ya kak") =
        AiReplier.withTemplate(cfg, platform, group, msg, ai)

    // ---- both switches on ----

    @Test
    fun bothOn_realAiAnswerIsKept() {
        assertEquals(realAi, combine(both, realAi))
    }

    @Test
    fun bothOn_aiSaysAskAdmin_staysTheSameTemplate() {
        assertEquals(aiSaysAskAdmin, combine(both, aiSaysAskAdmin))
    }

    @Test
    fun bothOn_aiFailsOrIsRateLimitedOrNoKey_templateIsSentInstead() {
        listOf<Outcome>(Outcome.Failed("Semua API key sedang kena limit/istirahat"), Outcome.Failed("AI terlalu lama"), Outcome.NotApplicable).forEach {
            val o = combine(both, it) as Outcome.Reply
            assertEquals(template, o.text)
            assertEquals(AiReplier.TEMPLATE_LABEL, o.keyLabel)
        }
    }

    @Test
    fun bothOn_smallTalkIsStillNeverAnswered() {
        assertTrue(combine(both, Outcome.Skipped("basa-basi")) is Outcome.Skipped)
        assertTrue(combine(both, Outcome.NotApplicable, msg = "ok makasih") is Outcome.Skipped)
    }

    @Test
    fun gated_aiNotCalled_templateAnswersInstead() {
        val o = combine(both, Outcome.Gated("tidak ada kode produk")) as Outcome.Reply
        assertEquals(template, o.text)
        assertEquals(AiReplier.TEMPLATE_LABEL, o.keyLabel)
        assertTrue(o.note.contains("AI tidak dipanggil"))
    }

    @Test
    fun noProductCode_noFormTopic_gateKeepsAiOut_soTemplateAnswers() {
        val gate = AiGate.decide(both, "Kursi gaming", "itu dilem brarti ya kak")
        assertFalse("pesan tanpa kode/topik form tidak boleh memanggil AI", gate.ask)
    }

    // ---- template alone / AI alone ----

    @Test
    fun aiOff_templateOn_answersWithTheTemplateDirectly() {
        val o = combine(both.copy(enabled = false), Outcome.NotApplicable) as Outcome.Reply
        assertEquals(template, o.text)
        assertTrue(o.note.contains("0 token"))
    }

    @Test
    fun templateOff_aiFailure_isNotCovered_exactlyLikeBefore() {
        val failed = Outcome.Failed("kena limit")
        assertEquals(failed, combine(both.copy(templateEnabled = false), failed))
        assertEquals(Outcome.NotApplicable, combine(both.copy(templateEnabled = false, enabled = false), Outcome.NotApplicable))
    }

    // ---- boundaries ----

    @Test
    fun template_onlyOnTickedPlatforms_neverInGroups() {
        assertTrue(combine(both, Outcome.NotApplicable, platform = Platform.WHATSAPP) is Outcome.NotApplicable)
        assertTrue(combine(both, Outcome.NotApplicable, group = true) is Outcome.NotApplicable)
        val wa = both.copy(platforms = listOf("FACEBOOK", "WHATSAPP"))
        assertNotNull(combine(wa, Outcome.NotApplicable, platform = Platform.WHATSAPP) as? Outcome.Reply)
    }

    @Test
    fun oldBackups_withoutTheField_getTemplateOn() {
        val cfg = parseAiConfig("""{"enabled":true,"keys":[{"label":"a","key":"k"}]}""")!!
        assertTrue(cfg.templateEnabled)
    }

    // ---- the exact reason is reported, not guessed ----

    @Test
    fun whyNoReply_namesTheRealCause() {
        assertTrue(AiReplier.whyNoReply(both, Platform.WHATSAPP, false)!!.contains("belum DICENTANG"))
        assertTrue(AiReplier.whyNoReply(both, Platform.FACEBOOK, true)!!.contains("grup"))
        assertTrue(AiReplier.whyNoReply(both.copy(enabled = false, templateEnabled = false), Platform.FACEBOOK, false)!!.contains("sama-sama dimatikan"))
        assertTrue(AiReplier.whyNoReply(both.copy(keys = emptyList(), templateEnabled = false), Platform.FACEBOOK, false)!!.contains("belum ada API key"))
        assertNull(AiReplier.whyNoReply(both, Platform.FACEBOOK, false))
    }

    // ---- inside the pipeline ----

    private val none = RuleEvaluation(null, null, "Tidak ada rule yang cocok", false)
    private val held = RuleEvaluation(null, null, "dijeda", true)

    private fun plan(eval: RuleEvaluation, ai: Outcome, aiFirst: Boolean = false) = runBlocking {
        ReplyOrchestrator.plan(eval, aiFirst, false, 500) { combine(both, ai) }
    }

    @Test
    fun noRule_aiLimited_theTemplateStillGoesOut() {
        val p = plan(none, Outcome.Failed("kena limit")) as ReplyOrchestrator.Plan.UseAi
        assertEquals(template, (p.outcome as Outcome.Reply).text)
    }

    @Test
    fun ruleWins_overTheTemplate_inBothOrders() {
        val rule = Rule(id = 1, matchType = MatchType.WILDCARD, triggerVariants = listOf("harga"), replyVariants = listOf("x"))
        val matched = RuleEvaluation(rule, "harga", "", false)
        assertTrue(plan(matched, Outcome.Failed("limit"), aiFirst = false) is ReplyOrchestrator.Plan.UseRule)
        assertTrue("AI limit di mode AI-dulu: rule langsung menjawab", plan(matched, Outcome.Failed("limit"), aiFirst = true) is ReplyOrchestrator.Plan.UseRule)
    }

    @Test
    fun pauseKeepsTheContactSilent() {
        assertTrue(plan(held, Outcome.Failed("x")) is ReplyOrchestrator.Plan.NoReply)
    }

    @Test
    fun simulatorTrace_labelsTheTemplate() {
        val o = combine(both, Outcome.Failed("kena limit")) as Outcome.Reply
        val steps = SimulationReport.build("Rule dulu", none, ReplyOrchestrator.Plan.UseAi(o, false), o) { it.replyText }
        assertTrue(steps.any { it.title.startsWith("Template cadangan") })
        assertEquals("JAWABAN: dari TEMPLATE CADANGAN (tanpa AI)", steps.last().title)
        assertFalse(steps.any { it.title.contains("AI tidak tahu") })
    }
}
