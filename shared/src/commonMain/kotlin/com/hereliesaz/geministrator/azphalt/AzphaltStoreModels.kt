package com.hereliesaz.geministrator.azphalt

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

const val AZPHALT_STORE_URL: String = "https://azphalt.store"
const val AIVE_AZPHALT_HOST_ID: String = "com.hereliesaz.aive"
const val AIVE_WORKFLOW_FORMAT: String = "aive.workflow.v1"
const val AIVE_ROLE_FORMAT: String = "aive.role.v1"
const val AZPHALT_PACKAGE_MEDIA_TYPE: String = "application/vnd.azphalt.package"
const val AZPHALT_PACKAGE_MEDIA_TYPE_DEPRECATED: String = "application/x-azphalt"

@Serializable
data class AzphaltRepositoryIndex(
    val name: String,
    val version: String,
    val description: String? = null,
    val auth: JsonElement? = null,
    val supportedTypes: List<String> = emptyList(),
    val profiles: List<String> = emptyList(),
    val signingKeys: List<AzphaltSigningKey> = emptyList(),
)

@Serializable
data class AzphaltSigningKey(
    val publicKey: String,
    val keyId: String? = null,
    val label: String? = null,
    /** What the key is for, as the repository states it; [AZPHALT_PACKAGE_KEY_PURPOSE] is the only one that vouches for packages here. */
    val purpose: String? = null,
)

@Serializable
data class AzphaltPackageSearchResponse(
    val packages: List<AzphaltPackageSummary> = emptyList(),
    val total: Int = packages.size,
    val page: Int = 1,
    val pages: Int = 1,
)

@Serializable
data class AzphaltPackageSummary(
    val id: String,
    val name: String,
    val description: String? = null,
    val author: String? = null,
    val version: String,
    val latest: String = version,
    val kind: String,
    val types: List<String> = emptyList(),
    val priceStatus: String = "free",
    val targetApps: List<String> = emptyList(),
    val downloads: Long? = null,
    val installs: Long? = null,
    val uninstalls: Long? = null,
    val rating: Double? = null,
    val ratingCount: Long? = null,
    val updatedAt: String? = null,
    val byteSize: Long? = null,
    val mediaDomains: List<String> = emptyList(),
    val maturity: String? = null,
    val preview: AzphaltPreview? = null,
    val nameLocalized: Map<String, String> = emptyMap(),
    val descriptionLocalized: Map<String, String> = emptyMap(),
    val llm: AzphaltLlm? = null,
    /** Archive size as the repository publishes it (`bytes`); [byteSize] is the older spelling. */
    val bytes: Long? = null,
    /** The pack this package belongs to, when the index says so: a name, or an object with a name or id. Read through [packName]. */
    val pack: JsonElement? = null,
) {
    /** The package size from whichever field the repository sent, or null when it published none. */
    val sizeInBytes: Long? get() = byteSize ?: bytes
}

/**
 * The `llm` block of a `kind: "llm"` package (azphalt spec/llm.md): an off-device language model.
 * Aive directly hosts endpoint-tier packages whose protocol has a native adapter (`openai-chat` or
 * `moyai-session`). It never runs the package's setup script on the device.
 */
@Serializable
data class AzphaltLlm(
    val tier: String,
    val inputs: List<AzphaltLlmInput> = emptyList(),
    val endpoint: AzphaltLlmEndpoint? = null,
    val dataHandling: AzphaltLlmDataHandling? = null,
    val role: String? = null,
    val setup: JsonElement? = null,
    val weights: JsonElement? = null,
    val run: JsonElement? = null,
)

@Serializable
data class AzphaltLlmInput(
    val id: String,
    val type: String? = null,
    val password: Boolean = false,
    val optional: Boolean = false,
    val description: String? = null,
)

@Serializable
data class AzphaltLlmEndpoint(
    val protocols: List<String> = emptyList(),
    val baseUrl: String? = null,
    val defaultModel: String? = null,
    val auth: String = "none",
    val authInput: String? = null,
)

@Serializable
data class AzphaltLlmDataHandling(
    val prompts: String = "unknown",
    val modelPinned: Boolean = false,
    val operator: String? = null,
    val terms: String? = null,
)

private val AZPHALT_DIRECT_LLM_PROTOCOLS: Set<String> = setOf("openai-chat", "moyai-session")
private val AZPHALT_INPUT_REF: Regex = Regex("""^\$\{input:([^}]{1,128})\}$""")

