package com.autoresponder.fb.data

import com.autoresponder.fb.data.AiReplier.Outcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The template / answer-from-data platforms are separate from the AI platforms (null = same, for old configs). */
class PlainPlatformsTest {

    private val old = AiConfig(platforms = listOf("FACEBOOK"), templateEnabled = true)

    @Test
    fun nullPlainPlatforms_followsAiPlatforms() {
        assertEquals(listOf("FACEBOOK"), old.plainPlatformList())
        assertTrue(AiReplier.templateOutcome(old, Platform.FACEBOOK, false, "tanya apa saja") is Outcome.Reply)
        assertTrue(AiReplier.templateOutcome(old, Platform.WHATSAPP, false, "tanya apa saja") is Outcome.NotApplicable)
    }

    @Test
    fun separatePlainPlatforms_templateUsesThem_notTheAiList() {
        val cfg = old.copy(plainPlatforms = listOf("WHATSAPP"))
        assertTrue(AiReplier.templateOutcome(cfg, Platform.WHATSAPP, false, "tanya apa saja") is Outcome.Reply)
        assertTrue(AiReplier.templateOutcome(cfg, Platform.FACEBOOK, false, "tanya apa saja") is Outcome.NotApplicable)
    }

    @Test
    fun platformActive_aiNeedsToggleAndKey_plainNeedsTemplateOrData() {
        // AI ticked on WA but AI off / no key: not active through AI
        val aiOffNoKey = AiConfig(enabled = false, platforms = listOf("WHATSAPP"), templateEnabled = false, plainPlatforms = emptyList())
        assertFalse(PlatformActivity.isActive(Platform.WHATSAPP, emptyList(), aiOffNoKey))
        val aiOn = AiConfig(enabled = true, keys = listOf(AiKey("a", "k")), platforms = listOf("WHATSAPP"), templateEnabled = false, plainPlatforms = emptyList())
        assertTrue(PlatformActivity.isActive(Platform.WHATSAPP, emptyList(), aiOn))
        // template ticked only through plainPlatforms
        val plain = AiConfig(platforms = emptyList(), templateEnabled = true, plainPlatforms = listOf("TELEGRAM"))
        assertTrue(PlatformActivity.isActive(Platform.TELEGRAM, emptyList(), plain))
        assertFalse(PlatformActivity.isActive(Platform.FACEBOOK, emptyList(), plain))
    }

    @Test
    fun withPlainRepliesFrom_keepsAiPart() {
        val mine = AiConfig(enabled = true, keys = listOf(AiKey("a", "k")), model = "m1", aiFirst = true, stockUrls = "old")
        val backup = AiConfig(
            enabled = false, keys = emptyList(), model = "m2", stockUrls = "https://x", stockPassphrase = "p",
            infoUrl = "https://i", templateEnabled = false, fallbackText = "tpl",
            data = DataAnswerConfig(enabled = true), platforms = listOf("WHATSAPP")
        )
        val r = mine.withPlainRepliesFrom(backup)
        // AI part untouched
        assertTrue(r.enabled); assertEquals(1, r.keys.size); assertEquals("m1", r.model); assertTrue(r.aiFirst)
        // plain part from the backup (plainPlatforms null in backup -> its platforms)
        assertEquals("https://x", r.stockUrls); assertEquals("p", r.stockPassphrase); assertEquals("https://i", r.infoUrl)
        assertFalse(r.templateEnabled); assertEquals("tpl", r.fallbackText); assertTrue(r.data.enabled)
        assertEquals(listOf("WHATSAPP"), r.plainPlatformList())
    }

    @Test
    fun whyNoReply_namesBothPages() {
        val cfg = AiConfig(platforms = emptyList(), plainPlatforms = emptyList())
        val why = AiReplier.whyNoReply(cfg, Platform.WHATSAPP, false)!!
        assertTrue(why.contains("Balasan AI") && why.contains("Balasan Tanpa AI"))
    }
}

class MarketplaceTitleTest {
    @Test
    fun bothMarketplaceLayouts_areRecognised() {
        assertTrue(PlatformActivity.isMarketplaceTitle("Deva Rizky to Deva · Meja Belajar Bagus"))
        assertTrue(PlatformActivity.isMarketplaceTitle("Rudi · Kursi Gaming Baru Harga Terjangkau Baru K120: Rudi Hartono"))
        assertFalse(PlatformActivity.isMarketplaceTitle("Grup Keluarga"))
        assertFalse(PlatformActivity.isMarketplaceTitle(null))
    }
}

class CodeQuestionTest {
    private val cfg = DataAnswerConfig(enabled = true)

    @Test
    fun codePlusAda_isAnAvailabilityQuestion() {
        for (msg in listOf("K120 ada?", "ada K120?", "K120 masih ada?", "K120 apakah ada?", "K120 ready?")) {
            val d = DataAnswerEngine.detect(msg, cfg)
            assertTrue("$msg -> $d", d != null && DataAnswerEngine.Need.AVAILABILITY in d.needs)
        }
    }

    @Test
    fun codeIsNotATopicWord() {
        val d = DataAnswerEngine.detect("K120 ada?", cfg)!!
        assertFalse(DataAnswerEngine.Need.SPEC in d.needs)
    }
}

class LogResultTest {
    private fun ev(reply: String?, reason: String?) =
        MessageEvent(timestamp = 1L, platform = Platform.FACEBOOK, contactKey = "x", isGroupConversation = false, matchedRuleId = null, matchedTriggerText = reply, skipReason = reason)

    @Test
    fun resultChips_splitOkFailSystem() {
        val list = listOf(ev("[DATA/x] hi", null), ev(null, "Tidak ada rule yang cocok"), ev(null, "Mode ketat: diam"))
        val c = LogClassifier.resultCounts(list)
        assertEquals(3, c[LogResult.ALL]); assertEquals(1, c[LogResult.OK]); assertEquals(1, c[LogResult.FAIL]); assertEquals(1, c[LogResult.SYSTEM])
        assertEquals(1, LogClassifier.applyResult(list, LogResult.FAIL).size)
    }

    @Test
    fun onDay_keepsOnlyThatCalendarDay() {
        val day = LogClassifier.startOfDay(1_700_000_000_000L)
        val inside = ev(null, "a").copy(timestamp = day + 1000)
        val outside = ev(null, "a").copy(timestamp = day + 90_000_000L)
        assertEquals(listOf(inside), LogClassifier.onDay(listOf(inside, outside), day))
    }
}

class StockDescribeTest {
    @Test
    fun describeAll_listsEveryProduct_notJustTwelve() {
        val items = (1..30).map { StockSource.Item("Produk $it", null, 100000.0 + it, it % 2 == 0, "Sleman", "K${100 + it}") }
        val text = StockSource.describeSnapshots(listOf(StockSource.Snapshot("Sleman", "2026-11-09", items)))
        assertTrue(text.contains("30 produk (15 ready, 15 kosong)"))
        for (it in items) assertTrue(text.contains(it.kode!!))
    }
}
