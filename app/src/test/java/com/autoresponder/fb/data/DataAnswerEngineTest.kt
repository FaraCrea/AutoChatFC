package com.autoresponder.fb.data

import com.autoresponder.fb.data.DataAnswerEngine.Need
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Answering from stock + info data with NO AI — and, just as important, knowing when NOT to answer. */
class DataAnswerEngineTest {

    private val cfg = DataAnswerConfig(enabled = true)

    private fun snap(branch: String, vararg items: String) =
        StockSource.parseSnapshot("""{"branch":"$branch","items":[${items.joinToString(",")}]}""")

    // Real shape: no "kode" field, code leads the name.
    private val sleman = snap(
        "Sleman",
        """{"nama":"K102 Kursi Standart Headrest","harga":440000,"ready":true}""",
        """{"nama":"K103 Kursi Premium Black","harga":500000,"ready":false}""",
        """{"nama":"R401 Meja TV Minimalis","harga":350000,"ready":true}"""
    )
    private val solo = snap(
        "Solo",
        """{"nama":"K102 Kursi Standart Headrest","harga":440000,"ready":false}""",
        """{"nama":"K103 Kursi Premium Black","harga":500000,"ready":false}"""
    )

    private val info = InfoSource.parseSections(
        """
        [K102]
        Kursi kantor jaring (mesh) nilon pada sandaran dan dudukan, kaki metal chrome. Beban maks 90 kg. Hidrolik, ada armrest dan headrest. Ukuran 46x48x94 cm, tinggi dudukan 40-50 cm.

        [R401]
        Meja TV minimalis, papan MDF. Berat 13 kg. Ukuran 120x30x38 cm.
        """.trimIndent()
    )

    private fun answer(title: String, message: String, vararg snaps: StockSource.Snapshot): DataAnswer? {
        val detected = DataAnswerEngine.detect(message) ?: return null
        val match = StockSource.matchItemsIn(snaps.toList(), "$title $message")
        if (match.items.isEmpty()) return null
        val bodies = match.codes.associateWith { info[it] }
        return DataAnswerEngine.compose(match.items, bodies, detected, cfg, match.branches)
    }

    // ---- recognising the question ----

    @Test
    fun detect_availability_phrasings() {
        listOf("apa ini masih ada?", "Ready kak?", "stok masih?", "masih ada ga", "hai, apa masih ada?", "ada?").forEach {
            assertTrue("\"$it\"", Need.AVAILABILITY in DataAnswerEngine.detect(it)!!.needs)
        }
    }

    @Test
    fun detect_priceAndSpec() {
        assertTrue(Need.PRICE in DataAnswerEngine.detect("berapa harganya?")!!.needs)
        assertTrue(Need.PRICE in DataAnswerEngine.detect("harga?")!!.needs)
        val d = DataAnswerEngine.detect("bahannya apa ya?")!!
        assertTrue(Need.SPEC in d.needs && "bahan" in d.specTopics)
        // "berapa" with a spec word is about the spec, not the price
        val w = DataAnswerEngine.detect("berapa beratnya")!!
        assertTrue(Need.SPEC in w.needs && Need.PRICE !in w.needs)
    }

    @Test
    fun detect_refusesWhatDataCannotAnswer() {
        listOf(
            "ongkir ke solo berapa?", "bisa nego ga?", "bisa COD?", "alamatnya dimana", "jam buka sampai jam berapa",
            "ready? ongkir ke jogja berapa", "ada diskon?"
        ).forEach { assertNull("\"$it\" harus diteruskan ke rule/AI", DataAnswerEngine.detect(it)) }
    }

    @Test
    fun detect_unrelatedChatIsIgnored() {
        assertNull(DataAnswerEngine.detect("terima kasih ya"))
        assertNull(DataAnswerEngine.detect(""))
    }

    // ---- answering from the data ----

    @Test
    fun scenario_apaIniMasihAda_readyInOneBranchEmptyInAnother_listsPerBranch() {
        val a = answer("Kursi Hidrolik Minimalis K102", "apa ini masih ada?", sleman, solo)!!
        assertTrue(a.text.contains("Kursi Standart Headrest"))
        assertFalse("kode tidak ikut nama tampilan", a.text.contains("K102 Kursi"))
        assertTrue(a.text.contains("Sleman: ready") && a.text.contains("Solo: kosong"))
        assertTrue(a.trace.contains("K102") && a.trace.contains("ketersediaan"))
    }

    @Test
    fun scenario_readyEverywhere_saysReady_noBranchClutter() {
        val a = answer("... K102", "ready?", sleman)!!
        assertTrue(a.text.contains("READY"))
        assertFalse(a.text.contains("Sleman"))
    }

    @Test
    fun scenario_emptyEverywhere_saysEmpty() {
        val a = answer("... K103", "apa masih ada?", sleman, solo)!!
        assertTrue(a.text.contains("KOSONG"))
    }

    @Test
    fun scenario_price_formattedRupiah() {
        val a = answer("... K102", "harganya berapa?", sleman)!!
        assertTrue(a.text.contains("Rp440.000"))
    }

