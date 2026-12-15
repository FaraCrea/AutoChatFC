package com.autoresponder.fb.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Mode ketat" per platform: strict platforms answer only with a product code / extra keyword. */
class StrictGateTest {

    private val fbStrict = setOf("FACEBOOK")

    @Test
    fun parseKeywords_splitsLinesAndCommas_dedupes() {
        assertEquals(
            listOf("ready", "kursi gaming", "k102"),
            StrictGate.parseKeywords(" Ready,\nKursi Gaming ;k102\n\nready ")
        )
    }

    @Test
    fun parsePlatforms_blankIsEmpty() {
        assertTrue(StrictGate.parsePlatforms("").isEmpty())
        assertEquals(setOf("FACEBOOK", "WHATSAPP"), StrictGate.parsePlatforms("FACEBOOK, WHATSAPP"))
    }

    @Test
    fun nonStrictPlatform_alwaysAllowed() {
        assertTrue(StrictGate.allows(fbStrict, Platform.WHATSAPP, false, emptyList(), null, "halo"))
        assertTrue(StrictGate.allows(emptySet(), Platform.FACEBOOK, false, emptyList(), null, "halo"))
    }

    @Test
    fun strictPlatform_noCodeNoKeyword_blocked() {
        assertFalse(StrictGate.allows(fbStrict, Platform.FACEBOOK, false, emptyList(), "Kursi K102", "halo kak"))
        assertFalse(StrictGate.allows(fbStrict, Platform.FACEBOOK, false, listOf("ready"), null, "halo kak"))
    }

    @Test
    fun strictPlatform_stockCode_allowed() {
        assertTrue(StrictGate.allows(fbStrict, Platform.FACEBOOK, true, emptyList(), null, "halo"))
    }

    @Test
    fun strictPlatform_manualKeywordInTitleOrMessage_allowed() {
        val kw = listOf("kursi gaming", "ready")
        assertTrue(StrictGate.allows(fbStrict, Platform.FACEBOOK, false, kw, "Kursi Gaming Murah", "halo"))
        assertTrue(StrictGate.allows(fbStrict, Platform.FACEBOOK, false, kw, null, "Masih READY kak?"))
    }

    @Test
    fun emptyKeywordList_neverMatches() {
        assertFalse(StrictGate.hasKeyword(emptyList(), "judul", "pesan"))
    }

    @Test
    fun reasonIsClassifiedAsSystemSkip() {
        val e = MessageEvent(
            timestamp = 0L, contactKey = "Budi", isGroupConversation = false,
            platform = Platform.FACEBOOK, skipReason = StrictGate.REASON
        )
        assertEquals(LogKind.SYSTEM, LogClassifier.kindOf(e))
    }
}
