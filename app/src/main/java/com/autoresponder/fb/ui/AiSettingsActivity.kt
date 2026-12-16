package com.autoresponder.fb.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.content.Intent
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.AutoCompleteTextView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.autoresponder.fb.R
import com.autoresponder.fb.data.AiBackup
import com.autoresponder.fb.data.AiConfig
import com.autoresponder.fb.data.AiKey
import com.autoresponder.fb.data.AiKnowledge
import com.autoresponder.fb.data.AiReplier
import com.autoresponder.fb.data.DEFAULT_AI_FALLBACK
import com.autoresponder.fb.data.DataAnswerEngine
import com.autoresponder.fb.data.GeminiClient
import com.autoresponder.fb.data.GitHubBackupClient
import com.autoresponder.fb.data.Platform
import com.autoresponder.fb.data.ReplySendMode
import com.autoresponder.fb.data.Rule
import com.autoresponder.fb.data.RuleRepository
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.data.StockSource
import com.autoresponder.fb.data.StrictGate
import com.autoresponder.fb.data.aiConfig
import com.autoresponder.fb.match.DeviceConditionChecker
import com.autoresponder.fb.match.ReplyOrchestrator
import com.autoresponder.fb.match.RuleEvaluator
import com.autoresponder.fb.match.SimulationReport
import com.autoresponder.fb.match.TraceStep
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Locale

// Offline defaults: Google's "-latest" aliases always point at a currently-served model, so they
// cannot disappear the way a pinned id (e.g. a retired 2.5 version) can.
private val FALLBACK_MODEL_IDS = listOf("gemini-flash-lite-latest", "gemini-flash-latest")

/**
 * AI auto-reply settings: keys (multi, auto-failover), model, reply order, knowledge form, stock source,
 * a REAL chat simulator, and encrypted backup.
 *
 * Feedback rules for this screen: short confirmations are Snackbars that dismiss themselves (never a
 * line stuck at the bottom); long results (stock test, errors with detail) open in a readable dialog;
 * explanations live behind small "i" icons instead of paragraphs of grey text.
 */
class AiSettingsActivity : CardPageActivity() {

    private lateinit var settings: SettingsPrefs
    private lateinit var repository: RuleRepository
    private var keys = mutableListOf<AiKey>()

    /** One row of the model picker: [id] is what is sent to Google, [title] is what the user reads. */
    private class ModelOption(val id: String, val title: String) {
        override fun toString() = title
    }

    private var options = mutableListOf<ModelOption>()
    private var selectedModelId = ""
    private var rawModelIds: List<String> = emptyList()
    private var showAllModels = false
    private lateinit var modelIdText: TextView

    private lateinit var switchEnabled: SwitchMaterial
    private lateinit var switchGate: SwitchMaterial
    private lateinit var strictStatus: LinearLayout
    private val platformChips = LinkedHashMap<String, Chip>()
    private lateinit var radioRuleFirst: RadioButton
    private lateinit var radioAiFirst: RadioButton
    private lateinit var modelDropdown: AutoCompleteTextView
    private lateinit var keysContainer: LinearLayout
    private var keysSubtitle: TextView? = null
    private val fields = LinkedHashMap<String, TextInputEditText>()
    private lateinit var editBackupPass: TextInputEditText


    // Simulator inputs
    private lateinit var simMessage: TextInputEditText
    private lateinit var simTitle: TextInputEditText
    private lateinit var simSender: TextInputEditText
    private lateinit var simFirstMessage: SwitchMaterial
    private lateinit var simResult: LinearLayout
    private lateinit var simCard: View
    private var simPlatform = "FACEBOOK"
    private var simOrder = "SETTING" // SETTING | RULE | AI

    private lateinit var scroll: ScrollView

