package cc.hyoban.moments.ui.settings

import androidx.compose.runtime.Composable
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.Points
import cc.hyoban.moments.ui.LocalSettings
import org.jetbrains.compose.resources.stringResource

// 导入 on 我 holds what comes from another app into the Moments (Swarm's check-ins). The ledger's
// and the footprints' imports are on their own settings.

/**
 * The sources 导入 offers, by name: those whose module is on (记录项). What 我 says under 导入,
 * and the row is left out when there are none.
 */
@Composable
fun importSources(): List<String> {
    val settings = LocalSettings.current
    val on = Plugins.registry.on(Points.imports, settings::isOn).flatMap { it.sources }
    return on.map { stringResource(it) }
}
