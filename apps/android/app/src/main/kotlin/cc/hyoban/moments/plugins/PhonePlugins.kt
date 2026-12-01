package cc.hyoban.moments.plugins

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.ui.settings.ICostGroup
import cc.hyoban.moments.ui.settings.TrackGroup
import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.footprints.ConnectionReminderService
import cc.hyoban.moments.footprints.RecordingService
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.LedgerHome
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.ui.screen
import androidx.navigation.toRoute
import cc.hyoban.moments.ui.Occasions
import cc.hyoban.moments.ui.Things
import cc.hyoban.moments.ui.settings.SettingsRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

/** The phone's own ledger, which it writes, as its ledger plugin gives it, on or off. */
val PhoneContainer.ledger: cc.hyoban.moments.ledger.LedgerStore
    get() = Plugins.registry.own(Services.ledger, this) as cc.hyoban.moments.ledger.LedgerStore

/** The phone's own footprints, which it records, as its footprints plugin gives them, on or off. */
val PhoneContainer.footprints: cc.hyoban.moments.footprints.FootprintStore
    get() = Plugins.registry.own(Services.footprints, this) as cc.hyoban.moments.footprints.FootprintStore

/** Where a module's row on 我 goes: a page, a page gone back to if it is the one under, or the map's footprints. */
class MeNav(val navigate: (Any) -> Unit, val goTo: (Any) -> Unit, val showOverlay: () -> Unit)

/** What a module's own pages on the phone are opened with: going back, the ledger's ways and a day's page. */
class PhonePages(
    val container: PhoneContainer,
    val back: () -> Unit,
    val ledgerNav: cc.hyoban.moments.ui.ledger.LedgerNav,
    val openDay: (String) -> Unit,
)

/** The points the phone's own pages read. */
object PhonePoints {
    /** A row on 我, in one of its groups, each given only while it should be shown. */
    val meRows = Point<MeRowItem>("me-rows")

    /** Background work brought in line with its module's switch, just turned on or off. */
    val background = Point<BackgroundWork>("background")

    /** Work started with the app, once, as it starts. */
    val starts = Point<StartWork>("starts")

    /** The side keys' actions, by their value, offered while their module is on. */
    val sideKeys = Point<SideKeyActions>("side-keys")

    /** What the heatmap widget can show. */
    val heat = Point<cc.hyoban.moments.widget.HeatSource>("heat")

    /** Pages in the phone's navigation, each by its route. */
    val pages = Point<PhonePageSet>("phone-pages")

    /** What it needs of the phone, permissions or system settings, which its pages list and ask for. */
    val needs = Point<PhoneNeed>("phone-needs")

    /** The notification channels it posts in. */
    val channels = Point<PhoneChannel>("channels")

    /** A page the tab bar's menu opens as a tab of its own, above 我, in plugin order. */
    val menuTabs = Point<MenuTabItem>("menu-tabs")
}

/** A row of the tab bar's menu: a module's page, shown as a tab while [shown]. */
interface MenuTabItem {
    /** The page it opens, and the type that page's route has, by which the shown page is told to be its. */
    val route: Any
    val type: kotlin.reflect.KClass<*>
    val label: StringResource
    val icon: androidx.compose.ui.graphics.vector.ImageVector

    /** Whether its row is in the menu: its module on, or whatever else its page needs. The bar is outside the pages, so this reads [PhoneContainer.settings], not `LocalSettings`. */
    @Composable fun shown(container: PhoneContainer): Boolean
}

/**
 * The groups of 我, top to bottom: what is kept here, under the changes and without a caption;
 * 记录, how records count and where they come from; 连接, who the phone talks to; 本机, this phone's
 * own; 存储, what can be cleared; 关于, the app itself.
 */
enum class MeGroup { KEPT, RECORDS, CONNECTIONS, DEVICE, STORAGE, ABOUT }

interface MeRowItem {
    /** The group of 我 its row is in. */
    val group: MeGroup get() = MeGroup.KEPT