/** The non-secret install input that supplies a templated endpoint URL, when one is declared. */
fun AzphaltLlm.endpointUrlInput(): AzphaltLlmInput? {
    val id = endpoint?.baseUrl?.let(AZPHALT_INPUT_REF::matchEntire)?.groupValues?.getOrNull(1) ?: return null
    return inputs.firstOrNull { it.id == id && !it.password }
}

/** Why Aive cannot call this `llm` block directly, or null when it can (§ Direct use). */
fun AzphaltLlm.directUseProblem(): String? {
    val endpoint = endpoint ?: return "declares no endpoint"
    val direct = endpoint.protocols.filter(AZPHALT_DIRECT_LLM_PROTOCOLS::contains)
    val endpointTemplate = endpointUrlInput()
    val literalHttps = endpoint.baseUrl?.startsWith("https://", ignoreCase = true) == true
    return when {
        tier != "endpoint" -> "runs only in a GitHub sandbox ($tier tier), which Aive does not provide"
        direct.isEmpty() -> "does not offer a direct protocol Aive supports"
        !literalHttps && endpointTemplate == null -> "endpoint is not an https:// URL or declared endpoint input"
        "openai-chat" in direct && endpoint.defaultModel.isNullOrBlank() -> "names no default model for openai-chat"
        endpoint.auth !in setOf("none", "optional-bearer", "required-bearer") -> "uses unknown auth ${endpoint.auth}"
        endpoint.auth != "none" && inputs.none { it.id == endpoint.authInput } -> "names an undeclared key input"
        dataHandling == null -> "does not say what the operator does with prompts"
        else -> null
    }
}

internal fun AzphaltPackageSummary.isDirectLlmPackage(): Boolean =
    kind == "llm" && llm?.directUseProblem() == null


private val AZPHALT_MODEL_ASSET_TYPES: Set<String> = setOf(
    "tflite",
    "litert",
    "onnx",
    "gguf",
    "sherpa-bundle",
    "model",
    "task",
    "vosk-bundle",
)

internal fun AzphaltPackageSummary.isModelAssetPackage(): Boolean =
    kind == "asset" && (
        mediaDomains.any { it.equals("model", ignoreCase = true) } ||
            types.any { type -> AZPHALT_MODEL_ASSET_TYPES.any { it.equals(type, ignoreCase = true) } }
        )

/**
 * A package of plain text installed by `AzphaltTextAssetInstaller`: a non-model `asset` (the Bisociation seed pack and lexicon), or a `skill`
 * package (azphalt spec/skill.md), whose skills become role kits (docs/Local-CLI-Agents.md, "Role kits").
 */
internal fun AzphaltPackageSummary.isTextAssetPackage(): Boolean =
    kind == "skill" || kind == "asset" && !isModelAssetPackage() && types.any { type -> type.lowercase() in AZPHALT_TEXT_ASSET_TYPES }

internal val AZPHALT_TEXT_ASSET_TYPES: Set<String> = setOf("seed", "text", "tsv", "data")

/** Package kinds the Shop never shows in Aive (decision D30): companion apps, scripts, composables, fonts and editors. */
private val AZPHALT_SHOP_HIDDEN_KINDS: Set<String> = setOf("app", "script", "composable", "font", "editor")

/** Asset types that are fonts or editor parts, never model assets. */
private val AZPHALT_SHOP_HIDDEN_ASSET_TYPES: Set<String> = setOf("font", "editor")

/** The name of the pack this package belongs to, or null when it belongs to none. */
fun AzphaltPackageSummary.packName(): String? {
    val value = pack
    val text = when (value) {
        null, is JsonNull -> null
        is JsonPrimitive -> value.content
        is JsonObject -> ((value["name"] ?: value["id"]) as? JsonPrimitive)?.content
        else -> null
    }
    return text?.trim()?.takeIf { it.isNotEmpty() }
}

/** True when the index puts this package in a pack. */
fun AzphaltPackageSummary.isPackMember(): Boolean = packName() != null

/**
 * Whether the Shop lists this package (decisions D29 and D30): specialties, swarms, model and
 * language-model sources and pack members. Companion apps, scripts, composables, fonts and editors,
 * and a pack's own container record (its members are listed instead), are never shown.
 */
