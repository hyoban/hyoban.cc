package cc.hyoban.moments.plugins

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import cc.hyoban.moments.PhoneContainer
import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.settings.SettingsRow
import androidx.compose.ui.graphics.vector.ImageVector
import cc.hyoban.moments.ui.PageBuilder
import cc.hyoban.moments.ui.ledger.LedgerNav
import cc.hyoban.moments.widget.HeatSource
import kotlin.reflect.KClass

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
    /** What it is kept by as the menu page last chosen (`Settings.lastMenuTab`): never changed once shipped, nor taken from a class's name, which the release renames. */
    val key: String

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
