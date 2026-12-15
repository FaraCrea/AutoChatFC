package com.autoresponder.fb.ui

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SearchView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.autoresponder.fb.data.Platform
import com.autoresponder.fb.data.Rule
import com.autoresponder.fb.data.RuleExport
import com.autoresponder.fb.data.RuleRepository
import com.autoresponder.fb.data.toExportList
import com.autoresponder.fb.data.toRule
import com.autoresponder.fb.databinding.ActivityRuleListBinding
import kotlinx.coroutines.launch
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val EXTRA_RULE_ID = "extra_rule_id"

class RuleListActivity : LockProtectedActivity() {

    private lateinit var binding: ActivityRuleListBinding
    private lateinit var repository: RuleRepository
    private lateinit var adapter: RuleAdapter

    private var allRules: List<Rule> = emptyList()
    private var currentQuery: String = ""

    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }

    private val exportLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri -> uri?.let { exportRulesTo(it) } }

    private val importLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { importRulesFrom(it) } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRuleListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        repository = RuleRepository(applicationContext)
        adapter = RuleAdapter(
            onClick = { rule -> openEdit(rule.id) },
            onDeleteClick = { rule -> confirmDelete(rule) },
            onDuplicateClick = { rule -> duplicateRule(rule) },
            onToggleEnabled = { rule -> toggleEnabled(rule) }
        )

        binding.recyclerRules.layoutManager = LinearLayoutManager(this)
        binding.recyclerRules.adapter = adapter
        attachSwipeToDelete()

        binding.fabAddRule.setOnClickListener { openEdit(null) }
        // The label collapses while scrolling down so the button never covers the last rule.
        binding.recyclerRules.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 4) binding.fabAddRule.shrink() else if (dy < -4) binding.fabAddRule.extend()
            }
        })

        binding.radioPlatformFilter.setOnCheckedChangeListener { _, _ -> applyFilter() }

        lifecycleScope.launch {
            repository.observeAll().collect { rules: List<Rule> ->
                allRules = rules
                applyFilter()
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(com.autoresponder.fb.R.menu.menu_rule_list, menu)
        val searchItem = menu.findItem(com.autoresponder.fb.R.id.action_search)
        (searchItem.actionView as SearchView).setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean = true
            override fun onQueryTextChange(newText: String?): Boolean {
                currentQuery = newText.orEmpty()
                applyFilter()
                return true
            }
        })
        return true
    }

    private fun applyFilter() {
        val platform = when (binding.radioPlatformFilter.checkedRadioButtonId) {
            binding.filterFacebook.id -> Platform.FACEBOOK
            binding.filterWhatsapp.id -> Platform.WHATSAPP
            binding.filterTelegram.id -> Platform.TELEGRAM
            binding.filterInstagram.id -> Platform.INSTAGRAM
            else -> null
        }
        val byPlatform = if (platform == null) allRules else allRules.filter { it.appliesToPlatform(platform) }
        val filtered = if (currentQuery.isBlank()) {
            byPlatform
        } else {
            byPlatform.filter { rule ->
                rule.triggerVariants.any { it.contains(currentQuery, ignoreCase = true) } ||
                    // All reply variants, not just replyText (the first one) — a rule whose
                    // match happened to be typed as its SECOND/THIRD reply variant was
                    // previously invisible to search.
                    rule.replyVariants.any { it.contains(currentQuery, ignoreCase = true) } ||
                    rule.specificContacts.contains(currentQuery, ignoreCase = true) ||
                    rule.ignoredContacts.contains(currentQuery, ignoreCase = true)
            }
        }
        adapter.submitList(filtered)
        updateEmptyState(filtered.isEmpty())
    }

    /** A blank list tells a first-time user nothing; say what is going on and what to do next. */
    private fun updateEmptyState(empty: Boolean) {
        binding.emptyState.visibility = if (empty) android.view.View.VISIBLE else android.view.View.GONE
        binding.recyclerRules.visibility = if (empty) android.view.View.INVISIBLE else android.view.View.VISIBLE
        if (!empty) return
        if (allRules.isEmpty()) {
            binding.textEmptyTitle.text = "Belum ada rule"
            binding.textEmptyHint.text = "Rule = \"kalau ada pesan X, balas Y\".\nKetuk tombol Tambah Rule di bawah untuk membuat yang pertama."
        } else {
            binding.textEmptyTitle.text = "Tidak ada rule yang cocok"
            binding.textEmptyHint.text = "Coba ganti filter platform atau kata pencarian."
        }
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            com.autoresponder.fb.R.id.action_test_rules -> {
                startActivity(Intent(this, TestRuleActivity::class.java))
                true
            }
            com.autoresponder.fb.R.id.action_statistics -> {
                startActivity(Intent(this, StatisticsActivity::class.java))
                true
            }
            com.autoresponder.fb.R.id.action_activity_log -> {
                startActivity(Intent(this, ActivityLogActivity::class.java))
                true
            }
            com.autoresponder.fb.R.id.action_export -> {
                exportLauncher.launch("autoresponder_rules.json")
                true
            }
            com.autoresponder.fb.R.id.action_import -> {
                importLauncher.launch(arrayOf("application/json"))
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    private fun exportRulesTo(uri: Uri) {
        lifecycleScope.launch {
            val rules = repository.getAllOnce()
            val exportList = rules.toExportList()
            val text = json.encodeToString(exportList)
            contentResolver.openOutputStream(uri)?.use { out ->
                out.write(text.toByteArray())
            }
            Toast.makeText(this@RuleListActivity, "${rules.size} rule diekspor", Toast.LENGTH_SHORT).show()
        }
    }

    private fun importRulesFrom(uri: Uri) {
        lifecycleScope.launch {
            runCatching {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    ?: return@runCatching
                val imported: List<RuleExport> = json.decodeFromString(text)
                repository.insertAllFromExport(imported) { it.toRule() }
                Toast.makeText(
                    this@RuleListActivity,
                    "${imported.size} rule diimpor",
                    Toast.LENGTH_SHORT
                ).show()
            }.onFailure {
                Toast.makeText(this@RuleListActivity, "Import gagal: file tidak valid", Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Guards against two delete-confirm dialogs ending up stacked on screen at once — e.g.
    // swiping row A then immediately swiping row B (or tapping its trash icon) before dismissing
    // row A's dialog.
    private var currentDeleteDialog: AlertDialog? = null

    override fun onDestroy() {
        super.onDestroy()
        // Rotating the screen (or any other Activity destruction) while this dialog is open
        // would otherwise leak its window (WindowLeaked).
        currentDeleteDialog?.dismiss()
    }

    private fun confirmDelete(rule: Rule, onCancelled: (() -> Unit)? = null) {
        if (currentDeleteDialog?.isShowing == true) {
            onCancelled?.invoke()
            return
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Hapus rule?")
            .setMessage("Rule \"${rule.triggerText}\" akan dihapus permanen.")
            .setPositiveButton("Hapus") { _, _ ->
                lifecycleScope.launch {
                    repository.delete(rule)
                    Toast.makeText(this@RuleListActivity, "Rule dihapus", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Batal") { _, _ -> onCancelled?.invoke() }
            .setOnCancelListener { onCancelled?.invoke() }
            .create()
        dialog.setOnDismissListener { currentDeleteDialog = null }
        currentDeleteDialog = dialog
        dialog.show()
    }

    private fun toggleEnabled(rule: Rule) {
        lifecycleScope.launch {
            repository.update(rule.copy(enabled = !rule.enabled))
        }
    }

    private fun duplicateRule(rule: Rule) {
        lifecycleScope.launch {
            val copiedVariants = listOf("${rule.triggerText} (salinan)") + rule.triggerVariants.drop(1)
            repository.save(rule.copy(id = 0, triggerVariants = copiedVariants))
            Toast.makeText(this@RuleListActivity, "Rule diduplikasi", Toast.LENGTH_SHORT).show()
        }
    }

    private fun attachSwipeToDelete() {
        val background = ContextCompat.getDrawable(this, android.R.drawable.ic_menu_delete)
        val swipeBackgroundPaint = android.graphics.Paint().apply { color = Color.parseColor("#FF7A59") }
        val callback = object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ) = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val position = viewHolder.bindingAdapterPosition
                if (position == RecyclerView.NO_POSITION) return
                val rule = adapter.currentList[position]
                // Re-look-up the row's CURRENT position by id when resetting its swipe visual
                // state, rather than reusing the position captured at swipe time — the list can
                // shift (an import/restore, or another window in split-screen, inserting/
                // deleting rows) while this confirm dialog is still open, which would otherwise
                // reset whatever unrelated row now sits at the stale index instead of this one.
                confirmDelete(rule) {
                    val currentPosition = adapter.currentList.indexOfFirst { it.id == rule.id }
                    if (currentPosition != -1) adapter.notifyItemChanged(currentPosition)
                }
            }

            override fun onChildDraw(
                c: Canvas,
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                dX: Float,
                dY: Float,
                actionState: Int,
                isCurrentlyActive: Boolean
            ) {
                val itemView = viewHolder.itemView
                // Bounded to the item's own rect — c is the RecyclerView's shared canvas, so an
                // unclipped drawColor() would paint the entire list red on every swipe, not just
                // behind the row being swiped.
                c.drawRect(
                    itemView.left.toFloat(), itemView.top.toFloat(),
                    itemView.right.toFloat(), itemView.bottom.toFloat(),
                    swipeBackgroundPaint
                )
                background?.let {
                    val iconSize = itemView.height / 2
                    val iconTop = itemView.top + (itemView.height - iconSize) / 2
                    val iconRight = itemView.right - iconSize / 2
                    val iconLeft = itemView.right - iconSize - iconSize / 2
                    it.setTint(Color.WHITE)
                    it.setBounds(iconLeft, iconTop, iconRight, iconTop + iconSize)
                    it.draw(c)
                }
                super.onChildDraw(c, recyclerView, viewHolder, dX, dY, actionState, isCurrentlyActive)
            }
        }
        ItemTouchHelper(callback).attachToRecyclerView(binding.recyclerRules)
    }

    private fun openEdit(ruleId: Long?) {
        val intent = Intent(this, RuleEditActivity::class.java)
        if (ruleId != null) intent.putExtra(EXTRA_RULE_ID, ruleId)
        startActivity(intent)
    }
}
