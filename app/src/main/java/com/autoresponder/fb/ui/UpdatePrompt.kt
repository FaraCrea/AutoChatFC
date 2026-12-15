package com.autoresponder.fb.ui

import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.autoresponder.fb.BuildConfig
import com.autoresponder.fb.data.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shared by MainActivity (silent auto-check) and AboutActivity (manual "Cek Update"). */
object UpdatePrompt {

    /** [silent] = no toast/feedback unless a new version is actually available. */
    fun check(activity: AppCompatActivity, silent: Boolean) {
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { AppUpdater.check(BuildConfig.VERSION_CODE) }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            when (result) {
                is AppUpdater.CheckResult.Available -> showAvailable(activity, result.info)
                is AppUpdater.CheckResult.UpToDate ->
                    if (!silent) Toast.makeText(activity, "Sudah versi terbaru", Toast.LENGTH_SHORT).show()
                is AppUpdater.CheckResult.Failure ->
                    if (!silent) Toast.makeText(activity, result.message, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun showAvailable(activity: AppCompatActivity, info: AppUpdater.UpdateInfo) {
        val notes = info.notes.takeIf { it.isNotBlank() }?.let { "\n\n$it" } ?: ""
        AlertDialog.Builder(activity)
            .setTitle("Update tersedia: ${info.versionName}")
            .setMessage("Versi baru siap diunduh. Rule dan pengaturan Anda tidak berubah.$notes")
            .setPositiveButton("Update sekarang") { _, _ -> download(activity, info) }
            .setNegativeButton("Nanti", null)
            .show()
    }

    private fun download(activity: AppCompatActivity, info: AppUpdater.UpdateInfo) {
        val progress = AlertDialog.Builder(activity)
            .setTitle("Mengunduh update...")
            .setMessage("Mohon tunggu")
            .setCancelable(false)
            .show()
        activity.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { AppUpdater.download(activity.applicationContext, info) }
            progress.dismiss()
            if (activity.isFinishing || activity.isDestroyed) return@launch
            when (result) {
                is AppUpdater.DownloadResult.Ready -> {
                    // First time on Android 8+: the user must allow this app to install packages.
                    if (!activity.packageManager.canRequestPackageInstalls()) {
                        Toast.makeText(
                            activity,
                            "Izinkan \"Install aplikasi tidak dikenal\" untuk AutoChat FC, lalu tekan Update lagi",
                            Toast.LENGTH_LONG
                        ).show()
                        activity.startActivity(
                            android.content.Intent(
                                android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                android.net.Uri.parse("package:${activity.packageName}")
                            )
                        )
                        return@launch
                    }
                    activity.startActivity(AppUpdater.installIntent(activity, result.apk))
                }
                is AppUpdater.DownloadResult.Failure ->
                    Toast.makeText(activity, result.message, Toast.LENGTH_LONG).show()
            }
        }
    }
}
