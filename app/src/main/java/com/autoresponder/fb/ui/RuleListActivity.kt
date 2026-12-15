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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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

    // A blank screen gave a first-time user no hint what to do next.
    private fun updateEmptyState(isEmpty: Boolean) {
        binding.textEmptyRules.visibility = if (isEmpty) android.view.View.VISIBLE else android.view.View.GONE
        binding.textEmptyRules.text = when {
            allRules.isEmpty() -> "Belum ada rule.\nTekan tombol Rule Baru di bawah untuk membuat balasan otomatis pertama kamu."
            currentQuery.isNotBlank() -> "Tidak ada rule yang cocok dengan \"$currentQuery\"."
            else -> "Belum ada rule untuk aplikasi ini."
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
            val result = runCatching {
                val rules = repository.getAllOnce()
                val text = json.encodeToString(rules.toExportList())
                // File I/O off the main thread: a slow cloud/SD provider would otherwise freeze
                // the screen (and could trigger an ANR) while the JSON is written.
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri)?.use { out -> out.write(text.toByteArray()) }
                        ?: error("no stream")
                }
                rules.size
            }
            val message = result.fold(
                onSuccess = { "$it rule berhasil disimpan ke file" },
                onFailure = { "Gagal menyimpan file. Coba pilih lokasi lain." }
            )
            Toast.makeText(this@RuleListActivity, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun importRulesFrom(uri: Uri) {
        lifecycleScope.launch {
            val parsed = runCatching {
                val text = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                } ?: error("no stream")
                json.decodeFromString<List<RuleExport>>(text)
            }.getOrNull()
            if (parsed == null) {
                Toast.makeText(this@RuleListActivity, "Import gagal: file tidak valid", Toast.LENGTH_SHORT).show()
                return@launch
            }
            if (parsed.isEmpty()) {
                Toast.makeText(this@RuleListActivity, "File tidak berisi rule", Toast.LENGTH_SHORT).show()
                return@launch
            }
            askImportMode(parsed)
        }
    }

    // Importing the same backup twice used to silently double every rule. The old additive
    // behaviour is kept as an option; the default now updates rules with the same trigger.
    private fun askImportMode(imported: List<RuleExport>) {
        if (isFinishing || isDestroyed) return
        currentImportDialog?.dismiss()
        currentImportDialog = AlertDialog.Builder(this)
            .setTitle("Impor ${imported.size} rule")
            .setItems(
                arrayOf(
                    "Gabungkan (rule dengan pemicu sama diperbarui)",
                    "Tambahkan semua sebagai rule baru"
                )
            ) { _, which -> runImport(imported, merge = which == 0) }
            .setNegativeButton("Batal", null)
            .create()
            .also { it.show() }
    }

    private fun runImport(imported: List<RuleExport>, merge: Boolean) {
        lifecycleScope.launch {
            val message = runCatching {
                if (merge) {
                    val (added, updated) = repository.mergeFromExport(imported, { it.toRule() }) { patterns ->
                        patterns.map { it.trim().lowercase() }.sorted()
                    }
                    "$added rule baru, $updated rule diperbarui"
                } else {
                    repository.insertAllFromExport(imported) { it.toRule() }
                    "${imported.size} rule ditambahkan"
                }
            }.getOrElse { "Import gagal: file tidak valid" }
            Toast.makeText(this@RuleListActivity, message, Toast.LENGTH_SHORT).show()
        }
    }

    private var currentImportDialog: AlertDialog? = null

    // Guards against two delete-confirm dialogs ending up stacked on screen at once — e.g.
    // swiping row A then immediately swiping row B (or tapping its trash icon) before dismissing
    // row A's dialog.
    private var currentDeleteDialog: AlertDialog? = null

    override fun onDestroy() {
        super.onDestroy()
        // Rotating the screen (or any other Activity destruction) while this dialog is open
        // would otherwise leak its window (WindowLeaked).
        currentDeleteDialog?.dismiss()
        currentImportDialog?.dismiss()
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
            // Keep the trigger exactly as it was (adding " (salinan)" changed what the copy
            // matches). The copy starts switched OFF so two identical rules never both fire;
            // the user edits it and turns it on when ready.
            repository.save(rule.copy(id = 0, enabled = false))
            Toast.makeText(
                this@RuleListActivity,
                "Salinan dibuat dalam keadaan nonaktif. Ubah lalu aktifkan.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun attachSwipeToDelete() {
        val background = ContextCompat.getDrawable(this, android.R.drawable.ic_menu_delete)
        val swipeBackgroundPaint = android.graphics.Paint().apply { color = ContextCompat.getColor(this@RuleListActivity, com.autoresponder.fb.R.color.accent_warm) }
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
