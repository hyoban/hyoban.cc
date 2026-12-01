package cc.hyoban.moments.ui.settings

import cc.hyoban.moments.plugins.ledger
import cc.hyoban.moments.plugins.MeGroup
import cc.hyoban.moments.plugins.MeNav
import cc.hyoban.moments.plugins.PhonePoints
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.SettingsPage

import cc.hyoban.moments.res.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.BuildConfig
import cc.hyoban.moments.R
import cc.hyoban.moments.ui.LocalBottomClearance
import cc.hyoban.moments.ui.Preferences
import cc.hyoban.moments.ui.components.LocalTopClearance
import cc.hyoban.moments.ui.components.PageWidth
import cc.hyoban.moments.ui.components.TabPage
import cc.hyoban.moments.ui.components.isPhoneLandscape
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.Button
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.ledger.DemoButton
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.tokens
import androidx.compose.runtime.setValue

/** Where a row of 我 leads: each a page of its own, the last one down. */
class MeRoutes(
    val changes: () -> Unit,
    /** Where the plugins' rows go (`PhonePoints.meRows`). */
    val modules: MeNav,
    val items: () -> Unit,
    val homes: () -> Unit,
    val alignTimes: () -> Unit,
    val sync: () -> Unit,
    val services: () -> Unit,
    val imports: () -> Unit,
)

/**
 * The 我 tab, one scroll: the changes waiting to be published, on a card at the top; what is kept
 * here (the ledger with this month's spending, the footprints, the things, the occasions); then
 * the groups by what they are for, each under its caption and gone when it has no row: 记录, 连接,
 * 本机, 存储 and 关于. Each row is a page with what it is set to under its name, or, in 存储, done
 * on a tap. Under 我 there is one level of pages and no more: what goes deeper opens over them, as
 * a sheet or a dialog. The ledger's and the footprints' own settings are reached from their own
 * pages, not from here. Nothing is switched on this page itself.
 */
@Composable
fun MeScreen(container: PhoneContainer, routes: MeRoutes) {
    val pending by container.repository.pending.collectAsStateWithLifecycle()
    val ledger by container.ledger.ledger.collectAsStateWithLifecycle()
    val books = ledger.books.filter { !it.archived }
    // The page's own rows, by group and order; the plugins' rows join them (`MeRowItem.order`).
    val sources = importSources()
    val own: Map<MeGroup, List<Pair<Int, SettingsRow?>>> = mapOf(
        MeGroup.RECORDS to listOf(
            0 to SettingsRow.Page(
                AppIcons.Eye, stringResource(Res.string.me_items), "settings_items",
                supporting = stringResource(Res.string.me_items_public, books.count { it.visibility == "public" }),
                onClick = routes.items,
            ),
            10 to SettingsRow.Page(
                AppIcons.Home, stringResource(Res.string.homes_title), "settings_homes",
                supporting = homesSummary(container),
                onClick = routes.homes,
            ),
            20 to SettingsRow.Page(
                AppIcons.Clock, stringResource(Res.string.align_times_title), "settings_align_times",
                supporting = stringResource(Res.string.align_times_note),
                onClick = routes.alignTimes,
            ),
            // The sources of the modules that are on; with none, nothing to import into.
            30 to if (sources.isNotEmpty()) SettingsRow.Page(
                AppIcons.FileOpen, stringResource(Res.string.import_title), "settings_import",
                supporting = sources.joinToString(stringResource(Res.string.separator_list)),
                onClick = routes.imports,
            ) else null,
        ),
        MeGroup.CONNECTIONS to listOf(
            0 to SettingsRow.Page(
                AppIcons.CloudSync, stringResource(Res.string.sync_title), "settings_sync",
                supporting = stringResource(
                    when {
                        !container.settings.apiUrl.isSet -> Res.string.me_sync_no_api
                        container.settings.apiToken.isSet -> Res.string.me_sync_token_set
                        else -> Res.string.me_sync_token_unset
                    },
                ),
                onClick = routes.sync,
            ),
            // The services the plugins that are on bring (the NAS, the map's keys, the model).
            20 to if (SettingsPage.SERVICES.hasGroups(container)) SettingsRow.Page(
                AppIcons.Link, stringResource(Res.string.services_title), "settings_services",
                onClick = routes.services,
            ) else null,
        ),
    )
    val brought = Plugins.registry.all(PhonePoints.meRows).groupBy { it.group }
    val groups = MeGroup.entries.associateWith { group ->
        val rows = own[group].orEmpty() + brought[group].orEmpty().map { it.order to it.row(container, routes.modules) }
        // What is kept here keeps the plugins' order; the rest stand by their order.
        (if (group == MeGroup.KEPT) rows else rows.sortedBy { it.first }).mapNotNull { it.second }
    }
    val captions = mapOf(
        MeGroup.RECORDS to Res.string.me_group_records,
        MeGroup.CONNECTIONS to Res.string.me_group_connections,
        MeGroup.DEVICE to Res.string.me_group_device,
        MeGroup.STORAGE to Res.string.me_group_storage,
        MeGroup.ABOUT to Res.string.me_group_about,
    )
    val section: @Composable (MeGroup) -> Unit = { group ->
        val rows = groups.getValue(group)
        if (rows.isNotEmpty()) {
            captions[group]?.let { PageCaption(stringResource(it)) }
            SettingsRowsOnPage(rows, if (group == MeGroup.KEPT) Modifier.padding(top = Space.s) else Modifier)
        }
    }
    // On its side, one scroll in two columns: what is waiting, what is kept here and 记录 at the
    // start, the rest beside them (H15).
    val sideways = isPhoneLandscape()
    val first: @Composable () -> Unit = {
        // With no API to publish to, what is kept here is simply the phone's.
        if (pending.size > 0 && container.canPublish) PublishCard(pending.size, routes.changes)
        section(MeGroup.KEPT)
        section(MeGroup.RECORDS)
    }
    val second: @Composable () -> Unit = {
        section(MeGroup.CONNECTIONS)
        section(MeGroup.DEVICE)
        section(MeGroup.STORAGE)
        section(MeGroup.ABOUT)
        Thanks()
        Credits()
    }
    // Demo mode at the top, where it is there with or without a ledger.
    TabPage(stringResource(Res.string.tab_me), tab = Preferences, actions = { DemoButton() }) {
        PageWidth(maxColumns = if (sideways) 2 else 1) { columns ->
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = columns.margin)
                    .padding(top = LocalTopClearance.current, bottom = LocalBottomClearance.current + Space.xl),
            ) {
                if (sideways) {
                    Row {
                        Column(Modifier.weight(1f)) { first() }
                        Column(Modifier.weight(1f)) { second() }
                    }
                } else {
                    first()
                    second()
                }
            }
        }
    }
}

