package com.autoresponder.fb.ui

import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.lifecycleScope
import com.autoresponder.fb.data.DayCount
import com.autoresponder.fb.data.HourCount
import com.autoresponder.fb.data.PlatformCount
import com.autoresponder.fb.data.StatsRepository
import com.autoresponder.fb.data.StatsSnapshot
import com.autoresponder.fb.databinding.ActivityStatisticsBinding
import kotlinx.coroutines.launch

private val DAY_NAMES = arrayOf("Minggu", "Senin", "Selasa", "Rabu", "Kamis", "Jumat", "Sabtu")

class StatisticsActivity : LockProtectedActivity() {

    private lateinit var binding: ActivityStatisticsBinding
    private lateinit var statsRepository: StatsRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityStatisticsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        statsRepository = StatsRepository(applicationContext)

        binding.radioRange.setOnCheckedChangeListener { _, _ -> loadStats() }
        binding.buttonResetStats.setOnClickListener { confirmReset() }

        loadStats()

        binding.scrollStats.post { binding.scrollStats.scrollTo(0, 0) }
    }

    private fun selectedRangeDays(): Int? = when (binding.radioRange.checkedRadioButtonId) {
        binding.rangeButton7.id -> 7
        binding.rangeButton30.id -> 30
        binding.rangeButton90.id -> 90
        else -> null
    }

    private fun loadStats() {
        lifecycleScope.launch {
            val snapshot = statsRepository.snapshot(selectedRangeDays())
            render(snapshot)
        }
    }

    private fun render(s: StatsSnapshot) {
        binding.valTotalReplies.text = s.totalReplies.toString()
        binding.valMessagesReceived.text = s.messagesReceived.toString()
        binding.valResponseRate.text = "${s.responseRatePercent}%"
        binding.valRepliesToday.text = s.repliesToday.toString()
        // Used to show only a count, with no way to tell WHICH day it was.
        binding.valBestDay.text = s.bestDay?.let { best ->
            val head = "${best.cnt}x"
            android.text.SpannableString("$head\n${best.day}").apply {
                setSpan(android.text.style.RelativeSizeSpan(0.55f), head.length, length, 0)
            }
        } ?: "-"
        binding.valTimeSaved.text = formatDuration(s.timeSavedSeconds)
        binding.valUniqueContacts.text = s.uniqueContacts.toString()
        binding.valActiveRules.text = s.activeRules.toString()
        binding.valDayStreak.text = s.dayStreak.toString()

        binding.textRepliesPerDay.text = formatDayCounts(s.repliesPerDay)
        binding.textByDayOfWeek.text = formatDayOfWeek(s.repliesByDayOfWeek)
        binding.textByHour.text = formatHourCounts(s.repliesByHour)

        val total = s.individualCount + s.groupCount
        binding.textDistribution.text = if (total == 0) {
            "Belum ada data"
        } else {
            "Pribadi: ${s.individualCount} (${s.individualCount * 100 / total}%)\n" +
                "Grup/Marketplace: ${s.groupCount} (${s.groupCount * 100 / total}%)"
        }

        binding.textByPlatform.text = formatPlatformCounts(s.repliesByPlatform)

        binding.textTopContacts.text = if (s.topContacts.isEmpty()) {
            "Belum ada data"
        } else {
            s.topContacts.joinToString("\n") { "${it.contactKey} — ${it.cnt}x" }
        }

        binding.textTopRules.text = if (s.topRules.isEmpty()) {
            "Belum ada data"
        } else {
            s.topRules.joinToString("\n") { "${it.matchedTriggerText ?: "(rule dihapus)"} — ${it.cnt}x" }
        }

        binding.textCommonTriggers.text = if (s.topRules.isEmpty()) {
            "Belum ada data"
        } else {
            // Shown as a share of all replies so it adds something the "Rule teratas" list doesn't.
            s.topRules.joinToString("\n") {
                val share = if (s.totalReplies > 0) it.cnt * 100 / s.totalReplies else 0
                "\"${it.matchedTriggerText ?: "?"}\" — $share% dari semua balasan"
            }
        }
    }

    private fun formatDayCounts(days: List<DayCount>): String {
        if (days.isEmpty()) return "Belum ada data"
        return days.takeLast(14).joinToString("\n") { "${it.day}: ${it.cnt}x" }
    }

    private fun formatDayOfWeek(days: List<DayCount>): String {
        if (days.isEmpty()) return "Belum ada data"
        return days.joinToString("\n") { entry ->
            val index = entry.day.toIntOrNull() ?: 0
            "${DAY_NAMES.getOrElse(index) { entry.day }}: ${entry.cnt}x"
        }
    }

    private fun formatHourCounts(hours: List<HourCount>): String {
        if (hours.isEmpty()) return "Belum ada data"
        return hours.joinToString("\n") { "${it.hour}:00 — ${it.cnt}x" }
    }

    private fun formatPlatformCounts(platforms: List<PlatformCount>): String {
        if (platforms.isEmpty()) return "Belum ada data"
        val total = platforms.sumOf { it.cnt }
        return platforms.joinToString("\n") {
            "${platformLabel(it.platform)}: ${it.cnt} (${if (total > 0) it.cnt * 100 / total else 0}%)"
        }
    }

    private fun platformLabel(platform: com.autoresponder.fb.data.Platform): String = when (platform) {
        com.autoresponder.fb.data.Platform.FACEBOOK -> "Facebook Messenger"
        com.autoresponder.fb.data.Platform.WHATSAPP -> "WhatsApp"
        com.autoresponder.fb.data.Platform.TELEGRAM -> "Telegram"
        com.autoresponder.fb.data.Platform.INSTAGRAM -> "Instagram"
    }

    private fun formatDuration(totalSeconds: Int): String {
        if (totalSeconds < 60) return "${totalSeconds} dtk"
        val minutes = totalSeconds / 60
        if (minutes < 60) return "${minutes} mnt"
        val hours = minutes / 60
        val remainingMinutes = minutes % 60
        return "${hours} jam ${remainingMinutes} mnt"
    }

    // Tracked and dismissed in onDestroy() so rotating the screen while this dialog is open
    // can't leak its window (WindowLeaked).
    private var resetDialog: AlertDialog? = null

    private fun confirmReset() {
        resetDialog = AlertDialog.Builder(this)
            .setTitle("Reset statistik?")
            .setMessage("Semua data statistik (jumlah balasan, kontak, dll) akan dihapus permanen. Rule tidak akan terhapus.")
            .setPositiveButton("Reset") { _, _ ->
                lifecycleScope.launch {
                    statsRepository.reset()
                    loadStats()
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        resetDialog?.dismiss()
    }
}
