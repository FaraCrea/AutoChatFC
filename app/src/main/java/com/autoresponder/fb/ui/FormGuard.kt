package com.autoresponder.fb.ui

import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Spinner
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * Protects a long form against the classic "typed for five minutes, pressed Back, lost everything".
 *
 * It works from a snapshot of every field's state (text, checked, slider, dropdown) instead of
 * hooking listeners, so it never interferes with the screen's own listeners and costs nothing
 * while the user is typing — the snapshot is only computed when Back is pressed.
 */
class FormGuard(
    private val activity: AppCompatActivity,
    private val form: View,
    private val onSave: () -> Unit
) {
    private var baseline: String? = null
    private var dialog: AlertDialog? = null

    private val callback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            if (!isDirty()) {
                leave()
                return
            }
            dialog?.dismiss()
            dialog = AlertDialog.Builder(activity)
                .setTitle("Simpan perubahan?")
                .setMessage("Ada perubahan yang belum disimpan.")
                .setPositiveButton("Simpan") { _, _ -> onSave() }
                .setNegativeButton("Buang") { _, _ -> leave() }
                .setNeutralButton("Lanjut edit", null)
                .show()
        }
    }

    init {
        activity.onBackPressedDispatcher.addCallback(activity, callback)
    }

    /** Call once the form is fully filled in; anything changed after this counts as unsaved. */
    fun markClean() {
        baseline = snapshot(form)
    }

    fun dismiss() {
        dialog?.dismiss()
        dialog = null
    }

    private fun isDirty(): Boolean {
        val base = baseline ?: return false
        return snapshot(form) != base
    }

    private fun leave() {
        callback.isEnabled = false
        activity.onBackPressedDispatcher.onBackPressed()
    }

    private fun snapshot(root: View): String {
        val sb = StringBuilder()
        fun walk(v: View) {
            when (v) {
                is EditText -> sb.append(v.id).append('=').append(v.text).append('|')
                is CompoundButton -> sb.append(v.id).append('=').append(v.isChecked).append('|')
                is SeekBar -> sb.append(v.id).append('=').append(v.progress).append('|')
                is Spinner -> sb.append(v.id).append('=').append(v.selectedItemPosition).append('|')
                is AdapterView<*> -> sb.append(v.id).append('=').append(v.selectedItemPosition).append('|')
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(root)
        return sb.toString()
    }
}