    @Test
    fun scenario_bahan_picksOnlyTheMaterialSentences() {
        val a = answer("... K102", "bahannya apa?", sleman)!!
        assertTrue(a.text.contains("jaring (mesh) nilon"))
        assertFalse("kalimat ukuran tidak ikut", a.text.contains("46x48x94"))
    }

    @Test
    fun scenario_ukuran_picksSizeSentences() {
        val a = answer("... K102", "ukurannya berapa?", sleman)!!
        assertTrue(a.text.contains("46x48x94 cm"))
        assertFalse(a.text.contains("jaring"))
    }

    @Test
    fun scenario_combined_readyAndBahan_inOneAnswer() {
        val a = answer("... K102", "ready? bahannya apa?", sleman)!!
        assertTrue(a.text.contains("READY") && a.text.contains("jaring"))
    }

    @Test
    fun scenario_generalSpec_sendsWholeDescription() {
        val a = answer("... R401", "minta spesifikasinya", sleman)!!
        assertTrue(a.text.contains("papan MDF") && a.text.contains("120x30x38"))
    }

    // ---- never guess ----

    @Test
    fun noCodeInTitle_neverAnswers() {
        assertNull(answer("Kursi Hidrolik Minimalis", "apa ini masih ada?", sleman))
    }

    @Test
    fun codeNotInData_neverAnswers() {
        assertNull(answer("Jasa Servis Kursi J900", "apa ini masih ada?", sleman))
    }

    @Test
    fun specAskedButNoInfoForThatCode_neverHalfAnswers() {
        // K103 is in stock but has no info section -> a "bahan" question cannot be answered.
        assertNull(answer("... K103", "bahannya apa?", sleman))
        // ...and a combined question is all-or-nothing too (no "ready" with a missing spec).
        assertNull(answer("... K103", "ready? bahannya apa?", sleman))
    }

    @Test
    fun unknownStock_isNeverGuessed() {
        val unknown = snap("Sleman", """{"nama":"K102 Kursi","harga":1000}""")
        assertNull(answer("... K102", "apa masih ada?", unknown))
    }

    // ---- templates ----

    @Test
    fun templatesAreEditable_andPlaceholdersFilled() {
        val custom = cfg.copy(readyText = "{kode}|{nama}|siap")
        val detected = DataAnswerEngine.detect("ready?")!!
        val match = StockSource.matchItemsIn(listOf(sleman), "K102")
        val a = DataAnswerEngine.compose(match.items, emptyMap(), detected, custom)!!
        assertEquals("K102|Kursi Standart Headrest|siap", a.text)
    }

    @Test
    fun answerFor_respectsSwitchPlatformGroupAndSmallTalk() {
        val base = AiConfig(data = DataAnswerConfig(enabled = false), platforms = listOf("FACEBOOK"))
        assertNull("sakelar mati", DataAnswerEngine.answerFor(base, Platform.FACEBOOK, false, "K102", "ready?"))
        val on = base.copy(data = DataAnswerConfig(enabled = true))
        assertNull("grup", DataAnswerEngine.answerFor(on, Platform.FACEBOOK, true, "K102", "ready?"))
        assertNull("platform tidak dicentang", DataAnswerEngine.answerFor(on, Platform.WHATSAPP, false, "K102", "ready?"))
        assertNull("basa-basi", DataAnswerEngine.answerFor(on, Platform.FACEBOOK, false, "K102", "ok makasih"))
        assertNotNull(DataAnswerConfig().readyText)
    }

    // ---- two stores, a product that exists in only ONE of them ----

    private val tokoA = snap("Fara Creative", """{"nama":"K101 Kursi Standart","harga":340000,"ready":true}""")
    private val tokoB = snap(
        "Fara Creative Solo",
        """{"nama":"K101 Kursi Standart","harga":340000,"ready":true}""",
        """{"nama":"K104 Kursi Premium White","harga":500000,"ready":true}"""
    )

    @Test
    fun productOnlyInOneStore_otherStoreIsReportedKosong_notBlanketReady() {
        val a = answer("... K104", "apa ini masih ada?", tokoA, tokoB)!!
        assertTrue(a.text.contains("Fara Creative Solo: ready"))
        assertTrue("toko yang tidak menjual dihitung kosong", a.text.contains("- Fara Creative: kosong"))
        assertFalse(a.text.contains("READY ya"))
    }

    @Test
    fun productInBothStores_bothReady_isPlainReady() {
        val a = answer("... K101", "ready?", tokoA, tokoB)!!
        assertTrue(a.text.contains("READY"))
        assertFalse(a.text.contains("tidak menjual"))
    }

    @Test
    fun productOnlyInOneStore_butThatStoreIsEmpty_saysKosong() {
        val soloEmpty = snap("Fara Creative Solo", """{"nama":"K104 Kursi Premium White","harga":500000,"ready":false}""")
        val a = answer("... K104", "masih ada?", tokoA, soloEmpty)!!
        assertTrue(a.text.contains("KOSONG"))
    }

    @Test
    fun singleStoreSetup_noBranchNoise() {
        val a = answer("... K104", "masih ada?", tokoB)!!
        assertTrue(a.text.contains("READY") && !a.text.contains("Solo"))
    }
}
