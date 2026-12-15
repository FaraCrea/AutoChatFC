package com.autoresponder.fb.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPickerTest {

    // Names taken from the user's real dropdown screenshot plus typical extras.
    private val raw = listOf(
        "gemini-2.5-flash", "gemini-2.5-flash-image", "gemini-2.5-flash-lite", "gemini-2.5-flash-preview-tts",
        "gemini-3-flash-preview", "gemini-3.1-flash-image", "gemini-3.1-flash-image-preview",
        "gemini-2.5-pro", "gemini-flash-latest", "gemini-flash-lite-latest",
        "gemini-2.5-flash-native-audio-preview-09-2025", "gemini-embedding-001", "gemini-2.0-flash-exp"
    )

    @Test
    fun curate_dropsImageTtsAudioEmbeddingExperimental() {
        val ids = GeminiClient.curate(raw).map(GeminiClient::idOf)
        assertTrue(ids.none { it.contains("image") || it.contains("tts") || it.contains("audio") || it.contains("embedding") || it.contains("exp") })
        assertTrue(ids.containsAll(listOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-3-flash-preview", "gemini-2.5-pro")))
    }

    @Test
    fun curate_ordersLiteFirst_thenFlash_thenPro_aliasesOnTopOfTier() {
        val ids = GeminiClient.curate(raw).map(GeminiClient::idOf)
        assertEquals("gemini-flash-lite-latest", ids.first())
        assertTrue(ids.indexOf("gemini-2.5-flash-lite") < ids.indexOf("gemini-flash-latest"))
        assertTrue(ids.indexOf("gemini-flash-latest") < ids.indexOf("gemini-2.5-pro"))
        assertTrue("jauh lebih ringkas dari ${raw.size}", ids.size <= 8)
    }

    @Test
    fun labelsAndIdParsing() {
        val shown = GeminiClient.curate(listOf("gemini-2.5-flash-lite"))
        assertEquals(1, shown.size)
        assertTrue(shown[0].contains("hemat"))
        assertEquals("gemini-2.5-flash-lite", GeminiClient.idOf(shown[0]))
        assertEquals("gemini-2.5-flash", GeminiClient.idOf("gemini-2.5-flash")) // bare id also accepted
    }

    @Test
    fun latestAlias_forFallbackOn404() {
        assertEquals("gemini-flash-lite-latest", GeminiClient.latestAliasFor("gemini-2.5-flash-lite"))
        assertEquals("gemini-flash-latest", GeminiClient.latestAliasFor("gemini-3-flash-preview"))
        assertEquals("gemini-pro-latest", GeminiClient.latestAliasFor("gemini-2.5-pro"))
        assertNull(GeminiClient.latestAliasFor("gemini-flash-latest"))
        assertFalse(GeminiClient.latestAliasFor("gemini-2.5-flash") == "gemini-2.5-flash")
    }
}

class FriendlyTitleTest {
    @Test
    fun readableTitles_neverJustAnId() {
        assertEquals("Flash-Lite · terbaru otomatis (disarankan)", GeminiClient.friendlyTitle("gemini-flash-lite-latest"))
        assertEquals("Flash · terbaru otomatis", GeminiClient.friendlyTitle("gemini-flash-latest"))
        assertEquals("Flash-Lite 2.5 · hemat limit & cepat", GeminiClient.friendlyTitle("gemini-2.5-flash-lite"))
        assertEquals("Flash 3 (pratinjau) · lebih pintar", GeminiClient.friendlyTitle("gemini-3-flash-preview"))
        assertEquals("Pro 2.5 · paling pintar, limit gratis kecil", GeminiClient.friendlyTitle("gemini-2.5-pro"))
        assertEquals("gemma-3-27b-it", GeminiClient.friendlyTitle("gemma-3-27b-it")) // unknown family: show the id
    }

    @Test
    fun curateIds_matchesCuratedDisplayOrder() {
        val raw = listOf("gemini-2.5-flash", "gemini-2.5-flash-image", "gemini-flash-lite-latest", "gemini-2.5-pro")
        assertEquals(GeminiClient.curate(raw).map(GeminiClient::idOf), GeminiClient.curateIds(raw))
        assertEquals(listOf("gemini-flash-lite-latest", "gemini-2.5-flash", "gemini-2.5-pro"), GeminiClient.curateIds(raw))
    }
}
