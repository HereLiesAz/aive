package com.hereliesaz.geministrator.memory

import com.hereliesaz.geministrator.NativeCore
import uniffi.aive_ffi.importedIdParts

internal actual fun importedIdNatively(id: String): ImportedRecordId? {
    NativeCore.require()
    return importedIdParts(id)?.let { ImportedRecordId(it.mark, it.base) }
}