    /**
     * Where its row stands in its group, beside the page's own (记录项与公开 0, 家 10, 对齐时间 20,
     * 导入 30; 站点与同步 0, 服务 20); what is kept here keeps the plugins' order.
     */
    val order: Int get() = 0

    /** Its row on 我, a page it opens; null while it shows nothing (its module off, or the phone without what it needs). */
    @Composable fun row(container: PhoneContainer, nav: MeNav): SettingsRow?
}

fun interface BackgroundWork {
    suspend fun applied(context: Context)
}

fun interface StartWork {
    /** Starts its work as the app starts, [container] just made. */
    fun started(context: Context, container: PhoneContainer)
}

interface SideKeyActions {
    val actions: Map<String, StringResource>

    /** Does its side key [action], [on] whether its module is: what to say, and whether to say it in a toast. */
    fun run(action: String, on: Boolean): Pair<String, Boolean>
}

interface PhonePageSet {
    fun androidx.navigation.NavGraphBuilder.pages(pages: PhonePages)
}

/**
 * The phone's own plugins, installed beside every device's as the app starts; their order is
 * their rows' among what is kept on 我, and the gallery's photos before the camera's.
 */
object PhonePlugins {
    val all: List<Plugin> = listOf(
        LedgerPhone, AutoBillPlugin, FootprintsPhone, ThingsPhone, OccasionsPhone, NasPhone,
        BackupPlugin, UpdatePlugin, ThanksPlugin, GalleryPlugin, SideKeyPlugin, CameraPlugin, SharePlugin, CachePlugin, XiaohongshuPlugin,
    )

    private val registry get() = Plugins.registry

    /** [module]'s background work, just turned on or off in 记录项与公开. */
    suspend fun applied(context: Context, module: Module) {
        registry.contributions(PhonePoints.background).filter { it.module == module }.forEach { it.item.applied(context) }
    }

    /** The side key actions [action] is one of, with its module, or null for one of the side keys' own. */
    fun sideKeyOwner(action: String?): Contribution<SideKeyActions>? =
        registry.contributions(PhonePoints.sideKeys).firstOrNull { action != null && action in it.item.actions }

    /** What [plugin] needs of the phone, in the order it declared them. */
    fun needsOf(plugin: Plugin): List<PhoneNeed> =
        registry.contributions(PhonePoints.needs).filter { it.plugin === plugin }.map { it.item }

    /** Every notification channel the app posts in: the host's own, then the plugins', whatever is on. */
    fun channels(): List<PhoneChannel> = HostChannels.all + registry.all(PhonePoints.channels)

    /** Every plugin's work started with the app, in their order, [container] just made. */
    fun started(context: Context, container: PhoneContainer) {
        registry.all(PhonePoints.starts).forEach { it.started(context, container) }
    }
}

private object LedgerPhone : Plugin, ImportGroup, PhonePageSet, MenuTabItem {
    override val module = Module.LEDGER
    override val route: Any = LedgerHome(0)
    override val type = LedgerHome::class
    override val label = Res.string.me_ledger
    override val icon = LedgerPlugin.icon

    @Composable override fun shown(container: PhoneContainer) = container.settings.isOn(module)

    override fun Contributions.contribute() {
        // The ledger stays on this phone, outside API sync and Android's backup; only its public bills publish.
        provide(Services.ledger) { cc.hyoban.moments.ledger.LedgerStore((it as PhoneContainer).appContext) }
        add(Points.imports, this@LedgerPhone)
        add(PhonePoints.pages, this@LedgerPhone)
        add(PhonePoints.heat, SpendingHeat)
        add(PhonePoints.menuTabs, this@LedgerPhone)
    }

    override val sources = listOf(Res.string.import_source_icost)

    @Composable override fun Group(container: cc.hyoban.moments.AppContainer) = ICostGroup(container as PhoneContainer)

