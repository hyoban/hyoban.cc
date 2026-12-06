package cc.hyoban.moments.plugins

import cc.hyoban.moments.ui.things.thingsTabKind
import cc.hyoban.moments.ui.things.ThingKind
import cc.hyoban.moments.ui.occasions.NewOccasionSheet
import cc.hyoban.moments.ui.NewSubscription
import cc.hyoban.moments.ui.NewDevice
import cc.hyoban.moments.ui.NewOccasion
import cc.hyoban.moments.ui.NewMoment
import android.content.Context
import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.container
import cc.hyoban.moments.steps.HealthSteps
import cc.hyoban.moments.steps.StepsSettingsScreen
import cc.hyoban.moments.steps.StepsStore
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.ui.StepsSettings
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import android.util.Log
import androidx.compose.runtime.Composable
import cc.hyoban.moments.PhoneContainer
import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.footprints.ConnectionReminderService
import cc.hyoban.moments.footprints.RecordingService
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.LedgerHome
import cc.hyoban.moments.ui.Occasions
import cc.hyoban.moments.ui.Rides
import cc.hyoban.moments.ui.trips.RideEditScreen
import cc.hyoban.moments.ui.RideEdit
import cc.hyoban.moments.ui.RideImport
import cc.hyoban.moments.ui.trips.RideImportScreen
import cc.hyoban.moments.ui.trips.RidesScreen
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.Things
import cc.hyoban.moments.ui.settings.SettingsRow
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.graphics.vector.ImageVector
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.footprints.FootprintSettingsScreen
import cc.hyoban.moments.footprints.FootprintStore
import cc.hyoban.moments.footprints.PhoneFootprintRecording
import cc.hyoban.moments.ledger.LedgerStore
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.ledger.TxnKind
import cc.hyoban.moments.ui.FootprintSettings
import cc.hyoban.moments.ui.LedgerAccount
import cc.hyoban.moments.ui.LedgerAccountEdit
import cc.hyoban.moments.ui.LedgerBill
import cc.hyoban.moments.ui.LedgerEntry
import cc.hyoban.moments.ui.LedgerList
import cc.hyoban.moments.ui.LedgerSettings
import cc.hyoban.moments.ui.PageBuilder
import cc.hyoban.moments.ui.ledger.AccountEditScreen
import cc.hyoban.moments.ui.ledger.AccountScreen
import cc.hyoban.moments.ui.ledger.BillScreen
import cc.hyoban.moments.ui.ledger.EntryScreen
import cc.hyoban.moments.ui.ledger.LedgerDevice
import cc.hyoban.moments.ui.ledger.LedgerEntryArgs
import cc.hyoban.moments.ui.ledger.LedgerFilter
import cc.hyoban.moments.ui.ledger.LedgerImport
import cc.hyoban.moments.ui.ledger.LedgerListScreen
import cc.hyoban.moments.ui.ledger.LedgerNav
import cc.hyoban.moments.ui.ledger.LedgerScreen
import cc.hyoban.moments.ui.ledger.LedgerSettingsScreen
import cc.hyoban.moments.ui.ledger.rememberICostImport
import cc.hyoban.moments.ui.occasions.OccasionsScreen
import cc.hyoban.moments.ui.onboarding.PhoneOnboardingFootprints
import cc.hyoban.moments.widget.HeatSource
import kotlin.reflect.KClass

/** The phone's own ledger, which it writes, as its ledger plugin gives it, on or off. */
val PhoneContainer.ledger: LedgerStore
    get() = Plugins.registry.own(Services.ledger, this) as LedgerStore

/** The phone's own footprints, which it records, as its footprints plugin gives them, on or off. */
val PhoneContainer.footprints: FootprintStore
    get() = Plugins.registry.own(Services.footprints, this) as FootprintStore

/** Where a module's row on 我 goes: a page, a page gone back to if it is the one under, or the map's footprints. */
class MeNav(val navigate: (Any) -> Unit, val goTo: (Any) -> Unit)