/**
 * The changes waiting on the phone, the page's one block on the accent's soft tint, only while
 * there are any: how many, and the page's ink button to look them over and publish.
 */
@Composable
private fun PublishCard(count: Int, onChanges: () -> Unit) {
    val shape = AppTheme.shapes.large
    Column(
        Modifier
            .padding(horizontal = Space.gutter)
            .padding(top = Space.s)
            .fillMaxWidth()
            .clip(shape)
            .background(tokens.accentSoft)
            .clickable(onClick = onChanges)
            .padding(Space.l)
            .testTag("settings_changes"),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(
            pluralStringResource(Res.plurals.count_changes, count, count),
            style = AppTheme.typography.body.strong,
            modifier = Modifier.semantics { heading() },
        )
        Button(onClick = onChanges, modifier = Modifier.padding(top = Space.m).testTag("review_publish")) {
            Text(stringResource(Res.string.action_review_publish))
        }
    }
}

/** What 家 says on 我: the places chosen as home, by name, else that none is. */
@Composable
private fun homesSummary(container: PhoneContainer): String {
    val homes = container.settings.homes
    val places by container.repository.places.collectAsStateWithLifecycle()
    val names = homes.mapNotNull { places[it]?.name }.sorted()
    return if (names.isEmpty()) stringResource(Res.string.setting_unset) else names.joinToString(stringResource(Res.string.separator_list))
}

/** The open-source projects Here learnt from, each opening its page when tapped. */
@Composable
private fun Thanks() {
    val uri = LocalUriHandler.current
    PageCaption(stringResource(Res.string.me_group_thanks))
    SettingsRowsOnPage(
        THANKS.map { (name, why, link) ->
            SettingsRow.External(AppIcons.Github, name, "thanks_${name.lowercase()}", supporting = stringResource(why)) { uri.openUri(link) }
        },
    )
}

/** The open-source projects Here learnt from, what it took from each, and where each is. */
private val THANKS = listOf(
    Triple("Comma", Res.string.thanks_comma, "https://github.com/afk-surf/comma"),
    Triple("FlClash", Res.string.thanks_flclash, "https://github.com/concord-net/FlClash"),
    Triple("Telegram", Res.string.thanks_telegram, "https://github.com/DrKLO/Telegram"),
)

/** The app and its version at the foot of the page, and 馒头, the cat the icon is drawn from. */
@Composable
private fun Credits() {
    Row(
        Modifier.padding(start = Space.gutter, end = Space.gutter, top = Space.xl),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.s),
    ) {
        Image(painterResource(R.drawable.mantou), contentDescription = null, Modifier.size(20.dp).clip(CircleShape))
        Text(
            stringResource(Res.string.me_footer, androidx.compose.ui.res.stringResource(R.string.app_name), BuildConfig.VERSION_NAME),
            style = AppTheme.typography.caption,
            color = tokens.tx3,
        )
    }
}