    override fun androidx.navigation.NavGraphBuilder.pages(pages: PhonePages) {
        val container = pages.container
        val ledgerNav = pages.ledgerNav
        screen<LedgerHome> { entry ->
            cc.hyoban.moments.ui.ledger.LedgerScreen(container, ledgerNav, startTab = entry.toRoute<LedgerHome>().tab)
        }
        // A payment's from 自动记账's notification opening the app, with what it read.
        screen<cc.hyoban.moments.ui.LedgerEntry> { entry ->
            val route = entry.toRoute<cc.hyoban.moments.ui.LedgerEntry>()
            cc.hyoban.moments.ui.ledger.EntryScreen(
                container,
                cc.hyoban.moments.ui.ledger.LedgerEntryArgs(
                    route.edit, route.kind?.let(cc.hyoban.moments.ledger.TxnKind::of), route.related, route.moment, route.date, route.account,
                    route.amount?.toLongOrNull(), route.time?.toLongOrNull(), route.note, route.category, route.end?.toLongOrNull(),
                ),
                ledgerNav,
            )
        }
        screen<cc.hyoban.moments.ui.LedgerBill> { entry ->
            cc.hyoban.moments.ui.ledger.BillScreen(container, entry.toRoute<cc.hyoban.moments.ui.LedgerBill>().id, ledgerNav)
        }
        screen<cc.hyoban.moments.ui.LedgerAccount> { entry ->
            cc.hyoban.moments.ui.ledger.AccountScreen(container, entry.toRoute<cc.hyoban.moments.ui.LedgerAccount>().id, ledgerNav)
        }
        screen<cc.hyoban.moments.ui.LedgerAccountEdit> { entry ->
            cc.hyoban.moments.ui.ledger.AccountEditScreen(container, entry.toRoute<cc.hyoban.moments.ui.LedgerAccountEdit>().id, ledgerNav)
        }
        screen<cc.hyoban.moments.ui.LedgerSettings> { entry ->
            cc.hyoban.moments.ui.ledger.LedgerSettingsScreen(container, ledgerNav, startImport = entry.toRoute<cc.hyoban.moments.ui.LedgerSettings>().import)
        }
        screen<cc.hyoban.moments.ui.LedgerList> { entry ->
            val route = entry.toRoute<cc.hyoban.moments.ui.LedgerList>()
            cc.hyoban.moments.ui.ledger.LedgerListScreen(
                container,
                cc.hyoban.moments.ui.ledger.LedgerFilter(route.title, route.book, route.account, route.category, route.categoryName, route.trip, route.place, route.day, route.period, route.search),
                ledgerNav,
            )
        }
    }
}

/** The ledger's pages on the phone, which keeps the ledger to write: iCost's import, and where a bill was. */
object PhoneLedgerDevice : cc.hyoban.moments.ui.ledger.LedgerDevice {
    @Composable
    override fun rememberImport(container: cc.hyoban.moments.AppContainer): cc.hyoban.moments.ui.ledger.LedgerImport =
        cc.hyoban.moments.ui.ledger.rememberICostImport(container as PhoneContainer).let { cc.hyoban.moments.ui.ledger.LedgerImport(it.pick, it.Dialog) }

    @Composable
    override fun billSpot(txn: cc.hyoban.moments.ledger.Txn) = cc.hyoban.moments.footprints.billSpot(txn)
}

internal object FootprintsPhone : Plugin, MeRowItem, ImportGroup, BackgroundWork, PhonePageSet, OnboardingStep {
    override val module = Module.FOOTPRINTS

