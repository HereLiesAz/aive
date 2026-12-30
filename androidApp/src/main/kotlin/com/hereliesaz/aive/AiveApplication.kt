package com.hereliesaz.aive

import java.io.File
import com.hereliesaz.geministrator.PromptImages
import android.app.Application
import android.system.Os
import androidx.work.Configuration

/**
 * Supplies WorkManager's configuration on demand. The manifest removes WorkManager's start-up
 * initializer (it built the database at process start and crashed release builds), so without a
 * provider `WorkManager.getInstance` throws and deep REM work could never be scheduled. With this,
 * WorkManager is created only when something first asks for it.
 */
class AiveApplication : Application(), Configuration.Provider {
    override fun onCreate() {
        super.onCreate()
        // ONNX Runtime's official build reports its use to Microsoft, and DJL calls home when it loads an engine, unless told not to before
        // they start. The manifest removes ONNX Runtime's own start-up provider, which would load it ahead of this.
        Os.setenv("ORT_DISABLE_TELEMETRY", "1", true)
        System.setProperty("OPT_OUT_TRACKING", "true")
        // Here, not in the activity: a run can resume in the background and needs its goal's pictures.
        PromptImages.store = AndroidPromptImages(File(filesDir, "prompt-images"))
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()
}
