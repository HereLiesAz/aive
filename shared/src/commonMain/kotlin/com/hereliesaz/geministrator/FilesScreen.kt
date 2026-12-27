package com.hereliesaz.geministrator

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.files_added
import com.hereliesaz.geministrator.resources.files_copy
import com.hereliesaz.geministrator.resources.files_made
import com.hereliesaz.geministrator.resources.files_none
import com.hereliesaz.geministrator.resources.files_open_link
import com.hereliesaz.geministrator.resources.files_search
import com.hereliesaz.geministrator.resources.files_shown_in_part
import com.hereliesaz.geministrator.resources.places_loading
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.compose.resources.stringResource

/** The most of one file drawn at once; Copy takes all of it. */
private const val SHOWN_CHARS = 20_000

/** Every file the keeper added and every file the hives made, each a screen of its own. [files] is null while they are read. */
@Composable
internal fun FilesScreen(files: List<HiveFile>?) {
    if (files == null) {
        Text(stringResource(Res.string.places_loading), style = deviceDim)
        return
    }
    val (added, made) = files.partition { it.added }
    SubScreens(
        listOf(
            MenuScreen(stringResource(Res.string.files_added), added.size.toString(), "files-added") { FileList(added) },
            MenuScreen(stringResource(Res.string.files_made), made.size.toString(), "files-made") { FileList(made) },
        ),
    )
}

@Composable
private fun FileList(files: List<HiveFile>) {
    var query by remember { mutableStateOf("") }
    var openKey by remember { mutableStateOf<String?>(null) }
    val open = files.firstOrNull { it.key == openKey }
    if (open != null) {
        PageHeader(open.name, tag = "files-back") { openKey = null }
        FileView(open)
        return
    }
    if (files.isEmpty()) {
        Text(stringResource(Res.string.files_none), style = deviceDim)
        return
    }
    val search = stringResource(Res.string.files_search)
    HudField(query, { query = it }, search, search)
    Column {
        for (file in files) {
            if (query.isNotBlank() && !file.name.contains(query.trim(), ignoreCase = true) && !file.hive.contains(query.trim(), ignoreCase = true)) continue
            TapItem({ openKey = file.key }, file.name, tag = "file-${file.key}") {
                Text(file.name, style = deviceDim.copy(color = HudInk), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(file.hive, style = hudCaps(9), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(ExperimentalResourceApi::class)
@Composable
private fun FileView(file: HiveFile) {
    Text(file.hive, style = hudCaps(9))
    val text = file.text
    if (file.image) {
        val picture = remember(file.key) { text?.let(PromptImages::bytes)?.let { runCatching { it.decodeToImageBitmap() }.getOrNull() } }
        if (picture != null) Image(picture, file.name, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
        return
    }
    file.uri?.let { uri ->
        val links = LocalUriHandler.current
        HudAction(stringResource(Res.string.files_open_link), { runCatching { links.openUri(uri) } }, tag = "file-open-link")
    }
    if (text == null) return
    val clipboard = LocalClipboardManager.current
    HudAction(stringResource(Res.string.files_copy), { clipboard.setText(AnnotatedString(text)) }, tag = "file-copy")
    if (text.length > SHOWN_CHARS) Text(stringResource(Res.string.files_shown_in_part), style = deviceDim)
    SelectionContainer { Text(text.take(SHOWN_CHARS), style = deviceDim.copy(color = HudInk)) }
}
