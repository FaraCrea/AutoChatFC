package com.autoresponder.fb.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.app.DatePickerDialog
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autoresponder.fb.R
import com.autoresponder.fb.data.LogClassifier
import com.autoresponder.fb.data.LogFilter
import com.autoresponder.fb.data.LogKind
import com.autoresponder.fb.data.LogRange
import com.autoresponder.fb.data.LogResult
import com.autoresponder.fb.data.MessageEvent
import com.autoresponder.fb.data.Platform
import com.autoresponder.fb.data.PlatformActivity
import com.autoresponder.fb.data.RuleRepository
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.data.StatsRepository
import com.autoresponder.fb.data.aiConfig
import com.autoresponder.fb.databinding.ActivityActivityLogBinding
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

// A filter shows many fewer lines than were loaded, so load far more than the old 50.
private const val LOG_LIMIT = 300
private const val MENU_COPY = 1
private const val MENU_REFRESH = 2

/**
 * Aktivitas Terakhir. Screen = two compact rows (Berhasil / Gagal / Sistem chips, then search + Filter) so the list
 * gets the room; the Filter sheet refines by reply kind, platform and time (hari ini / 7 hari / one chosen date).
 * Lines are grouped under a header per day and carry their full date + time; tap a line for its full detail.
 * Platforms with nothing switched on (no enabled rule, no AI/data/template) are not logged and their old
 * unreplied lines are hidden; picking such a platform explains why.
 */
class ActivityLogActivity : LockProtectedActivity() {

    private lateinit var binding: ActivityActivityLogBinding
    private lateinit var statsRepository: StatsRepository
    private lateinit var repository: RuleRepository
    private lateinit var settings: SettingsPrefs
    private val timeFormat = SimpleDateFormat("dd MMM HH:mm:ss", Locale("id", "ID"))
    private val fullFormat = SimpleDateFormat("EEEE, d MMM yyyy HH:mm:ss", Locale("id", "ID"))
    private val dayPickedFormat = SimpleDateFormat("d MMM yyyy", Locale("id", "ID"))

    private var allEvents: List<MessageEvent> = emptyList()
    private var inactive: Set<Platform> = emptySet()
    private var resultFilter = LogResult.ALL
    private var kindFilter = LogFilter.ALL
    private var platformFilter: Platform? = null
    private var rangeFilter = LogRange.ALL
    private var customDay: Long? = null
    private var query = ""
    private var shownCount = 0

    private val resultChips = LinkedHashMap<LogResult, Chip>()
    private val sheetKinds = listOf(LogFilter.ALL, LogFilter.RULE, LogFilter.AI, LogFilter.DATA, LogFilter.TEMPLATE)
    private val sheetPlatforms = listOf<Platform?>(null, Platform.FACEBOOK, Platform.WHATSAPP, Platform.TELEGRAM, Platform.INSTAGRAM)
    private val adapter = LogAdapter()

    private sealed class Row {
        data class Header(val label: String, val count: Int) : Row()
        data class Item(val event: MessageEvent) : Row()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityActivityLogBinding.inflate(layoutInflater)
        setContentView(binding.root)
        title = "Aktivitas Terakhir"

        statsRepository = StatsRepository(applicationContext)
        repository = RuleRepository(applicationContext)
        settings = SettingsPrefs(applicationContext)

        binding.recyclerActivityLog.layoutManager = LinearLayoutManager(this)
        binding.recyclerActivityLog.adapter = adapter

        LogResult.values().forEach { r ->
            val chip = chip(r.label, r == resultFilter) {
                resultFilter = r
                render()
            }
            resultChips[r] = chip
            binding.rowKindChips.addView(chip)
        }

