package com.hereliesaz.aive

import android.app.Application
import androidx.work.Configuration

/**
 * Supplies WorkManager's configuration on demand. The manifest removes WorkManager's start-up
 * initializer (it built the database at process start and crashed release builds), so without a
 * provider `WorkManager.getInstance` throws and deep REM work could never be scheduled. With this,
 * WorkManager is created only when something first asks for it.
 */
class AiveApplication : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()
}
