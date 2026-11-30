package cc.hyoban.moments.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.SettingsPage
import cc.hyoban.moments.plugins.SettingsPageNav
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.LocalTopClearance
import cc.hyoban.moments.ui.components.PageWidth
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.theme.Space
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What a page made of the plugins' groups is called. */
val SettingsPage.title: StringResource
    get() = when (this) {
        SettingsPage.BACKUP -> Res.string.section_backup
        SettingsPage.SERVICES -> Res.string.services_title
        SettingsPage.UPDATES -> Res.string.section_update
        SettingsPage.LEDGER -> Res.string.ledger_settings_title
    }

/** Whether any plugin brings a group to [page] while its module is on. */
fun SettingsPage.hasGroups(container: AppContainer): Boolean =
    Plugins.settingsGroups(this, container.settings::isOn).isNotEmpty()

/**
 * A page under 我 that is only the plugins' groups for [page] (备份, 服务, 更新). A page holding
 * one group draws it without its caption, the page's title saying the same.
 */
@Composable
fun GroupsScreen(container: AppContainer, page: SettingsPage, onBack: () -> Unit, navigate: ((Any) -> Unit)? = null) {
    SubPage(stringResource(page.title), onBack, Modifier.background(AppColors.page)) {
        PageWidth(maxColumns = 1) { columns ->
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(top = LocalTopClearance.current)
                    .navigationBarsPadding()
                    .padding(horizontal = columns.margin)
                    .padding(bottom = Space.xl),
            ) {
                val nav = SettingsPageNav(navigate)
                val groups = Plugins.settingsGroups(page, container.settings::isOn).mapNotNull { it.group(container, nav) }
                groups.forEach { group ->
                    SettingsGroupView(if (groups.size == 1) SettingsGroupSpec(null, group.note, group.rows) else group)
                }
            }
        }
    }
}
