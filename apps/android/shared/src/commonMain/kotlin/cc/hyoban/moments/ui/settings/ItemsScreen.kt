package cc.hyoban.moments.ui.settings

import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.ui.components.LocalTopClearance
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import cc.hyoban.moments.ui.settings.ActionRow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.PageWidth
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.theme.Space
import kotlinx.coroutines.launch
import cc.hyoban.moments.ui.LocalDevice

/**
 * 记录项: the modules the spec defines (`Module`), each on or off as one: off, its rows, pages and
 * records are put away everywhere, its background work stops (`PhonePoints.background`) and its
 * data stays. Who sees a module's own is set on its own settings (the books' on the ledger's).
 */
@Composable
fun ItemsScreen(container: AppContainer, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val settings = LocalSettings.current
    val device = LocalDevice.current
    SubPage(stringResource(Res.string.items_title), onBack, Modifier.background(AppColors.page)) {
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
                SettingsGroupView(
                    SettingsGroupSpec(
                        stringResource(Res.string.items_modules),
                        stringResource(Res.string.items_modules_note),
                        Plugins.inSpecOrder.map { plugin ->
                            val module = plugin.module
                            val on = settings.isOn(module)
                            SettingsRow.Switch(plugin.icon, stringResource(plugin.title), "module_${module.key}", on) {
                                settings.changeModule(module, !on)
                                scope.launch { device.moduleChanged(module) }
                            }
                        },
                    ),
                )
            }
        }
    }
}
