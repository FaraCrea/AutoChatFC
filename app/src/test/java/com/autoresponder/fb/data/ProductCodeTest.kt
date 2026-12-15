package com.autoresponder.fb.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductCodeTest {

    private val file = """{"branch":"Sleman","updatedAt":"t","items":[
        {"kode":"K102","nama":"Kursi Hidrolik","varian":"Hitam","harga":450000,"ready":true},
        {"kode":"K102","nama":"Kursi Hidrolik","varian":"Putih","harga":460000,"ready":false},
        {"kode":"R401","nama":"Rak Buku","harga":300000,"ready":true},
        {"kode":"ab","nama":"Kode Pendek","harga":1,"ready":true},
        {"kode":"Kursi","nama":"Kode Tanpa Angka","harga":1,"ready":true}]}"""

    private fun lookup(title: String, msg: String = "apa ini masih ada?") =
        StockSource.buildLookup(listOf(StockSource.parseSnapshot(file)), title, msg)

    @Test
    fun codeInTitle_returnsOnlyThatProductAllVariants() {
        val r = lookup("Muhammad Iqbal to Muhammad · Kursi Hidrolik Kerja Minimalis K102")
        assertEquals(listOf("K102"), r.matchedCodes)
        assertTrue(r.text.contains("(Hitam)") && r.text.contains("(Putih)"))
        assertFalse(r.text.contains("Rak Buku"))
        assertTrue(r.text.contains("ready") && r.text.contains("kosong"))
    }

    @Test
    fun codeMatching_ignoresCaseHashAndDash() {
        assertEquals(listOf("R401"), lookup("Rak apa saja #r-401").matchedCodes)
        assertEquals(listOf("R401"), lookup("Rak (R401)").matchedCodes)
    }

    @Test
    fun ordinaryWordsAndShortCodes_neverMatchAsCode() {
        // "Kursi" (no digit) and "ab" (too short) are unusable codes even though they appear in the title.
        assertTrue(lookup("Kursi ab bagus").matchedCodes.isEmpty())
    }

    @Test
    fun noCode_fallsBackToWordMatch_thenToNamesOnly() {
        val byWords = lookup("Rak Buku murah")
        assertTrue(byWords.matchedCodes.isEmpty())
        assertTrue(byWords.text.contains("Rak Buku") && byWords.text.contains("TIDAK ditemukan"))

        val none = lookup("Sepeda gunung", "berapa")
        assertTrue(none.text.contains("JANGAN menyebut harga"))
        assertTrue(none.text.contains("Kursi Hidrolik"))
        assertFalse(none.text.contains("450000"))
    }

    @Test
    fun infoSections_parsedByCode() {
        val text = """
            teks sebelum header diabaikan
            [K102]
            Bahan kulit sintetis.
            Ukuran 60x60.

            [r-401]
            Rak 5 susun.
            [KOSONG]
        """.trimIndent()
        val map = InfoSource.parseSections(text)
        assertEquals("Bahan kulit sintetis. Ukuran 60x60.", map["K102"])
        assertEquals("Rak 5 susun.", map["R401"])
        assertFalse(map.containsKey("KOSONG"))
        assertFalse(map.values.any { it.contains("diabaikan") })
    }

    @Test
    fun trivialMessages_areSkipped() {
        listOf("ok", "Oke!", "makasih", "Terima kasih 🙏", "👍", "  ").forEach {
            assertTrue("\"$it\" harus dilewati", AiReplier.isTrivial(it))
        }
        listOf("apa ini masih ada?", "berapa harganya", "ok berapa ongkir ke solo").forEach {
            assertFalse("\"$it\" harus dijawab", AiReplier.isTrivial(it))
        }
    }
}

class RealInfoFileTest {
    private val text = java.io.File("../tools/info-produk.txt").readText(Charsets.UTF_8)
    private val sections = InfoSource.parseSections(text)

    @Test
    fun allProductsParsed_withinSizeLimit() {
        assertEquals(48, sections.size)
        assertTrue(sections.values.all { it.isNotBlank() && it.length <= 1500 })
        assertTrue(sections.keys.containsAll(listOf("K101", "K103B", "K151B", "M221B", "R408")))
    }

    @Test
    fun keyFactsSurvive() {
        assertTrue(sections.getValue("K102").contains("headrest"))
        assertTrue(sections.getValue("K119").contains("TANPA footrest"))
        assertTrue(sections.getValue("K151B").contains("ADA footrest"))
        assertTrue(sections.getValue("R407").contains("120-200 cm"))
    }

    @Test
    fun codeFromListingTitle_reachesItsSection() {
        // Same normalisation path the app uses for a stock-file code: title word -> info section.
        val kode = StockSource.codeLikeTokens("Kursi Hidrolik Minimalis #K103B").first()
        assertEquals("K103B", kode)
        assertTrue(sections.getValue(kode).contains("Butterfly"))
        assertFalse(sections.getValue(kode).contains("Kuca")) // K103B is not the Kuca K105-107 family
    }
}

class ReplyOrderTest {
    @Test
    fun aiFirst_offByDefault() {
        assertFalse(AiConfig().aiFirst)
        assertFalse(AiReplier.goesFirst(false, false, false))
    }

    @Test
    fun aiFirst_yieldsToChainedRuleAndToPauses() {
        assertTrue(AiReplier.goesFirst(true, false, false))
        assertFalse("conversation-flow rule keeps priority", AiReplier.goesFirst(true, true, false))
        assertFalse("a pause must never be bypassed", AiReplier.goesFirst(true, false, true))
    }

    @Test
    fun onlyRealAnswersOverrideARule() {
        assertTrue(AiReplier.isRealAnswer(AiReplier.Outcome.Reply("ready kak", "Akun 1", false)))
        assertFalse(AiReplier.isRealAnswer(AiReplier.Outcome.Reply("nanti dicek admin", "Akun 1", true)))
        assertFalse(AiReplier.isRealAnswer(AiReplier.Outcome.Failed("x")))
        assertFalse(AiReplier.isRealAnswer(AiReplier.Outcome.Skipped("x")))
        assertFalse(AiReplier.isRealAnswer(null))
    }

    @Test
    fun oldBackupsWithoutTheField_stillLoad_asRuleFirst() {
        val cfg = parseAiConfig("""{"enabled":true,"keys":[{"label":"a","key":"k"}]}""")
        assertTrue(cfg != null && cfg.enabled && !cfg.aiFirst)
    }
}
