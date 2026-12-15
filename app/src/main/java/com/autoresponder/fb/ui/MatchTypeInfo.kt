package com.autoresponder.fb.ui

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.autoresponder.fb.data.MatchType

object MatchTypeInfo {

    /** Returns the shown dialog so the caller can dismiss it in onDestroy() — a fire-and-forget
     * .show() left the dialog attached to the Activity's window with nothing to dismiss it if
     * the Activity is destroyed while it's still open (e.g. rotating the screen right after
     * tapping an info icon), risking a WindowLeaked crash. */
    fun show(context: Context, type: MatchType): AlertDialog {
        val (title, message) = descriptionFor(type)
        return AlertDialog.Builder(context)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun descriptionFor(type: MatchType): Pair<String, String> = when (type) {
        MatchType.EXACT -> "Sama persis" to (
            "Cocok kalau pesan masuk sama persis dengan Teks Pemicu.\n\n" +
                "Spasi berlebih di awal/akhir diabaikan, dan huruf besar/kecil tidak " +
                "dibedakan (kecuali diaktifkan sebaliknya)."
            )
        MatchType.WILDCARD -> "Pola bintang (*)" to (
            "Teks Pemicu boleh mengandung simbol * (mewakili teks apa saja, panjang " +
                "berapa pun) dan ? (mewakili 1 karakter apa saja).\n\n" +
                "Contoh: \"halo*\" cocok untuk \"halo, apa kabar?\" tapi tidak cocok " +
                "untuk \"selamat halo\"."
            )
        MatchType.SIMILARITY -> "Mirip (salah ketik tetap cocok)" to (
            "Menghitung skor kemiripan antara pesan masuk dan Teks Pemicu (0-100%), " +
                "lalu dibandingkan dengan ambang batas di Pengaturan > Similarity threshold.\n\n" +
                "Berguna untuk menoleransi typo kecil, misalnya \"haloo\" tetap cocok " +
                "dengan pemicu \"halo\" kalau ambang batasnya cukup longgar."
            )
        MatchType.REGEX -> "RegEx (untuk ahli)" to (
            "Teks Pemicu diperlakukan sebagai pola regular expression standar Java. " +
                "Rule dianggap cocok kalau pesan masuk mengandung pola tersebut di mana saja.\n\n" +
                "Untuk pengguna yang paham regex saja — pola yang salah tidak akan " +
                "membuat aplikasi error, cuma tidak pernah cocok."
            )
        MatchType.WELCOME -> "Sapaan untuk kontak baru" to (
            "Cocok hanya untuk pesan PERTAMA dari seorang kontak, sejak aplikasi ini " +
                "mulai mencatatnya (kontak yang belum pernah kirim pesan sebelumnya).\n\n" +
                "Teks Pemicu diabaikan untuk tipe ini — rule langsung cocok begitu " +
                "kontak baru mengirim pesan apa pun."
            )
    }
}