fun AzphaltPackageSummary.isShownInShop(): Boolean = when {
    kind in AZPHALT_SHOP_HIDDEN_KINDS -> false
    kind == "pack" -> false
    kind == "asset" && !isModelAssetPackage() &&
        types.any { type -> AZPHALT_SHOP_HIDDEN_ASSET_TYPES.any { it.equals(type, ignoreCase = true) } } -> false
    kind == "workflow" || kind == "role" || kind == "skill" -> true
    isModelAssetPackage() || isDirectLlmPackage() -> true
    else -> isPackMember()
}

/** The one place the Shop's lists are filtered: every list in the Shop starts from this. */
fun List<AzphaltPackageSummary>.forShop(): List<AzphaltPackageSummary> = filter { it.isShownInShop() }

@Serializable
data class AzphaltPreview(
    val image: String? = null,
    val clip: String? = null,
)

@Serializable
data class AzphaltPackageDetail(
    val id: String,
    val name: String,
    val author: String? = null,
    val description: String? = null,
    val version: String,
    val latest: String? = null,
    val kind: String,
    val types: List<String> = emptyList(),
    val targetApps: List<String> = emptyList(),
    val priceStatus: String = "free",
    val manifest: AzphaltManifest? = null,
    val versions: List<AzphaltPackageVersion> = emptyList(),
    val llm: AzphaltLlm? = null,
    val nameLocalized: Map<String, String> = emptyMap(),
    val descriptionLocalized: Map<String, String> = emptyMap(),
)

@Serializable
data class AzphaltPackageVersion(
    val version: String,
    val publishedAt: String? = null,
    val size: Long? = null,
    val digest: String? = null,
    val yanked: Boolean = false,
)

/**
 * Manifest surface required by Aive's Azphalt host. Mutually-exclusive editor/executable blocks are
 * retained as JsonElement values solely so declarative workflow/role packages can be rejected when
 * any are present; Aive never interprets or executes those blocks.
 */
@Serializable
data class AzphaltManifest(
    val azphalt: String,
    val id: String,
    val name: String,
    val version: String,
    val kind: String,
    val license: String,
    val compat: String,
    val description: String? = null,
    val author: String? = null,
    val homepage: String? = null,
    val entry: JsonElement? = null,
    val runtime: JsonElement? = null,
    val capabilities: JsonElement? = null,
    val assets: List<AzphaltAssetEntry>? = null,
    val contributes: JsonElement? = null,
    val app: JsonElement? = null,
    val mcp: JsonElement? = null,
    val pack: JsonElement? = null,
    val skill: JsonElement? = null,
    val script: JsonElement? = null,
    val composable: JsonElement? = null,
    val targetApps: List<String> = emptyList(),
    val visibility: String? = null,
    val maturity: String? = null,
    val files: Map<String, String> = emptyMap(),
    val workflow: AzphaltWorkflowManifest? = null,
    val role: AzphaltRoleManifest? = null,
    val llm: AzphaltLlm? = null,
)

@Serializable
data class AzphaltAssetEntry(
    val type: String,
    val path: String = "",
    val remoteUrl: String? = null,
    val checksum: String? = null,
    val byteSize: Long? = null,
    val role: String? = null,
    val tags: List<String> = emptyList(),
    val params: JsonElement? = null,
    val io: JsonElement? = null,
    val files: List<AzphaltModelFileMember> = emptyList(),
    val requirements: JsonElement? = null,
    val modelLicense: JsonElement? = null,
)

@Serializable
data class AzphaltModelFileMember(
    val name: String,
    val path: String? = null,
    val remoteUrl: String? = null,
    val checksum: String? = null,
    val byteSize: Long? = null,
    val supportsRange: Boolean? = null,
)

internal fun AzphaltAssetEntry.isModelAsset(): Boolean =
    AZPHALT_MODEL_ASSET_TYPES.any { it.equals(type, ignoreCase = true) }

@Serializable
data class AzphaltWorkflowManifest(
    val format: String,
    val definitions: List<AzphaltWorkflowPayloadEntry>,
    val fragments: List<AzphaltWorkflowPayloadEntry> = emptyList(),
    val agents: List<AzphaltWorkflowAgentEntry> = emptyList(),
    val dependencies: List<AzphaltWorkflowDependency> = emptyList(),
    val screens: List<AzphaltWorkflowScreenEntry> = emptyList(),
    val hostPermissions: List<String> = emptyList(),
)

@Serializable
data class AzphaltWorkflowPayloadEntry(
    val id: String,
    val name: String? = null,
    val description: String? = null,
    val path: String,
)