        binding.editSearchLog.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString().orEmpty()
                binding.buttonClearSearch.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                render()
            }
        })
        binding.buttonClearSearch.setOnClickListener { binding.editSearchLog.setText("") }
        binding.buttonFilterLog.setOnClickListener { showFilterSheet() }
        loadLog()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, MENU_COPY, 0, "Salin").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
        menu.add(0, MENU_REFRESH, 1, "Muat ulang").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        MENU_COPY -> { copyVisible(); true }
        MENU_REFRESH -> { loadLog(); true }
        else -> super.onOptionsItemSelected(item)
    }

    private fun platformIcon(p: Platform): Int = when (p) {
        Platform.FACEBOOK -> R.drawable.ic_platform_facebook
        Platform.WHATSAPP -> R.drawable.ic_platform_whatsapp
        Platform.TELEGRAM -> R.drawable.ic_platform_telegram
        Platform.INSTAGRAM -> R.drawable.ic_platform_instagram
    }

    /** Chip text for a platform: the logo carries the name, so only "Semua" and the "nonaktif" note are words. */
    private fun platformChipLabel(p: Platform?): String = when {
        p == null -> "Semua"
        p in inactive -> "nonaktif"
        else -> ""
    }

    private fun loadLog() {
        lifecycleScope.launch {
            allEvents = statsRepository.recentEvents(LOG_LIMIT)
            inactive = PlatformActivity.inactivePlatforms(repository.getEnabledRules(), settings.aiConfig)
            render()
        }
    }

    private fun activeFilterCount(): Int =
        (if (kindFilter != LogFilter.ALL) 1 else 0) + (if (platformFilter != null) 1 else 0) +
            (if (rangeFilter != LogRange.ALL || customDay != null) 1 else 0)

    /** Hides inactive platforms' unreplied lines, applies time + platform + search + reply kind, counts, then the result chip. */
    private fun render() {
        val now = System.currentTimeMillis()
        val base = LogClassifier.hideInactive(allEvents, inactive)
        val visible = customDay?.let { LogClassifier.onDay(base, it) } ?: LogClassifier.withinRange(base, rangeFilter, now)
        val narrowed = LogClassifier.apply(LogClassifier.narrow(visible, platformFilter, query), kindFilter)
        val counts = LogClassifier.resultCounts(narrowed)
        resultChips.forEach { (r, chip) ->
            chip.text = "${r.label} (${counts[r] ?: 0})"
            chip.isChecked = r == resultFilter
        }
        val n = activeFilterCount()
        binding.buttonFilterLog.text = if (n > 0) "Filter ($n)" else "Filter"

        val inactiveNote = platformFilter?.takeIf { it in inactive }
        binding.textPlatformInactive.visibility = if (inactiveNote != null) View.VISIBLE else View.GONE
        binding.textPlatformInactive.text = PlatformActivity.INACTIVE_NOTE

        val shown = LogClassifier.applyResult(narrowed, resultFilter)
        val rows = mutableListOf<Row>()
        shown.groupBy { LogClassifier.dayLabel(it.timestamp, now) }.forEach { (label, list) ->
            rows += Row.Header(label, list.size)
            list.forEach { rows += Row.Item(it) }
        }
        shownCount = shown.size
        adapter.submit(rows, shown)
        binding.textLogCount.text = when {
            allEvents.isEmpty() -> "Belum ada pesan yang diproses."
            shown.isEmpty() -> "Tidak ada baris untuk filter ini (dari ${visible.size} pesan yang dimuat)."
            else -> "${shown.size} dari ${visible.size} pesan · ketuk baris untuk detail"
        }
        if (rows.isNotEmpty()) binding.recyclerActivityLog.scrollToPosition(0)
    }

    /** Bottom sheet with the less-used filters, so they do not take room on the main screen. */
    private fun showFilterSheet() {
        val dialog = BottomSheetDialog(this)
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.sheet_background)
            setPadding(px(20), px(10), px(20), px(20))
        }
        val refreshers = mutableListOf<() -> Unit>()

        // Drag handle
        root.addView(View(this).apply { setBackgroundResource(R.drawable.sheet_handle) },
            LinearLayout.LayoutParams(px(40), px(4)).apply { gravity = android.view.Gravity.CENTER_HORIZONTAL; bottomMargin = px(12) })

        // Header: title left, reset right
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        header.addView(TextView(this).apply {
            text = "Filter"
            textSize = 20f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(TextView(this).apply {
            text = "Atur ulang"
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.accent))
            setPadding(px(10), px(8), px(10), px(8))
            setOnClickListener {
                kindFilter = LogFilter.ALL; platformFilter = null; rangeFilter = LogRange.ALL; customDay = null
                render()
                refreshers.forEach { it() }
            }
        })
        root.addView(header)

        fun section(label: String, labels: () -> List<String>, selected: () -> Int, icons: List<Int?>? = null, pick: (Int) -> Unit) {
            root.addView(TextView(this).apply {
                text = label.uppercase()
                textSize = 11f
                letterSpacing = 0.08f
                setTextColor(ContextCompat.getColor(context, R.color.field_label))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, px(18), 0, px(8))
            })
            val group = ChipGroup(this).apply { chipSpacingHorizontal = px(8); chipSpacingVertical = px(8) }
            val chips = labels().mapIndexed { i, l ->
                chip(l, false) {
                    pick(i)
                    render()
                    refreshers.forEach { it() }
                }.apply {
                    chipMinHeight = px(38).toFloat()
                    icons?.getOrNull(i)?.let { res ->
                        setChipIconResource(res)
                        isChipIconVisible = true
                        chipIconSize = px(20).toFloat()
                        chipIconTint = null
                        iconStartPadding = px(6).toFloat()
                        if (l.isEmpty()) { textStartPadding = 0f; textEndPadding = 0f; iconEndPadding = px(6).toFloat() }
                    }
                }
            }
            chips.forEach { group.addView(it) }
            refreshers += {
                val texts = labels()
                chips.forEachIndexed { i, c ->
                    c.text = texts[i]
                    c.isChecked = i == selected()
                    c.alpha = if (icons?.getOrNull(i) != null && sheetPlatforms[i] in inactive) 0.45f else 1f
                    c.contentDescription = if (i == 0 && icons != null) "Semua platform" else sheetPlatforms.getOrNull(i)?.let { LogClassifier.platformLabel(it) }
                }
            }
            root.addView(group)
        }

        section("Jenis balasan", { sheetKinds.map { it.label } }, { sheetKinds.indexOf(kindFilter) }) { kindFilter = sheetKinds[it] }
        section(
            "Platform", { sheetPlatforms.map { platformChipLabel(it) } }, { sheetPlatforms.indexOf(platformFilter) },
            sheetPlatforms.map { p -> p?.let { platformIcon(it) } }
        ) { platformFilter = sheetPlatforms[it] }
        section(
            "Waktu",
            { listOf("Semua waktu", "Hari ini", "7 hari", customDay?.let { dayPickedFormat.format(it) } ?: "Pilih tanggal") },
            { if (customDay != null) 3 else rangeFilter.ordinal }
        ) { i ->
            if (i == 3) {
                val cal = Calendar.getInstance().apply { customDay?.let { timeInMillis = it } }
                DatePickerDialog(this, { _, y, m, d ->
                    customDay = Calendar.getInstance().apply { set(y, m, d, 0, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
                    rangeFilter = LogRange.ALL
                    render()
                    refreshers.forEach { it() }
                }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
            } else {
                customDay = null
                rangeFilter = LogRange.values()[i]
            }
        }

        val apply = Button(this).apply {
            setOnClickListener { dialog.dismiss() }
        }
        refreshers += { apply.text = "Lihat $shownCount pesan" }
        root.addView(apply, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(52)).apply { topMargin = px(24) })

        refreshers.forEach { it() }
        dialog.setContentView(android.widget.ScrollView(this).apply { addView(root) })
        dialog.setOnShowListener {
            dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)?.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            dialog.behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
        }
        dialog.show()
    }

    private fun copyVisible() {
        val shown = adapter.events
        if (shown.isEmpty()) {
            Toast.makeText(this, "Tidak ada baris untuk disalin", Toast.LENGTH_SHORT).show()
            return
        }
        val text = shown.joinToString("\n\n") { LogClassifier.header(it, SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())) + "\n" + LogClassifier.status(it) }
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Aktivitas", text))
        Toast.makeText(this, "${shown.size} baris disalin", Toast.LENGTH_SHORT).show()
    }

    private fun showDetail(e: MessageEvent) {
        val dp = resources.displayMetrics.density
        val body = TextView(this).apply {
            text = LogClassifier.detail(e, fullFormat)
            textSize = 15f
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            setLineSpacing(2 * dp, 1f)
            setPadding((24 * dp).toInt(), (8 * dp).toInt(), (24 * dp).toInt(), (8 * dp).toInt())
            setTextIsSelectable(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Detail pesan")
            .setView(android.widget.ScrollView(this).apply { addView(body) })
            .setPositiveButton("Tutup", null)
            .setNeutralButton("Salin") { _, _ ->
                (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                    .setPrimaryClip(ClipData.newPlainText("Detail pesan", LogClassifier.detail(e, fullFormat)))
                Toast.makeText(this, "Detail disalin", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun chip(label: String, checked: Boolean, onClick: () -> Unit) = Chip(this).apply {
        text = label
        isCheckable = true
        isChecked = checked
        isCheckedIconVisible = false
        textSize = 12f
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        chipBackgroundColor = ColorStateList(
            states, intArrayOf(ContextCompat.getColor(context, R.color.accent), ContextCompat.getColor(context, R.color.field_input_background))
        )
        setTextColor(
            ColorStateList(states, intArrayOf(ContextCompat.getColor(context, R.color.button_text), ContextCompat.getColor(context, R.color.text_primary)))
        )
        chipStrokeColor = ColorStateList.valueOf(ContextCompat.getColor(context, R.color.divider))
        chipStrokeWidth = resources.displayMetrics.density
        // Exactly one chip per row stays selected: tapping the selected one must not un-select it.
        setOnClickListener { onClick() }
        layoutParams = ViewGroup.MarginLayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { marginEnd = (6 * resources.displayMetrics.density).toInt() }
    }

    private inner class LogAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var rows: List<Row> = emptyList()
        var events: List<MessageEvent> = emptyList()
            private set

        fun submit(list: List<Row>, shownEvents: List<MessageEvent>) {
            rows = list
            events = shownEvents
            notifyDataSetChanged()
        }

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val bar: View = view.findViewById(R.id.viewKindBar)
            val platform: android.widget.ImageView = view.findViewById(R.id.imageLogPlatform)
            val status: TextView = view.findViewById(R.id.textLogStatus)
            val badge: TextView = view.findViewById(R.id.textLogBadge)
            val contact: TextView = view.findViewById(R.id.textLogContact)
            val time: TextView = view.findViewById(R.id.textLogTime)
        }

        inner class HeaderHolder(val text: TextView) : RecyclerView.ViewHolder(text)

        override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            if (viewType == 0) {
                val dp = parent.resources.displayMetrics.density
                return HeaderHolder(TextView(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT, RecyclerView.LayoutParams.WRAP_CONTENT)
                    setPadding((16 * dp).toInt(), (14 * dp).toInt(), (16 * dp).toInt(), (4 * dp).toInt())
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(context, R.color.accent))
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                })
            }
            return Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_log, parent, false))
        }

        override fun getItemCount() = rows.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is Row.Header -> (holder as HeaderHolder).text.text = "${row.label} · ${row.count} pesan"
                is Row.Item -> bindItem(holder as Holder, row.event)
            }
        }

        private fun bindItem(holder: Holder, e: MessageEvent) {
            val kind = LogClassifier.kindOf(e)
            val tint = when (kind) {
                LogKind.RULE -> ContextCompat.getColor(holder.itemView.context, R.color.accent)
                LogKind.AI -> ContextCompat.getColor(holder.itemView.context, R.color.info)
                LogKind.DATA -> ContextCompat.getColor(holder.itemView.context, R.color.success)
                LogKind.TEMPLATE -> ContextCompat.getColor(holder.itemView.context, R.color.warning)
                LogKind.NOT_REPLIED -> ContextCompat.getColor(holder.itemView.context, R.color.accent_warm)
                // Light grey (was the divider colour): the dark badge text was unreadable on it.
                LogKind.SYSTEM -> ContextCompat.getColor(holder.itemView.context, R.color.text_secondary)
            }
            holder.bar.setBackgroundColor(tint)
            holder.badge.text = LogClassifier.kindLabel(kind).uppercase()
            holder.badge.background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 10f * holder.itemView.resources.displayMetrics.density
                setColor(tint)
            }
            holder.contact.text = e.contactKey
            holder.time.text = timeFormat.format(e.timestamp)
            holder.platform.setImageResource(platformIcon(e.platform))
            holder.platform.contentDescription = LogClassifier.platformLabel(e.platform)
            holder.status.text = if (kind == LogKind.RULE) "Rule cocok: \"${e.matchedTriggerText}\"" else LogClassifier.body(e)
            holder.status.maxLines = 2
            holder.status.ellipsize = android.text.TextUtils.TruncateAt.END
            // Deliberate skips are dimmed so the lines that need attention stand out.
            holder.itemView.alpha = if (kind == LogKind.SYSTEM) 0.55f else 1f
            holder.itemView.setOnClickListener { showDetail(e) }
        }
    }
}