/** What a module's own pages on the phone are opened with: going back, the ledger's ways, a day's page and any other page. */
class PhonePages(
    val container: PhoneContainer,
    val back: () -> Unit,
    val ledgerNav: LedgerNav,
    val openDay: (String) -> Unit,
    val navigate: (Any) -> Unit,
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
    val heat = Point<HeatSource>("heat")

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
    val type: KClass<*>
    val label: StringResource
    val icon: ImageVector

    /** Whether its row is in the menu: its module on, or whatever else its page needs. The bar is outside the pages, so this reads [PhoneContainer.settings], not `LocalSettings`. */
    @Composable fun shown(container: PhoneContainer): Boolean

    /** What 记录, floating over its page, adds there: the page or sheet it opens and its name; null for nothing. */
    @Composable fun create(container: PhoneContainer): TabCreate? = null
}

/**
 * A menu tab's 记录: the route it opens to add one, and the button's name; with [more], other ways
 * to add, 记录 opens a menu of them all, this first, each by its [icon] and name.
 */
class TabCreate(val route: Any, val name: StringResource, val icon: ImageVector? = null, val more: List<TabCreate> = emptyList())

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
     * Where its row stands in its group, beside the page's own (记录项 0, 家 10, 对齐时间 20,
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
    fun PageBuilder.pages(pages: PhonePages)
}

/**
 * The phone's own plugins, installed beside every device's as the app starts; their order is
 * their rows' among what is kept on 我, and the gallery's photos before the camera's.
 */
object PhonePlugins {
    val all: List<Plugin> = listOf(
        LedgerPhone, AutoBillPlugin, FootprintsPhone, StepsPhone, ThingsPhone, OccasionsPhone, TransitPhone, NasPhone,
        BackupPlugin, UpdatePlugin, ThanksPlugin, GalleryPlugin, SideKeyPlugin, CameraPlugin, SharePlugin, CachePlugin, XiaohongshuPlugin,
    )

    private val registry get() = Plugins.registry

    /** [module]'s background work, just turned on or off in 记录项. */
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

private object LedgerPhone : Plugin, PhonePageSet, MenuTabItem {
    override val module = Module.LEDGER
    override val route: Any = LedgerHome(0)
    override val type = LedgerHome::class
    override val label = Res.string.me_ledger
    override val icon = LedgerPlugin.icon

    @Composable override fun shown(container: PhoneContainer) = container.settings.isOn(module)

    // 记一笔, a bill of its own in the composer, where the ledger is kept to write.
    @Composable override fun create(container: PhoneContainer) =
        TabCreate(NewMoment(alone = LedgerPlugin.BILL_PART), Res.string.ledger_new_bill).takeIf { container.ledger.writable }

    override fun Contributions.contribute() {
        // The ledger stays on this phone, outside API sync and Android's backup; only its public bills publish.
        provide(Services.ledger) { LedgerStore((it as PhoneContainer).appContext) }
        add(PhonePoints.pages, this@LedgerPhone)
        add(PhonePoints.heat, SpendingHeat)
        add(PhonePoints.menuTabs, this@LedgerPhone)
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        val container = pages.container
        val ledgerNav = pages.ledgerNav
        screen<LedgerHome> { route ->
            LedgerScreen(container, ledgerNav, startTab = route.tab)
        }
        // A payment's from 自动记账's notification opening the app, with what it read.
        screen<LedgerEntry> { route ->
            EntryScreen(
                container,
                LedgerEntryArgs(
                    route.edit, route.kind?.let(TxnKind::of), route.related, route.moment, route.date, route.account,
                    route.amount?.toLongOrNull(), route.time?.toLongOrNull(), route.note, route.category, route.end?.toLongOrNull(),
                ),
                ledgerNav,
            )
        }
        screen<LedgerBill> { route ->
            BillScreen(container, route.id, ledgerNav)
        }
        screen<LedgerAccount> { route ->
            AccountScreen(container, route.id, ledgerNav)
        }
        screen<LedgerAccountEdit> { route ->
            AccountEditScreen(container, route.id, ledgerNav)
        }
        screen<LedgerSettings> { route ->
            LedgerSettingsScreen(container, ledgerNav, startImport = route.import)
        }
        screen<LedgerList> { route ->
            LedgerListScreen(
                container,
                LedgerFilter(route.title, route.book, route.account, route.category, route.categoryName, route.trip, route.place, route.day, route.period, route.search),
                ledgerNav,
            )
        }
    }
}

/** The ledger's pages on the phone, which keeps the ledger to write: iCost's import, and where a bill was. */
object PhoneLedgerDevice : LedgerDevice {
    @Composable
    override fun rememberImport(container: AppContainer): LedgerImport =
        rememberICostImport(container as PhoneContainer).let { LedgerImport(it.pick, it.Dialog) }

