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

private const val TICK_MILLIS = 30_000L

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

        binding.switchMasterEnabled.isChecked = settings.masterEnabled
        binding.switchMasterEnabled.setOnCheckedChangeListener { _, isChecked ->
            settings.masterEnabled = isChecked
            updateHeader()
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
            .setTitle("Jeda balas otomatis berapa lama?")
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
            binding.buttonSnooze.text = "Jeda Sementara"
        }
        updateHeader()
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
            updateHeader()
        }
        updateStatus()
        updateSnoozeStatus()
        // Keeps the snooze banner/hero honest while this screen stays open: a snooze that ends
        // while the user is looking at the dashboard used to stay visible until they left and came back.
        ticker.removeCallbacks(tick)
        ticker.postDelayed(tick, TICK_MILLIS)
    }

    override fun onPause() {
        super.onPause()
        // Nothing ticks while the dashboard is not visible (no battery cost in the background).
        ticker.removeCallbacks(tick)
    }

    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (!::binding.isInitialized) return
            updateSnoozeStatus()
            ticker.postDelayed(this, TICK_MILLIS)
        }
    }

    /** One-line status in the hero + the master card subtitle, so a beginner sees at a glance
     * whether the app is actually answering right now and, if not, why. */
    private fun updateHeader() {
        val hasAccess = isNotificationAccessGranted(this)
        val (hero, sub) = when {
            !hasAccess -> "Perlu izin notifikasi" to "Belum bisa membaca chat. Berikan izin di atas."
            !settings.masterEnabled -> "Balas otomatis mati" to "Mati: chat masuk tidak dibalas"
            settings.isSnoozed() -> "Dijeda sampai ${formatTime(settings.snoozedUntil)}" to
                "Dijeda sementara, aktif lagi pukul ${formatTime(settings.snoozedUntil)}"
            else -> "Aktif dan siap membalas" to "Aktif: chat masuk dibalas otomatis"
        }
        binding.textHeroStatus.text = "\u25CF  $hero"
        binding.textMasterSubtitle.text = sub
        val ok = hasAccess && settings.masterEnabled && !settings.isSnoozed()
        val color = ContextCompat.getColor(
            this, if (ok) com.autoresponder.fb.R.color.success else com.autoresponder.fb.R.color.accent_warm
        )
        binding.textHeroStatus.setTextColor(color)
    }

    override fun onDestroy() {
        super.onDestroy()
        snoozeDialog?.dismiss()
        ticker.removeCallbacks(tick)
    }

    private fun updateStatus() {
        val enabled = isNotificationAccessGranted(this)
        binding.cardNotifAccess.visibility = if (enabled) android.view.View.GONE else android.view.View.VISIBLE
        binding.textStatus.text = getString(com.autoresponder.fb.R.string.notification_access_needed)
        updateHeader()
    }
}
