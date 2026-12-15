package com.autoresponder.fb.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.ui.TaskerPluginConstants

/** Receives the Tasker/Locale FIRE_SETTING broadcast and applies the configured action. */
class TaskerFireReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TaskerPluginConstants.ACTION_FIRE_SETTING) return

        val bundle = intent.getBundleExtra(TaskerPluginConstants.EXTRA_BUNDLE) ?: return
        val action = bundle.getString(TaskerPluginConstants.BUNDLE_KEY_ACTION) ?: return

        val settings = SettingsPrefs(context.applicationContext)
        settings.masterEnabled = when (action) {
            TaskerPluginConstants.VALUE_ENABLE -> true
            TaskerPluginConstants.VALUE_DISABLE -> false
            TaskerPluginConstants.VALUE_TOGGLE -> !settings.masterEnabled
            else -> settings.masterEnabled
        }
    }
}