    @Composable
    override fun billSpot(txn: Txn) = cc.hyoban.moments.footprints.billSpot(txn)
}

internal object FootprintsPhone : Plugin, BackgroundWork, PhonePageSet, OnboardingStep {
    override val module = Module.FOOTPRINTS

    override fun Contributions.contribute() {
        // GPS tracks stay on this phone, private; none of them publish.
        provide(Services.footprints) { FootprintStore((it as PhoneContainer).appContext) }
        // Recording them, and exporting or deleting what the store keeps, from their panel on the map.
        provide(Services.footprintRecording) { PhoneFootprintRecording((it as PhoneContainer).appContext, it.footprints) }
        // Its diagnostics stay on the phone, out of the backup.
        add(Points.kept, KeptFiles(left = listOf("footprint-diagnostics")))
        add(PhonePoints.heat, FootprintsHeat)
        add(PhonePoints.pages, this@FootprintsPhone)
        add(Points.onboardingSteps, this@FootprintsPhone)
        add(PhonePoints.background, this@FootprintsPhone)
        add(PhonePoints.needs, *FootprintNeeds.all.toTypedArray())
        add(PhonePoints.channels, *FootprintChannels.all.toTypedArray())
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        screen<FootprintSettings> { FootprintSettingsScreen(pages.container, onBack = pages.back) }
    }

    /** Recording them, asked for in 初次打开 with what it asks of the system. */
    @Composable override fun Step(container: AppContainer, onBack: () -> Unit, onDone: () -> Unit) =
        PhoneOnboardingFootprints(container as PhoneContainer, onBack, onDone)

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

/** The phone's own steps, kept as its steps plugin gives them, on or off. */
private val healthStepsService = Service<HealthSteps>("health-steps")

/** Reading the steps from Health Connect into the phone's store, on or off. */
val PhoneContainer.healthSteps: HealthSteps
    get() = Plugins.registry.own(healthStepsService, this)

/**
 * 步数 on the phone: its store, read from Health Connect as the app comes to the front and as
 * its module is turned on, and its row and page under 我 where the phone has Health Connect.
 */
internal object StepsPhone : Plugin, BackgroundWork, StartWork, MeRowItem, PhonePageSet {
    override val module = Module.STEPS
    override val group = MeGroup.RECORDS
    override val order = 40

    override fun Contributions.contribute() {
        // The steps stay on this phone, private; none of them publish.
        provide(Services.steps) { container ->
            StepsStore((container as PhoneContainer).appContext).also { store -> container.scope.launch(Dispatchers.IO) { store.load() } }
        }
        provide(healthStepsService) { HealthSteps((it as PhoneContainer).appContext, Plugins.registry.own(Services.steps, it) as StepsStore) }
        add(PhonePoints.meRows, this@StepsPhone)
        add(PhonePoints.pages, this@StepsPhone)
        add(PhonePoints.starts, this@StepsPhone)
        add(PhonePoints.background, this@StepsPhone)
        add(PhonePoints.needs, *StepsNeeds.all.toTypedArray())
    }

