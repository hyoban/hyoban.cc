package cc.hyoban.moments.desktop

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.Res
import cc.hyoban.moments.res.footprints_title
import cc.hyoban.moments.res.me_ledger
import cc.hyoban.moments.res.me_things
import cc.hyoban.moments.res.occasions_title
import cc.hyoban.moments.ui.LedgerHome
import cc.hyoban.moments.ui.Occasions
import cc.hyoban.moments.ui.Things
import cc.hyoban.moments.ui.design.AppIcons
import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.backup.fromBackup
import cc.hyoban.moments.footprints.FOOTPRINTS_BACKUP
import cc.hyoban.moments.ledger.LEDGER_BACKUP
import cc.hyoban.moments.steps.STEPS_BACKUP
import cc.hyoban.moments.core.FilePrefs
import cc.hyoban.moments.core.Token
import cc.hyoban.moments.nas.FolderKeep
import cc.hyoban.moments.nas.Nas
import cc.hyoban.moments.plugins.Contributions
import cc.hyoban.moments.plugins.OnboardingStart
import cc.hyoban.moments.plugins.Plugin
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.Point
import cc.hyoban.moments.plugins.Points
import cc.hyoban.moments.plugins.Services
import cc.hyoban.moments.plugins.SettingsGroup
import cc.hyoban.moments.plugins.SettingsPage
import cc.hyoban.moments.plugins.SettingsPageNav
import cc.hyoban.moments.ui.LedgerAccount
import cc.hyoban.moments.ui.LedgerBill
import cc.hyoban.moments.ui.footprints.FootprintDaysScreen
import cc.hyoban.moments.ui.ledger.AccountScreen
import cc.hyoban.moments.ui.ledger.BillScreen
import cc.hyoban.moments.ui.ledger.LedgerFilter
import cc.hyoban.moments.ui.ledger.LedgerListScreen
import cc.hyoban.moments.ui.ledger.LedgerNav
import cc.hyoban.moments.ui.ledger.LedgerScreen
import cc.hyoban.moments.ui.occasions.OccasionsScreen
import cc.hyoban.moments.ui.settings.phoneBackupGroup
import cc.hyoban.moments.ui.settings.phoneBackupStart
import java.io.File

/**
 * What a module brings to the Mac alone, beside what it brings every device: its section in the
 * sidebar, by [key] (as `HERE_OPEN` and 启动时 name it), a destination among the others or, [mine],
 * under 我的. Listed while the module is on.
 */
internal class ModuleSection(
    val module: Module,
    val key: String,
    val label: StringResource,
    val icon: ImageVector,
    val route: Any,
    val mine: Boolean = false,
    /** Whether a route is one of its own pages, which [Page] draws. */
    val shows: (Any) -> Boolean = { false },
    /** The services the module gives on the Mac: its stores, read from the phone's backup. */
    val services: Contributions.() -> Unit = {},
    val Page: @Composable (pages: DesktopPages, route: Any) -> Unit = { _, _ -> },
)

/** What a module's own pages on the Mac are opened with: going back, the ledger's ways, a day's page, and where what they show came from. */
internal class DesktopPages(
    val container: DesktopContainer,
    val back: () -> Unit,
    val ledgerNav: LedgerNav,
    val openDay: (String) -> Unit,
    /** Where the ledger and the footprints shown came from: the phone's backup, and when it was made. */
    val source: @Composable () -> String?,
)

/** The point the Mac's sidebar reads. */
internal object DesktopPoints {
    val sections = Point<ModuleSection>("desktop-sections")
}

/** A module's part on the Mac alone: its sidebar section, and what it gives there. */
private class DesktopModule(val section: ModuleSection) : Plugin {
    override val module get() = section.module

    override fun Contributions.contribute() {
        add(DesktopPoints.sections, section)
        section.services(this)
    }
}

/** The Mac's own plugins, installed beside every device's as it starts, in the sidebar's order. */
internal object DesktopPlugins {
    val all: List<Plugin> get() = modules.map(::DesktopModule) + StepsMac + PhoneBackupPlugin + NasMac

