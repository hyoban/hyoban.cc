package cc.hyoban.moments.steps

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.plugins.StepsNeeds
import cc.hyoban.moments.plugins.healthSteps
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.LocalTopClearance
import cc.hyoban.moments.ui.components.PageWidth
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.format.formatDay
import cc.hyoban.moments.ui.settings.SettingsGroupSpec
import cc.hyoban.moments.ui.settings.SettingsGroupView
import cc.hyoban.moments.ui.settings.SettingsRow
import cc.hyoban.moments.ui.theme.Space
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * 步数, a page under 我: whether Health Connect lets the steps be read, with the way to allow
 * it, and what has been read so far. Read again as the page is come back to.
 */
@Composable
fun StepsSettingsScreen(container: PhoneContainer, onBack: () -> Unit) {
    val context = LocalContext.current
    val health = container.healthSteps
    val state by health.state.collectAsStateWithLifecycle()
    val days by health.days.collectAsStateWithLifecycle()
    // Allowed just now, everything it may read is read, the history too.
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        container.scope.launch { health.read(all = true) }
    }
    LifecycleResumeEffect(Unit) {
        container.scope.launch { health.read() }
        onPauseOrDispose {}
    }
    val need = StepsNeeds.read
    SubPage(stringResource(Res.string.steps_title), onBack, Modifier.background(AppColors.page)) {
        PageWidth(maxColumns = 1) { columns ->
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = LocalTopClearance.current)
                    .navigationBarsPadding()
                    .padding(horizontal = columns.margin)
                    .padding(bottom = Space.xl)
                    .semantics { testTagsAsResourceId = true },
            ) {
                SettingsGroupView(SettingsGroupSpec(null, stringResource(Res.string.steps_note), buildList {
                    when {
                        !state.available -> add(SettingsRow.Status(
                            need.icon, stringResource(if (state.outdated) Res.string.steps_outdated else Res.string.steps_unavailable), "steps_unavailable",
                        ))
                        !state.allowed -> add(SettingsRow.Action(need.icon, stringResource(need.title), need.key, supporting = need.why?.let { stringResource(it) }) {
                            ask.launch(HealthSteps.permissions)
                        })
                        else -> {
                            add(SettingsRow.Status(need.icon, stringResource(need.title), need.key, trailing = need.allowed?.let { stringResource(it) }))
                            if (!state.history) add(SettingsRow.Action(AppIcons.Clock, stringResource(Res.string.steps_history), "steps_history", supporting = stringResource(Res.string.steps_history_note)) {
                                ask.launch(setOf(HealthSteps.HISTORY))
                            })
                            add(SettingsRow.Action(
                                AppIcons.Refresh, stringResource(Res.string.steps_read_again), "steps_read_again",
                                supporting = when {
                                    state.failed -> stringResource(Res.string.steps_failed)
                                    days.isEmpty() -> stringResource(Res.string.steps_none)
                                    else -> stringResource(Res.string.steps_kept, days.size, formatDay(days.keys.min()))
                                },
                                enabled = !state.reading,
                                busy = state.reading,
                            ) { container.scope.launch { health.read(all = true) } })
                        }
                    }
                    if (state.available) add(SettingsRow.External(AppIcons.Heart, stringResource(Res.string.steps_open_health), "steps_open_health") { need.open(context) })
                }))
            }
        }
    }
}
