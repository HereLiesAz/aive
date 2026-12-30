package com.hereliesaz.aive

import ai.onnxruntime.OrtEnvironment
import android.content.Context
import com.hereliesaz.geministrator.azphalt.InstalledModelRecords
import com.hereliesaz.geministrator.azphalt.LocalModelPackageInstaller
import com.hereliesaz.geministrator.providers.gguf.LocalModelRunnerHost
import com.hereliesaz.geministrator.providers.llm.LocalLfmModels
import io.ktor.client.HttpClient
import java.io.File

/** Where the Store keeps installed models on this phone. */
internal fun storeModelRoot(context: Context): File = File(context.applicationContext.filesDir, "azphalt/models")

/** The Store's model installer on a phone: every type the app can check, kept in the app's own files. */
internal fun androidModelPackageInstaller(context: Context, httpClient: HttpClient): LocalModelPackageInstaller {
    val downloader = AndroidResumableFileDownloader(httpClient)
    return LocalModelPackageInstaller(
        root = storeModelRoot(context),
        records = PreferenceModelRecords(context.applicationContext),
        download = { url, output, sha256, size -> downloader.downloadVerified(url, output, sha256, size) },
        platform = "android",
        supportedAssetTypes = setOf("onnx", "tflite", "litert", "gguf", "sherpa-bundle", "model", "task", "vosk-bundle"),
        checkOnnx = { file ->
            OrtEnvironment.getEnvironment().createSession(file.absolutePath).use { session ->
                require(session.inputNames.isNotEmpty()) { "${file.name} exposes no ONNX inputs" }
                require(session.outputNames.isNotEmpty()) { "${file.name} exposes no ONNX outputs" }
            }
        },
        release = { packageId ->
            LocalLfmModels.release(packageId)
            LocalModelRunnerHost.runner?.stop(packageId)
        },
    )
}

private class PreferenceModelRecords(context: Context) : InstalledModelRecords {
    private val prefs = context.getSharedPreferences("aive_azphalt_models", Context.MODE_PRIVATE)

    override fun read(): String? = prefs.getString(KEY, null)

    override fun write(text: String): Boolean = prefs.edit().putString(KEY, text).commit()

    override fun setAside(text: String) {
        prefs.edit().putString("$KEY.corrupt", text).commit()
    }

    private companion object {
        const val KEY = "installed.v1"
    }
}
