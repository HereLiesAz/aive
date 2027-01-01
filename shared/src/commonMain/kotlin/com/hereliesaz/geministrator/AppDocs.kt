package com.hereliesaz.geministrator

/**
 * The app's own documentation, every page the build packed in, once it is written to a folder agents may read without asking.
 * Agents that can open files are told the folder; agents that only call tools read the same pages with [READ_TOOL].
 */
object AppDocs {
    /** The Aive's own tool that reads a page, offered beside an agent's other tools. */
    const val READ_TOOL = "read_app_doc"

    /** The most one call returns; the rest is asked for with an offset. */
    const val PAGE_CHARS = 20_000

    /** The folder the pages are in, or null until they are written. */
    var location: String? = null
        private set

    private var pages: Map<String, String> = emptyMap()

    /** [files] (path within the folder to text) are now in [folder]; empty puts things back to "no documentation". */
    fun installed(folder: String, files: Map<String, String>) {
        pages = files
        location = folder.takeIf { files.isNotEmpty() }
    }

    /** The page at [path] from [offset]; with no path, the list of pages. */
    fun read(path: String, offset: Int = 0): String {
        val name = path.trim().removePrefix(location?.plus("/").orEmpty()).removePrefix("/")
        val text = if (name.isEmpty()) {
            pages.keys.sorted().joinToString("\n")
        } else {
            pages[name] ?: return "No page named $name. Call $READ_TOOL with no path for the list."
        }
        val from = offset.coerceIn(0, text.length)
        val to = minOf(from + PAGE_CHARS, text.length)
        return text.substring(from, to) + if (to < text.length) "\n[More: call again with offset $to.]" else ""
    }
}
