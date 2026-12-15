package com.autoresponder.fb.ui

/**
 * Constants for the Locale/Tasker plugin protocol.
 * Reference: http://tasker.dinglisch.net/plugins.html
 */
object TaskerPluginConstants {
    const val ACTION_EDIT_SETTING = "com.twofortyfouram.locale.intent.action.EDIT_SETTING"
    const val ACTION_FIRE_SETTING = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    const val EXTRA_BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"
    const val EXTRA_STRING_BLURB = "com.twofortyfouram.locale.intent.extra.BLURB"

    const val BUNDLE_KEY_ACTION = "autochat_fara_action"

    const val VALUE_ENABLE = "enable"
    const val VALUE_DISABLE = "disable"
    const val VALUE_TOGGLE = "toggle"
}
