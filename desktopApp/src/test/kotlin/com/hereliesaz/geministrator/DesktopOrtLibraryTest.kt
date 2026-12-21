package com.hereliesaz.geministrator

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopOrtLibraryTest {
    @Test
    fun theJarsLayoutIsNamedPerOsAndArchitecture() {
        val linux = DesktopOrtLibrary.platform("Linux", "amd64")
        assertEquals("linux-x64", linux.directory)
        assertEquals("libonnxruntime.so", linux.fileName)
        val mac = DesktopOrtLibrary.platform("Mac OS X", "aarch64")
        assertEquals("osx-aarch64", mac.directory)
        assertEquals("libonnxruntime.dylib", mac.fileName)
        val windows = DesktopOrtLibrary.platform("Windows 11", "x86_64")
        assertEquals("win-x64", windows.directory)
        assertEquals("onnxruntime.dll", windows.fileName)
    }

    @Test
    fun theBundledLibraryIsExtractedOnceAndReused() {
        val home = kotlin.io.path.createTempDirectory("ort-home").toFile()
        try {
            val first = File(DesktopOrtLibrary.path(home))
            assertTrue(first.isFile && first.length() > 0)
            assertTrue(first.path.startsWith(home.path))
            val stamp = first.lastModified()
            assertEquals(first.path, DesktopOrtLibrary.path(home))
            assertEquals(stamp, first.lastModified())
        } finally {
            home.deleteRecursively()
        }
    }
}