    // Set right before recreate() after a restore/reset, so onPause() does not overwrite the new
    // config with the stale on-screen form values.
    private var skipSaveOnPause = false

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Balasan AI (Gemini)"
        settings = SettingsPrefs(applicationContext)
        repository = RuleRepository(applicationContext)
        val config = settings.aiConfig
        keys = config.keys.toMutableList()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(24))
        }

        // ---- Card: status ----
        content.addView(
            card(
                "Status", "Atur siapa yang membalas kalau rule tidak cocok.",
                "Cara kerja balasan AI",
                "• AI hanya memakai data dari form toko di halaman ini serta stok kasir dan info produk (halaman Balasan Tanpa AI). Kalau jawabannya tidak ada, AI membalas teks template cadangan.\n\n" +
                    "• Chat grup tidak pernah dijawab AI.\n\n" +
                    "• Pesan pelanggan dikirim ke Google Gemini. Paket gratis bisa dipakai Google untuk peningkatan produk, jadi jangan menaruh data rahasia di form."
            ) { c ->
                switchEnabled = switchOf("Balasan AI aktif", config.enabled)
                c.addView(switchRow(
                    switchEnabled, "Balasan AI aktif",
                    "Menyalakan AI (Gemini) untuk menjawab pesan yang tidak punya rule.\n\nAI hanya benar-benar aktif di sebuah platform kalau tiga syarat terpenuhi: sakelar ini nyala, ada API key, dan platform itu dicentang di \"AI membalas di platform\". Kartu \"Mode balasan per platform\" di bawah menunjukkan hasilnya.\n\nTemplate cadangan dan jawaban dari data TIDAK memakai AI; keduanya diatur di halaman Balasan Tanpa AI."
                ))
                switchGate = switchOf("Hemat token: pra-saring AI", config.aiGate)
                c.addView(switchRow(
                    switchGate, "Hemat token: pra-saring AI",
                    "AI hanya dipanggil kalau ia punya bahan untuk menjawab:\n• kode produk di judul atau pesan dikenali (ada data stok/info), atau\n• pertanyaan menyentuh isi form toko yang SUDAH terisi (alamat, jam buka, ongkir, pembayaran, harga/promo/garansi).\n\nKalau tidak ada keduanya, AI pasti tidak tahu dan hanya akan membalas template, padahal tiap panggilan memakai sekitar 700 token. Maka AI dilewati (0 token) dan template/rule yang menjawab.\n\nMatikan sakelar ini bila ingin AI selalu dicoba untuk setiap pesan."
                ))
                c.addView(labelWithInfo(
                    "Mode balasan per platform", "Mode balasan per platform",
                    "AI AKTIF / AI MATI: apakah AI membalas di platform itu. AI aktif hanya kalau sakelar \"Balasan AI aktif\" nyala, ada API key, dan platform dicentang di \"AI membalas di platform\".\n\n" +
                        "KETAT: platform hanya dibalas (rule, data, AI, template) kalau judul iklan atau pesan memuat kode produk dari data stok atau kata kunci tambahan. Selain itu app diam.\n\n" +
                        "BEBAS: semua pesan diproses seperti biasa.\n\n" +
                        "KETAT/BEBAS diatur di Pengaturan Umum."
                ))
                strictStatus = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                c.addView(strictStatus)
                c.addView(outlinedButton("Ubah Mode ketat (Pengaturan Umum)") {
                    startActivity(Intent(this@AiSettingsActivity, SettingsActivity::class.java))
                })
                c.addView(labelWithInfo(
                    "AI membalas di platform", "Platform untuk AI",
                    "Centang platform tempat AI boleh membalas. Template cadangan dan jawaban dari data punya pilihan platform sendiri di halaman Balasan Tanpa AI. Rule tetap bekerja sesuai pengaturan rule masing-masing."
                ))
                // One fixed row, equal-width chips: selection is shown by fill color only (no check icon),
                // so a selected chip never grows and pushes another platform onto a second line.
                val group = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                listOf("FACEBOOK" to "Facebook", "WHATSAPP" to "WhatsApp", "TELEGRAM" to "Telegram", "INSTAGRAM" to "Instagram")
                    .forEach { (id, name) ->
                        val chip = platformChip(name, id in config.platforms)
                        platformChips[id] = chip
                        group.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            marginEnd = dp(6)
                        })
                    }
                c.addView(group)
                c.addView(labelWithInfo(
                    "Urutan balasan", "Urutan balasan: rule atau AI dulu?",
                    "RULE DULU (bawaan, hemat limit)\n" +
                        "Rule yang cocok menjawab, dan AI tidak dipanggil. AI hanya mengisi pesan yang tidak punya rule.\n\n" +
                        "AI DULU (cocok untuk pertanyaan stok)\n" +
                        "Setiap pesan dicek AI lebih dulu dengan data stok. Kalau AI memberi jawaban isi (misalnya \"ready\"), jawaban AI yang dikirim, walaupun ada rule yang cocok.\n\n" +
                        "Kalau AI tidak tahu, gagal, atau kena limit, rule langsung menjawab tanpa menunggu. Batas tunggu AI sekitar 10 detik.\n\n" +
                        "Pada kedua mode: rule yang sedang dijeda tetap membuat AI diam, dan alur percakapan (conversation flow) selalu didahulukan.\n\n" +
                        "Tips hemat limit: pakai RULE DULU, hapus rule pertanyaan stok (mis. \"apa ini masih ada?\") supaya AI yang menjawab, dan biarkan pertanyaan lain dijawab rule."
                ))
                val order = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
                radioRuleFirst = orderRadio("Rule dulu, AI cadangan", !config.aiFirst)
                radioAiFirst = orderRadio("AI dulu, rule cadangan", config.aiFirst)
                order.addView(radioRuleFirst, RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f))
                order.addView(radioAiFirst, RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f))
                c.addView(order)
            }
        )

        // ---- Card: API keys ----
        content.addView(
            card(
                "API Key", "Beberapa key, otomatis ganti saat kena limit.",
                "API Key Gemini",
                "• Dapatkan key gratis di aistudio.google.com.\n\n" +
                    "• Pakai key dari akun atau project Google yang BERBEDA supaya limitnya terpisah.\n\n" +
                    "• Kalau satu key kena limit, app langsung memakai key berikutnya dan mengistirahatkan key itu sampai limitnya pulih (titik kuning = istirahat, hijau = siap).",
                collapsible = true,
                startCollapsed = keys.isNotEmpty(),
                onSubtitle = { keysSubtitle = it }
            ) { c ->
                keysContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                c.addView(keysContainer)
                c.addView(outlinedButton("+ Tambah API Key") { showAddKeyDialog() })
            }
        )

        // ---- Card: model ----
        content.addView(
            card(
                "Model AI", "Pilih satu model.",
                "Memilih model",
                "• Lite: paling hemat limit dan cepat.\n• Flash: lebih pintar, limit lebih cepat habis.\n• Pro: paling pintar, tapi limit gratisnya kecil.\n\n" +
                    "Yang berlabel \"terbaru otomatis\" paling aman: Google selalu mengarahkannya ke versi yang masih tersedia, jadi tidak akan hilang.\n\n" +
                    "Tombol \"Muat daftar model\" mengambil daftar dari akun Anda. Daftar disaring ke model teks; \"Tampilkan semua\" menampilkan seluruhnya (termasuk model gambar/suara yang tidak cocok untuk chat)."
            ) { c ->
                val dropdownLayout = LayoutInflater.from(this).inflate(R.layout.view_ai_dropdown, c, false) as TextInputLayout
                dropdownLayout.hint = "Pilih model"
                modelDropdown = dropdownLayout.findViewById(R.id.aiDropdown)
                modelDropdown.isSaveEnabled = false
                dropdownLayout.isSaveEnabled = false
                modelDropdown.setOnItemClickListener { _, _, pos, _ ->
                    selectedModelId = options[pos].id
                    dirty = true
                    modelIdText.text = "ID model: $selectedModelId"
                }
                c.addView(dropdownLayout)
                modelIdText = TextView(this).apply {
                    textSize = 12f
                    setTextColor(color(R.color.field_hint))
                    setPadding(dp(4), dp(6), 0, 0)
                }
                c.addView(modelIdText)
                options = optionsFor(FALLBACK_MODEL_IDS, config.model)
                applyOptions(config.model)
                c.addView(outlinedButton("Muat daftar model dari Gemini") { loadModels() })
                c.addView(outlinedButton("Tampilkan semua model (lengkap)") { toggleShowAll() })
            }
        )

        // ---- Card: knowledge form ----
        val k = config.knowledge
        content.addView(
            card(
                "Form pengetahuan toko", "AI menjawab hanya dari isian ini.",
                "Form pengetahuan toko",
                "Makin lengkap isian ini, makin akurat jawaban AI. Hanya isi hal yang berlaku umum untuk semua produk (alamat, jam buka, ongkir, cara bayar).\n\n" +
                    "Detail per produk (bahan, ukuran, garansi) cukup di file info produk, bukan di sini, supaya hemat token.\n\n" +
                    "Saran untuk \"Aturan tambahan\": tulis catatan umum sekali saja, misalnya \"Ukuran dan berat referensi pabrik, bisa selisih 1-3 cm; cek langsung saat transaksi.\" lalu aturan seperti \"tidak melayani COD\"."
            ) { c ->
                addField(c, "namaToko", "Nama toko", k.namaToko, false)
                addField(c, "alamat", "Alamat / cabang (mis. Store Sleman: …, Store Solo: …)", k.alamat, true)
                addField(c, "jamBuka", "Jam buka", k.jamBuka, false)
                addField(c, "pengirimanOngkir", "Pengiriman & ongkir", k.pengirimanOngkir, true)
                addField(c, "pembayaran", "Cara pembayaran", k.pembayaran, true)
                addField(c, "infoProduk", "Info produk & harga umum", k.infoProduk, true)
                addField(c, "gayaBahasa", "Gaya bahasa", k.gayaBahasa, true)
                addField(c, "aturanTambahan", "Aturan tambahan (mis. tidak melayani COD)", k.aturanTambahan, true)
            }
        )

        // ---- Card: chat simulator ----
        simCard = card(
            "Simulasi chat", "Tulis chat sendiri, lihat siapa yang menjawab dan kenapa.",
            "Simulasi chat",
            "Simulasi memakai logika yang SAMA dengan balasan asli: Mode ketat, rule yang ada, urutan (rule/AI dulu), data stok, form toko, dan AI sungguhan.\n\n" +
                "• Tidak ada pesan yang dikirim ke siapa pun, dan jeda/riwayat kontak tidak diubah.\n" +
                "• AI dipanggil sungguhan, jadi memakai 1 permintaan limit (kecuali jawabannya diambil dari cache).\n" +
                "• Yang tidak ikut dihitung: jeda per kontak dan proteksi loop (itu butuh riwayat chat asli).\n" +
                "• Auto-reply mati, jeda (snooze), blacklist, dan kontak yang di-ignore tetap dihormati, seperti aslinya.\n\n" +
                "Cara pakai: isi judul iklan (boleh dengan kode produk, mis. \"Kursi Hidrolik Minimalis K102\"), isi pesan pelanggan atau ketuk salah satu contoh, pilih platform, lalu Jalankan. Hasilnya: kotak besar di atas = keputusan akhir, di bawahnya langkah pemeriksaan satu per satu."
        ) { c ->
            c.addView(label("1. Pesan yang masuk"))
            simTitle = field("Judul iklan (mis. Kursi Hidrolik Minimalis K102)", "", false)
            c.addView(simTitle.parentLayout())
            simMessage = field("Pesan pelanggan", "", true)
            c.addView(simMessage.parentLayout())
            c.addView(TextView(this).apply {
                text = "Contoh cepat:"
                textSize = 12f
                setTextColor(color(R.color.field_hint))
                setPadding(0, dp(2), 0, dp(2))
            })
            val examples = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            listOf("Ready?", "Harga?", "Ongkir?", "Halo").forEach { sample ->
                val chip = platformChip(sample, false)
                chip.isCheckable = false
                chip.setOnClickListener { simMessage.setText(sample) }
                examples.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) })
            }
            c.addView(examples)
            simSender = field("Nama pelanggan", "Pelanggan Tes", false)
            c.addView(simSender.parentLayout())

            c.addView(label("2. Kondisi"))
            c.addView(chipRow(
                listOf("FACEBOOK" to "Facebook", "WHATSAPP" to "WhatsApp", "TELEGRAM" to "Telegram", "INSTAGRAM" to "Instagram"),
                simPlatform
            ) { simPlatform = it })
            c.addView(TextView(this).apply {
                text = "Urutan balasan untuk tes ini"
                textSize = 12f
                setTextColor(color(R.color.field_hint))
                setPadding(0, dp(8), 0, dp(2))
            })
            c.addView(chipRow(
                listOf("SETTING" to "Sesuai pengaturan", "RULE" to "Rule dulu", "AI" to "AI dulu"),
                simOrder
            ) { simOrder = it })
            simFirstMessage = SwitchMaterial(this).apply {
                text = "Anggap ini pesan pertama dari pelanggan"
                setTextColor(color(R.color.text_primary))
                setPadding(0, dp(10), 0, dp(4))
            }
            c.addView(simFirstMessage)

            c.addView(filledButton("Jalankan simulasi") { runSimulation() })
            c.addView(outlinedButton("Kosongkan form dan hasil") {
                simMessage.setText("")
                simTitle.setText("")
                simFirstMessage.isChecked = false
                simResult.removeAllViews()
                simResult.visibility = View.GONE
            })
            simResult = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                visibility = View.GONE
                setPadding(0, dp(12), 0, 0)
            }
            c.addView(simResult)
        }
        content.addView(simCard)

        // ---- Card: backup ----
        content.addView(
            card(
                "Backup & Restore halaman AI", "Cadangan lengkap, terenkripsi.",
                "Backup halaman AI",
                "Mencadangkan SELURUH halaman ini: API key, model, urutan balasan, form toko, teks fallback, URL stok dan info.\n\n" +
                    "• Dienkripsi dengan passphrase yang Anda isi di sini.\n" +
                    "• Terpisah dari Backup di Pengaturan (yang hanya rule dan pengaturan), tapi memakai token dan repo GitHub yang sama.\n" +
                    "• Di HP baru: isi passphrase yang sama, lalu tekan Restore (tanpa token).\n\n" +
                    "JANGAN sampai lupa passphrase: tidak bisa dipulihkan."
            ) { c ->
                c.addView(labelWithInfo(
                    "Passphrase", "Passphrase backup",
                    "Kata sandi yang mengunci backup. Backup disimpan terenkripsi di GitHub, jadi tanpa passphrase yang sama isinya tidak bisa dibuka siapa pun, termasuk Anda.\n\n" +
                        "• Minimal 6 karakter.\n" +
                        "• Catat di tempat aman. Kalau lupa, backup tidak bisa dipulihkan.\n" +
                        "• Saat restore di HP lain, isi passphrase yang SAMA."
                ))
                editBackupPass = field("Passphrase backup AI (min. 6 karakter)", settings.aiBackupPassphrase, false).asSecret()
                c.addView(editBackupPass.parentLayout())
                c.addView(labelWithInfo(
                    "Backup ke GitHub", "Cara backup",
                    "1. Isi passphrase di atas (min. 6 karakter).\n" +
                        "2. Pastikan token GitHub sudah diisi di Pengaturan > Backup Online (cukup sekali; backup rule dan backup AI memakai token dan repo yang sama).\n" +
                        "3. Ketuk \"Backup halaman AI sekarang\".\n" +
                        "4. Tunggu sampai muncul dialog \"Backup berhasil\" yang menyebut jam dan isi yang dicadangkan. Kalau tidak muncul dialog itu, backup BELUM tersimpan.\n\n" +
                        "Yang dicadangkan: API key, model, urutan balasan, form toko, teks template, URL stok dan info produk, serta pengaturan jawab dari data."
                ))
                c.addView(filledButton("Backup halaman AI sekarang") { backupAi() })
                c.addView(labelWithInfo(
                    "Restore dari backup", "Cara restore / pindah HP",
                    "1. Di HP tujuan, pasang app lalu buka halaman ini.\n" +
                        "2. Isi passphrase yang SAMA dengan saat backup.\n" +
                        "3. Repo backup harus sama dengan saat backup (cek di Pengaturan > Backup Online). Token tidak diperlukan untuk restore.\n" +
                        "4. Ketuk \"Restore halaman AI dari backup\" lalu konfirmasi.\n" +
                        "5. Dialog \"Restore berhasil\" menampilkan apa saja yang dipulihkan; halaman dimuat ulang setelah ditutup.\n\n" +
                        "PERHATIAN: semua isian AI di HP ini diganti isi backup, termasuk pengaturan Stok & Info Produk."
                ))
                c.addView(outlinedButton("Restore halaman AI dari backup") { restoreAi() })
            }
        )

        // ---- Card: reset ----
        content.addView(
            card("Reset", "Kosongkan semua isian dan pengaturan AI di HP ini.", null, null) { c ->
                c.addView(outlinedButton("Reset / kosongkan semua isian AI") { confirmReset() }.apply {
                    setTextColor(color(R.color.accent_warm))
                    strokeColor = ColorStateList.valueOf(color(R.color.accent_warm))
                })
            }
        )

        // ---- Bottom bar: progress + actions (no status text: feedback is Snackbar / dialog) ----
        progress = LinearProgressIndicator(this).apply {
            isIndeterminate = true
            setIndicatorColor(color(R.color.accent))
            visibility = View.INVISIBLE
        }
        bottomBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.surface))
            addView(progress)
            addView(LinearLayout(this@AiSettingsActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                addView(outlinedButton("Uji chat") { scrollToSimulator() }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
                })
                addView(MaterialButton(this@AiSettingsActivity).apply {
                    text = "Simpan"
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener { saveNow(announce = true) }
                })
            })
        }

        scroll = ScrollView(this).apply { addView(content) }
        root = CoordinatorLayout(this).apply {
            setBackgroundColor(color(R.color.background))
            addView(LinearLayout(this@AiSettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
                addView(bottomBar)
            }, CoordinatorLayout.LayoutParams(CoordinatorLayout.LayoutParams.MATCH_PARENT, CoordinatorLayout.LayoutParams.MATCH_PARENT))
        }
        setContentView(root)

        // Anything that changes a setting marks the page as edited (see [dirty]).
        switchGate.setOnCheckedChangeListener { _, _ -> dirty = true }
        switchEnabled.setOnCheckedChangeListener { _, _ -> dirty = true; refreshStrictStatus() }
        platformChips.values.forEach {
            it.setOnCheckedChangeListener { _, _ -> dirty = true; refreshStrictStatus() }
        }
        refreshStrictStatus()
        listOf(radioRuleFirst, radioAiFirst).forEach {
            it.setOnCheckedChangeListener { _, _ -> dirty = true }
        }

        renderKeys()
    }

    override fun onResume() {
        super.onResume()
        if (::strictStatus.isInitialized) refreshStrictStatus()
    }

    /** One tidy row per platform: AI on/off pill (toggle + key + platform), KETAT/BEBAS pill and the reason. */
    private fun refreshStrictStatus() {
        if (!::strictStatus.isInitialized || !::switchEnabled.isInitialized) return
        val strict = StrictGate.parsePlatforms(settings.strictPlatformsCsv)
        val names = listOf("FACEBOOK" to "Facebook", "WHATSAPP" to "WhatsApp", "TELEGRAM" to "Telegram", "INSTAGRAM" to "Instagram")
        strictStatus.removeAllViews()
        names.forEachIndexed { index, (id, label) ->
            val ticked = platformChips[id]?.isChecked == true
            val aiOn = switchEnabled.isChecked && keys.isNotEmpty() && ticked
            val isStrict = id in strict
            val aiReason = when {
                aiOn -> "AI membalas di platform ini."
                !switchEnabled.isChecked -> "AI mati: sakelar \"Balasan AI aktif\" belum dinyalakan."
                keys.isEmpty() -> "AI mati: belum ada API key."
                else -> "AI mati: platform belum dicentang di \"AI membalas di platform\"."
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(this@AiSettingsActivity).apply {
                    text = label
                    textSize = 14f
                    setTextColor(color(R.color.text_primary))
                    setTypeface(typeface, Typeface.BOLD)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(pill(if (aiOn) "AI AKTIF" else "AI MATI", if (aiOn) color(R.color.success) else color(R.color.text_secondary)))
                addView(pill(if (isStrict) "KETAT" else "BEBAS", if (isStrict) color(R.color.warning) else color(R.color.info)))
            })
            row.addView(TextView(this).apply {
                text = aiReason + if (isStrict) " Platform ketat: hanya dibalas jika ada kode produk atau kata kunci." else ""
                textSize = 12f
                setTextColor(color(R.color.field_hint))
                setPadding(0, dp(2), 0, 0)
            })
            strictStatus.addView(row)
            if (index < names.lastIndex) strictStatus.addView(View(this).apply {
                setBackgroundColor(color(R.color.divider))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            })
        }
    }

    private fun pill(text: String, tint: Int) = TextView(this).apply {
        this.text = text
        textSize = 10f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(color(R.color.button_text))
        setPadding(dp(8), dp(2), dp(8), dp(2))
        background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(tint) }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(6) }
    }

    private fun scrollToSimulator() {
        saveNow(announce = false)
        scroll.post { scroll.smoothScrollTo(0, (simCard.top - dp(28)).coerceAtLeast(0)) }
    }

    // ---------- keys ----------

    private fun renderKeys() {
        refreshStrictStatus()
        keysContainer.removeAllViews()
        val readyNow = GeminiClient(settings).let { c -> keys.count { c.cooldownUntil(it) <= System.currentTimeMillis() } }
        keysSubtitle?.text = if (keys.isEmpty()) "Belum ada key. Ketuk untuk menambah."
        else "${keys.size} key · $readyNow siap dipakai · ketuk judul untuk buka/tutup"
        if (keys.isEmpty()) {
            keysContainer.addView(TextView(this).apply {
                text = "Belum ada API key."
                textSize = 13f
                setTextColor(color(R.color.field_hint))
                setPadding(0, dp(6), 0, 0)
            })
            return
        }
        val client = GeminiClient(settings)
        val now = System.currentTimeMillis()
        keys.forEachIndexed { index, key ->
            val until = client.cooldownUntil(key)
            val resting = until > now
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = rounded(color(R.color.field_input_background), color(R.color.divider), 10)
                setPadding(dp(12), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            }
            row.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(if (resting) color(R.color.warning) else color(R.color.accent))
                }
                layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(10) }
            })
            row.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                addView(TextView(this@AiSettingsActivity).apply {
                    text = key.label
                    setTextColor(color(R.color.text_primary))
                    setTypeface(typeface, Typeface.BOLD)
                })
                addView(TextView(this@AiSettingsActivity).apply {
                    text = "…${key.key.takeLast(4)}  ·  " + if (resting) "istirahat sampai ${timeFormat.format(until)}" else "siap dipakai"
                    setTextColor(color(R.color.field_hint))
                    textSize = 12f
                })
            })
            row.addView(MaterialButton(this, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                text = "Hapus"
                setTextColor(color(R.color.accent_warm))
                // Removing a key used to happen on one tap with no warning.
                setOnClickListener {
                    AlertDialog.Builder(this@AiSettingsActivity)
                        .setTitle("Hapus API key \"${key.label}\"?")
                        .setMessage("Key ini tidak dipakai lagi setelah kamu menekan Simpan.")
                        .setPositiveButton("Hapus") { _, _ ->
                            if (index < keys.size && keys[index] == key) {
                                keys.removeAt(index)
                                dirty = true
                                renderKeys()
                            }
                        }
                        .setNegativeButton("Batal", null)
                        .show()
                }
            })
            keysContainer.addView(row)
        }
    }

    private fun showAddKeyDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val label = field("Label (mis. Akun 1)", "Akun ${keys.size + 1}", false)
        val key = field("API key (AIza…)", "", false).asSecret()
        box.addView(label.parentLayout())
        box.addView(key.parentLayout())
        AlertDialog.Builder(this)
            .setTitle("Tambah API Key")
            .setView(box)
            .setPositiveButton("Tambah") { _, _ ->
                val value = key.text.toString().trim()
                if (value.length < 20) {
                    snack("Key tidak valid", error = true)
                } else if (keys.any { it.key == value }) {
                    snack("Key itu sudah ada", error = true)
                } else {
                    keys.add(AiKey(label.text.toString().trim().ifEmpty { "Akun ${keys.size + 1}" }, value))
                    dirty = true
                    renderKeys()
                    snack("Key ditambahkan. Tekan Simpan untuk menyimpan.")
                }
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    // ---------- model ----------

    /** Picker rows for [ids]; the saved model is always selectable even if it is not in [ids]. */
    private fun optionsFor(ids: List<String>, currentId: String): MutableList<ModelOption> {
        val out = ids.map { ModelOption(it, GeminiClient.friendlyTitle(it)) }.toMutableList()
        if (out.none { it.id == currentId }) out.add(0, ModelOption(currentId, GeminiClient.friendlyTitle(currentId)))
        return out
    }

    private fun applyOptions(selectedId: String) {
        selectedModelId = selectedId
        modelDropdown.setAdapter(ModelAdapter(options))
        modelDropdown.setText(options.firstOrNull { it.id == selectedId }?.title ?: selectedId, false)
        modelIdText.text = "ID model: $selectedId"
    }

    /** Two-line rows (readable name + raw id) that wrap instead of being cut off. */
    private inner class ModelAdapter(private val items: List<ModelOption>) :
        ArrayAdapter<ModelOption>(this@AiSettingsActivity, R.layout.item_ai_model, items) {

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View = row(position, convertView, parent)
        override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View = row(position, convertView, parent)

        private fun row(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: LayoutInflater.from(context).inflate(R.layout.item_ai_model, parent, false)
            val item = items[position]
            v.findViewById<TextView>(R.id.modelTitle).text = item.title
            v.findViewById<TextView>(R.id.modelId).text = item.id
            return v
        }

        // The picker must always list every row, never filter by the text currently in the field.
        override fun getFilter(): android.widget.Filter = object : android.widget.Filter() {
            override fun performFiltering(constraint: CharSequence?) = FilterResults().apply {
                values = items
                count = items.size
            }
            override fun publishResults(constraint: CharSequence?, results: FilterResults?) = notifyDataSetChanged()
        }
    }

    private fun toggleShowAll() {
        if (rawModelIds.isEmpty()) {
            snack("Tekan \"Muat daftar model dari Gemini\" dulu", error = true)
            return
        }
        showAllModels = !showAllModels
        showModelList()
    }

    private fun showModelList() {
        val current = selectedModelId.ifEmpty { FALLBACK_MODEL_IDS.first() }
        // Normal view: only chat-capable text models + always-valid "-latest" aliases. "Lengkap" view:
        // everything Google returns (image, audio, tts, experimental...), sorted by name.
        val ids = if (showAllModels) rawModelIds.sorted() else GeminiClient.curateIds(rawModelIds + FALLBACK_MODEL_IDS)
        options = optionsFor(ids, current)
        applyOptions(current)
        snack(
            if (showAllModels) "Menampilkan semua ${rawModelIds.size} model Google (banyak yang bukan untuk chat)"
            else "${ids.size} model teks tersedia dari ${rawModelIds.size} model Google"
        )
    }

    private fun loadModels() {
        val key = keys.firstOrNull()
        if (key == null) {
            snack("Tambah API key dulu", error = true)
            return
        }
        setBusy(true)
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { GeminiClient(settings).listModels(key.key) }
            setBusy(false)
            if (list.isEmpty()) {
                snack("Gagal memuat daftar model (cek key dan jaringan)", error = true)
            } else {
                rawModelIds = list
                showModelList()
            }
        }
    }

    // ---------- save ----------

    private fun addField(parent: LinearLayout, id: String, hint: String, value: String, multi: Boolean) {
        val f = field(hint, value, multi)
        fields[id] = f
        parent.addView(f.parentLayout())
    }

    /**
     * Only what this page owns is taken from the form. Stock/info URLs, the data-answer settings and the template live
     * on the "Balasan Tanpa AI" page, so they are kept from the stored config instead of being overwritten.
     */
    private fun currentConfig(): AiConfig = settings.aiConfig.copy(
        enabled = switchEnabled.isChecked,
        aiGate = switchGate.isChecked,
        platforms = platformChips.filter { it.value.isChecked }.keys.toList(),
        keys = keys.toList(),
        model = selectedModelId.ifEmpty { FALLBACK_MODEL_IDS.first() },
        knowledge = AiKnowledge(
            namaToko = text("namaToko"),
            alamat = text("alamat"),
            jamBuka = text("jamBuka"),
            pengirimanOngkir = text("pengirimanOngkir"),
            pembayaran = text("pembayaran"),
            infoProduk = text("infoProduk"),
            gayaBahasa = text("gayaBahasa"),
            aturanTambahan = text("aturanTambahan")
        ),
        aiFirst = radioAiFirst.isChecked
    )

    private fun text(id: String): String = fields[id]?.text?.toString()?.trim().orEmpty()

    private fun saveNow(announce: Boolean) {
        dirty = false
        settings.aiConfig = currentConfig()
        settings.aiBackupPassphrase = editBackupPass.text.toString()
        if (announce) snack("Tersimpan")
    }

    // ---------- chat simulator (same pipeline as the live service) ----------

    private fun runSimulation() {
        saveNow(announce = false)
        val message = simMessage.text?.toString()?.trim().orEmpty()
        if (message.isEmpty()) {
            snack("Tulis pesan pelanggan dulu", error = true)
            return
        }
        val titleText = simTitle.text?.toString()?.trim().orEmpty()
        val sender = simSender.text?.toString()?.trim().orEmpty().ifEmpty { "Pelanggan Tes" }
        val platform = Platform.valueOf(simPlatform)
        val cfg = settings.aiConfig
        val aiFirst = when (simOrder) {
            "RULE" -> false
            "AI" -> true
            else -> cfg.aiFirst
        }
        val orderLabel = (if (aiFirst) "AI dulu, rule cadangan" else "Rule dulu, AI cadangan") +
            if (simOrder == "SETTING") " (sesuai pengaturan)" else " (dipilih untuk tes ini)"
        val firstMessage = simFirstMessage.isChecked

        // Guards the real service applies before any rule or AI is considered.
        val guard = when {
            !settings.masterEnabled -> "Auto-reply sedang DIMATIKAN (saklar utama)."
            settings.isSnoozed() -> "Auto-reply sedang dijeda (snooze)."
            settings.isGloballyIgnored(sender) -> "Kontak \"$sender\" ada di daftar ignore."
            settings.isBlacklisted(message) -> "Pesan cocok pola blacklist."
            else -> null
        }
        if (guard != null) {
            renderTrace(
                listOf(
                    TraceStep(TraceStep.Kind.WARN, "Dalam kondisi nyata TIDAK ada balasan", guard),
                    TraceStep(TraceStep.Kind.INFO, "Catatan", "Ubah pengaturan itu dulu kalau ingin menguji rule/AI.")
                )
            )
            return
        }

        setBusy(true)
        simResult.visibility = View.GONE
        lifecycleScope.launch {
            // Mode ketat comes first, exactly like the live service: no keyword -> nothing else is even considered.
            val strictPlatforms = StrictGate.parsePlatforms(settings.strictPlatformsCsv)
            val strictStep: TraceStep
            if (StrictGate.isStrict(strictPlatforms, platform)) {
                val hasStockCode = withContext(Dispatchers.IO) {
                    StockSource.matchItems(cfg, titleText.ifEmpty { null }, message)?.items?.isNotEmpty() == true
                }
                val allowed = StrictGate.allows(
                    strictPlatforms, platform, hasStockCode,
                    StrictGate.parseKeywords(settings.strictKeywords), titleText.ifEmpty { null }, message
                )
                if (!allowed) {
                    setBusy(false)
                    renderTrace(
                        listOf(
                            TraceStep(
                                TraceStep.Kind.INFO, "Mode ketat aktif di platform ini",
                                "Balasan hanya diproses kalau judul/pesan memuat kode produk dari data stok atau kata kunci tambahan."
                            ),
                            TraceStep(
                                TraceStep.Kind.FINAL, "TIDAK DIBALAS: didiamkan Mode ketat",
                                "Tidak ada kode produk di judul/pesan dan tidak ada kata kunci tambahan yang cocok. Rule, data, AI, dan template tidak dijalankan."
                            )
                        )
                    )
                    return@launch
                }
                strictStep = TraceStep(
                    TraceStep.Kind.OK, "Mode ketat: lolos",
                    if (hasStockCode) "Kode produk dari data stok ditemukan di judul/pesan." else "Kata kunci tambahan cocok dengan judul/pesan."
                )
            } else {
                strictStep = TraceStep(TraceStep.Kind.INFO, "Mode ketat tidak aktif di platform ini", "Semua pesan diproses seperti biasa.")
            }
            var aiRaw: AiReplier.Outcome? = null
            val evaluator = RuleEvaluator(repository, settings, DeviceConditionChecker(applicationContext))
            // A fresh, never-used contact key: no pause / repeat-guard history applies to a simulation.
            val eval = evaluator.evaluate(platform, sender, false, message, firstMessage, "SIMULASI::$sender", null)
            val dataCfg = cfg.data
            val plan = ReplyOrchestrator.plan(
                eval, aiFirst, false,
                data = if (dataCfg.enabled) {
                    {
                        val a = withContext(Dispatchers.IO) {
                            DataAnswerEngine.answerFor(cfg, platform, false, titleText.ifEmpty { null }, message)
                        }
                        a?.let {
                            AiReplier.Outcome.Reply(it.text, ReplyOrchestrator.DATA_LABEL, false, it.trace).also { r -> aiRaw = r }
                        }
                    }
                } else null,
                dataFirst = dataCfg.dataFirst
            ) {
                val o = AiReplier(settings).fallbackAnswer(platform, false, titleText.ifEmpty { null }, message)
                aiRaw = o
                if (o is AiReplier.Outcome.NotApplicable) null else o
            }
            val steps = listOf(strictStep) + SimulationReport.build(orderLabel, eval, plan, aiRaw) { rulePreview(it, sender, message) }
            setBusy(false)
            renderTrace(steps)
            renderKeys()
        }
    }

    /** What a rule would send, using the same variant/send-mode and header/footer/replacement rules as live. */
    private fun rulePreview(rule: Rule, sender: String, message: String): String {
        val variants = rule.replyVariants.filter { it.isNotBlank() }.ifEmpty { listOf(rule.replyText) }
        fun transform(text: String): String {
            val withReplacements = settings.applyCustomReplacements(text, sender, message)
            val parts = mutableListOf<String>()
            settings.replyHeader.trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            parts.add(withReplacements)
            settings.replyFooter.trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
            return parts.joinToString("\n")
        }
        return when (rule.sendMode) {
            ReplySendMode.FIRST -> transform(variants.first())
            ReplySendMode.RANDOM ->
                if (variants.size == 1) transform(variants.first())
                else "(acak dari ${variants.size} variasi, contoh) " + transform(variants.random())
            ReplySendMode.ALL -> variants.joinToString("\n— lalu —\n") { transform(it) }
        }
    }

    private fun renderTrace(steps: List<TraceStep>) {
        simResult.removeAllViews()
        val verdict = steps.lastOrNull { it.kind == TraceStep.Kind.FINAL || it.kind == TraceStep.Kind.FAIL }
            ?: steps.firstOrNull { it.kind == TraceStep.Kind.WARN }
        if (verdict != null) simResult.addView(verdictCard(verdict))
        val rest = steps.filter { it !== verdict }
        if (rest.isNotEmpty()) {
            simResult.addView(label("Langkah pemeriksaan"))
            rest.forEach { step -> simResult.addView(traceRow(step)) }
        }
        simResult.addView(TextView(this).apply {
            text = "Simulasi tidak mengirim pesan apa pun."
            textSize = 11f
            setTextColor(color(R.color.field_hint))
            setPadding(0, dp(8), 0, 0)
        })
        simResult.visibility = View.VISIBLE
        scroll.post { scroll.smoothScrollTo(0, simResult.top + simCard.top - dp(80)) }
    }

    /** The big box at the top of the result: the final decision and, when someone answers, the reply itself. */
    private fun verdictCard(step: TraceStep): View {
        val replied = step.title.startsWith("JAWABAN")
        val accent = if (replied) color(R.color.accent) else color(R.color.accent_warm)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(color(R.color.field_input_background), accent, 14)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        box.addView(TextView(this).apply {
            text = step.title
            textSize = 16f
            setTextColor(accent)
            setTypeface(typeface, Typeface.BOLD)
        })
        if (step.detail.isNotEmpty()) {
            box.addView(TextView(this).apply {
                text = step.detail
                textSize = 14f
                setTextColor(color(R.color.text_primary))
                setLineSpacing(dp(2).toFloat(), 1f)
                setPadding(0, dp(8), 0, 0)
                setTextIsSelectable(true)
            })
        }
        if (replied && step.detail.isNotEmpty()) {
            box.addView(outlinedButton("Salin balasan") {
                (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                    .setPrimaryClip(android.content.ClipData.newPlainText("Balasan simulasi", step.detail))
                snack("Balasan disalin")
            })
        }
        return box
    }

    private fun traceRow(step: TraceStep): View {
        val accent = when (step.kind) {
            TraceStep.Kind.OK -> color(R.color.accent)
            TraceStep.Kind.FINAL -> color(R.color.accent)
            TraceStep.Kind.WARN -> color(R.color.warning)
            TraceStep.Kind.FAIL -> color(R.color.accent_warm)
            TraceStep.Kind.INFO -> color(R.color.field_hint)
        }
        val isFinal = step.kind == TraceStep.Kind.FINAL
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(if (isFinal) color(R.color.field_input_background) else color(R.color.surface), if (isFinal) accent else color(R.color.divider), 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        row.addView(View(this).apply {
            setBackgroundColor(accent)
            layoutParams = LinearLayout.LayoutParams(dp(4), LinearLayout.LayoutParams.MATCH_PARENT).apply { marginEnd = dp(10) }
        })
        row.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@AiSettingsActivity).apply {
                text = step.title
                textSize = if (isFinal) 15f else 13f
                setTextColor(if (isFinal) accent else color(R.color.text_primary))
                setTypeface(typeface, Typeface.BOLD)
            })
            if (step.detail.isNotEmpty()) {
                addView(TextView(this@AiSettingsActivity).apply {
                    text = step.detail
                    textSize = if (isFinal) 15f else 13f
                    setTextColor(if (isFinal) color(R.color.text_primary) else color(R.color.field_label))
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(0, dp(4), 0, 0)
                })
            }
        })
        return row
    }

    // ---------- encrypted backup (whole AI page; separate from the rules/settings backup) ----------

    private fun backupAi() {
        saveNow(announce = false)
        if (settings.aiBackupPassphrase.length < 6) {
            snack("Isi passphrase backup AI dulu (min. 6 karakter)", error = true)
            return
        }
        setBusy(true)
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { AiBackup.backup(settings) }
            setBusy(false)
            when (result) {
                is GitHubBackupClient.Result.Success ->
                    showDialog(
                        "Backup berhasil",
                        "Tersimpan pukul ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(System.currentTimeMillis())}.\n\n" +
                            "Isi yang dicadangkan:\n${describeConfig(settings.aiConfig)}\n\n" +
                            "Disimpan terenkripsi di repo ${settings.githubRepo}.\n" +
                            "Untuk memulihkan di HP lain: isi passphrase yang sama lalu ketuk Restore."
                    )
                is GitHubBackupClient.Result.Failure ->
                    showDialog(
                        "Backup gagal",
                        if (settings.githubToken.isBlank()) "Token backup belum ada. Isi di Pengaturan > Backup Online (cukup sekali), lalu coba lagi."
                        else result.message
                    )
            }
        }
    }

    private fun restoreAi() {
        saveNow(announce = false)
        if (settings.aiBackupPassphrase.isEmpty()) {
            snack("Isi passphrase backup AI dulu", error = true)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Restore halaman AI?")
            .setMessage("Semua isian AI di HP ini (key, form, model, urutan) akan diganti dengan isi backup.")
            .setPositiveButton("Restore") { _, _ -> doRestoreAi() }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun doRestoreAi() {
        setBusy(true)
        lifecycleScope.launch {
            val (config, status) = withContext(Dispatchers.IO) { AiBackup.fetch(settings) }
            setBusy(false)
            if (config == null) {
                showDialog(
                    "Restore gagal",
                    status + "\n\nKemungkinan penyebab:\n• Passphrase tidak sama dengan saat backup.\n• Belum pernah ada backup halaman AI di repo ini.\n• Repo backup berbeda (cek di Pengaturan > Backup Online).\n• Tidak ada koneksi internet."
                )
            } else {
                settings.aiConfig = config
                skipSaveOnPause = true
                AlertDialog.Builder(this@AiSettingsActivity)
                    .setTitle("Restore berhasil")
                    .setMessage(
                        "Dipulihkan pukul ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(System.currentTimeMillis())}:\n" +
                            describeConfig(config) + "\n\nHalaman akan dimuat ulang."
                    )
                    .setPositiveButton("Mengerti", null)
                    .setOnDismissListener { recreate() }
                    .show()
            }
        }
    }

    /** Plain-language summary of what a backup/restore holds, shown in the result dialogs. */
    private fun describeConfig(c: AiConfig): String {
        val k = c.knowledge
        val formFilled = listOf(k.namaToko, k.alamat, k.jamBuka, k.pengirimanOngkir, k.pembayaran, k.infoProduk, k.aturanTambahan)
            .count { it.isNotBlank() }
        val stockUrls = c.stockUrls.lines().count { it.isNotBlank() }
        return "• ${c.keys.size} API key\n" +
            "• Model: ${c.model}\n" +
            "• Urutan: ${if (c.aiFirst) "AI dulu, rule cadangan" else "Rule dulu, AI cadangan"}\n" +
            "• Form toko: $formFilled isian terisi\n" +
            "• Stok: $stockUrls URL, info produk: ${if (c.infoUrl.isNotBlank()) "ada" else "tidak ada"}\n" +
            "• Jawab dari data: ${if (c.data.enabled) "aktif" else "mati"}"
    }

    private fun confirmReset() {
        AlertDialog.Builder(this)
            .setTitle("Hapus semua data AI?")
            .setMessage(
                "Semua API key, form pengetahuan toko, model, teks fallback, URL stok, dan passphrase " +
                    "backup AI di HP ini akan DIHAPUS dan kembali kosong. Tidak bisa dibatalkan.\n\n" +
                    "Backup di GitHub tidak ikut terhapus, jadi masih bisa dipulihkan dengan Restore " +
                    "(selama Anda ingat passphrase-nya)."
            )
            .setPositiveButton("Hapus semua") { _, _ ->
                settings.aiConfig = AiConfig()
                settings.aiKeyCooldownsJson = "{}"
                settings.aiBackupPassphrase = ""
                // Stops onPause() from re-saving the old on-screen values right after the reset.
                skipSaveOnPause = true
                recreate()
            }
            .setNegativeButton("Batal", null)
            .show()
    }


    override fun onPause() {
        super.onPause()
        // Don't lose half-filled forms if the user leaves the screen without pressing Simpan.
        if (::switchEnabled.isInitialized && !skipSaveOnPause && dirty) saveNow(announce = false)
    }
}
