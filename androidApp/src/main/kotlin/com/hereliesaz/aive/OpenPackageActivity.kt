package com.hereliesaz.aive

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * The door for packages from other apps: an activity started by another app is made in that app's task, so this one only hands the
 * intent (with the read permission that came with it) to [MainActivity] in The Aive's own task, and finishes without being seen.
 */
class OpenPackageActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(forwardToMain(intent))
        finish()
    }

    private fun forwardToMain(received: Intent): Intent = Intent(received)
        .setClass(this, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
}
