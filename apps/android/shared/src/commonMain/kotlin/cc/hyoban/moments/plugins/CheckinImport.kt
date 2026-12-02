package cc.hyoban.moments.plugins

import cc.hyoban.moments.ui.settings.SettingsGroupSpec
import cc.hyoban.moments.ui.settings.SettingsGroupView
import cc.hyoban.moments.ui.settings.SettingsRow
import cc.hyoban.moments.res.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import org.jetbrains.compose.resources.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.data.swarm.SwarmImport
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.ui.design.AlertDialog
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.TextButton
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.LocalDevice

// 时刻 on 导入: Swarm's export, its check-ins brought in private and unpublished, how far
// copying their photos has got while it runs, and what came in once it is done.

@Composable
fun SwarmGroup(swarm: SwarmImport) {
    val state by swarm.state.collectAsStateWithLifecycle()
    val running = state.running
    val pick = LocalDevice.current.rememberFilePicker(SWARM_TYPES) { swarm.start(it) }
    val row = SettingsRow.Action(
        AppIcons.Timeline, stringResource(Res.string.swarm_import), "import_swarm",
        supporting = when (val now = state) {
            SwarmImport.State.Reading -> stringResource(Res.string.swarm_reading)
            is SwarmImport.State.Copying -> stringResource(Res.string.swarm_copying, now.done, now.total)
            else -> stringResource(Res.string.swarm_import_note)
        },
        busy = running,
    ) { if (!running) pick() }
    SettingsGroupView(SettingsGroupSpec(stringResource(Res.string.import_moments), stringResource(Res.string.swarm_import_explain), listOf(row)))

    when (val now = state) {
        is SwarmImport.State.Done -> AlertDialog(
            onDismissRequest = swarm::dismiss,
            title = { Text(stringResource(Res.string.swarm_import)) },
            text = {
                val report = now.report
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    Text(stringResource(Res.string.swarm_import_summary, report.checkins, report.moments, report.entries, report.photos, report.places))
                    if (report.known > 0) Text(stringResource(Res.string.swarm_import_known, report.known))
                    Text(stringResource(if (LocalSettings.current.connected) Res.string.swarm_import_private else Res.string.swarm_import_private_alone))
                }
            },
            confirmButton = { TextButton(onClick = swarm::dismiss) { Text(stringResource(Res.string.action_confirm)) } },
        )
        SwarmImport.State.Failed -> AlertDialog(
            onDismissRequest = swarm::dismiss,
            title = { Text(stringResource(Res.string.swarm_import)) },
            text = { Text(stringResource(Res.string.swarm_import_failed)) },
            confirmButton = { TextButton(onClick = swarm::dismiss) { Text(stringResource(Res.string.action_confirm)) } },
        )
        else -> Unit
    }
}

/** What Swarm's export is: a zip, by its media types and its name's ending. */
private val SWARM_TYPES = listOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "zip")
