package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.domain.TaskDefinition
import com.hereliesaz.geministrator.domain.TaskDefinitionId

/** A provider's name as the keeper knows it, or its id when the catalog has no entry for it. */
internal fun providerDisplayName(providerId: String): String =
    ProviderCatalog.entry(providerId)?.displayName ?: providerId
