package com.hereliesaz.aive

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.hereliesaz.geministrator.log.AppLog
import java.io.File

/**
 * Where run logs go so they can be pulled off the phone: Downloads/Aive/logs (any file manager, or `adb pull /sdcard/Download/Aive/logs`).
 * Below Android 10, which has no permission-free way into Downloads, the app's external files folder instead. The newest [KEEP] are kept.
 */
internal object CliRunLogs {
    private const val KEEP = 100

    fun save(context: Context, name: String, text: String) {
        runCatching {
            val where = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) downloads(context, name, text) else appFolder(context, name, text)
            AppLog.record("Local agents", "Run log saved: $where")
        }.onFailure { AppLog.record("Local agents", "The run log could not be saved: ${it.message ?: it::class.simpleName}") }
    }

    private fun downloads(context: Context, name: String, text: String): String {
        val folder = Environment.DIRECTORY_DOWNLOADS + "/Aive/logs/"
        val resolver = context.contentResolver
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val uri = checkNotNull(
            resolver.insert(
                collection,
                ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                },
            ),
        ) { "Downloads refused the file" }
        checkNotNull(resolver.openOutputStream(uri)) { "Downloads would not open the file" }.use { it.write(text.toByteArray()) }
        // Only this app's own files are visible to the query, so only they are pruned.
        resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID), MediaStore.MediaColumns.RELATIVE_PATH + "=?", arrayOf(folder), MediaStore.MediaColumns.DATE_ADDED + " DESC")?.use { rows ->
            var seen = 0
            while (rows.moveToNext()) {
                if (++seen > KEEP) resolver.delete(Uri.withAppendedPath(collection, rows.getLong(0).toString()), null, null)
            }
        }
        return folder + name
    }

    private fun appFolder(context: Context, name: String, text: String): String {
        val folder = File(context.getExternalFilesDir(null) ?: context.filesDir, "logs").also { it.mkdirs() }
        val file = File(folder, name).also { it.writeText(text) }
        folder.listFiles().orEmpty().sortedByDescending { it.lastModified() }.drop(KEEP).forEach { it.delete() }
        return file.absolutePath
    }
}
