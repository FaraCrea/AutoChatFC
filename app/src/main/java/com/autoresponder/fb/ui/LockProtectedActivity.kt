package com.autoresponder.fb.ui

import android.app.KeyguardManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.autoresponder.fb.data.SettingsPrefs

/**
 * Base class for every screen that should be gated by App Lock. Checks/prompts on
 * every onResume so it also catches the case where Android resumes this activity
 * directly from Recents (bypassing MainActivity entirely).
 */
abstract class LockProtectedActivity : AppCompatActivity() {

    private lateinit var lockSettings: SettingsPrefs

    private val confirmLockLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            AppLockState.locked = false
        } else {
            finishAffinity()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lockSettings = SettingsPrefs(applicationContext)
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        super.onPostCreate(savedInstanceState)
        // Back arrow on every inner screen: a beginner otherwise had no visible way back besides the
        // system gesture. The dashboard is the root, so it gets none.
        if (this !is MainActivity) supportActionBar?.setDisplayHomeAsUpEnabled(true)
    }

    /** The toolbar arrow behaves exactly like the system Back (screens that guard unsaved edits still do). */
    override fun onSupportNavigateUp(): Boolean {
        onBackPressedDispatcher.onBackPressed()
        return true
    }

    override fun onResume() {
        super.onResume()
        // Re-derived on every resume (not just onCreate) so toggling App Lock in Settings takes
        // effect immediately for a screen already sitting resumed/backgrounded in the task —
        // onCreate() alone would only apply FLAG_SECURE to activities created AFTER the toggle,
        // leaving anything already open exposed in Recents for the rest of its lifetime.
        if (lockSettings.appLockEnabled) {
            // Re-arming AppLockState.locked on background (see AutochatApplication) doesn't stop
            // Android from keeping a Recents/task-switcher thumbnail of this screen's last
            // rendered frame — real chat/log content, captured while still unlocked. FLAG_SECURE
            // blanks that thumbnail (and blocks screenshots), which is the only way to actually
            // hide it; without this, App Lock protected nothing from someone with the phone in
            // hand who just opens the app switcher.
            window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        enforceLockIfNeeded()
    }

    private fun enforceLockIfNeeded() {
        if (!lockSettings.appLockEnabled || !AppLockState.locked) return

        val keyguardManager = getSystemService(KeyguardManager::class.java)
        if (keyguardManager?.isKeyguardSecure != true) {
            // No PIN/pattern/biometric set on this device: nothing to confirm against.
            AppLockState.locked = false
            return
        }
        val intent = keyguardManager.createConfirmDeviceCredentialIntent(
            "Buka AutoChat FC",
            "Konfirmasi PIN/pola/biometrik HP Anda"
        )
        if (intent != null) {
            confirmLockLauncher.launch(intent)
        } else {
            AppLockState.locked = false
        }
    }
}
