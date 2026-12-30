package com.hereliesaz.geministrator.addons

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** A screen a package describes as JSON (docs/architecture/ADDONS.md); each part says its `type`, by the names below. */
@Serializable
data class AddonScreen(
    val title: String,
    val sections: List<AddonScreenSection> = emptyList()
)

@Serializable
sealed class AddonScreenSection {
    @Serializable
    @SerialName("group")
    data class Group(val title: String, val items: List<AddonScreenItem>) : AddonScreenSection()
}

@Serializable
sealed class AddonScreenItem {
    @Serializable
    @SerialName("text")
    data class Text(val content: String) : AddonScreenItem()
    @Serializable
    @SerialName("record")
    data class Record(val key: String, val value: String) : AddonScreenItem()
    @Serializable
    @SerialName("status")
    data class Status(val label: String, val status: String) : AddonScreenItem()
    @Serializable
    @SerialName("action")
    data class Action(val label: String, val actionId: String) : AddonScreenItem()
    @Serializable
    @SerialName("text-input")
    data class TextInput(val label: String, val bindingId: String) : AddonScreenItem()
    @Serializable
    @SerialName("select")
    data class Select(val label: String, val options: List<String>, val bindingId: String) : AddonScreenItem()
    @Serializable
    @SerialName("toggle")
    data class Toggle(val label: String, val bindingId: String) : AddonScreenItem()
}
