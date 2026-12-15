package com.autoresponder.fb.data

import com.autoresponder.fb.data.AiReplier.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The AI is asked only when it has something to work with; otherwise the template goes out with 0 tokens. */
class AiGateTest {

    private val template = "Halo kak, detailnya akan dibantu cek admin via WA ya kak."
    private val empty = AiConfig(enabled = true, keys = listOf(AiKey("a", "k")), fallbackText = template)
    private val withForm = empty.copy(
        knowledge = AiKnowledge(
            alamat = "Jl Kapten Haryadi, Sleman", jamBuka = "10.00-19.00",
            pengirimanOngkir = "Ongkir menyesuaikan jarak", pembayaran = "Transfer / tunai"
        )
    )

    // ---- decisions ----

    @Test
    fun noCodeAndNoFormTopic_aiIsNotAsked_theUsersRealCase() {
        val d = AiGate.decide(withForm, "itu dilem brarti ya kak", hasProductMatch = false)
        assertFalse(d.ask)
        assertTrue(d.reason.contains("tidak punya bahan"))
        assertFalse(AiGate.decide(withForm, "bahan kayu apa kak", hasProductMatch = false).ask) // no code -> AI cannot know
        assertFalse(AiGate.decide(withForm, "halo kak", hasProductMatch = false).ask)
    }

    @Test
    fun recognisedProductCode_aiIsAsked() {
        assertTrue(AiGate.decide(empty, "bahan kayu apa kak", hasProductMatch = true).ask)
    }

    @Test
    fun formTopic_aiIsAsked_onlyWhenThatFieldIsFilled() {
        assertTrue(AiGate.decide(withForm, "alamat tokonya dimana?", false).ask)
        assertTrue(AiGate.decide(withForm, "jam buka sampai jam berapa", false).ask)
        assertTrue(AiGate.decide(withForm, "ongkir ke solo berapa", false).ask)
        assertTrue(AiGate.decide(withForm, "bisa transfer?", false).ask)
        assertFalse("form alamat kosong -> AI tidak punya bahan", AiGate.decide(empty, "alamat tokonya dimana?", false).ask)
        assertFalse(AiGate.decide(empty.copy(knowledge = AiKnowledge(alamat = "x")), "ongkir ke solo berapa", false).ask)
    }

    @Test
    fun generalTopics_needGeneralInfoOrExtraRules() {
        assertFalse(AiGate.decide(empty, "bisa nego ga?", false).ask)
        assertTrue(AiGate.decide(empty.copy(knowledge = AiKnowledge(aturanTambahan = "Tidak melayani nego")), "bisa nego ga?", false).ask)
    }

    // ---- what is sent instead ----

    private fun combine(cfg: AiConfig, ai: Outcome, msg: String = "itu dilem brarti ya kak") =
        AiReplier.withTemplate(cfg, Platform.FACEBOOK, false, msg, ai)

    @Test
    fun gated_sendsTemplate_andSaysWhyNoTokensWereSpent() {
        val o = combine(withForm, Outcome.Gated("tidak ada bahan")) as Outcome.Reply
        assertEquals(template, o.text)
        assertEquals(AiReplier.TEMPLATE_LABEL, o.keyLabel)
        assertTrue(o.note.contains("0 token") && o.note.contains("AI tidak dipanggil"))
    }

    @Test
    fun gated_withTemplateOff_staysSilent() {
        assertTrue(combine(withForm.copy(templateEnabled = false), Outcome.Gated("x")) is Outcome.Gated)
    }

    @Test
    fun gated_smallTalkStillGetsNothing() {
        assertTrue(combine(withForm, Outcome.Gated("x"), msg = "ok makasih") is Outcome.Skipped)
    }

    @Test
    fun gateIsOnByDefault_andOldBackupsGetIt() {
        assertTrue(AiConfig().aiGate)
        assertTrue(parseAiConfig("""{"enabled":true}""")!!.aiGate)
    }
}
