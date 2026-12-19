package com.hereliesaz.geministrator.hostbridge

import com.hereliesaz.geministrator.azphalt.AzphaltStoreService
import com.hereliesaz.geministrator.control.ControlErrorCode
import com.hereliesaz.geministrator.control.ControlException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Where the tie-in reaches a part of the app that the screen, not the process, holds: the Store service is made where the app is
 * composed, so [App] links it here once it exists and unlinks it when it is gone. Read-only: the tie-in can search the Store and read a
 * listing; it cannot prepare or install anything (that is the person's, in Settings › Store, with the signature and permissions shown).
 */
object HostBridgeLinks {
    private var store: AzphaltStoreService? = null

    /** A read-only service a platform without a Store screen (the desktop) makes for the tie-in alone; used only when no screen has linked one. */
    private var standalone: AzphaltStoreService? = null

    fun linkStore(service: AzphaltStoreService?) { store = service }

    fun linkStandaloneStore(service: AzphaltStoreService?) { standalone = service }

    private fun service(): AzphaltStoreService =
        store ?: standalone ?: throw ControlException(ControlErrorCode.Unavailable, "The Store is not open in the app right now")

    suspend fun searchPackages(query: String): List<JsonObject> =
        service().search(query).packages.take(20).map(::summaryJson)

    suspend fun packageDetail(id: String): JsonObject? =
        service().search(id).packages.firstOrNull { it.id == id }?.let(::summaryJson)

    private fun summaryJson(p: com.hereliesaz.geministrator.azphalt.AzphaltPackageSummary): JsonObject = buildJsonObject {
        put("id", p.id)
        put("name", p.name)
        p.description?.let { put("description", it.take(400)) }
        p.author?.let { put("publisher", it) }
        put("version", p.version)
        put("kind", p.kind)
        put("price", p.priceStatus)
        p.installs?.let { put("installs", it) }
        p.rating?.let { put("rating", it) }
    }
}
