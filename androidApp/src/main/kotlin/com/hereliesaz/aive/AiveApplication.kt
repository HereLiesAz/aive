package com.hereliesaz.aive

import java.io.File
import com.hereliesaz.geministrator.PromptImages
import com.hereliesaz.geministrator.PromptImageStore
import android.app.Application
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
        // Here, not in the activity: a run can resume in the background and needs its goal's pictures.
        val folder = File(filesDir, "prompt-images")
        PromptImages.store = object : PromptImageStore {
            override fun save(id: String, bytes: ByteArray) {
                folder.mkdirs()
                File(folder, id).writeBytes(bytes)
            }

            override fun load(id: String): ByteArray? = File(folder, id).takeIf { it.isFile }?.readBytes()
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().build()
}
