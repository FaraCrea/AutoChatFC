package com.autoresponder.fb.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class StockSourceTest {

    private fun items(json: String) = StockSource.parseSnapshot(json).items

    @Test
    fun newFormat_readyBoolean() {
        val list = items(
            """{"version":1,"updatedAt":"x","branch":"Sleman","items":[
            {"nama":"A","varian":"Hitam","harga":450000,"ready":true},
            {"nama":"B","varian":null,"harga":100000,"ready":false}]}"""
        )
        assertEquals(true, list[0].ready)
        assertEquals("Hitam", list[0].varian)
        assertEquals(false, list[1].ready)
        assertNull(list[1].varian)
        assertEquals("ready", StockSource.availabilityLabel(list[0].ready))
        assertEquals("kosong", StockSource.availabilityLabel(list[1].ready))
    }

    @Test
    fun newFormat_readyWinsOverLegacyStok() {
        val list = items("""{"branch":"S","items":[{"nama":"A","harga":1,"ready":false,"stok":9}]}""")
        assertEquals(false, list[0].ready)
    }

    @Test
    fun legacyFormat_stokMappedToReady() {
        val list = items(
            """{"branch":"S","items":[
            {"nama":"pos","harga":1,"stok":3},
            {"nama":"nol","harga":1,"stok":0},
            {"nama":"neg","harga":1,"stok":-2},
            {"nama":"null","harga":1,"stok":null}]}"""
        )
        assertEquals(true, list[0].ready)
        assertEquals(false, list[1].ready)
        assertEquals(false, list[2].ready)
        assertEquals(true, list[3].ready) // stock not tracked -> ready
    }

    @Test
    fun neitherField_isUnknown() {
        val list = items("""{"branch":"S","items":[{"nama":"A","harga":1}]}""")
        assertNull(list[0].ready)
        assertEquals("ketersediaan tidak diketahui", StockSource.availabilityLabel(null))
    }

    @Test
    fun promptLine_neverContainsStockCount() {
        val list = items("""{"branch":"S","items":[{"nama":"A","harga":5,"stok":37}]}""")
        val line = "- ${list[0].nama} | harga Rp${list[0].harga.toLong()} | ${StockSource.availabilityLabel(list[0].ready)}"
        assertFalse(line.contains("37"))
    }
}