@Serializable
data class AzphaltWorkflowAgentEntry(
    val id: String,
    val name: String? = null,
    val description: String? = null,
    val path: String,
)

@Serializable
data class AzphaltRoleManifest(
    val format: String,
    val roles: List<AzphaltRolePayloadEntry>,
)

@Serializable
data class AzphaltRolePayloadEntry(
    val id: String,
    val name: String? = null,
    val description: String? = null,
    val path: String,
)

@Serializable
data class AzphaltWorkflowDependency(
    val id: String,
    val version: String? = null,
    val required: Boolean = false,
    val purpose: String? = null,
    val note: String? = null,
)

@Serializable
data class AzphaltWorkflowScreenEntry(
    val id: String,
    val name: String? = null,
    val path: String,
    val placements: List<String> = emptyList(),
)

@Serializable
data class AzphaltInstalledPackageRef(
    val id: String,
    val version: String,
)

@Serializable
data class AzphaltUpdateCheckResponse(
    val updates: List<AzphaltPackageUpdate> = emptyList(),
)

@Serializable
data class AzphaltPackageUpdate(
    val id: String,
    val current: String? = null,
    val latest: String? = null,
    val updateAvailable: Boolean? = null,
    val yanked: Boolean? = null,
)

@Serializable
data class AzphaltRevocationsResponse(
    val revocations: List<AzphaltRevocation> = emptyList(),
)

@Serializable
data class AzphaltRevocation(
    val id: String,
    val version: String,
    val reason: String? = null,
    val revokedAt: String? = null,
)

/** Host-agnostic web handoff defined by spec/web-handoff.md. */
data class AzphaltInstallLink(
    val packageId: String,
    val version: String? = null,
    val repositoryUrl: String = AZPHALT_STORE_URL,
) {
    companion object {
        private val packageIdPattern = Regex("^[A-Za-z0-9](?:[A-Za-z0-9._-]{0,253}[A-Za-z0-9])?$")
        private val versionPattern = Regex("^[A-Za-z0-9][A-Za-z0-9.+_-]{0,127}$")

        fun parse(raw: String): AzphaltInstallLink? {
            val prefix = "azphalt://install"
            if (!raw.startsWith(prefix, ignoreCase = true)) return null
            val suffix = raw.substring(prefix.length)
            if (suffix.isNotEmpty() && !suffix.startsWith("?")) return null
            val params = parseQuery(suffix.removePrefix("?"))
            val id = params["id"]?.trim()?.takeIf(String::isNotEmpty) ?: return null
            if (!packageIdPattern.matches(id)) return null
            val version = params["version"]?.trim()?.takeIf(String::isNotEmpty)
            if (version != null && !versionPattern.matches(version)) return null
            val repo = params["repo"]?.trim()?.takeIf(String::isNotEmpty) ?: AZPHALT_STORE_URL
            if (!repo.startsWith("https://", ignoreCase = true)) return null
            return AzphaltInstallLink(id, version, repo.trimEnd('/'))
        }

        private fun parseQuery(raw: String): Map<String, String> = buildMap {
            if (raw.isBlank()) return@buildMap
            raw.split('&').forEach { pair ->
                if (pair.isBlank()) return@forEach
                val separator = pair.indexOf('=')
                val key = if (separator >= 0) pair.substring(0, separator) else pair
                val value = if (separator >= 0) pair.substring(separator + 1) else ""
                put(percentDecode(key), percentDecode(value))
            }
        }

        private fun percentDecode(value: String): String {
            val out = StringBuilder(value.length)
            var index = 0
            while (index < value.length) {
                val char = value[index]
                when {
                    char == '%' && index + 2 < value.length -> {
                        val byte = value.substring(index + 1, index + 3).toIntOrNull(16)
                        if (byte == null) return value
                        out.append(byte.toChar())
                        index += 3
                    }
                    char == '+' -> {
                        out.append(' ')
                        index += 1
                    }
                    else -> {
                        out.append(char)
                        index += 1
                    }
                }
            }
            return out.toString()
        }
    }
}

sealed class AzphaltRepositoryException(message: String) : RuntimeException(message) {
    class Http(val statusCode: Int, message: String) : AzphaltRepositoryException(message)
    class AuthenticationRequired(message: String) : AzphaltRepositoryException(message)
    class PaymentRequired(message: String) : AzphaltRepositoryException(message)
}
