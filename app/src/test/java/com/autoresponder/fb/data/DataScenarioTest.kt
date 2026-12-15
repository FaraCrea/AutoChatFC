package com.autoresponder.fb.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The scenarios from real use, run against the REAL product descriptions (tools/info-produk.txt):
 * the code may sit anywhere in the title, spec answers are partial, catalogue questions search all
 * products, bundles get a WA hand-off line, and irrelevant questions fall through to the AI.
 */
class DataScenarioTest {

    private val infos = InfoSource.parseSections(File("../tools/info-produk.txt").readText(Charsets.UTF_8))
    private val cfg = DataAnswerConfig(enabled = true)
    private val q = "\"\"\""

    private fun snap(branch: String, vararg items: String) =
        StockSource.parseSnapshot("""{"branch":"$branch","items":[${items.joinToString(",")}]}""")

    private fun item(name: String, price: Int, ready: Boolean) = """{"nama":"$name","harga":$price,"ready":$ready}"""

    private val solo = snap(
        "Fara Creative Solo",
        item("K102 Kursi Standart Headrest", 440000, true),
        item("K106 Kursi Ergonomis Putih Hitam", 520000, true),
        item("K111 Kursi Gaming Modern", 900000, true),
        item("K104 Kursi Premium White", 500000, true),
        item("M221 Meja Gaming 100CM", 450000, true)
    )
    private val sleman = snap(
        "Fara Creative",
        item("K102 Kursi Standart Headrest", 440000, false),
        item("K111 Kursi Gaming Modern", 900000, true)
    )

    private fun answer(title: String, message: String, vararg snaps: StockSource.Snapshot, config: DataAnswerConfig = cfg): DataAnswer? {
        val detected = DataAnswerEngine.detect(message, config) ?: return null
        detected.search?.let { return DataAnswerEngine.searchIn(snaps.toList(), infos, it, config) }
        val match = StockSource.matchItemsIn(snaps.toList(), "$title $message")
        if (match.items.isEmpty()) return null
        return DataAnswerEngine.compose(match.items, match.codes.associateWith { infos[it] }, detected, config, match.branches)
    }

    // ---------- code position in the title ----------

    @Test
    fun codeMayBeAnywhereInTheTitle_front_middle_back() {
        listOf("K111 Kursi Gaming", "Kursi K111 Gaming Hitam", "Kursi Gaming Hitam K111", "Kursi Gaming (K111) Murah", "kursi gaming #k-111").forEach {
            val a = answer(it, "apa ini masih ada?", solo)
            assertNotNull("judul \"$it\"", a)
            assertTrue("judul \"$it\"", a!!.trace.contains("K111"))
        }
    }

    // ---------- spec answers are PARTIAL ----------

    @Test
    fun bisaDimiringkan_answersOnlyTheRecliningPart_notEverything() {
        val a = answer("Kursi K111", "Apakah bisa dimiringkan?", solo)!!
        assertTrue(a.text, a.text.contains("rebah hingga 135"))
        assertFalse("bagian lain tidak ikut", a.text.contains("Tinggi total") || a.text.contains("kulit sintetis") || a.text.contains("Berat 14"))
    }

    @Test
    fun bahan_answersOnlyMaterialClauses() {
        val a = answer("Kursi K111", "bahannya apa?", solo)!!
        assertTrue(a.text.contains("Kulit sintetis") && a.text.contains("rangka logam"))
        assertFalse(a.text.contains("Tinggi total"))
    }

    @Test
    fun specificAttributeWithoutKeyword_usesDescriptionRelevance_footrest() {
        val a = answer("Kursi K111", "apakah ada footrest?", solo)!!
        assertTrue(a.text.contains("Footrest lipat tarik"))
        assertFalse(a.text.contains("Tinggi total"))
    }

    @Test
    fun irrelevantQuestion_isNotAnsweredHere_soTheAiGetsIt() {
        assertNull(answer("Kursi K111", "apakah bisa dipakai di luar ruangan?", solo))
        assertNull(answer("Kursi K111", "apakah ada garansinya?", solo)) // K111's description has no warranty info
    }

    // ---------- catalogue search ----------

    @Test
    fun adaKursiJaring_searchesOtherProducts_withStatus() {
        val a = answer("Kursi K111", "Apakah ada kursi jaring?", solo, sleman)!!
        assertTrue(a.text, a.text.contains("K102") && a.text.contains("K106"))
        assertFalse("K111 berbahan kulit, bukan jaring", a.text.contains("K111"))
        assertFalse("meja tidak ikut", a.text.contains("M221"))
        assertTrue(a.text.contains("ready"))
        assertTrue(a.trace.startsWith("pencarian produk"))
    }

    @Test
    fun searchNeedsNoCodeInTheTitle() {
        assertNotNull(answer("Kursi Murah", "ada kursi mesh nggak?", solo))
    }

