package com.autoresponder.fb.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.autoresponder.fb.R
import com.autoresponder.fb.ui.MainActivity

private const val HEALTH_CHANNEL_ID = "autoresponder_health"
private const val HEALTH_NOTIFICATION_ID = 9001

/** Whether this app's [com.autoresponder.fb.service.MessengerNotificationListenerService] is
 * currently granted notification access. Shared by MainActivity (for the in-app status text)
 * and [BootReceiver] (to proactively warn if an OEM revoked it, e.g. after a reboot). */
fun isNotificationAccessGranted(context: Context): Boolean {
    val enabledListeners = Settings.Secure.getString(
        context.contentResolver,
        "enabled_notification_listeners"
    ) ?: return false
    // The setting is a ':'-separated list of ComponentName strings ("pkg/pkg.Service"). A plain
    // substring `.contains(packageName)` would false-positive for any OTHER installed package
    // whose name starts with/contains this app's package name (e.g. a debug build variant with
    // an applicationIdSuffix, or a similarly-named app) — reporting access as granted when this
    // app's OWN listener isn't actually active, which would suppress BootReceiver's "access was
    // revoked" warning and show a false "aktif" status in Settings while auto-reply is silently
    // dead. Parse each entry and match the package segment exactly instead.
    return enabledListeners.split(":").any { component ->
        component.substringBefore('/') == context.packageName
    }
}

/** Posts a heads-up notification telling the user notification access was revoked. Shared by
 * [BootReceiver] (checked at boot) and [MessengerNotificationListenerService.onListenerDisconnected]
 * (fires immediately when an OEM task-killer revokes access mid-session, not just after reboot —
 * some OEMs, e.g. Transsion's HiOS on itel/Infinix/Tecno devices, kill the listener without a
 * reboot, so BootReceiver alone leaves the user unaware until a reply silently never arrives). */
fun showAccessRevokedNotification(context: Context) {
    val nm = context.getSystemService(NotificationManager::class.java) ?: return
    nm.createNotificationChannel(
        NotificationChannel(HEALTH_CHANNEL_ID, "Status Auto-reply", NotificationManager.IMPORTANCE_HIGH)
    )

    val openAppIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val notification = Notification.Builder(context, HEALTH_CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_notify_error)
        .setContentTitle("Izin notifikasi ${context.getString(R.string.app_name)} nonaktif")
        .setContentText("Auto-reply tidak akan jalan sampai izin diaktifkan lagi. Tap untuk buka.")
        .setContentIntent(openAppIntent)
        .setAutoCancel(true)
        .build()
    nm.notify(HEALTH_NOTIFICATION_ID, notification)
}
