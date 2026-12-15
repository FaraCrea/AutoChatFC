package com.autoresponder.fb.ui

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.autoresponder.fb.BuildConfig
import com.autoresponder.fb.data.SettingsPrefs
import com.autoresponder.fb.databinding.ActivityActivationBinding

/**
 * Basic client-side activation gate shown once, right after ToS acceptance, before the app
 * can be used. This is a simple deterrent against casual APK sharing, not real DRM — anyone
 * able to decompile the APK can recover the code (injected at build time from local.properties). Good enough to stop "just copy the APK
 * to a friend" but not a determined bypass.
 */
class ActivationActivity : AppCompatActivity() {

    private lateinit var binding: ActivityActivationBinding
    private lateinit var settings: SettingsPrefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityActivationBinding.inflate(layoutInflater)
        setContentView(binding.root)

        settings = SettingsPrefs(applicationContext)

        binding.buttonActivate.setOnClickListener {
            val entered = binding.editActivationCode.text.toString().trim()
            if (entered.isNotEmpty() && entered == BuildConfig.ACTIVATION_CODE) {
                settings.activationVerified = true
                startActivity(Intent(this, MainActivity::class.java))
                finish()
            } else {
                binding.textActivationError.visibility = android.view.View.VISIBLE
            }
        }
    }

    override fun onBackPressed() {
        // Must activate to proceed — no way to dismiss this screen via back button.
    }
}
