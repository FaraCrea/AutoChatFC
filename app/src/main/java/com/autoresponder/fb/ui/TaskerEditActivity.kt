package com.autoresponder.fb.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.autoresponder.fb.databinding.ActivityTaskerEditBinding

/**
 * Tasker/Locale "Setting" (Action) plugin edit screen. Tasker launches this when the
 * user adds our plugin to a Task; we return a config Bundle + a short blurb describing
 * the chosen action, which Tasker stores and replays via TaskerFireReceiver.
 */
class TaskerEditActivity : AppCompatActivity() {

    private lateinit var binding: ActivityTaskerEditBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTaskerEditBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Pre-fill from an existing config if the user is editing a previously saved action.
        val existingBundle = intent.getBundleExtra(TaskerPluginConstants.EXTRA_BUNDLE)
        when (existingBundle?.getString(TaskerPluginConstants.BUNDLE_KEY_ACTION)) {
            TaskerPluginConstants.VALUE_DISABLE -> binding.radioActionDisable.isChecked = true
            TaskerPluginConstants.VALUE_TOGGLE -> binding.radioActionToggle.isChecked = true
            else -> binding.radioActionEnable.isChecked = true
        }

        binding.buttonTaskerSave.setOnClickListener { save() }
    }

    private fun save() {
        val (actionValue, blurb) = when (binding.radioTaskerAction.checkedRadioButtonId) {
            binding.radioActionDisable.id -> TaskerPluginConstants.VALUE_DISABLE to "AutoChat FC: nonaktifkan auto-reply"
            binding.radioActionToggle.id -> TaskerPluginConstants.VALUE_TOGGLE to "AutoChat FC: toggle auto-reply"
            else -> TaskerPluginConstants.VALUE_ENABLE to "AutoChat FC: aktifkan auto-reply"
        }

        val resultBundle = Bundle().apply {
            putString(TaskerPluginConstants.BUNDLE_KEY_ACTION, actionValue)
        }
        val resultIntent = Intent().apply {
            putExtra(TaskerPluginConstants.EXTRA_BUNDLE, resultBundle)
            putExtra(TaskerPluginConstants.EXTRA_STRING_BLURB, blurb)
        }
        setResult(Activity.RESULT_OK, resultIntent)
        finish()
    }
}
