package com.autoresponder.fb.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Locale

/** The exact kinds of lines seen in a real Aktivitas Terakhir screen, sorted into the right chips. */
class LogClassifierTest {

    private var id = 0L
    private fun ev(
        contact: String, platform: Platform = Platform.FACEBOOK, replied: String? = null, skip: String? = null, rule: Long? = null
    ) = MessageEvent(
        id = ++id, timestamp = 1_000_000L * id, contactKey = contact, isGroupConversation = false,
        matchedRuleId = rule, matchedTriggerText = replied, platform = platform, skipReason = skip
    )

    // real lines
    private val ruleReplied = ev("Muhammad Iqbal", replied = "apa ini masih ada?", rule = 5)
    private val aiReplied = ev("Std Kirian", replied = "[AI/Akun 1] Ready kak 😊", rule = AI_RULE_ID)
    private val aiAdmin = ev("Std Kirian", replied = "[AI→admin/Akun 1] Halo kak, detailnya akan dibantu cek admin", rule = AI_RULE_ID)
    private val dataReplied = ev("Budi", replied = "[DATA/DATA] Halo kak, Kursi READY ya", rule = AI_RULE_ID)
    private val templateReplied = ev("Sari", replied = "[TEMPLATE/TEMPLATE] Halo kak, detailnya akan dibantu cek admin", rule = AI_RULE_ID)

    private val noRule = ev("Std Kirian", skip = "Tidak ada rule yang cocok dengan isi pesan · alasan: platform Facebook belum DICENTANG (teks diterima: \"itu dilem brarti ya kak\")")
    private val noRuleWa = ev("+62 856-4206-3416", Platform.WHATSAPP, skip = "Tidak ada rule untuk platform/kontak ini (teks diterima: \"jadi kak\")")
    private val aiFailed = ev("Std Kirian", skip = "AI gagal: Semua API key sedang kena limit (teks diterima: \"x\")")
    private val sendFailed = ev("Std Kirian", skip = "GAGAL kirim balasan AI (notifikasi kedaluwarsa/dibatalkan)")

    private val noReplyButton = ev("WhatsApp Business", Platform.WHATSAPP, skip = "Notifikasi tidak ada tombol balas (RemoteInput)")
    private val inFlight = ev("+62 856-4206-3416", Platform.WHATSAPP, skip = "Pesan lain dari kontak ini masih diproses, pesan ini dilewati")
    private val smallTalk = ev("Aji TMD", Platform.WHATSAPP, skip = "Pesan basa-basi/emoji, tidak dibalas")
    private val ignored = ev("Spam", skip = "Kontak di-ignore (global ignore list)")
    private val loopGuard = ev("Bot", skip = "Diblokir proteksi loop (sudah 20 balasan dalam 60 menit)")

    private val all = listOf(
        ruleReplied, aiReplied, aiAdmin, dataReplied, templateReplied,
        noRule, noRuleWa, aiFailed, sendFailed, noReplyButton, inFlight, smallTalk, ignored, loopGuard
    )

    @Test
    fun repliedLines_areSortedByWhoAnswered() {
        assertEquals(LogKind.RULE, LogClassifier.kindOf(ruleReplied))
        assertEquals(LogKind.AI, LogClassifier.kindOf(aiReplied))
        assertEquals("AI yang menjawab 'cek admin' tetap AI", LogKind.AI, LogClassifier.kindOf(aiAdmin))
        assertEquals(LogKind.DATA, LogClassifier.kindOf(dataReplied))
        assertEquals(LogKind.TEMPLATE, LogClassifier.kindOf(templateReplied))
    }

    @Test
    fun realMessagesWithoutAnAnswer_areNotRepliedAndWorthALook() {
        listOf(noRule, noRuleWa, aiFailed, sendFailed).forEach {
            assertEquals(it.skipReason, LogKind.NOT_REPLIED, LogClassifier.kindOf(it))
        }
    }

    @Test
    fun onPurposeSkips_areSystemNoise() {
        listOf(noReplyButton, inFlight, smallTalk, ignored, loopGuard).forEach {
            assertEquals(it.skipReason, LogKind.SYSTEM, LogClassifier.kindOf(it))
        }
    }

    @Test
    fun chips_showTheRightLines() {
        fun shown(f: LogFilter) = LogClassifier.apply(all, f)
        assertEquals(all.size, shown(LogFilter.ALL).size)
        assertEquals(listOf(ruleReplied, aiReplied, aiAdmin, dataReplied, templateReplied), shown(LogFilter.REPLIED))
        assertEquals(listOf(ruleReplied), shown(LogFilter.RULE))
        assertEquals(listOf(aiReplied, aiAdmin), shown(LogFilter.AI))
        assertEquals(listOf(dataReplied), shown(LogFilter.DATA))
        assertEquals(listOf(templateReplied), shown(LogFilter.TEMPLATE))
        assertEquals(listOf(noRule, noRuleWa, aiFailed, sendFailed), shown(LogFilter.NOT_REPLIED))
        assertEquals(listOf(noReplyButton, inFlight, smallTalk, ignored, loopGuard), shown(LogFilter.SYSTEM))
    }

    @Test
    fun everyLineBelongsToExactlyOneKindChip() {
        val kindChips = listOf(LogFilter.RULE, LogFilter.AI, LogFilter.DATA, LogFilter.TEMPLATE, LogFilter.NOT_REPLIED, LogFilter.SYSTEM)
        all.forEach { e -> assertEquals(1, kindChips.count { it.matches(LogClassifier.kindOf(e)) }) }
    }

    @Test
    fun counts_matchTheChips() {
        val c = LogClassifier.counts(all)
        assertEquals(14, c[LogFilter.ALL])
        assertEquals(5, c[LogFilter.REPLIED])
        assertEquals(4, c[LogFilter.NOT_REPLIED])
        assertEquals(5, c[LogFilter.SYSTEM])
    }

    @Test
    fun platformAndSearch_narrowBeforeCounting() {
        val wa = LogClassifier.narrow(all, Platform.WHATSAPP, "")
        assertEquals(listOf(noRuleWa, noReplyButton, inFlight, smallTalk), wa)
        assertEquals(1, LogClassifier.counts(wa)[LogFilter.NOT_REPLIED])
        assertEquals(5, LogClassifier.narrow(all, null, "STD KIRIAN").size)           // by contact, any case
        assertEquals(1, LogClassifier.narrow(all, null, "RemoteInput").size)           // by reason text
        assertEquals(listOf(dataReplied), LogClassifier.narrow(all, null, "kursi ready"))   // by reply text
        assertTrue(LogClassifier.narrow(all, Platform.TELEGRAM, "").isEmpty())
    }

    @Test
    fun textLines_areUnchanged() {
        val tf = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)
        assertTrue(LogClassifier.header(ruleReplied, tf).contains("Facebook · Muhammad Iqbal"))
        assertEquals("✓ Dibalas: \"apa ini masih ada?\"", LogClassifier.status(ruleReplied))
        assertTrue(LogClassifier.status(noRule).startsWith("✗ Tidak dibalas: Tidak ada rule yang cocok"))
        assertFalse(LogClassifier.status(noRule).contains("✓"))
    }
}
