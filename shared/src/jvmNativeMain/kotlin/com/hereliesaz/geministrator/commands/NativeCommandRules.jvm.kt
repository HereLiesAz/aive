package com.hereliesaz.geministrator.commands

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.CommandGrant
import uniffi.aive_ffi.commandIsAllowed
import uniffi.aive_ffi.commandRefusal
import uniffi.aive_ffi.commandRoleMayBeAllowed
import uniffi.aive_ffi.commandShown

internal actual fun commandRoleMayBeAllowedNatively(roleId: String): Boolean {
    NativeCore.require()
    return commandRoleMayBeAllowed(roleId)
}

internal actual fun commandIsAllowedNatively(grants: Set<Pair<String, String>>, hiveKey: String, roleId: String): Boolean {
    NativeCore.require()
    return commandIsAllowed(grants.map { CommandGrant(it.first, it.second) }, hiveKey, roleId)
}

internal actual fun commandRefusalNatively(command: String): String? {
    NativeCore.require()
    return commandRefusal(command)
}

internal actual fun commandShownNatively(command: String): String {
    NativeCore.require()
    return commandShown(command)
}