    @Test
    fun searchWithNothingMatching_fallsThroughToAi() {
        assertNull(answer("Kursi K111", "apakah ada kursi pink merah?", solo))
    }

    // ---------- hand-off for what cannot be answered ----------

    @Test
    fun adaPaketanDenganMeja_answersStockAndHandsOffThePackage() {
        val a = answer("Kursi K111", "Apakah ada paketan dengan meja?", solo)!!
        assertTrue(a.text.contains("READY"))
        assertTrue(a.text.contains("paketan") && a.text.contains("konfirmasi via WA"))
    }

    @Test
    fun handoffOnlyMessage_isNotAnsweredHere() {
        assertNull(answer("Kursi K111", "bisa paketan?", solo)) // nothing answerable besides the hand-off itself
    }

    @Test
    fun handoffWordsAndTextAreEditable() {
        val custom = cfg.copy(handoffWords = "borongan", handoffText = "{topik}: hubungi admin")
        val a = answer("Kursi K111", "ada borongan?", solo, config = custom)!!
        assertTrue(a.text.endsWith("borongan: hubungi admin"))
    }

    // ---------- per-store lines are editable ----------

    @Test
    fun missingStoreLine_isEditable_andNoLongerSaysTidakMenjual() {
        val a = answer("... K104", "apa ini masih ada?", sleman, solo)!!
        assertFalse(a.text.contains("tidak menjual"))
        assertTrue(a.text.contains("- Fara Creative: kosong"))
        val custom = cfg.copy(lineMissingText = "{toko}: belum ada di toko ini", lineReadyText = "{toko} -> ADA")
        val b = answer("... K104", "apa ini masih ada?", sleman, solo, config = custom)!!
        assertTrue(b.text.contains("Fara Creative: belum ada di toko ini"))
        assertTrue(b.text.contains("Fara Creative Solo -> ADA"))
    }

    @Test
    fun theUsersExactCase_k102_emptyInOneStoreReadyInTheOther() {
        val a = answer("Kursi K102", "apa ini masih ada?", solo, sleman)!!
        assertTrue(a.text.contains("- Fara Creative Solo: ready") && a.text.contains("- Fara Creative: kosong"))
        assertEquals(1, Regex("Halo kak").findAll(a.text).count())
    }
}

/** Strictness: a specific question is answered only from clauses that really mention it, else the AI decides. */
class DataStrictnessTest {
    private val infos = InfoSource.parseSections(File("../tools/info-produk.txt").readText(Charsets.UTF_8))
    private val cfg = DataAnswerConfig(enabled = true)
    private val stock = StockSource.parseSnapshot(
        """{"branch":"Solo","items":[{"nama":"K102 Kursi Standart Headrest","harga":440000,"ready":true},{"nama":"K111 Kursi Gaming Modern","harga":900000,"ready":true},{"nama":"K112 Kursi Ergonomis Putih","harga":700000,"ready":true}]}"""
    )

    private fun answer(title: String, message: String): DataAnswer? {
        val d = DataAnswerEngine.detect(message, cfg) ?: return null
        val m = StockSource.matchItemsIn(listOf(stock), "$title $message")
        return if (m.items.isEmpty()) null else DataAnswerEngine.compose(m.items, m.codes.associateWith { infos[it] }, d, cfg, m.branches)
    }

    @Test
    fun adaFootrest_answersOnlyTheFootrestClause_andNoStockLine() {
        val a = answer("Kursi K111", "apakah ada footrest?")!!
        assertEquals("Info Kursi Gaming Modern:\nFootrest lipat tarik.", a.text)
    }

    @Test
    fun loadCapacityQuestion_isNotAnsweredWithTheChairsOwnWeight() {
        assertNull(answer("Kursi K111", "kalau dipakai gaming kuat berapa kg?"))
        assertNull("K111 tidak punya data beban", answer("Kursi K111", "beban maksimalnya berapa?"))
        assertNotNull("K112 punya data beban", answer("Kursi K112", "beban maksimalnya berapa?"))
    }

    @Test
    fun adaGaransi_whenNoWarrantyInfo_goesToAi() {
        assertNull(answer("Kursi K112", "ada garansi?"))
    }

    @Test
    fun twoSpecificWords_allMustBeFound_noHalfAnswer() {
        assertNull(answer("Kursi K111", "ada footrest dan lumbar?")) // K111 has no lumbar info
        assertNotNull(answer("Kursi K102", "ada armrest dan headrest?"))
    }

    @Test
    fun bareAda_isStillAnAvailabilityQuestion() {
        assertTrue(answer("Kursi K111", "ada?")!!.text.contains("READY"))
    }

    @Test
    fun specText_startsWithCapitalLetter() {
        assertTrue(answer("Kursi K111", "bahannya apa?")!!.text.contains("Info Kursi Gaming Modern:\nKulit"))
    }
}
