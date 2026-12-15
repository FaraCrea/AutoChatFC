package com.autoresponder.fb.ui

/**
 * In-memory only: resets whenever the process is killed. Starts `true` (locked) so a
 * fresh cold start always requires auth when App Lock is on; [AutochatApplication]
 * re-arms it whenever the whole app goes to background.
 */
object AppLockState {
    var locked = true
}
