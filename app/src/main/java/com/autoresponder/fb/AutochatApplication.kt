package com.autoresponder.fb

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.autoresponder.fb.ui.AppLockState

/**
 * Re-locks the app (if App Lock is enabled) every time the ENTIRE process goes to
 * background - not just when a single Activity is destroyed. Without this, resuming
 * the app directly into a non-MainActivity screen from Recents would skip the lock.
 */
class AutochatApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // The app is permanently dark-themed by design (every card/background is a hardcoded
        // dark color), but system-provided chrome (popup menus, AlertDialogs, CheckBox/
        // RadioButton default text) resolves itself against the DEVICE's own light/dark
        // setting, independent of our hardcoded colors. On a phone in system light mode this
        // repeatedly produced illegible combinations (black text on our dark cards; white
        // popups/dialogs with text colors we'd forced light elsewhere). Forcing night mode here
        // makes every DayNight-aware component resolve consistently dark, matching the rest of
        // the app, instead of patching each system surface's theme attributes one at a time.
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                AppLockState.locked = true
            }
        })
    }
}
