package com.autoresponder.fb.ui

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.lifecycle.lifecycleScope
import com.autoresponder.fb.R
import com.autoresponder.fb.data.AiBackup
import com.autoresponder.fb.data.AiConfig
import com.autoresponder.fb.data.DEFAULT_AI_FALLBACK
import com.autoresponder.fb.data.DataAnswerConfig
import com.autoresponder.fb.data.GitHubBackupClient
import com.autoresponder.fb.data.withPlainRepliesFrom
import com.autoresponder.fb.data.DataAnswerEngine
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.data.InfoSource
import com.autoresponder.fb.data.StockSource
import com.autoresponder.fb.data.aiConfig
import androidx.appcompat.app.AlertDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import java.text.SimpleDateFormat
import java.util.Locale
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Balasan Tanpa AI: where product data comes from (stock URLs, info file, passphrase), the "answer from data"
 * engine and the fallback template. None of this uses AI: it works with the AI switched off, and Mode ketat
 * gates it like everything else. It edits only its own fields of the shared AiConfig (see [saveNow]).
 */
class DataSettingsActivity : CardPageActivity() {

    private lateinit var settings: SettingsPrefs
    private lateinit var scroll: ScrollView
    private lateinit var editStockUrls: TextInputEditText
    private lateinit var editStockPass: TextInputEditText
    private lateinit var editInfoUrl: TextInputEditText
    private lateinit var switchData: SwitchMaterial
    private lateinit var radioDataFirst: RadioButton
    private lateinit var radioDataAfter: RadioButton
    private val dataFields = LinkedHashMap<String, TextInputEditText>()
    private lateinit var switchTemplate: SwitchMaterial
    private lateinit var editFallback: TextInputEditText
    private lateinit var editBackupPass: TextInputEditText
    private val platformChips = LinkedHashMap<String, Chip>()
    private var skipSaveOnPause = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Balasan Tanpa AI"
        settings = SettingsPrefs(applicationContext)
        val config = settings.aiConfig

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(24))
        }

        // ---- Card: Mode ketat shortcut (the setting itself lives in Pengaturan Umum) ----
        content.addView(
            card(
                "Mode ketat & kata kunci", "Kode produk dari stok di bawah dipakai sebagai kata kunci otomatis.",
                "Mode ketat",
                "Di platform yang dicentang \"Mode ketat\", app hanya membalas kalau judul iklan atau pesan memuat KODE PRODUK dari data stok di halaman ini, atau salah satu kata kunci tambahan.\n\nKode tidak perlu diketik satu per satu: semua kode di file stok dikenali otomatis. Pengaturannya ada di Pengaturan Umum."
            ) { c ->
                c.addView(outlinedButton("Buka Mode ketat (Pengaturan Umum)") {
                    startActivity(Intent(this@DataSettingsActivity, SettingsActivity::class.java))
                })
            }
        )

        // ---- Card: stock & product info ----
        content.addView(
            card(
                "Stok & info produk", "Sumber data produk: stok kasir dan file info (opsional).",
                "Stok, harga, dan info produk",
                "STOK & HARGA\nTempel URL file stok yang diunggah aplikasi kasir (satu URL per cabang, satu per baris). Isinya nama, harga jual, dan ready/kosong.\n\n" +
                    "KODE PRODUK DI JUDUL IKLAN\nBeri kode produk di BELAKANG judul iklan Marketplace (mis. K102 atau R401). App mencocokkan kode itu persis dengan data kasir, jadi hanya 1 produk yang dikirim ke AI (hemat token). Kode yang tidak ada di data dianggap \"ketersediaan tidak diketahui\" dan diarahkan ke admin.\n\n" +
                    "INFO PRODUK\nFile teks dengan bagian [KODE] berisi keterangan panjang (bahan, ukuran, garansi). Hanya bagian milik kode di judul iklan yang dikirim.\n\n" +
                    "PASSPHRASE\nIsi hanya kalau file stok/info dienkripsi. Kosongkan untuk file biasa."
            ) { c ->
                editStockUrls = field("URL file stok per cabang (raw GitHub), satu per baris", config.stockUrls, true)
                c.addView(editStockUrls.parentLayout())
                editStockPass = field("Passphrase file (kosongkan kalau tidak dienkripsi)", config.stockPassphrase, false).asSecret()
                c.addView(editStockPass.parentLayout())
                editInfoUrl = field("URL file info produk (teks, bagian [KODE]) — opsional", config.infoUrl, true)
                c.addView(editInfoUrl.parentLayout())
                c.addView(outlinedButton("Tes baca stok") { testStock() })
            }
        )

        // ---- Card: answer from data (no AI) ----
        val dc = config.data
        content.addView(
            card(
                "Jawab otomatis dari data (tanpa AI)", "Cek kode di judul, jawab dari file stok dan info produk.",
                "Jawab otomatis dari data (tanpa AI)",
                "CARA KERJA\nApp membaca KODE produk di judul iklan (mis. \"... K102\"), mencocokkannya dengan file stok dan file info produk, lalu menjawab pertanyaan umum langsung dari data tersebut, TANPA AI (tanpa limit, tanpa biaya, instan).\n\nYANG BISA DIJAWAB\n• Ketersediaan: \"apa ini masih ada?\", \"ready?\", \"stok?\" (dicek di file stok, per cabang).\n• Harga: \"harganya berapa?\".\n• Spesifikasi dari file info produk: \"bahannya apa?\", \"ukurannya?\", \"berat/beban?\", \"warna?\", \"garansi?\", \"fitur?\", atau \"spesifikasinya\" (kirim semua).\n• Pertanyaan gabungan, mis. \"ready? bahannya apa?\".\n• Pertanyaan spesifik (\"bisa dimiringkan?\", \"ada footrest?\") dijawab HANYA dengan bagian deskripsi yang relevan, bukan seluruh spesifikasi.\n• Pencarian produk: \"apakah ada kursi jaring?\" menampilkan produk yang cocok beserta harga dan statusnya (tidak perlu kode di judul).\n• Bagian yang tidak bisa dijawab (mis. paketan) mendapat teks serah-terima ke WA, bagian lain tetap dijawab.\n• Kode produk boleh di mana saja di judul: depan, tengah, atau belakang (mis. \"K111 Kursi\", \"Kursi K111 Gaming\").\n\nYANG TIDAK DIJAWAB (diteruskan seperti biasa ke rule / AI)\n• Judul iklan tanpa kode, atau kode tidak ada di data.\n• Pertanyaan tentang ongkir, nego, COD, diskon, alamat, jam buka, dan sejenisnya, atau pesan yang menyelipkannya.\n• Data yang dibutuhkan belum ada, atau deskripsi tidak memuat jawabannya (mis. tanya beban maksimal padahal tidak tertulis). Pertanyaan itu diteruskan ke rule/AI, bukan dijawab asal. App tidak pernah menjawab setengah-setengah atau menebak.\n\nCARA MENGAKTIFKAN\n1. Isi URL stok (dan URL info produk bila ingin menjawab spesifikasi) di kartu \"Stok & info produk\".\n2. Pastikan judul iklan diberi kode produk di belakangnya.\n3. Nyalakan sakelar \"Jawab otomatis dari data\" di bawah, lalu Simpan.\n4. Uji di kartu \"Simulasi chat\" pada halaman Balasan AI: judul \"Kursi Hidrolik K102\", pesan \"apa ini masih ada?\".\n\nPOSISI\n• Paling awal: dicoba sebelum rule dan AI. Cocok kalau rule \"apa ini masih ada?\" hanya menjawab umum.\n• Setelah rule: rule yang cocok tetap menjawab lebih dulu; data dipakai di tempat AI biasanya dipanggil (sebelum AI).\nJika rule dan data sama-sama cocok: \"Paling awal\" = yang dipakai jawaban DATA; \"Setelah rule\" = yang dipakai jawaban RULE.\nPilihan \"Rule dulu / AI dulu\" di kartu Status halaman Balasan AI tetap berlaku untuk rule dan AI.\n\nCARA MENONAKTIFKAN\nMatikan sakelarnya lalu Simpan. Semua kembali seperti sebelumnya (rule dan AI tidak berubah). Mengosongkan URL stok juga membuat fitur ini diam.\n\nFitur ini tidak memerlukan AI: tetap jalan walau AI dimatikan atau key habis. Platform yang berlaku sama dengan yang dicentang di kartu Status halaman Balasan AI; chat grup tidak pernah dijawab.\n\nTEKS JAWABAN\nBisa diubah lewat tombol \"Ubah teks jawaban\". Isian yang tersedia: {nama} {kode} {harga} {daftar} {spesifikasi}."
            ) { c ->
                switchData = switchOf("Aktifkan jawaban dari data", dc.enabled)
                c.addView(switchRow(
                    switchData, "Jawaban dari data",
                    "Menjawab ketersediaan, harga, dan spesifikasi langsung dari file stok dan info produk, tanpa AI (0 token). Butuh kode produk di judul iklan atau pencarian katalog. Penjelasan lengkap ada di ikon di judul kartu."
                ))
                c.addView(labelWithInfo(
                    "Posisi", "Posisi jawaban dari data",
                    "Paling awal: dicoba sebelum rule dan AI.\n" + "Setelah rule: rule yang cocok tetap menjawab dulu; data dipakai sebelum AI dipanggil."
                ))
                val position = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
                radioDataFirst = orderRadio("Paling awal", dc.dataFirst)
                radioDataAfter = orderRadio("Setelah rule", !dc.dataFirst)
                position.addView(radioDataFirst, RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f))
                position.addView(radioDataAfter, RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f))
                c.addView(position)

                val templates = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
                fun template(id: String, hint: String, value: String) {
                    val f = field(hint, value, true)
                    dataFields[id] = f
                    templates.addView(f.parentLayout())
                }
                template("readyText", "Jawaban kalau READY  ({nama} {kode})", dc.readyText)
                template("emptyText", "Jawaban kalau KOSONG  ({nama} {kode})", dc.emptyText)
                template("mixedText", "Jawaban kalau beda per varian/cabang  ({daftar})", dc.mixedText)
                template("priceText", "Jawaban harga  ({harga})", dc.priceText)
                template("specText", "Jawaban spesifikasi  ({spesifikasi})", dc.specText)
                template("lineReadyText", "Baris per toko: READY  ({label} {toko} {varian})", dc.lineReadyText)
                template("lineEmptyText", "Baris per toko: KOSONG  ({label} {toko} {varian})", dc.lineEmptyText)
                template("lineMissingText", "Baris toko yang tidak menjual produk  ({toko})", dc.lineMissingText)
                template("handoffWords", "Kata pemicu serah-terima WA (pisah koma)", dc.handoffWords)
                template("handoffText", "Teks serah-terima ke WA  ({topik})", dc.handoffText)
                template("searchText", "Jawaban pencarian produk  ({pencarian} {daftar})", dc.searchText)
                template("searchLineText", "Baris tiap produk hasil pencarian  ({kode} {nama} {harga} {status})", dc.searchLineText)
                templates.addView(outlinedButton("Kembalikan teks bawaan") {
                    // Overwrote every customised answer with one tap and no warning.
                    AlertDialog.Builder(this@DataSettingsActivity)
                        .setTitle("Kembalikan teks bawaan?")
                        .setMessage("Semua teks jawaban yang sudah kamu ubah akan diganti teks bawaan. Perubahan baru tersimpan setelah kamu menekan Simpan.")
                        .setPositiveButton("Kembalikan") { _, _ -> restoreDefaultTemplates() }
                        .setNegativeButton("Batal", null)
                        .show()
                })
                val toggle = outlinedButton("Ubah teks jawaban") { }
                toggle.setOnClickListener {
                    val show = templates.visibility != View.VISIBLE
                    templates.visibility = if (show) View.VISIBLE else View.GONE
                    toggle.text = if (show) "Sembunyikan teks jawaban" else "Ubah teks jawaban"
                }
                c.addView(toggle)
                c.addView(templates)
            }
        )


        // ---- Card: template ----
        val templateInfo = "Teks tetap yang dikirim TANPA AI (0 token) kalau tidak ada rule dan tidak ada jawaban dari data.\n\n" +
            "• Platform LONGGAR: semua pesan yang tidak tertangani dijawab template ini.\n" +
            "• Platform KETAT (Pengaturan Umum): pesan tanpa kode produk atau kata kunci didiamkan, template tidak dikirim.\n" +
            "• Kalau AI juga aktif, template hanya dipakai saat AI gagal, kena limit, atau tidak tahu jawabannya (AI memakai teks yang sama).\n\n" +
            "Berlaku hanya di platform yang dicentang di kartu \"Dibalas tanpa AI di platform\". Hati-hati: kalau WhatsApp dicentang dan longgar, SEMUA chat WhatsApp (termasuk kontak pribadi) bisa dibalas template. Chat grup dan pesan basa-basi (\"ok\", \"makasih\", emoji) tidak pernah dibalas."
        content.addView(
            card(
                "Template cadangan", "Balasan pengaman tanpa AI (0 token).",
                "Template cadangan", templateInfo
            ) { c ->
                switchTemplate = switchOf("Template cadangan aktif", config.templateEnabled)
                c.addView(switchRow(switchTemplate, "Template cadangan", templateInfo))
                editFallback = field("Teks template", config.fallbackText, true)
                c.addView(editFallback.parentLayout())
            }
        )

        // ---- Card: platforms for the non-AI replies ----
        content.addView(
            card(
                "Dibalas tanpa AI di platform", "Platform tempat jawaban dari data dan template boleh membalas.",
                "Platform tanpa AI",
                "Centang platform tempat jawaban dari data dan template cadangan boleh membalas. Pilihan ini terpisah dari platform untuk AI (halaman Balasan AI). Rule tetap bekerja sesuai pengaturan rule masing-masing."
            ) { c ->
                val group = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                listOf("FACEBOOK" to "Facebook", "WHATSAPP" to "WhatsApp", "TELEGRAM" to "Telegram", "INSTAGRAM" to "Instagram")
                    .forEach { (id, name) ->
                        val chip = platformChip(name, id in config.plainPlatformList())
                        chip.setOnCheckedChangeListener { _, _ -> dirty = true }
                        platformChips[id] = chip
                        group.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
                    }
                c.addView(group)
            }
        )

        // ---- Card: backup & restore ----
        content.addView(
            card(
                "Backup & Restore", "Cadangan terenkripsi di GitHub.",
                "Backup halaman ini",
                "Backup mencadangkan URL stok, passphrase file, URL info produk, pengaturan jawaban dari data, template, dan platformnya. Yang tersimpan hanya alamat dan pengaturannya, bukan isi file stok (file tetap dibaca dari URL).\n\n" +
                    "File backup-nya SAMA dengan backup halaman Balasan AI (seluruh isian AI ikut tercadang, dengan passphrase yang sama). Restore dari halaman ini hanya memulihkan bagian halaman ini; API key dan isian AI tidak ikut tertimpa."
            ) { c ->
                c.addView(labelWithInfo(
                    "Passphrase", "Passphrase backup",
                    "Kata sandi yang mengunci backup, sama dengan di halaman Balasan AI. Minimal 6 karakter. Kalau lupa, backup tidak bisa dipulihkan. Saat restore di HP lain, isi passphrase yang SAMA."
                ))
                editBackupPass = field("Passphrase backup (min. 6 karakter)", settings.aiBackupPassphrase, false).asSecret()
                c.addView(editBackupPass.parentLayout())
                c.addView(labelWithInfo(
                    "Backup ke GitHub", "Cara backup",
                    "1. Isi passphrase (min. 6 karakter).\n2. Pastikan token GitHub sudah diisi di Pengaturan > Backup Online (cukup sekali).\n3. Ketuk \"Backup sekarang\".\n4. Tunggu dialog \"Backup berhasil\". Kalau dialog itu tidak muncul, backup BELUM tersimpan."
                ))
                c.addView(filledButton("Backup sekarang") { backupNow() })
                c.addView(labelWithInfo(
                    "Restore dari backup", "Cara restore / pindah HP",
                    "1. Isi passphrase yang SAMA dengan saat backup.\n2. Repo backup harus sama (Pengaturan > Backup Online). Token tidak diperlukan untuk restore.\n3. Ketuk \"Restore dari backup\" lalu konfirmasi.\n4. Dialog \"Restore berhasil\" menampilkan apa yang dipulihkan.\n\nPERHATIAN: stok, info, jawaban dari data, template, dan platform di HP ini diganti isi backup."
                ))
                c.addView(outlinedButton("Restore dari backup") { restoreNow() })
            }
        )

        // ---- Bottom bar ----
        progress = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            setIndicatorColor(color(R.color.accent))
            visibility = View.INVISIBLE
        }
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.surface))
            addView(progress)
            addView(LinearLayout(this@DataSettingsActivity).apply {
                setPadding(dp(14), dp(10), dp(14), dp(10))
                addView(MaterialButton(this@DataSettingsActivity).apply {
                    text = "Simpan"
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                    setOnClickListener { saveNow(announce = true) }
                })
            })
        }
        scroll = ScrollView(this).apply { addView(content) }
        root = CoordinatorLayout(this).apply {
            setBackgroundColor(color(R.color.background))
            addView(LinearLayout(this@DataSettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(bottomBar)
            }, CoordinatorLayout.LayoutParams(CoordinatorLayout.LayoutParams.MATCH_PARENT, CoordinatorLayout.LayoutParams.MATCH_PARENT))
        }
        setContentView(root)

        switchData.setOnCheckedChangeListener { _, _ -> dirty = true }
        switchTemplate.setOnCheckedChangeListener { _, _ -> dirty = true }
        listOf(radioDataFirst, radioDataAfter).forEach { it.setOnCheckedChangeListener { _, _ -> dirty = true } }
    }

    /** Writes only this page's fields into the stored config, so the AI page's fields are never overwritten. */
    private fun saveNow(announce: Boolean) {
        dirty = false
        val d = DataAnswerConfig()
        settings.aiConfig = settings.aiConfig.copy(
            stockUrls = editStockUrls.text.toString().trim(),
            stockPassphrase = editStockPass.text.toString().trim(),
            infoUrl = editInfoUrl.text.toString().trim(),
            templateEnabled = switchTemplate.isChecked,
            fallbackText = editFallback.text.toString().trim().ifEmpty { DEFAULT_AI_FALLBACK },
            plainPlatforms = platformChips.filter { it.value.isChecked }.keys.toList(),
            data = DataAnswerConfig(
                enabled = switchData.isChecked,
                dataFirst = radioDataFirst.isChecked,
                readyText = dataText("readyText", d.readyText),
                emptyText = dataText("emptyText", d.emptyText),
                mixedText = dataText("mixedText", d.mixedText),
                priceText = dataText("priceText", d.priceText),
                specText = dataText("specText", d.specText),
                lineReadyText = dataText("lineReadyText", d.lineReadyText),
                lineEmptyText = dataText("lineEmptyText", d.lineEmptyText),
                lineMissingText = dataText("lineMissingText", d.lineMissingText),
                handoffWords = dataText("handoffWords", d.handoffWords),
                handoffText = dataText("handoffText", d.handoffText),
                searchText = dataText("searchText", d.searchText),
                searchLineText = dataText("searchLineText", d.searchLineText)
            )
        )
        settings.aiBackupPassphrase = editBackupPass.text.toString()
        if (announce) snack("Tersimpan")
    }

    // ---------- backup / restore (same encrypted file as the AI page) ----------

    private fun describe(c: AiConfig): String {
        val stockUrls = c.stockUrls.lines().count { it.isNotBlank() }
        return "• Stok: $stockUrls URL, info produk: ${if (c.infoUrl.isNotBlank()) "ada" else "tidak ada"}\n" +
            "• Jawab dari data: ${if (c.data.enabled) "aktif" else "mati"}\n" +
            "• Template cadangan: ${if (c.templateEnabled) "aktif" else "mati"}\n" +
            "• Platform tanpa AI: ${c.plainPlatformList().joinToString(", ") { it.lowercase().replaceFirstChar { ch -> ch.uppercase() } }.ifEmpty { "belum ada" }}"
    }

    private fun nowText() = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(System.currentTimeMillis())

    private fun backupNow() {
        saveNow(announce = false)
        if (settings.aiBackupPassphrase.length < 6) {
            snack("Isi passphrase backup dulu (min. 6 karakter)", error = true)
            return
        }
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { AiBackup.backup(settings) }
            setBusy(false)
            when (result) {
                is GitHubBackupClient.Result.Success -> showDialog(
                    "Backup berhasil",
                    "Tersimpan pukul ${nowText()}.\n\nIsi bagian halaman ini:\n${describe(settings.aiConfig)}\n\n" +
                        "Disimpan terenkripsi di repo ${settings.githubRepo} (file yang sama dengan backup halaman Balasan AI)."
                )
                is GitHubBackupClient.Result.Failure -> showDialog(
                    "Backup gagal",
                    if (settings.githubToken.isBlank()) "Token backup belum ada. Isi di Pengaturan > Backup Online (cukup sekali), lalu coba lagi."
                    else result.message
                )
            }
        }
    }

    private fun restoreNow() {
        saveNow(announce = false)
        if (settings.aiBackupPassphrase.isEmpty()) {
            snack("Isi passphrase backup dulu", error = true)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Restore halaman ini?")
            .setMessage("Stok, info produk, jawaban dari data, template, dan platformnya di HP ini diganti isi backup. API key dan isian AI tidak berubah.")
            .setPositiveButton("Restore") { _, _ -> doRestore() }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun doRestore() {
        setBusy(true)
        lifecycleScope.launch {
            val (config, status) = withContext(Dispatchers.IO) { AiBackup.fetch(settings) }
            setBusy(false)
            if (config == null) {
                showDialog(
                    "Restore gagal",
                    status + "\n\nKemungkinan penyebab:\n• Passphrase tidak sama dengan saat backup.\n• Belum pernah ada backup di repo ini.\n• Repo backup berbeda (Pengaturan > Backup Online).\n• Tidak ada koneksi internet."
                )
            } else {
                settings.aiConfig = settings.aiConfig.withPlainRepliesFrom(config)
                skipSaveOnPause = true
                AlertDialog.Builder(this@DataSettingsActivity)
                    .setTitle("Restore berhasil")
                    .setMessage("Dipulihkan pukul ${nowText()}:\n${describe(settings.aiConfig)}\n\nHalaman akan dimuat ulang.")
                    .setPositiveButton("Mengerti", null)
                    .setOnDismissListener { recreate() }
                    .show()
            }
        }
    }

    /** A template field; an empty field falls back to the built-in default text. */
    private fun dataText(id: String, default: String): String =
        dataFields[id]?.text?.toString()?.trim().orEmpty().ifEmpty { default }

    private fun testStock() {
        saveNow(announce = false)
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                StockSource.clearCache()
                InfoSource.clearCache()
                StockSource.describeAll(settings.aiConfig)?.let {
                    "Dibaca langsung dari GitHub pukul " + java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date()) + "\n\n" + it
                }
            }
            setBusy(false)
            if (result == null) {
                showDialog(
                    "Stok gagal dibaca",
                    "Cek tiga hal:\n• URL file stok sudah benar (alamat raw, diawali https://).\n• Passphrase benar, bila file dienkripsi.\n• File sudah diunggah oleh aplikasi kasir."
                )
            } else {
                showDialog("Stok berhasil dibaca", result, copyable = true)
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (::switchData.isInitialized && !skipSaveOnPause && dirty) saveNow(announce = false)
    }

    private fun restoreDefaultTemplates() {
        val d = DataAnswerConfig()
        dataFields["readyText"]?.setText(d.readyText)
        dataFields["emptyText"]?.setText(d.emptyText)
        dataFields["mixedText"]?.setText(d.mixedText)
        dataFields["priceText"]?.setText(d.priceText)
        dataFields["specText"]?.setText(d.specText)
        dataFields["lineReadyText"]?.setText(d.lineReadyText)
        dataFields["lineEmptyText"]?.setText(d.lineEmptyText)
        dataFields["lineMissingText"]?.setText(d.lineMissingText)
        dataFields["handoffWords"]?.setText(d.handoffWords)
        dataFields["handoffText"]?.setText(d.handoffText)
        dataFields["searchText"]?.setText(d.searchText)
        dataFields["searchLineText"]?.setText(d.searchLineText)
        snack("Teks bawaan dikembalikan. Tekan Simpan.")
    }
}
