package com.autoresponder.fb.ui

import android.content.Intent
import android.os.Bundle
import com.autoresponder.fb.BuildConfig
import com.autoresponder.fb.databinding.ActivityAboutBinding

class AboutActivity : LockProtectedActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityAboutBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.textVersion.text = "Versi ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

        binding.buttonCheckUpdate.setOnClickListener { UpdatePrompt.check(this, silent = false) }

        binding.buttonViewTerms.setOnClickListener {
            startActivity(
                Intent(this, TermsActivity::class.java)
                    .putExtra(TermsActivity.EXTRA_VIEW_ONLY, true)
            )
        }
    }
}