    override fun Contributions.contribute() {
        // GPS tracks stay on this phone, private; none of them publish.
        provide(Services.footprints) { cc.hyoban.moments.footprints.FootprintStore((it as PhoneContainer).appContext) }
        // Recording them, and exporting or deleting what the store keeps, from their panel on the map.
        provide(Services.footprintRecording) { cc.hyoban.moments.footprints.PhoneFootprintRecording((it as PhoneContainer).appContext, it.footprints) }
        add(PhonePoints.meRows, this@FootprintsPhone)
        // Its diagnostics stay on the phone, out of the backup.
        add(Points.kept, KeptFiles(left = listOf("footprint-diagnostics")))
        add(Points.imports, this@FootprintsPhone)
        add(PhonePoints.heat, FootprintsHeat)
        add(PhonePoints.pages, this@FootprintsPhone)
        add(Points.onboardingSteps, this@FootprintsPhone)
        add(PhonePoints.background, this@FootprintsPhone)
        add(PhonePoints.needs, *FootprintNeeds.all.toTypedArray())
        add(PhonePoints.channels, *FootprintChannels.all.toTypedArray())
    }

    @Composable override fun row(container: PhoneContainer, nav: MeNav): SettingsRow? {
        if (!LocalSettings.current.isOn(module)) return null
        val revision by container.footprints.revision.collectAsStateWithLifecycle()
        // Whether the footprints are being recorded now.
        val recording by produceState(false, revision) {
            value = withContext(Dispatchers.IO) { container.footprints.state().recording }
        }
        return SettingsRow.Page(
            FootprintsPlugin.icon, stringResource(Res.string.footprints_title), "me_footprints",
            supporting = stringResource(Res.string.me_footprints_recording).takeIf { recording },
            onClick = nav.showOverlay,
        )
    }

    override val sources = listOf(Res.string.import_source_gpx, Res.string.import_source_footprint_csv)

    @Composable override fun Group(container: cc.hyoban.moments.AppContainer) = TrackGroup(container as PhoneContainer)

    override fun androidx.navigation.NavGraphBuilder.pages(pages: PhonePages) {
        screen<cc.hyoban.moments.ui.FootprintSettings> { cc.hyoban.moments.footprints.FootprintSettingsScreen(pages.container, onBack = pages.back) }
    }

    /** Recording them, asked for in 初次打开 with what it asks of the system. */
    @Composable override fun Step(container: cc.hyoban.moments.AppContainer, onBack: () -> Unit, onDone: () -> Unit) =
        cc.hyoban.moments.ui.onboarding.PhoneOnboardingFootprints(container as PhoneContainer, onBack, onDone)

    /**
     * The footprints' recording and connection reminders stop while their module is off and come
     * back as they were set when it is on again.
     */
    override suspend fun applied(context: Context) {
        try {
            RecordingService.control(context)
            ConnectionReminderService.sync(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Footprints", "Could not apply the footprints module", e)
        }
    }
}

/** The things' page in the tab bar's menu, which the car's page shares. */
private object ThingsPhone : Plugin, MenuTabItem {
    override val module = Module.THINGS
    override val route: Any = Things()
    override val type = Things::class
    override val label = Res.string.me_things
    override val icon = ThingsPlugin.icon

    override fun Contributions.contribute() {
        add(PhonePoints.menuTabs, this@ThingsPhone)
    }

    /** While the things are on, or the car has its data, which comes only from an import into the API. */
    @Composable override fun shown(container: PhoneContainer): Boolean {
        val settings = container.settings
        return settings.isOn(Module.THINGS) || (settings.connected && settings.isOn(Module.CAR))
    }

}

private object OccasionsPhone : Plugin, PhonePageSet, MenuTabItem {
    override val module = Module.OCCASIONS
    override val route: Any = Occasions()
    override val type = Occasions::class
    override val label = Res.string.occasions_title
    override val icon = OccasionsPlugin.icon

    @Composable override fun shown(container: PhoneContainer) = container.settings.isOn(module)

    override fun Contributions.contribute() {
        add(PhonePoints.pages, this@OccasionsPhone)
        add(PhonePoints.menuTabs, this@OccasionsPhone)
    }

    override fun androidx.navigation.NavGraphBuilder.pages(pages: PhonePages) {
        screen<Occasions> { entry ->
            cc.hyoban.moments.ui.occasions.OccasionsScreen(pages.container, onBack = pages.back, open = entry.toRoute<Occasions>().open)
        }
    }
}
