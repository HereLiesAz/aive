package com.hereliesaz.geministrator.memory.procedural

import com.hereliesaz.geministrator.providers.ActionRecord

/** The body the native core makes of [action] (null when it must not become one), read back as the [ActionBody] the sidecar stores. */
internal fun actionBodyOf(action: ActionRecord): ActionBody? = actionBodyOfNatively(action)?.let { ActionBody.parse(it.source) }
