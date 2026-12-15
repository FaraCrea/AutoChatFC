package com.autoresponder.fb.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pins AutoChat FC's reading to what the Kasir app really uploads (stok-<idCabang>.json, plain JSON). */
class KasirFileShapeTest {

    // Real shape: "varian" omitted (not null) when absent, "kode" may be null, decimal harga, unknown extra field.
    private val sleman = """{"version":1,"updatedAt":"2026-10-01T08:00:00+07:00","branch":"Sleman","items":[
        {"kode":"K102","nama":"Kursi Hidrolik","varian":"Hitam","harga":450000,"ready":true},
        {"kode":"K102","nama":"Kursi Hidrolik","varian":"Putih","harga":450000.5,"ready":false},
        {"kode":null,"nama":"Lampu Meja","harga":75000,"ready":true},
        {"kode":"R401","nama":"Rak Buku","harga":300000,"ready":true,"fieldBaru":123}]}"""
    private val solo = """{"version":1,"updatedAt":"2026-10-19T09:00:00+07:00","branch":"Solo","items":[
        {"kode":"K102","nama":"Kursi Hidrolik","varian":"Hitam","harga":455000,"ready":false}]}"""

    private fun snap(json: String) = StockSource.parseSnapshot(json)

    @Test
    fun parser_acceptsOmittedVarian_nullKode_decimalHarga_andUnknownFields() {
        val items = snap(sleman).items
        assertEquals(4, items.size)
        assertNull(items[2].varian)
        assertNull(items[2].kode)
        assertEquals(450000.5, items[1].harga, 0.0)
        assertEquals("R401", items[3].kode)
        assertEquals(true, items[3].ready)
    }

    @Test
    fun updatedAt_isNeverShownToTheAi() {
        val r = StockSource.buildLookup(listOf(snap(sleman)), "Kursi K102", "masih ada?")
        assertFalse(r.text.contains("2026-10-01"))
        assertFalse(r.text.contains("diperbarui"))
        assertTrue(r.text.contains("terlambat"))
    }

    @Test
    fun sameCodeInTwoBranches_reportedPerBranch_neverPickedSilently() {
        val r = StockSource.buildLookup(listOf(snap(sleman), snap(solo)), "Kursi Hidrolik K102", "ready?")
        assertTrue(r.text.contains("2 cabang"))
        assertTrue(r.text.contains("PER CABANG"))
        assertTrue(r.text.contains("cabang Sleman") && r.text.contains("cabang Solo"))
        assertTrue(r.text.contains("Rp455000"))
        assertEquals(listOf("K102"), r.matchedCodes)
    }

    @Test
    fun codeNotInAnyFile_isUnknown_notWordMatchedToAnotherProduct() {
        // "J900" (e.g. a service item) is not in the files; the title also contains "Kursi" which WOULD
        // word-match Kursi Hidrolik — that must NOT be answered as if it were the same product.
        val r = StockSource.buildLookup(listOf(snap(sleman)), "Jasa Servis Kursi J900", "apa ini masih ada?")
        assertTrue(r.text.contains("J900") && r.text.contains("tidak diketahui"))
        assertFalse(r.text.contains("Kursi Hidrolik"))
        assertFalse(r.text.contains("450000"))
        assertTrue(r.matchedCodes.isEmpty())
    }

    @Test
    fun codeLessTitle_stillFallsBackToWordMatch() {
        val r = StockSource.buildLookup(listOf(snap(sleman)), "Rak Buku Murah", "ada?")
        assertTrue(r.text.contains("Rak Buku"))
    }

    @Test
    fun nullKode_neverMatchesByCode() {
        val items = snap(sleman).items
        assertTrue(StockSource.findByKode(items, "Lampu Meja null").isEmpty())
    }
}

/** Real production shape (checked 2026-10-19): NO "kode" field at all, code leads the product name. */
class KasirRealFileTest {

    private val file = """{"version":1,"updatedAt":"2026-10-19T23:05:32+07:00","branch":"Fara Creative Solo","items":[
        {"nama":"K101 Kursi Standart","harga":340000,"ready":true},
        {"nama":"K102 Kursi Standart Headrest","harga":440000,"ready":true},
        {"nama":"K103 Kursi Premium Black","harga":500000,"ready":false},
        {"nama":"Servis Kursi","harga":50000,"ready":true}]}"""
    private val file2 = """{"version":1,"updatedAt":"2026-10-19T23:05:28+07:00","branch":"Fara Creative","items":[
        {"nama":"K102 Kursi Standart Headrest","harga":440000,"ready":false}]}"""

    @Test
    fun codeIsTakenFromNameWhenKodeFieldMissing() {
        val items = StockSource.parseSnapshot(file).items
        assertEquals("K101", items[0].kode)
        assertEquals("K103", items[2].kode)
        assertNull(items[3].kode) // no code-looking word
    }

    @Test
    fun titleCodeMatchesNamePrefixedProduct_acrossBothBranches() {
        val r = StockSource.buildLookup(
            listOf(StockSource.parseSnapshot(file), StockSource.parseSnapshot(file2)),
            "Muhammad Iqbal to Muhammad · Kursi Hidrolik / Kursi Kerja Minimalis K102", "Apa ini masih ada?"
        )
        assertEquals(listOf("K102"), r.matchedCodes)
        assertTrue(r.text.contains("2 cabang") && r.text.contains("PER CABANG"))
        assertTrue(r.text.contains("cabang Fara Creative Solo") && r.text.contains("cabang Fara Creative |"))
        assertFalse(r.text.contains("K101") || r.text.contains("K103"))
    }

    @Test
    fun explicitKodeWinsOverNameCode() {
        val items = StockSource.parseSnapshot(
            """{"branch":"S","items":[{"kode":"ZZ900","nama":"K555 Sesuatu","harga":1,"ready":true}]}"""
        ).items
        assertEquals("ZZ900", items[0].kode)
    }
}

class KasirSuffixCodeTest {
    private val snap = StockSource.parseSnapshot(
        """{"branch":"S","items":[
        {"nama":"K103 Kursi Premium Black","harga":500000,"ready":true},
        {"nama":"K103B Kursi Premium Black Butterfly","harga":600000,"ready":false},
        {"nama":"M221B Meja Gaming 100CM","harga":700000,"ready":true}]}"""
    )

    @Test
    fun suffixLetterCodesAreRecognised() {
        assertEquals(listOf("K103", "K103B", "M221B"), snap.items.map { it.kode })
    }

    @Test
    fun k103_and_k103b_areDifferentProducts() {
        val r = StockSource.buildLookup(listOf(snap), "Kursi Premium K103B", "ready?")
        assertEquals(listOf("K103B"), r.matchedCodes)
        assertTrue(r.text.contains("Butterfly") && r.text.contains("kosong"))
        assertFalse(r.text.contains("Rp500000"))
    }
}
