package com.autoresponder.fb.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.databinding.ActivityMainBinding
import com.autoresponder.fb.service.isNotificationAccessGranted
import java.text.SimpleDateFormat
import java.util.Locale

class MainActivity : LockProtectedActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: SettingsPrefs

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { /* no-op: priority-notification & boot health-warning features simply stay silent if denied */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsPrefs(applicationContext)

        // Gate the entire app behind ToS acceptance, then activation, before any
        // functionality is reachable.
        if (!settings.tosAccepted) {
            startActivity(Intent(this, TermsActivity::class.java))
            finish()
            return
        }
        if (!settings.activationVerified) {
            startActivity(Intent(this, ActivationActivity::class.java))
            finish()
            return
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.textVersion.text = "AutoChat FC v${com.autoresponder.fb.BuildConfig.VERSION_NAME}"
        binding.switchMasterEnabled.isChecked = settings.masterEnabled
        updateMasterStatus()
        binding.switchMasterEnabled.setOnCheckedChangeListener { _, isChecked ->
            settings.masterEnabled = isChecked
            updateMasterStatus()
        }

        binding.buttonGrantAccess.setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        binding.buttonManageRules.setOnClickListener {
            startActivity(Intent(this, RuleListActivity::class.java))
        }

        binding.buttonSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.buttonStatistics.setOnClickListener {
            startActivity(Intent(this, StatisticsActivity::class.java))
        }

        binding.buttonActivityLog.setOnClickListener {
            startActivity(Intent(this, ActivityLogActivity::class.java))
        }

        binding.buttonSnooze.setOnClickListener { showSnoozeDialog() }
        binding.buttonAiSettings.setOnClickListener {
            startActivity(Intent(this, AiSettingsActivity::class.java))
        }

        binding.buttonDataSettings.setOnClickListener {
            startActivity(Intent(this, DataSettingsActivity::class.java))
        }

        requestNotificationPermissionIfNeeded()

        // Silent auto-check, at most once every 6 hours — only speaks up if a new version exists.
        val now = System.currentTimeMillis()
        if (now - settings.lastUpdateCheckAt > 6 * 60 * 60 * 1000L) {
            settings.lastUpdateCheckAt = now
            UpdatePrompt.check(this, silent = true)
        }
    }

    /** Lets the user pause auto-reply for a short while without touching the master switch
     * (and forgetting to turn it back on afterwards). */
    // Tracked and dismissed in onDestroy() so rotating the screen while either snooze dialog is
    // open can't leak its window (WindowLeaked).
    private var snoozeDialog: AlertDialog? = null

    private fun showSnoozeDialog() {
        if (settings.isSnoozed()) {
            snoozeDialog = AlertDialog.Builder(this)
                .setTitle("Auto-reply sedang dijeda")
                .setMessage("Dijeda sampai ${formatTime(settings.snoozedUntil)}.")
                .setPositiveButton("Batalkan jeda") { _, _ ->
                    settings.snoozedUntil = 0L
                    updateSnoozeStatus()
                }
                .setNegativeButton("Tutup", null)
                .show()
            return
        }
        val options = arrayOf("15 menit", "30 menit", "1 jam", "3 jam")
        val minutes = intArrayOf(15, 30, 60, 180)
        snoozeDialog = AlertDialog.Builder(this)
            .setTitle("Jeda auto-reply berapa lama?")
            .setItems(options) { _, which ->
                settings.snoozedUntil = System.currentTimeMillis() + minutes[which] * 60_000L
                updateSnoozeStatus()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun updateSnoozeStatus() {
        if (settings.isSnoozed()) {
            binding.cardSnoozeStatus.visibility = android.view.View.VISIBLE
            binding.textSnoozeStatus.text = "Auto-reply dijeda sampai ${formatTime(settings.snoozedUntil)}"
            binding.buttonSnooze.text = "Batalkan Jeda"
        } else {
            binding.cardSnoozeStatus.visibility = android.view.View.GONE
            binding.buttonSnooze.text = "Pause Auto Reply"
        }
    }

    /** One plain sentence under the main switch so nobody has to guess what ON/OFF means. */
    private fun updateMasterStatus() {
        binding.textMasterStatus.text = if (binding.switchMasterEnabled.isChecked)
            "Menyala — pesan masuk dibalas otomatis sesuai rule"
        else
            "Mati — tidak ada pesan yang dibalas"
    }

    private fun formatTime(millis: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(millis)

    /**
     * Android 13+ requires runtime consent to post ANY notification. Without this, the
     * priority-notification-per-rule feature and BootReceiver's "izin dicabut" warning would
     * silently never appear, with nothing in the UI hinting why.
     */
    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        // onCreate may have finish()ed early (ToS not yet accepted) without initializing
        // binding — finish() doesn't stop onResume() from still firing once more.
        if (!::binding.isInitialized) return
        // masterEnabled can change while this screen is backgrounded (Tasker automation, or
        // a rare external trigger) — re-read it instead of trusting the switch's state from
        // whenever onCreate last ran, otherwise the UI can lie about whether auto-reply is on.
        binding.switchMasterEnabled.setOnCheckedChangeListener(null)
        binding.switchMasterEnabled.isChecked = settings.masterEnabled
        binding.switchMasterEnabled.setOnCheckedChangeListener { _, isChecked ->
            settings.masterEnabled = isChecked
            updateMasterStatus()
        }
        updateMasterStatus()
        updateStatus()
        updateSnoozeStatus()
    }

    override fun onDestroy() {
        super.onDestroy()
        snoozeDialog?.dismiss()
    }

    private fun updateStatus() {
        val enabled = isNotificationAccessGranted(this)
        binding.cardNotifAccess.visibility = if (enabled) android.view.View.GONE else android.view.View.VISIBLE
        binding.textStatus.text = getString(com.autoresponder.fb.R.string.notification_access_needed)
    }
}