    /** Today's steps, or that reading them isn't allowed yet. */
    @Composable
    override fun row(container: PhoneContainer, nav: MeNav): SettingsRow? {
        if (!LocalSettings.current.isOn(module)) return null
        val health = container.healthSteps
        val state by health.state.collectAsStateWithLifecycle()
        val days by health.days.collectAsStateWithLifecycle()
        if (!state.available && !state.outdated && days.isEmpty()) return null
        val today = days[LocalDate.now().toString()]
        return SettingsRow.Page(
            StepsPlugin.icon, stringResource(Res.string.steps_title), "settings_steps",
            supporting = when {
                state.available && !state.allowed -> stringResource(Res.string.steps_not_allowed)
                today != null -> stringResource(Res.string.steps_today, "%,d".format(today))
                else -> null
            },
        ) { nav.navigate(StepsSettings) }
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        screen<StepsSettings> { StepsSettingsScreen(pages.container, onBack = pages.back) }
    }

    /** Health Connect answers only while the app is on screen, so the steps are read each time it comes there. */
    override fun started(context: Context, container: PhoneContainer) {
        (context.applicationContext as Application).registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (container.settings.isOn(module)) container.scope.launch { container.healthSteps.read() }
            }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** Turned on, the steps are read at once; off, nothing reads them. */
    override suspend fun applied(context: Context) {
        val container = context.container
        if (container.settings.isOn(module)) container.healthSteps.read(now = true)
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

    // 添加设备 or 添加订阅, in its sheet, by the kind the page shows; the car adds nothing.
    @Composable override fun create(container: PhoneContainer) = when (thingsTabKind) {
        ThingKind.DEVICES -> TabCreate(NewDevice, Res.string.device_add)
        ThingKind.SUBSCRIPTIONS -> TabCreate(NewSubscription, Res.string.subscription_add)
        else -> null
    }

}

/** 出行's page in the tab bar's menu, after 纪念日. */
private object TransitPhone : Plugin, PhonePageSet, MenuTabItem {
    override val module = Module.TRANSIT
    override val route: Any = Rides
    override val type = Rides::class
    override val label = Res.string.module_transit
    override val icon = AppIcons.Train

    @Composable override fun shown(container: PhoneContainer) = container.settings.isOn(module)

    // 新出行, in the ride's editor, or 从截图识别.
    @Composable override fun create(container: PhoneContainer) =
        TabCreate(RideEdit(), Res.string.ride_new, AppIcons.Plus, more = listOf(TabCreate(RideImport, Res.string.ride_import, AppIcons.Image)))

    override fun Contributions.contribute() {
        add(PhonePoints.pages, this@TransitPhone)
        add(PhonePoints.menuTabs, this@TransitPhone)
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        screen<Rides> { RidesScreen(pages.container, onBack = pages.back, onDay = pages.openDay, onRide = { from, to -> pages.navigate(RideEdit(from, to)) }, onImport = { pages.navigate(RideImport) }) }
        screen<RideEdit> { RideEditScreen(pages.container, it.from, it.to, onBack = pages.back) }
        screen<RideImport> { RideImportScreen(pages.container, onBack = pages.back) }
    }
}

private object OccasionsPhone : Plugin, PhonePageSet, MenuTabItem {
    override val module = Module.OCCASIONS
    override val route: Any = Occasions()
    override val type = Occasions::class
    override val label = Res.string.occasions_title
    override val icon = OccasionsPlugin.icon

    @Composable override fun shown(container: PhoneContainer) = container.settings.isOn(module)

    // 添加纪念日, in its sheet.
    @Composable override fun create(container: PhoneContainer) = TabCreate(NewOccasion, Res.string.occasion_add)

    override fun Contributions.contribute() {
        add(PhonePoints.pages, this@OccasionsPhone)
        add(PhonePoints.menuTabs, this@OccasionsPhone)
    }

    override fun PageBuilder.pages(pages: PhonePages) {
        screen<Occasions> { route ->
            OccasionsScreen(pages.container, onBack = pages.back, open = route.open)
        }
        sheet<NewOccasion> { NewOccasionSheet(pages.container, onDismiss = pages.back) }
    }
}
