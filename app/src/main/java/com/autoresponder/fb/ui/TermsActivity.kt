package com.autoresponder.fb.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.databinding.ActivityTermsBinding

/**
 * Shown once, blocking, on first launch (must accept to proceed) — and reachable any time
 * afterward from About in read-only mode. Deliberately NOT a [LockProtectedActivity]: the
 * first-launch flow must work before App Lock's own state has any meaning.
 */
class TermsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTermsBinding
    private lateinit var settings: SettingsPrefs

    // Tracked and dismissed in onDestroy() so rotating the screen while this dialog is open
    // can't leak its window (WindowLeaked) — this is the app's very first-launch screen, so
    // this dialog is realistically the very first thing a user could encounter and rotate on.
    private var declineDialog: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTermsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settings = SettingsPrefs(applicationContext)
        binding.textTermsBody.text = TERMS_TEXT

        val viewOnly = intent.getBooleanExtra(EXTRA_VIEW_ONLY, false)
        if (viewOnly) {
            binding.layoutTermsActions.visibility = android.view.View.GONE
            binding.buttonTermsClose.visibility = android.view.View.VISIBLE
            binding.buttonTermsClose.setOnClickListener { finish() }
            return
        }

        binding.checkTermsAgree.setOnCheckedChangeListener { _, checked ->
            binding.buttonTermsAccept.isEnabled = checked
        }
        binding.buttonTermsAccept.setOnClickListener {
            settings.tosAccepted = true
            startActivity(Intent(this, ActivationActivity::class.java))
            finish()
        }
        binding.buttonTermsDecline.setOnClickListener {
            declineDialog = AlertDialog.Builder(this)
                .setTitle("Keluar dari aplikasi?")
                .setMessage("Anda harus menyetujui Syarat & Ketentuan untuk menggunakan AutoChat FC. Aplikasi akan ditutup.")
                .setPositiveButton("Tutup Aplikasi") { _, _ -> finishAffinity() }
                .setNegativeButton("Batal", null)
                .show()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        declineDialog?.dismiss()
    }

    override fun onBackPressed() {
        if (intent.getBooleanExtra(EXTRA_VIEW_ONLY, false)) {
            super.onBackPressed()
        }
        // First-launch mode: back button does nothing — must explicitly Setuju/Tidak Setuju.
    }

    companion object {
        const val EXTRA_VIEW_ONLY = "extra_view_only"
    }
}

private const val TERMS_TEXT = """1. TENTANG APLIKASI

AutoChat FC adalah aplikasi auto-reply pihak ketiga yang berjalan di perangkat Android Anda sendiri. Aplikasi ini bekerja dengan membaca notifikasi yang masuk dari aplikasi pesan (Facebook Messenger, WhatsApp, Telegram, Instagram) dan mengirim balasan otomatis melalui fitur "Quick Reply" bawaan notifikasi tersebut.

AutoChat FC bukan produk resmi, tidak berafiliasi, tidak disponsori, dan tidak didukung oleh Meta (Facebook, WhatsApp, Instagram), Telegram, atau perusahaan induk mereka. Semua nama dan logo platform tersebut adalah merek dagang milik masing-masing pemiliknya.

2. RISIKO PENGGUNAAN — WAJIB DIBACA

Fitur auto-reply pada AutoChat FC tidak menggunakan API resmi dari WhatsApp, Meta, atau Telegram. Semua platform tersebut memiliki Syarat Layanan sendiri yang melarang otomasi/bot tidak resmi pada akun pengguna biasa.

Menggunakan AutoChat FC pada akun WhatsApp/Facebook/Instagram/Telegram Anda berpotensi menyebabkan akun tersebut dibatasi, di-suspend, atau diblokir oleh platform terkait, kapan saja, tanpa pemberitahuan sebelumnya, sepenuhnya di luar kendali AutoChat FC maupun pengembang.

Pengembang tidak bertanggung jawab atas hilangnya akses akun, riwayat percakapan, kontak, atau kerugian lain yang timbul dari pembatasan/pemblokiran akun oleh platform pihak ketiga tersebut.

3. PRIVASI & DATA

Seluruh data (daftar rule, riwayat statistik, isi pesan yang diproses) disimpan secara lokal di perangkat Anda dan tidak dikirim ke server mana pun secara otomatis.

Aplikasi ini menyediakan fitur opsional "Backup Online (GitHub)" di menu Pengaturan, dan hanya mengirim data saat Anda menekan tombol Backup/Restore. Secara default, field Token dan Repo di halaman ini sudah terisi dengan token/repo bawaan milik Fara Creative agar fitur bisa langsung dicoba tanpa setup — artinya data backup default akan masuk ke repo milik Fara Creative, BUKAN repo pribadi Anda, sampai Anda mengganti field tersebut dengan token & repo GitHub milik Anda sendiri dan menekan Simpan. Untuk memastikan data rule Anda hanya tersimpan di tempat yang Anda kendalikan sendiri, disarankan mengganti ke token & repo GitHub pribadi Anda sebelum menggunakan fitur ini secara rutin. Anda bertanggung jawab penuh atas keamanan token dan repo GitHub yang Anda gunakan.

Anda bertanggung jawab penuh atas kepatuhan terhadap hukum privasi yang berlaku apabila menggunakan aplikasi ini untuk membalas pesan pihak lain, termasuk memberi tahu lawan bicara bila diperlukan bahwa balasan bersifat otomatis.

4. BATASAN PENGGUNAAN

Aplikasi ini untuk penggunaan pribadi/internal. Dilarang mendistribusikan ulang, menyewakan, atau membagikan salinan aplikasi tanpa izin. Dilarang menggunakan aplikasi ini untuk spam, penipuan, atau tujuan yang melanggar hukum yang berlaku.

5. TANPA JAMINAN

Aplikasi ini disediakan "sebagaimana adanya", tanpa jaminan dalam bentuk apa pun. Perubahan pada aplikasi pihak ketiga (WhatsApp, Meta, Telegram) sewaktu-waktu dapat menyebabkan sebagian fitur berhenti berfungsi tanpa pemberitahuan sebelumnya.

6. HUKUM YANG BERLAKU

Syarat & Ketentuan ini tunduk pada hukum Republik Indonesia.

Dengan menyetujui, Anda mengonfirmasi telah membaca dan memahami seluruh poin di atas."""
