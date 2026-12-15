package com.autoresponder.fb.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.autoresponder.fb.data.SettingsPrefs

/**
 * Some OEMs (Xiaomi, Oppo, Vivo, occasionally Samsung) silently revoke notification listener
 * access after a reboot or aggressive battery cleanup — auto-reply then stops working with no
 * visible sign to the user. This receiver checks right after boot and nudges the user if access
 * was lost, instead of leaving them to discover it only when a reply silently never arrives.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Some OEMs (older HTC/Samsung fast-boot paths, still used by a few current devices)
        // fire their own QUICKBOOT_POWERON instead of/alongside the standard BOOT_COMPLETED.
        val recognizedAction = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == "android.intent.action.QUICKBOOT_POWERON" ||
            intent.action == "com.htc.intent.action.QUICKBOOT_POWERON"
        if (!recognizedAction) return
        val settings = SettingsPrefs(context.applicationContext)
        if (!settings.masterEnabled) return
        if (isNotificationAccessGranted(context)) return
        showAccessRevokedNotification(context)
    }
}
