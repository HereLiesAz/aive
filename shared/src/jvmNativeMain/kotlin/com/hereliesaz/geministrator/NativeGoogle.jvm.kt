package com.hereliesaz.geministrator

import uniffi.aive_ffi.GoogleDriveFile
import uniffi.aive_ffi.googleBackupFileName
import uniffi.aive_ffi.googleBackupFiles
import uniffi.aive_ffi.googleSyncFileName
import uniffi.aive_ffi.googleSyncFiles

private fun DriveFile.native() = GoogleDriveFile(id, name, modified)

private fun GoogleDriveFile.kotlin() = DriveFile(id, name, modified)

internal actual fun googleSyncFilesNatively(files: List<DriveFile>, device: String): DriveSyncFiles {
    NativeCore.require()
    val found = googleSyncFiles(files.map { it.native() }, device)
    return DriveSyncFiles(found.own?.kotlin(), found.others.map { it.kotlin() })
}

internal actual fun googleBackupFilesNatively(files: List<DriveFile>): List<DriveFile> {
    NativeCore.require()
    return googleBackupFiles(files.map { it.native() }).map { it.kotlin() }
}

internal actual fun googleSyncFileNameNatively(device: String): String {
    NativeCore.require()
    return googleSyncFileName(device)
}

internal actual fun googleBackupFileNameNatively(device: String): String {
    NativeCore.require()
    return googleBackupFileName(device)
}