    /** The modules' sections, in the sidebar's order. */
    val sections: List<ModuleSection> get() = Plugins.registry.all(DesktopPoints.sections)

    private val modules = listOf(
        ModuleSection(
            Module.FOOTPRINTS, "footprints", Res.string.footprints_title, AppIcons.Footprints, FootprintDays,
            shows = { it == FootprintDays },
            services = { fromBackup(Services.footprints, FOOTPRINTS_BACKUP) { (it as DesktopContainer).phoneBackup } },
        ) { pages, _ -> FootprintDaysScreen(pages.container, pages.source(), onDay = pages.openDay, onBack = pages.back) },
        ModuleSection(
            Module.LEDGER, "ledger", Res.string.me_ledger, AppIcons.Wallet, LedgerHome(), mine = true,
            shows = { it is LedgerHome || it is LedgerBill || it is LedgerAccount || it is LedgerFilter },
            services = { fromBackup(Services.ledger, LEDGER_BACKUP) { (it as DesktopContainer).phoneBackup } },
        ) { pages, route ->
            when (route) {
                is LedgerHome -> LedgerScreen(pages.container, pages.ledgerNav, route.tab, source = pages.source())
                is LedgerBill -> BillScreen(pages.container, route.id, pages.ledgerNav)
                is LedgerAccount -> AccountScreen(pages.container, route.id, pages.ledgerNav)
                is LedgerFilter -> LedgerListScreen(pages.container, route, pages.ledgerNav)
            }
        },
        ModuleSection(Module.THINGS, "things", Res.string.me_things, AppIcons.Laptop, Things(), mine = true),
        ModuleSection(
            Module.OCCASIONS, "occasions", Res.string.occasions_title, AppIcons.Gift, Occasions(), mine = true,
            shows = { it is Occasions },
        ) { pages, route -> OccasionsScreen(pages.container, onBack = pages.back, open = (route as Occasions).open) },
    )
}

/**
 * The phone's WebDAV backup, which the Mac reads its ledger and footprints from: where it is, its
 * group on 备份, and a way to start from it in 初次打开.
 */
private object PhoneBackupPlugin : Plugin, SettingsGroup, OnboardingStart {
    override val page = SettingsPage.BACKUP
    override val order = 10

    override fun Contributions.contribute() {
        add(Points.settingsGroups, this@PhoneBackupPlugin)
        add(Points.onboardingStarts, this@PhoneBackupPlugin)
    }

    // Where the phone backs up to, read here for its ledger and footprints.
    @Composable
    override fun group(container: AppContainer, nav: SettingsPageNav) =
        phoneBackupGroup((container as DesktopContainer).phoneBackup)

    // The phone's backup as a way to start: its WebDAV directory asked for, then read.
    @Composable
    override fun row(container: AppContainer, next: () -> Unit) =
        phoneBackupStart((container as DesktopContainer).phoneBackup, next)
}

/** 步数 on the Mac: each day's steps as the phone's backup holds them, among the day's figures. */
private object StepsMac : Plugin {
    override val module = Module.STEPS

    override fun Contributions.contribute() {
        fromBackup(Services.steps, STEPS_BACKUP) { (it as DesktopContainer).phoneBackup }
    }
}

/**
 * The NAS's part on the Mac: its client, its settings beside the app's, its password with the other
 * secrets, what is read off it in the user's caches and its originals kept in the Pictures folder's Here.
 */
private object NasMac : Plugin {
    override fun Contributions.contribute() {
        provide(Services.nas) {
            val root = (it as DesktopContainer).root
            Nas(
                FilePrefs(File(root, "nas.json")),
                Token(File(root, "private/nas-password")),
                File(System.getProperty("user.home"), "Library/Caches/Here"),
                FolderKeep(File(System.getProperty("user.home"), "Pictures/Here")),
                clientId = "here-mac",
            )
        }
    }
}
