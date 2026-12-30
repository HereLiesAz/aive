package com.hereliesaz.geministrator

import com.hereliesaz.geministrator.resources.confirm_remove_written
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
import com.hereliesaz.geministrator.providers.cli.Marketplace
import com.hereliesaz.geministrator.providers.cli.PluginLook
import com.hereliesaz.geministrator.providers.cli.PluginSourceInstalled
import com.hereliesaz.geministrator.resources.Res
import com.hereliesaz.geministrator.resources.plugin_address
import com.hereliesaz.geministrator.resources.plugin_approve
import com.hereliesaz.geministrator.resources.plugin_approve_phone
import com.hereliesaz.geministrator.resources.plugin_cancel
import com.hereliesaz.geministrator.resources.plugin_commit
import com.hereliesaz.geministrator.resources.plugin_detail
import com.hereliesaz.geministrator.resources.plugin_folder
import com.hereliesaz.geministrator.resources.plugin_look
import com.hereliesaz.geministrator.resources.plugin_market
import com.hereliesaz.geministrator.resources.plugin_market_empty
import com.hereliesaz.geministrator.resources.plugin_market_from
import com.hereliesaz.geministrator.resources.plugin_market_unavailable
import com.hereliesaz.geministrator.resources.plugin_market_unpinned
import com.hereliesaz.geministrator.resources.plugin_write
import com.hereliesaz.geministrator.resources.rolekit_check
import com.hereliesaz.geministrator.resources.rolekit_once
import com.hereliesaz.geministrator.resources.rolekit_remove
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

// Example values shown in the empty fields: addresses and paths, not words, so they are not translated.
private const val EXAMPLE_PLUGIN_URL = "https://github.com/owner/repo.git"
private const val EXAMPLE_PLUGIN_COMMIT = "0123456789abcdef0123456789abcdef01234567"
private const val EXAMPLE_PLUGIN_FOLDER = "plugins/my-plugin"

/**
 * Evolve › Local agents › Plugins from a git repository: the address, the full commit id and a folder. A marketplace's own list fills those in
 * from the entry tapped. Look inside shows, in plain words, what the plugin holds; each hook and server has a switch of its own, off; nothing is
 * copied until the listed files are answered yes. Its text can also be kept for the next run alone.
 */
@Composable
internal fun PluginSourceSection() {
    val host = LocalPluginSourceHost.current ?: return
    var reload by remember { mutableStateOf(0) }
    val installed by produceState<List<PluginSourceInstalled>>(emptyList(), reload) { value = runCatching { host.installed() }.getOrDefault(emptyList()) }
    var url by remember { mutableStateOf("") }
    var commit by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    var market by remember { mutableStateOf<Marketplace?>(null) }
    var unpinned by remember { mutableStateOf(false) }
    var look by remember { mutableStateOf<PluginLook?>(null) }
    var approved by remember { mutableStateOf<Set<String>>(emptySet()) }
    var files by remember { mutableStateOf<List<String>>(emptyList()) }
    var said by remember { mutableStateOf<List<String>>(emptyList()) }
    val scope = rememberLoggedScope()
    fun forget() { look = null; approved = emptySet(); files = emptyList(); said = emptyList() }
    fun lookInside() {
        forget()
        scope.launch {
            val found = host.inspect(url, commit, folder)
            files = host.preview(emptySet())
            look = found
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(stringResource(Res.string.plugin_detail), style = deviceDim)
        OneRunKitLine()
        HudField(url, { url = it }, EXAMPLE_PLUGIN_URL, stringResource(Res.string.plugin_address))
        HudField(commit, { commit = it.trim(); unpinned = false }, EXAMPLE_PLUGIN_COMMIT, stringResource(Res.string.plugin_commit))
        if (unpinned) Text(stringResource(Res.string.plugin_market_unpinned), style = deviceDim)
        HudField(folder, { folder = it }, EXAMPLE_PLUGIN_FOLDER, stringResource(Res.string.plugin_folder))
        HudAction(stringResource(Res.string.plugin_market), { forget(); market = null; scope.launch { market = host.marketplace(url, commit) } }, tag = "plugin-market")
        HudAction(stringResource(Res.string.plugin_look), { market = null; lookInside() }, tag = "plugin-look")
        market?.let { listed ->
            val problem = listed.problem
            if (problem != null) Text(problem, style = deviceDim)
            else {
                Text(stringResource(Res.string.plugin_market_from, listed.name), style = deviceDim)
                if (listed.entries.isEmpty()) Text(stringResource(Res.string.plugin_market_empty), style = deviceDim)
                Column(Modifier.listScroll(260.dp)) {
                    listed.entries.forEachIndexed { index, entry ->
                        val why = entry.why
                        TapItem(
                            {
                                url = entry.url; commit = entry.commit; folder = entry.folder; market = null; unpinned = entry.commit.isBlank()
                                if (entry.commit.isNotBlank()) lookInside()
                            },
                            entry.name, tag = "plugin-market-$index", enabled = why == null,
                        ) {
                            Text(entry.name, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
                            if (entry.description.isNotBlank()) Text(entry.description, style = deviceDim)
                            if (why != null) Text(stringResource(Res.string.plugin_market_unavailable, why), style = deviceDim)
                        }
                    }
                }
            }
        }
        look?.let { found ->
            found.lines.forEach { Text(it, style = deviceDim) }
            if (found.choices.isNotEmpty()) Text(stringResource(if (host.inRuntime) Res.string.plugin_approve_phone else Res.string.plugin_approve), style = deviceDim)
            found.choices.forEach { choice ->
                DeviceSwitch(choice.line, choice.id in approved, "plugin-approve-${choice.id}") { on ->
                    val now = if (on) approved + choice.id else approved - choice.id
                    approved = now
                    scope.launch { files = host.preview(now) }
                }
            }
            if (files.isNotEmpty()) {
                files.forEach { Text(it, style = deviceDim) }
                HudAction(stringResource(Res.string.plugin_write), { val chosen = approved; forget(); scope.launch { said = host.install(chosen); reload++ } }, tag = "plugin-write")
            }
            if (found.forOneRun) HudAction(stringResource(Res.string.rolekit_once), { forget(); scope.launch { said = host.useOnce() } }, tag = "plugin-once")
            HudAction(stringResource(Res.string.plugin_cancel), { forget() }, tag = "plugin-cancel")
        }
        installed.forEach { p ->
            Text(p.label, style = TextStyle(fontFamily = hudSerif(), fontSize = 17.sp, color = HudInk))
            HudAction(stringResource(Res.string.rolekit_check), { scope.launch { said = host.check(p.slug) } }, tag = "plugin-check-${p.slug}")
            ConfirmAction(stringResource(Res.string.rolekit_remove), stringResource(Res.string.confirm_remove_written, p.label), "plugin-remove-${p.slug}") { scope.launch { said = host.remove(p.slug); reload++ } }
        }
        said.forEach { Text(it, style = deviceDim) }
    }
}
