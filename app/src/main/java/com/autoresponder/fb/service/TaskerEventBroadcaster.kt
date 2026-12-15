package com.autoresponder.fb.service

import android.content.Context
import android.content.Intent

/**
 * Fires the Tasker/Locale plugin "event edge" broadcast so a Tasker profile using
 * the AutoResponder Fara Event plugin can react whenever an auto-reply is sent.
 * See: http://tasker.dinglisch.net/plugins.html (Locale/Tasker plugin protocol).
 */
object TaskerEventBroadcaster {
    const val ACTION_REPLY_SENT = "com.autoresponder.fb.tasker.REPLY_SENT"
    const val EXTRA_REPLY_TEXT = "reply_text"

    fun broadcastReply(context: Context, replyText: String) {
        // Must stay an implicit broadcast — the intended receiver is Tasker (a different app,
        // package net.dinglisch.android.tasker), which registers for ACTION_REPLY_SENT
        // dynamically when a matching Event profile is active. setPackage(context.packageName)
        // here would restrict delivery to receivers inside THIS app's own package, i.e. nowhere
        // — Tasker would never see it at all, silently breaking the Tasker Event integration
        // end-to-end on every Android version, not just as a background-broadcast-limit edge case.
        val intent = Intent(ACTION_REPLY_SENT).apply {
            putExtra(EXTRA_REPLY_TEXT, replyText)
        }
        context.sendBroadcast(intent)
    }
}
