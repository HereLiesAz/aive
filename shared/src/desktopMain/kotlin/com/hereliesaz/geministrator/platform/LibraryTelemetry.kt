package com.hereliesaz.geministrator.platform

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.WString
import com.sun.jna.win32.StdCallLibrary

/**
 * Two libraries report their use to their makers unless told not to: ONNX Runtime's official builds send events to Microsoft, and DJL
 * calls home when it loads an engine. Every program that can load either calls [switchOff] first, before anything touches them.
 *
 * ONNX Runtime reads its switch from the process's own environment when it starts, and Java cannot change that, so the operating
 * system is asked to. A failure is thrown: the program must not go on to load a library that reports.
 */
object LibraryTelemetry {
    const val ONNX_RUNTIME_SWITCH = "ORT_DISABLE_TELEMETRY"
    const val DJL_SWITCH = "OPT_OUT_TRACKING"

    fun switchOff() {
        System.setProperty(DJL_SWITCH, "true")
        if (Platform.isWindows()) {
            check(Native.load("kernel32", WindowsEnvironment::class.java).SetEnvironmentVariableW(WString(ONNX_RUNTIME_SWITCH), WString("1"))) {
                "Could not switch off ONNX Runtime's telemetry (error ${Native.getLastError()})"
            }
        } else {
            check(Native.load(Platform.C_LIBRARY_NAME, PosixEnvironment::class.java).setenv(ONNX_RUNTIME_SWITCH, "1", 1) == 0) {
                "Could not switch off ONNX Runtime's telemetry (error ${Native.getLastError()})"
            }
        }
    }

    /** The switch as native code in this process sees it; `System.getenv` keeps the copy Java took at start. */
    internal fun onnxRuntimeSwitch(): String? {
        if (!Platform.isWindows()) return Native.load(Platform.C_LIBRARY_NAME, PosixEnvironment::class.java).getenv(ONNX_RUNTIME_SWITCH)
        val value = CharArray(16)
        val length = Native.load("kernel32", WindowsEnvironment::class.java).GetEnvironmentVariableW(WString(ONNX_RUNTIME_SWITCH), value, value.size)
        return if (length == 0) null else String(value, 0, length)
    }

    internal interface PosixEnvironment : Library {
        fun setenv(name: String, value: String, overwrite: Int): Int
        fun getenv(name: String): String?
    }

    @Suppress("FunctionName")
    internal interface WindowsEnvironment : StdCallLibrary {
        fun SetEnvironmentVariableW(name: WString, value: WString): Boolean
        fun GetEnvironmentVariableW(name: WString, buffer: CharArray, size: Int): Int
    }
}
