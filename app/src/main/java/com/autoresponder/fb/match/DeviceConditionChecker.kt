package com.autoresponder.fb.match

import android.app.NotificationManager
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.AudioManager
import android.os.BatteryManager
import android.os.PowerManager
import java.util.Calendar

/**
 * Reads current device state for rule Conditions. All checks are best-effort
 * reads of standard system services; none require special permissions.
 */
class DeviceConditionChecker(private val context: Context) {

    fun isScreenOffOrLocked(): Boolean {
        val pm = context.getSystemService(PowerManager::class.java)
        val km = context.getSystemService(android.app.KeyguardManager::class.java)
        val screenOff = pm?.isInteractive == false
        val locked = km?.isKeyguardLocked == true
        return screenOff || locked
    }

    fun isCharging(): Boolean {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val status = context.registerReceiver(null, filter)
            ?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        return status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL
    }

    fun isRingerSilent(): Boolean {
        val am = context.getSystemService(AudioManager::class.java) ?: return false
        return am.ringerMode == AudioManager.RINGER_MODE_SILENT
    }

    fun isDndActive(): Boolean {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return false
        // Without Notification Policy Access (a separate permission this app never requests),
        // Android reports INTERRUPTION_FILTER_UNKNOWN here — which also != FILTER_ALL, so a
        // naive "not ALL means DND" check would misreport DND as active on every such install
        // even when it's genuinely off. Treat UNKNOWN as "can't tell, assume not blocking".
        val filter = nm.currentInterruptionFilter
        if (filter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN) return false
        return filter != NotificationManager.INTERRUPTION_FILTER_ALL
    }

    fun isCarModeActive(): Boolean {
        val um = context.getSystemService(UiModeManager::class.java) ?: return false
        return um.currentModeType == Configuration.UI_MODE_TYPE_CAR
    }

    /** [days] are 3-letter uppercase codes, e.g. "MON". [startHour]/[endHour] are 0-24 (24 = midnight). */
    fun isWithinSchedule(days: String, startHour: Int, endHour: Int): Boolean {
        val calendar = Calendar.getInstance()
        val dayCode = DAY_CODES[calendar.get(Calendar.DAY_OF_WEEK)]
        val allowedDays = days.split(",").map { it.trim().uppercase() }.filter { it.isNotEmpty() }
        if (allowedDays.isNotEmpty() && dayCode !in allowedDays) return false

        val hour = calendar.get(Calendar.HOUR_OF_DAY)
        return if (startHour <= endHour) {
            hour in startHour until endHour
        } else {
            // Wraps past midnight, e.g. 22 -> 6
            hour >= startHour || hour < endHour
        }
    }

    companion object {
        private val DAY_CODES = mapOf(
            Calendar.SUNDAY to "SUN",
            Calendar.MONDAY to "MON",
            Calendar.TUESDAY to "TUE",
            Calendar.WEDNESDAY to "WED",
            Calendar.THURSDAY to "THU",
            Calendar.FRIDAY to "FRI",
            Calendar.SATURDAY to "SAT"
        )
    }
}
