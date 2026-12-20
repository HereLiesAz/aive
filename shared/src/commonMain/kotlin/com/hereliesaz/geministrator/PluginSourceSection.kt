package com.hereliesaz.geministrator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hereliesaz.geministrator.providers.cli.LocalPluginSourceHost
import com.hereliesaz.geministrator.providers.cli.PluginSourceInstalled
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.plugin_address
import com.hereliesaz.geministrator.resources.plugin_cancel
import com.hereliesaz.geministrator.resources.plugin_commit
import com.hereliesaz.geministrator.resources.plugin_detail
import com.hereliesaz.geministrator.resources.plugin_folder
import com.hereliesaz.geministrator.resources.plugin_look
import com.hereliesaz.geministrator.resources.plugin_title
import com.hereliesaz.geministrator.resources.plugin_write
import com.hereliesaz.geministrator.resources.rolekit_check
import com.hereliesaz.geministrator.resources.rolekit_remove
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

// Example values shown in the empty fields: addresses and paths, not words, so they are not translated.
private const val EXAMPLE_PLUGIN_URL = "https://github.com/owner/repo.git"
private const val EXAMPLE_PLUGIN_COMMIT = "0123456789abcdef0123456789abcdef01234567"
private const val EXAMPLE_PLUGIN_FOLDER = "plugins/my-plugin"

/**
 * Settings › Local agents › Plugins from a git repository: the address, the full commit id and a folder; Look inside shows, in plain words,
 * what the plugin holds (hooks and servers are listed and never installed); nothing is copied until the listed files are answered yes.
 */
@Composable
internal fun PluginSourceSection() {
    val host = LocalPluginSourceHost.current ?: return
    var reload by remember { mutableStateOf(0) }
    val installed by produceState<List<PluginSourceInstalled>>(emptyList(), reload) { value = runCatching { host.installed() }.getOrDefault(emptyList()) }
    var url by remember { mutableStateOf("") }
    var commit by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    var summary by remember { mutableStateOf<List<String>>(emptyList()) }
    var files by remember { mutableStateOf<List<String>?>(null) }
    var said by remember { mutableStateOf<List<String>>(emptyList()) }
    val scope = rememberLoggedScope()
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.plugin_title), style = TextStyle(fontFamily = hudSerif(), fontSize = 19.sp, color = HudInk))
        Text(stringResource(Res.string.plugin_detail), style = deviceDim)
        HudField(url, { url = it }, EXAMPLE_PLUGIN_URL, stringResource(Res.string.plugin_address))
        HudField(commit, { commit = it.trim() }, EXAMPLE_PLUGIN_COMMIT, stringResource(Res.string.plugin_commit))
        HudField(folder, { folder = it }, EXAMPLE_PLUGIN_FOLDER, stringResource(Res.string.plugin_folder))
        HudAction(stringResource(Res.string.plugin_look), {
            scope.launch { files = null; said = emptyList(); summary = host.inspect(url, commit, folder); files = host.preview() }
        }, tag = "plugin-look")
        summary.forEach { Text(it, style = deviceDim) }
        files?.takeIf { it.isNotEmpty() }?.let { lines ->
            lines.forEach { Text(it, style = deviceDim) }
            HudAction(stringResource(Res.string.plugin_write), { files = null; scope.launch { said = host.install(); reload++ } }, tag = "plugin-write")
            HudAction(stringResource(Res.string.plugin_cancel), { files = null }, tag = "plugin-cancel")
        }
        installed.forEach { p ->
            Text(p.label, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
            HudAction(stringResource(Res.string.rolekit_check), { scope.launch { said = host.check(p.slug) } }, tag = "plugin-check-${p.slug}")
            HudAction(stringResource(Res.string.rolekit_remove), { scope.launch { said = host.remove(p.slug); reload++ } }, tag = "plugin-remove-${p.slug}")
        }
        said.forEach { Text(it, style = deviceDim) }
    }
}
