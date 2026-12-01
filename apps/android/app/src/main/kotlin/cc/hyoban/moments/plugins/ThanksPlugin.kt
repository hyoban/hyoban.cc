package cc.hyoban.moments.plugins

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.Thanks
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.LocalTopClearance
import cc.hyoban.moments.ui.components.PageWidth
import cc.hyoban.moments.ui.components.SubPage
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.screen
import cc.hyoban.moments.ui.settings.SettingsGroupSpec
import cc.hyoban.moments.ui.settings.SettingsGroupView
import cc.hyoban.moments.ui.settings.SettingsRow
import cc.hyoban.moments.ui.theme.Space
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** 致谢 under 关于 on 我: a page of the open-source projects the app learnt from, each opening its own. */
internal object ThanksPlugin : Plugin, MeRowItem, PhonePageSet {
    override val group = MeGroup.ABOUT
    override val order = 10

    override fun Contributions.contribute() {
        add(PhonePoints.meRows, this@ThanksPlugin)
        add(Points.pages, object : PageSet {
            override fun owns(route: Any) = route == Thanks
        })
        add(PhonePoints.pages, this@ThanksPlugin)
    }

    @Composable
    override fun row(container: PhoneContainer, nav: MeNav): SettingsRow =
        SettingsRow.Page(AppIcons.Heart, stringResource(Res.string.me_group_thanks), "settings_thanks", supporting = stringResource(Res.string.thanks_projects)) {
            nav.navigate(Thanks)
        }

    override fun androidx.navigation.NavGraphBuilder.pages(pages: PhonePages) {
        screen<Thanks> { ThanksScreen(onBack = pages.back) }
    }
}

/** A project the app learnt from: its name, what was taken from it, and where it is. */
private class Project(val name: String, val why: StringResource, val link: String)

private val PROJECTS = listOf(
    Project("Comma", Res.string.thanks_comma, "https://github.com/afk-surf/comma"),
    Project("FlClash", Res.string.thanks_flclash, "https://github.com/concord-net/FlClash"),
    Project("Telegram", Res.string.thanks_telegram, "https://github.com/DrKLO/Telegram"),
)

@Composable
private fun ThanksScreen(onBack: () -> Unit) {
    val uri = LocalUriHandler.current
    SubPage(stringResource(Res.string.me_group_thanks), onBack, Modifier.background(AppColors.page)) {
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
                        null,
                        null,
                        PROJECTS.map { project ->
                            SettingsRow.External(AppIcons.Github, project.name, "thanks_${project.name.lowercase()}", supporting = stringResource(project.why)) {
                                uri.openUri(project.link)
                            }
                        },
                    ),
                )
            }
        }
    }
}
