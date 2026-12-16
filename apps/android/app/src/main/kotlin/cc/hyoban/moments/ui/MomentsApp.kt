package cc.hyoban.moments.ui

import cc.hyoban.moments.ui.things.NewSubscriptionSheet
import cc.hyoban.moments.ui.things.NewDeviceSheet
import cc.hyoban.moments.plugins.TabCreate
import cc.hyoban.moments.ui.design.DropdownMenu
import cc.hyoban.moments.ui.design.DropdownMenuItem
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.Text
import androidx.compose.ui.unit.DpOffset
import cc.hyoban.moments.res.*
import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.ui.design.edgeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import cc.hyoban.moments.ui.design.AppIcons
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.width
import cc.hyoban.moments.ui.design.AppSnackbar
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.background
import cc.hyoban.moments.ui.settings.MeRoutes
import cc.hyoban.moments.ui.things.ThingKind
import cc.hyoban.moments.ui.settings.MeScreen
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import cc.hyoban.moments.ui.feed.NewMomentButton
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventHandler
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.compose.rememberNavigationEventDispatcherOwner
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.layout.Layout
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.MotionScheme
import cc.hyoban.moments.ui.design.SnackbarDuration
import cc.hyoban.moments.ui.design.SnackbarHost
import cc.hyoban.moments.ui.design.SnackbarHostState
import cc.hyoban.moments.ui.design.SnackbarResult
import cc.hyoban.moments.ui.design.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.SaveableStateHolderNavEntryDecorator
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.scene.DialogSceneStrategy
import androidx.navigation3.scene.NavigationBackHandler
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import androidx.navigation3.ui.NavDisplay
import cc.hyoban.moments.data.trips.TripSuggestion
import cc.hyoban.moments.PhoneContainer
import cc.hyoban.moments.MENU_TAB_ME
import cc.hyoban.moments.MainActivity
import cc.hyoban.moments.plugins.AppLink
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.trips.tripOf
import cc.hyoban.moments.ui.components.AdaptiveStatusBarIcons
import cc.hyoban.moments.ui.components.LandscapeSystemBars
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.DialogPane
import cc.hyoban.moments.ui.components.LocalMediaMaxHeight
import cc.hyoban.moments.ui.components.LocalNavAnimatedScope
import cc.hyoban.moments.ui.components.LocalReducedMotion
import cc.hyoban.moments.ui.components.LocalCardOpening
import cc.hyoban.moments.ui.components.LocalSharedTransitionScope
import cc.hyoban.moments.ui.components.isLandscape
import cc.hyoban.moments.ui.components.isMediumWidth
import cc.hyoban.moments.ui.components.isExpandedWidth
import cc.hyoban.moments.ui.components.rememberReducedMotion
import cc.hyoban.moments.ui.compose.NewMomentScreen
import cc.hyoban.moments.ui.feed.DayScreen
import cc.hyoban.moments.ui.feed.FeedScreen
import cc.hyoban.moments.ui.feed.PlaceScreen
import cc.hyoban.moments.ui.feed.SearchScreen
import cc.hyoban.moments.ui.map.MapFocus
import cc.hyoban.moments.ui.map.MapScreen
import cc.hyoban.moments.ui.moment.MomentScreen
import cc.hyoban.moments.ui.publish.ChangesScreen
import cc.hyoban.moments.ui.settings.SyncScreen
import cc.hyoban.moments.ui.ledger.LedgerEntryArgs
import cc.hyoban.moments.ui.ledger.LedgerNav
import cc.hyoban.moments.ui.ledger.LocalLedgerNav
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.TransitionMotion
import cc.hyoban.moments.ui.trips.TripPlayerScreen
import cc.hyoban.moments.ui.trips.TripScreen
import cc.hyoban.moments.ui.components.LocalInPictureInPicture
import cc.hyoban.moments.ui.viewer.MediaViewer
import cc.hyoban.moments.ui.viewer.rememberInPictureInPicture
import kotlin.reflect.KClass
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlin.math.max
import androidx.compose.ui.platform.LocalContext
import cc.hyoban.moments.footprints.LocalBillPlaces
import cc.hyoban.moments.footprints.LocalFootprintPlace
import cc.hyoban.moments.footprints.billSpot
import cc.hyoban.moments.ledger.Txn
import cc.hyoban.moments.plugins.LedgerPlugin
import cc.hyoban.moments.plugins.MeNav
import cc.hyoban.moments.plugins.MenuTabItem
import cc.hyoban.moments.plugins.PhoneLedgerDevice
import cc.hyoban.moments.plugins.PhonePages
import cc.hyoban.moments.plugins.PhonePoints
import cc.hyoban.moments.plugins.Points
import cc.hyoban.moments.plugins.SettingsPage
import cc.hyoban.moments.ui.components.LocalTabRoot
import cc.hyoban.moments.ui.components.isPhoneLandscape
import cc.hyoban.moments.ui.components.railOnLeft
import cc.hyoban.moments.ui.feed.LocalCheckinNav
import cc.hyoban.moments.ui.feed.LocalThingNav
import cc.hyoban.moments.ui.ledger.LocalLedgerDevice
import cc.hyoban.moments.ui.map.MapOverlayActions
import cc.hyoban.moments.ui.onboarding.OnboardingScreen
import cc.hyoban.moments.ui.picker.AlbumScreen
import cc.hyoban.moments.ui.settings.AlignTimesScreen
import cc.hyoban.moments.ui.settings.GroupsScreen
import cc.hyoban.moments.ui.settings.HomesScreen
import cc.hyoban.moments.ui.settings.ImportScreen
import cc.hyoban.moments.ui.settings.ItemsScreen
import cc.hyoban.moments.ui.things.ThingsScreen
import cc.hyoban.moments.ui.trips.PlanChatScreen
import cc.hyoban.moments.ui.trips.TripEditScreen
import kotlinx.serialization.json.JsonObject

/** Keeps the open viewer across a rotation, as its Moment and index. */
private val ViewerSaver = listSaver<Viewer?, Any>(
    save = { it?.let { viewer -> listOf(viewer.uid, viewer.index) }.orEmpty() },
    restore = { if (it.isEmpty()) null else Viewer(it[0] as String, it[1] as Int) },
)

/** How wide the tabs stand down the side of a wide window or a phone on its side: the capsule and 12 either side. */
private val RAIL_WIDTH = 80.dp

/** The tabs; everything else opens over them. Moments, map and album have a slot of their own, 我 a row of the bar's menu. */
private enum class Tab(
    val route: Any,
    val type: KClass<*>,
    val label: StringResource,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    /** What 记录, floating over its page, adds there, as a menu tab's plugin names it. */
    val create: TabCreate? = null,
) {
    MOMENTS(Feed, Feed::class, Res.string.tab_moments, AppIcons.Timeline, AppIcons.TimelineFill),
    MAP(Atlas, Atlas::class, Res.string.tab_map, AppIcons.Map, AppIcons.MapFill, TabCreate(TripEdit(), Res.string.trip_new_title)),
    ALBUM(Album, Album::class, Res.string.tab_album, AppIcons.Photos, AppIcons.PhotosFill),
    ME(Preferences, Preferences::class, Res.string.tab_me, AppIcons.Me, AppIcons.MeFill),
}

/** The tabs with a slot of their own on the bar. */
private val slotTabs = listOf(Tab.MOMENTS, Tab.MAP, Tab.ALBUM)

/** The modules' pages the bar's menu opens as tabs, whatever is on. */
private val menuTabs: List<MenuTabItem>
    get() = Plugins.registry.all(PhonePoints.menuTabs)

/**
 * The tab [page] is the page of, by its route: a tab's own page, or a module's page from the
 * menu when it is the page at the foot of its stack, [root], rather than one pushed over a page.
 */
private fun tabRouteOf(page: Page, root: Boolean): Any? {
    Tab.entries.firstOrNull { it.type.isInstance(page.route) }?.let { return it.route }
    if (!root) return null
    return menuTabs.firstOrNull { it.type.isInstance(page.route) }?.route
}


@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MomentsApp(container: PhoneContainer, pages: List<Any> = listOf(Feed)) {
    val activity = LocalActivity.current as? MainActivity
    // 初次打开 (34), over everything until it is through: once, on a phone with nothing set up,
    // or again from moments://onboarding.
    var onboarding by rememberSaveable { mutableStateOf(!container.settings.onboarded || activity?.intent?.data?.host == ONBOARDING_HOST) }
    // Writing or changing a Moment: a page on a compact window, a dialog from the medium breakpoint on;
    // a page again on a phone on its side, too short for a dialog to hold the keyboard and the words (H07).
    val wide by rememberUpdatedState(isMediumWidth() && !isPhoneLandscape())
    val opened: (Any) -> Any = { route ->
        when {
            !wide -> route
            route is NewMoment -> EditorDialog(alone = route.alone, stay = route.stay, plan = route.plan)
            route is EditMoment -> EditorDialog(route.uid)
            else -> route
        }
    }
    // The tabs' back stacks, a link's page put over its tab before the first frame: the app opens
    // on it rather than sliding it in, and back and the tabs lead on from there as they would
    // had it been opened in the app.
    val nav = rememberSaveable(saver = AppNav.Saver) { AppNav.of(listOf(pages.first()) + pages.drop(1).map(opened)) }
    // The page shown, under a dialog or sheet over it, as the editor is on a wide window: the tabs
    // stay with that page rather than going as the dialog opens.
    val stack = nav.stack
    val entry = stack.lastOrNull { it.route !is OverPage }
    // The tab whose page is shown, by its route: one of Tab's, or a menu page's.
    val current: Any? = entry?.let { tabRouteOf(it, it === stack.first()) }
    val openEditor: (String?, String?) -> Unit = { uid, alone ->
        nav.navigate(opened(if (uid != null) EditMoment(uid) else NewMoment(alone)))
    }
    // Back from a page with none under it, the one a widget opened over the app, closes it as
    // the system's back does, rather than leaving nothing on screen.
    val back: () -> Unit = {
        if (!nav.pop()) activity?.finish()
    }
    // A Moment deleted from its edit page leaves its own page too, when it is there.
    val leaveMoment: () -> Unit = {
        when (nav.stack.indexOfLast { it.route is Moment }) {
            -1 -> back()
            0 -> activity?.finish()
            else -> nav.popTo(Moment::class, inclusive = true)
        }
    }
    val openMoment: (String) -> Unit = { nav.goTo(Moment(it)) }
    // The viewer opens over the page it was opened from rather than as a page of its own,
    // so the page stays under it: a drag down to close shows it through the thinning black.
    var viewer by rememberSaveable(stateSaver = ViewerSaver) { mutableStateOf<Viewer?>(null) }
    val openMedia: (String, Int) -> Unit = { uid, index -> viewer = Viewer(uid, index) }
    val closeViewer = { viewer = null }
    val openTrip: (String) -> Unit = { nav.goTo(Trip(it)) }
    // Editing from a card's menu, where its page would offer it: the phone's own Moments, the
    // site's with the API's token, and none while publishing;
    // and where it leads, its places, its trip and its day, from any card's menu.
    val momentActions = remember(container, nav) {
        MomentActions(
            canEdit = { uid -> container.publishing.value == null && (container.repository.isLocal(uid) || container.canPublish) },
            onEdit = { openEditor(it, null) },
            places = { container.repository.places.value },
            tripOf = { tripOf(it, container.repository.trips.value) },
            onPlace = { nav.goTo(PlaceMoments(it)) },
            onTrip = { nav.goTo(Trip(it)) },
            onDay = { nav.goTo(Day(it)) },
            isHere = { route -> nav.top.isOf(route) },
        )
    }
    val openPlace: (String) -> Unit = { nav.goTo(PlaceMoments(it)) }
    val openDay: (String) -> Unit = { nav.goTo(Day(it)) }

    // Where the ledger's pages lead, to each other and to the Moments' own.
    // A device's or a subscription's record on the timeline opens its sheet on its page.
    val thingNav: (String) -> Unit = remember(nav) {
        { uid ->
            val parts = container.repository.entries.value[uid]?.get("parts") as? JsonObject
            when {
                parts?.containsKey("device") == true -> nav.navigate(Things(ThingKind.DEVICES.key, open = uid))
                parts?.containsKey("subscription") == true -> nav.navigate(Things(ThingKind.SUBSCRIPTIONS.key, open = uid))
            }
        }
    }
    // A check-in's record, on the timeline, a day or a place, opens it in the editor, as a Moment with nothing but its place.
    val checkinNav: (String) -> Unit = { uid -> openEditor(uid, null) }
    val ledgerNav = remember(nav) {
        LedgerNav(
            bill = { nav.goTo(LedgerBill(it)) },
            entry = { args ->
                // A bill of its own is written where a Moment can be written with it.
                if (args == LedgerEntryArgs()) openEditor(null, LedgerPlugin.BILL_PART) else nav.navigate(args.route())
            },
            account = { nav.goTo(LedgerAccount(it)) },
            editAccount = { nav.navigate(LedgerAccountEdit(it)) },
            list = { f -> nav.navigate(LedgerList(f.title, f.book, f.account, f.category, f.categoryName, f.trip, f.place, f.day, f.period, f.search, f.spread, f.openSpread)) },
            moment = { nav.goTo(Moment(it)) },
            place = { nav.goTo(PlaceMoments(it)) },
            trip = { nav.goTo(Trip(it)) },
            day = { nav.goTo(Day(it)) },
            settings = { nav.navigate(LedgerSettings()) },
            back = back,
        )
    }

    // A place or a trip shown on the map tab from its page, until the map has flown to it.
    var mapFocus by remember { mutableStateOf<MapFocus?>(null) }
    // Once visited, the atlas stays composed behind navigation. Its Surface then survives tab
    // changes instead of paying SurfaceView and EGL setup again on every return.
    var atlasMounted by rememberSaveable { mutableStateOf(pages.any { it == Atlas }) }
    val selectRoute: (Any) -> Unit = { route ->
        if (route == Atlas) atlasMounted = true
        // The tab takes the place of the one before rather than going on top of it; each
        // keeps its pages.
        nav.select(route)
    }
    val selectTab: (Int) -> Unit = { index -> selectRoute(Tab.entries[index].route) }
    // A tapped tab's page slides in from its side as Telegram's do (TabSlide).
    val slideScope = rememberCoroutineScope()
    val tabSlide = remember { TabSlide(slideScope, go = selectRoute) }
    val tabIndex: (Any) -> Int = { route -> slotTabs.indexOfFirst { it.route == route }.takeIf { it >= 0 } ?: slotTabs.size }
    val slideTo: (Any) -> Unit = { route ->
        val from = current
        if (from == null || tabIndex(from) == tabIndex(route)) selectRoute(route)
        else tabSlide.tap(from, route, tabIndex(route) > tabIndex(from))
    }
    val showOnMap: (MapFocus) -> Unit = { focus ->
        mapFocus = focus
        // From a page pushed on the map tab itself, back down to the map: switching to the tab
        // would only bring its pages back as they were, this one on top.
        if (nav.stack.first().route == Atlas) {
            nav.popTo(Atlas::class, inclusive = false)
        } else {
            selectTab(Tab.MAP.ordinal)
        }
    }
    // The navigation bar's height and the rail's width, as they lay themselves out, and the
    // tab's floating action button's height above the bar, for the pages to keep clear of.
    val density = LocalDensity.current
    var barHeight by remember { mutableStateOf(0.dp) }
    var railWidth by remember { mutableStateOf(0.dp) }
    // From Material 3's medium breakpoint, a phone on its side, a tablet or an unfolded
    // foldable, the tabs stand down a side instead, as a navigation rail; a narrower window,
    // turned or not, keeps the navigation bar.
    val landscape = isLandscape()
    // The tabs stand down a rail from the expanded breakpoint on, as the design has it (L01), and
    // on a phone on its side, too short for the floating bar; otherwise they float at the foot.
    val railed = isExpandedWidth() || isLandscape()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // What a tab's page keeps clear of: the system's navigation beside a rail, else the
    // navigation bar, the system's navigation under it included. A page keeps its own while it
    // comes and goes, so a tab's list doesn't shift under a card growing out of it.
    val tabClearance = if (railed) navBottom else barHeight
    val clearance = if (current == null) 0.dp else tabClearance
    // Down the side away from the camera's cutout, so either way the phone is turned the tabs
    // and the camera stand apart; the leading side on a screen without one.
    val railLeft = railOnLeft()
    val rail = when {
        current == null || !railed -> RailSpace(0.dp, 0.dp)
        railLeft -> RailSpace(left = railWidth, right = 0.dp)
        else -> RailSpace(left = 0.dp, right = railWidth)
    }
    // A tab tapped twice, told to its page: back to its top, or the map to every place.
    val tabReselects = remember { MutableSharedFlow<Any>(extraBufferCapacity = 1) }
    // The tabs' pages, kept composed behind navigation once opened, as the map is.
    val keptTabs = remember { KeptTabs() }
    // The kept page shown as the tab, whose tabs and snackbar lift are the app's while it is.
    val activeKept = current?.let { keptTabs.byRoute[it] }
    // 记录, the one button beside the tabs, on every tab alike, as iOS 27 keeps its prominent tab
    // beside its tab bar: the bar keeps its length and place whichever tab is shown. Beside the
    // floating bar, or under it down the rail. It adds what the tab adds (新建旅程 on the map, a
    // menu tab's as its plugin names it: 记一笔, 新出行…), else a Moment, as on the timeline.
    val tabCreate = Tab.entries.firstOrNull { it.route == current }?.create ?: menuTabs.firstOrNull { it.route == current }?.create(container)
    val currentCreate by rememberUpdatedState(tabCreate)
    val currentOpened by rememberUpdatedState(opened)
    val currentOpenEditor by rememberUpdatedState(openEditor)
    val railedNow by rememberUpdatedState(railed)
    val tabAccessory: @Composable () -> Unit = remember {
        {
            val create = currentCreate
            if (create == null) {
                NewMomentButton(onClick = { currentOpenEditor(null, null) }, inRail = railedNow)
            } else if (create.more.isEmpty()) {
                NewMomentButton(onClick = { nav.navigate(currentOpened(create.route)) }, inRail = railedNow, name = create.name)
            } else {
                // Several ways to add (新出行 or 从截图识别): a menu of them, the tab's own first.
                var choosing by remember { mutableStateOf(false) }
                Box {
                    NewMomentButton(onClick = { choosing = true }, inRail = railedNow, name = create.name)
                    DropdownMenu(choosing, onDismissRequest = { choosing = false }, offset = DpOffset(0.dp, Space.s)) {
                        (listOf(create) + create.more).forEach { way ->
                            DropdownMenuItem(
                                text = { Text(stringResource(way.name)) },
                                onClick = {
                                    choosing = false
                                    nav.navigate(currentOpened(way.route))
                                },
                                leadingIcon = way.icon?.let { icon -> { Icon(icon, contentDescription = null) } },
                            )
                        }
                    }
                }
            }
        }
    }
    // Brief messages from any page, one at a time, at the foot of the screen above the tabs.
    val messages = remember { SnackbarHostState() }
    // How much a page's own controls at its foot, a floating toolbar, lift the snackbar above them.
    val snackbarLift = remember { mutableStateOf(0.dp) }
    // The theme's springs for what moves on a page; the pages themselves change on the standard ones.
    val motion = AppTheme.motionScheme
    val transitions = TransitionMotion
    // Back for the pages, the system's gesture or a swipe across the page, as Telegram has it
    // (BackPreview): navigation hears of back only from it, on a dispatcher of its own, and the
    // pages' own backs before it, at the app's.
    val backScope = rememberCoroutineScope()
    val windowWidth by rememberUpdatedState(LocalWindowInfo.current.containerSize.width.toFloat())
    val navEvents = remember {
        object : NavigationEventDispatcherOwner {
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
    }
    val backInput = remember { DirectNavigationEventInput() }
    DisposableEffect(navEvents) {
        navEvents.navigationEventDispatcher.addInput(backInput)
        onDispose {
            navEvents.navigationEventDispatcher.removeInput(backInput)
            navEvents.navigationEventDispatcher.dispose()
        }
    }
    val appEvents = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    // A swipe across a pushed page, at the app's dispatcher, where a page's own back takes it first.
    val swipeInput = remember { DirectNavigationEventInput() }
    DisposableEffect(appEvents) {
        appEvents?.addInput(swipeInput)
        onDispose { appEvents?.removeInput(swipeInput) }
    }
    val backGesture = remember(density) {
        BackGesture(
            backScope,
            backInput,
            swipeInput,
            pages = {
                // The page going and the one coming back, unless navigation plays it: a Moment into its card.
                val leaving = nav.top
                val arriving = nav.previous
                if (arriving == null || opens(leaving, arriving)) null else leaving.id to arriving.id
            },
            width = { windowWidth },
            density = density.density,
        )
    }
    // The system's gesture, while a page is pushed: registered first, so the pages' others above
    // it (a page's draft, the viewer, the tab menu, a kept tab's own) still come first.
    DisposableEffect(appEvents, backGesture) {
        appEvents?.addHandler(backGesture.handler)
        onDispose { backGesture.handler.remove() }
    }
    val pushed = stack.size > 1
    SideEffect { backGesture.handler.isBackEnabled = pushed }
    // Back on a tab other than the first goes to the first, as Telegram's tabs do, the first's page
    // coming in under the system's gesture (TabSlide); on the first it leaves the app. Registered
    // where the pages' own come after it, so theirs still come first.
    val currentTab by rememberUpdatedState(current)
    val tabBack = remember(tabSlide, density) {
        object : NavigationEventHandler<TabSlide.Info>(TabSlide.Info, false) {
            /** Whether this gesture moves the pages: the first tab's page is there to come in. */
            var moving = false

            override fun onBackStarted(event: NavigationEvent) {
                val from = currentTab ?: return
                moving = keptTabs.byRoute[Feed]?.content != null
                if (moving) tabSlide.backStart(from, Feed)
            }

            override fun onBackProgressed(event: NavigationEvent) {
                if (!moving) return
                // As far as a pushed page slides under the gesture (BackGesture): past 1.5%, up to 56dp, decelerating.
                val p = (max(0f, event.progress - BackGesture.LAZY_START) / (1f - BackGesture.LAZY_START)).coerceIn(0f, 1f)
                val slide = BackGesture.SHIFT * density.density * BackGesture.STANDARD_DECELERATE.transform(p)
                tabSlide.backMove(slide / windowWidth.coerceAtLeast(1f))
            }

            override fun onBackCompleted() {
                if (moving) tabSlide.backEnd(back = true) else currentTab?.let { tabSlide.tap(it, Feed, isForward = false) }
                moving = false
            }

            override fun onBackCancelled() {
                if (moving) tabSlide.backEnd(back = false)
                moving = false
            }
        }
    }
    DisposableEffect(appEvents, tabBack) {
        appEvents?.addHandler(tabBack)
        onDispose { tabBack.remove() }
    }
    SideEffect { tabBack.isBackEnabled = !pushed && current != null && current != Feed }
    // The system's back gesture's edges, which the swipe across the page leaves to it.
    val gestureEdges = WindowInsets.systemGestures
    val layoutDirection = LocalLayoutDirection.current
    // Swiped back from anywhere on a pushed page, the page follows the finger. On the pages
    // themselves: over the whole of navigation it would take every touch from the tabs' kept pages under it.
    // Read as the swipe starts, so the remembered modifier keeps up with them.
    val edgesNow by rememberUpdatedState(gestureEdges)
    val densityNow by rememberUpdatedState(density)
    val directionNow by rememberUpdatedState(layoutDirection)
    val pushedNow by rememberUpdatedState(pushed)
    val backSwipe = remember(backGesture, nav) {
        Modifier.swipeBack(
            backGesture,
            edges = {
                // Some systems don't say how wide theirs are: never narrower than 24dp.
                val least = with(densityNow) { 24.dp.toPx() }
                maxOf(least, edgesNow.getLeft(densityNow, directionNow).toFloat()) to
                    maxOf(least, edgesNow.getRight(densityNow, directionNow).toFloat())
            },
            // A page pushed over another, never a tab's own page: its back leaves the app.
            canGoBack = { pushedNow },
        )
    }
    LaunchedEffect(container, messages) {
        // Each new one takes the place of the one shown. One with an action stays, with a way to
        // close it, until it is acted on or closed, as Material 3 has an actionable snackbar
        // wait for its reader; one without goes by itself.
        container.messages.collect { message ->
            messages.currentSnackbarData?.dismiss()
            launch {
                val result = messages.showSnackbar(
                    message.text,
                    actionLabel = message.action,
                    withDismissAction = message.action != null,
                    duration = if (message.action != null) SnackbarDuration.Indefinite else SnackbarDuration.Short,
                )
                if (result == SnackbarResult.ActionPerformed) message.onAction() else message.onDismiss()
            }
        }
    }
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val tabsHidden = remember { mutableStateOf(false) }
    val tabsHiddenNow = if (activeKept != null) activeKept.tabsHidden.value else tabsHidden.value

    // The Moment whose card grows into its page, or its page shrinks back, while that page and
    // the one its card is on are both in sight; none between any other two pages. The page going
    // to is counted from the moment it is navigated to, before it is drawn, as the card is matched
    // as the transition starts.
    val cardOpening = remember { derivedStateOf { openingCard(nav.visible + nav.top) } }

    AdaptiveStatusBarIcons()
    LandscapeSystemBars()
    val inPictureInPicture = rememberInPictureInPicture()

    // A link opened while the app is already open, `adb shell am start -d moments://…` among
    // them, goes to its page over the one shown, so back leads to that one; the viewer, if
    // open, closes first. The app's links are all read by [routeOf], none by the navigation.
    LaunchedEffect(activity, nav) {
        activity?.newIntents?.receiveAsFlow()?.collect { intent ->
            if (intent.action == MainActivity.ACTION_NEW_MOMENT) {
                // A place shared in goes to the Moment being written, or a new one.
                viewer = null
                val writing = nav.top.route.let { shown -> shown is NewMoment || (shown is EditorDialog && shown.uid == null) }
                if (!writing) openEditor(null, null)
            } else if (intent.action == MainActivity.ACTION_LEDGER_IMPORT) {
                // An iCost export shared in, imported from the ledger's settings, which take it from the container.
                viewer = null
                if (nav.top.route !is LedgerSettings) nav.navigate(LedgerSettings())
            } else if (intent.data?.host == ONBOARDING_HOST) {
                onboarding = true
            } else {
                val route = intent.data?.let(::routeOf)?.let { Plugins.allowedRoute(it, container.settings::isOn) } ?: return@collect
                viewer = null
                val tab = Tab.entries.indexOfFirst { it.route == route }
                if (tab >= 0) selectTab(tab) else nav.goTo(opened(route))
            }
        }
    }

    // A Surface rather than a bare background, so text without a colour of its own takes the page's on-colour in both modes.
    // Its test tags are resource ids too, so `uiautomator dump` names the buttons, tabs and cards it finds.
    Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }, color = AppColors.page) {
        // A traversal group, so the tabs below can come first to a screen reader.
        // What the tabs soften as the page passes under them.
        val pageHaze = rememberHazeState()
        Box(Modifier.fillMaxSize().semantics { isTraversalGroup = true }) {
            CompositionLocalProvider(
                LocalBottomClearance provides clearance,
                LocalTabClearance provides tabClearance,
                LocalRailSpace provides rail,
                LocalTabsHidden provides tabsHidden,
                LocalMessages provides messages,
                LocalSnackbarLift provides snackbarLift,
                LocalReducedMotion provides rememberReducedMotion(),
                LocalMediaMaxHeight provides if (landscape) windowHeight * 0.6f else Dp.Infinity,
            ) {
                // The activity, which the way to a place and the sharing start from.
                val deviceContext = LocalContext.current
                val device = remember(deviceContext) { PhoneDevice(deviceContext) }
                DisposableEffect(device) { onDispose(device::close) }
                SharedTransitionLayout(Modifier.fillMaxSize().hazeSource(pageHaze).background(AppColors.page)) {
                    CompositionLocalProvider(
                        LocalSharedTransitionScope provides this,
                        LocalCardOpening provides cardOpening,
                        LocalSettings provides container.settings,
                        LocalBillPlaces provides container.billPlaces,
                        LocalFootprintPlace provides footprintPlaceName,
                        LocalDevice provides device,
                        LocalTabReselects provides tabReselects,
                        LocalInPictureInPicture provides inPictureInPicture,
                        LocalMomentActions provides momentActions,
                        LocalAppNav provides nav,
                        LocalKeptTabs provides keptTabs,
                        LocalBackGesture provides backGesture,
                        LocalBackSwipe provides backSwipe,
                        LocalLedgerNav provides ledgerNav,
                        LocalLedgerDevice provides PhoneLedgerDevice,
                        LocalThingNav provides thingNav,
                        LocalCheckinNav provides checkinNav,
                    ) {
                        var atlasAnimatedScope by remember { mutableStateOf<AnimatedVisibilityScope?>(null) }
                        val atlasShown = current == Atlas
                        // Made once: a new one each time the app is composed again would differ from
                        // the last, and the map, covered on another tab, would be composed again with it.
                        val atlasHidden = remember { Modifier.fillMaxSize().clearAndSetSemantics {} }
                        // Read by the map only where it needs it: a tab change composes none of it again.
                        val atlasActive by rememberUpdatedState(atlasShown)
                        val mapOverlay = remember(nav, checkinNav) {
                            MapOverlayActions(
                                navigate = { nav.navigate(it) },
                                writeAt = { nav.navigate(opened(NewMoment(stay = it.encoded))) },
                                openStop = checkinNav,
                            )
                        }
                        val mapPlay: (String) -> Unit = remember(nav) { { nav.navigate(TripPlay(it)) } }
                        val mapSearch: () -> Unit = remember(nav) { { nav.navigate(Search) } }
                        val mapFocused: () -> Unit = remember { { mapFocus = null } }
                        val mapWrite: () -> Unit = remember(nav) { { nav.navigate(opened(NewMoment())) } }
                        val mapSuggestedTrip: (TripSuggestion) -> Unit = remember(nav) {
                            { nav.navigate(TripEdit(start = it.startAt, end = it.endAt, title = it.name, from = it.from, to = it.to)) }
                        }
                        val mapActiveLambda: () -> Boolean = remember { { atlasActive } }
                        if (atlasMounted) {
                            // What the tabs cover of it, as a tab's page in navigation below keeps, with a
                            // page over it too: the map is the map tab's page. With what it is given the
                            // same as pages come and go, the map, covered, is left as it is rather than
                            // composed again under locals that changed.
                            val atlasLifecycle = rememberTabLifecycleOwner(visible = atlasShown)
                            CompositionLocalProvider(
                                LocalLifecycleOwner provides atlasLifecycle,
                                LocalNavAnimatedScope provides atlasAnimatedScope,
                                LocalBottomClearance provides tabClearance,
                            ) {
                                // Hidden from assistive technology from outside, as the map is given the same either way.
                                Box(
                                    (if (atlasShown) Modifier.fillMaxSize() else atlasHidden)
                                        .graphicsLayer { translationX = tabSlide.offset(Atlas, size.width) },
                                ) {
                                    MapScreen(
                                        container,
                                        onMoment = openMoment,
                                        onPlace = openPlace,
                                        onTrip = openTrip,
                                        onPlay = mapPlay,
                                        onSearch = mapSearch,
                                        focus = mapFocus,
                                        onFocused = mapFocused,
                                        overlay = mapOverlay,
                                        onWrite = mapWrite,
                                        onSuggestedTrip = mapSuggestedTrip,
                                        active = mapActiveLambda,
                                    )
                                }
                            }
                        }
                        // Another tab, and every page pushed on it, covers the retained Surface, so
                        // the map never shows through while such a page slides in or out. Pages
                        // pushed on the atlas do not: they need it underneath their shared-card transition.
                        val owner = stack.asReversed().firstNotNullOfOrNull { e -> tabRouteOf(e, e === stack.first()) }
                        if (atlasMounted && owner != null) {
                            AtlasCover(owner = owner, tabSlide = tabSlide)
                        }
                        // The other tabs' pages, kept composed once opened: a tab change shows one
                        // rather than building it again. Navigation holds only their places.
                        KeptTabsLayer(keptTabs, shown = owner.takeIf { it != Atlas }, active = current, clearance = tabClearance, tabSlide)
                        // The pages, made once, each by its route.
                        val graph = remember(nav) {
                            PageBuilder().apply {
                                screen<Feed> {
                                    FeedScreen(
                                        container,
                                        onMoment = openMoment,
                                        onDay = openDay,
                                        onChanges = { nav.navigate(Changes) },
                                        onSearch = { nav.navigate(Search) },
                                        onMedia = openMedia,
                                        onPlace = openPlace,
                                        onTrip = openTrip,
                                        onEdit = { openEditor(it, null) },
                                    )
                                }
                                screen<Atlas> {
                                    val scope = LocalNavAnimatedScope.current
                                    DisposableEffect(scope) {
                                        atlasAnimatedScope = scope
                                        onDispose {
                                            if (atlasAnimatedScope === scope) atlasAnimatedScope = null
                                        }
                                    }
                                    Box(Modifier.fillMaxSize())
                                }
                                screen<Moment> { route ->
                                    MomentScreen(
                                        container,
                                        route.uid,
                                        onMedia = openMedia,
                                        onPlace = openPlace,
                                        onTrip = openTrip,
                                        onBack = back,
                                        onEdit = { openEditor(it, null) },
                                        onDay = openDay,
                                        onChanges = { nav.navigate(Changes) },
                                    )
                                }
                                screen<Trip> { route ->
                                    TripScreen(
                                        container,
                                        route.id,
                                        onMoment = openMoment,
                                        onPlay = { nav.navigate(TripPlay(it)) },
                                        onBack = back,
                                        onDay = openDay,
                                        onMap = { showOnMap(MapFocus.Trip(it)) },
                                        onEdit = { nav.navigate(TripEdit(it)) },
                                        onWritePlan = { nav.navigate(opened(NewMoment(plan = it))) },
                                        onPlanChat = { nav.navigate(TripPlanChat(it)) },
                                    )
                                }
                                screen<TripPlanChat> { route ->
                                    PlanChatScreen(container, route.id, onBack = back, onMoment = openMoment)
                                }
                                screen<TripEdit> { route ->
                                    val edit = route
                                    TripEditScreen(
                                        container,
                                        edit.id,
                                        startDay = edit.start,
                                        endDay = edit.end,
                                        name = edit.title,
                                        fromRecord = edit.from,
                                        toRecord = edit.to,
                                        onBack = back,
                                        // A trip made opens in place of the page that made it.
                                        onMade = { id -> nav.pop(); openTrip(id) },
                                        // Its own page goes with it, when it was opened from there.
                                        onDeleted = { if (!nav.popTo(Trip::class, inclusive = true)) nav.pop() },
                                    )
                                }
                                screen<TripPlay> { route ->
                                    TripPlayerScreen(container, route.id, onMoment = openMoment, onBack = back)
                                }
                                screen<Day> { route ->
                                    val day = route
                                    DayScreen(container, day.date, onMoment = openMoment, onBack = back, onTrip = openTrip)
                                }
                                screen<PlaceMoments> { route ->
                                    PlaceScreen(
                                        container,
                                        route.id,
                                        onMoment = openMoment,
                                        onBack = back,
                                        onDay = openDay,
                                        onMap = { showOnMap(MapFocus.Place(it)) },
                                    )
                                }
                                screen<Album> {
                                    AlbumScreen(
                                        container,
                                        onWrite = { nav.navigate(opened(NewMoment())) },
                                        onMoment = openMoment,
                                        onEdit = { openEditor(it, null) },
                                    )
                                }
                                screen<Preferences> {
                                    MeScreen(
                                        container,
                                        MeRoutes(
                                            changes = { nav.navigate(Changes) },
                                            modules = MeNav(
                                                navigate = { nav.navigate(it) },
                                                goTo = { nav.goTo(it) },
                                            ),
                                            items = { nav.navigate(Items) },
                                            homes = { nav.navigate(Homes) },
                                            alignTimes = { nav.navigate(AlignTimes) },
                                            sync = { nav.navigate(SyncSettings) },
                                            services = { nav.navigate(ServiceSettings) },
                                            imports = { nav.navigate(Imports) },
                                        ),
                                    )
                                }
                                screen<SyncSettings> {
                                    SyncScreen(container, onBack = back)
                                }
                                screen<ServiceSettings> {
                                    GroupsScreen(container, SettingsPage.SERVICES, onBack = back, navigate = { nav.navigate(it) })
                                }
                                screen<Imports> {
                                    ImportScreen(container, onBack = back)
                                }
                                screen<Items> {
                                    ItemsScreen(container, onBack = back)
                                }
                                screen<Homes> {
                                    HomesScreen(container, onBack = back)
                                }
                                screen<AlignTimes> {
                                    AlignTimesScreen(container, onBack = back)
                                }
                                screen<Things> { route ->
                                    ThingsScreen(container, onBack = back, onDay = openDay, kind = ThingKind.of(route.kind), open = route.open)
                                }
                                sheet<NewDevice> { NewDeviceSheet(container, onDismiss = back) }
                                sheet<NewSubscription> { NewSubscriptionSheet(container, onDismiss = back) }
                                screen<NewMoment> { route ->
                                    NewMomentScreen(container, onBack = back, onSaved = back, alone = route.alone, stay = StayAt.of(route.stay), plan = route.plan)
                                }
                                screen<EditMoment> { route ->
                                    NewMomentScreen(
                                        container,
                                        onBack = back,
                                        onSaved = back,
                                        edit = route.uid,
                                        // Deleted, the Moment's page under the edit page goes too, when it is there.
                                        onDeleted = leaveMoment,
                                    )
                                }
                                dialog<EditorDialog>(
                                    // Its window edge to edge, as the pages are; a tap on the scrim doesn't throw away
                                    // what is written, which only its X or back, with their question, do.
                                    DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
                                ) { route ->
                                    val edit = route.uid
                                    CompositionLocalProvider(LocalRailSpace provides RailSpace(0.dp, 0.dp, clearOfInsets = isMediumWidth())) {
                                        DialogPane {
                                            NewMomentScreen(
                                                container,
                                                onBack = back,
                                                onSaved = back,
                                                edit = edit,
                                                onDeleted = leaveMoment,
                                                alone = route.alone,
                                                stay = StayAt.of(route.stay),
                                                plan = route.plan,
                                            )
                                        }
                                    }
                                }
                                screen<Search> {
                                    SearchScreen(container, onMoment = openMoment, onBack = back)
                                }
                                screen<Changes> {
                                    ChangesScreen(container, onMoment = openMoment, onBack = back)
                                }
                                // The modules' own pages, each registered by its plugin.
                                val modulePages = PhonePages(container, back, ledgerNav, openDay, nav::navigate)
                                Plugins.registry.all(PhonePoints.pages).forEach { set -> with(set) { pages(modulePages) } }
                            }
                        }
                        // Each tab's pages, as navigation keeps them while another tab is shown: the
                        // state of what is written and scrolled on them, and their view models, go
                        // only once a page leaves its stack.
                        val saveableHolder = rememberSaveableStateHolder()
                        val saveablePages = remember(saveableHolder) { SaveableStateHolderNavEntryDecorator<Page>(saveableHolder) }
                        val viewModels = rememberViewModelStoreNavEntryDecorator<Page>()
                        val decorators = remember(saveablePages, viewModels) { listOf(saveablePages, viewModels) }
                        val provider: (Page) -> NavEntry<Page> = remember(graph) { { page -> graph.entryOf(page) } }
                        var shownEntries: List<NavEntry<Page>> = emptyList()
                        nav.stacks.toList().forEach { (tab, pages) ->
                            key(tab) {
                                val entries = rememberDecoratedNavEntries(pages.toList(), decorators, provider)
                                if (tab == nav.tab) shownEntries = entries
                            }
                        }
                        val sceneState = rememberSceneState(shownEntries, remember { listOf(SheetSceneStrategy(), DialogSceneStrategy(), SinglePaneSceneStrategy()) }, onBack = back)
                        val navState = rememberNavigationEventState(sceneState)
                        // Navigation's back only from BackGesture, on a dispatcher of its own.
                        CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides navEvents) {
                            NavigationBackHandler(sceneState, navState, onBackCompleted = { nav.pop() })
                        }
                        val root = { nav.stack.first() }
                        NavDisplay(
                            sceneState,
                            navState,
                            // From tab to tab the pages change at once; anything else as [enter] and [exit] say.
                            transitionSpec = {
                                backGesture.clear()
                                enter(forward = true, transitions, root()) togetherWith exit(forward = true, transitions, root())
                            },
                            popTransitionSpec = {
                                backGesture.clear()
                                enter(forward = false, transitions, root()) togetherWith exit(forward = false, transitions, root())
                            },
                            // A back gesture previews going back under the finger: a Moment shrinks
                            // into its card; a pushed page moves as Telegram's (BackPreview), the
                            // pages' own transitions only holding meanwhile.
                            predictivePopTransitionSpec = { _ -> backTransform(transitions, root()) },
                        )
                        // Kept while it fades out.
                        var shown by remember { mutableStateOf(viewer) }
                        if (viewer != null) shown = viewer
                        AnimatedVisibility(viewer != null, enter = fadeIn(motion.defaultEffectsSpec()), exit = fadeOut(motion.defaultEffectsSpec())) {
                            val route = shown ?: return@AnimatedVisibility
                            // Registered after the pages' own, so back closes the viewer before it leaves a page.
                            BackHandler(enabled = viewer != null, onBack = closeViewer)
                            run {
                                MediaViewer(
                                    container,
                                    route.uid,
                                    route.index,
                                    onDay = { closeViewer(); nav.goTo(Day(it)) },
                                    onBack = closeViewer,
                                )
                            }
                        }
                        if (onboarding) OnboardingScreen(container) {
                            container.settings.onboarded = true
                            onboarding = false
                        }
                    }
                }
            }
            // The tabs: a glass bar floating along the bottom, the tab's button beside it; on a phone
            // on its side, the same bar on its end down the side, the button under it. Read before
            // the page, so assistive technology reaches navigation and the button first.
            val pending by container.repository.pending.collectAsStateWithLifecycle()
            // The glass tab bar: moments, map and album, and a last slot for the menu's pages, the
            // modules' that are on and 我 last, showing the one last chosen. 我 carries a dot in the
            // accent while changes wait to be published, and the last slot while another page is shown.
            val glassBar = rememberGlassTabBarState()
            val waiting = if (pending.size == 0) null else pluralStringResource(Res.plurals.count_changes, pending.size, pending.size)
            val menuPages = buildList {
                menuTabs.forEach { item ->
                    if (item.shown(container)) add(item.route to BarSlot(item.key, stringResource(item.label), item.icon, item.icon))
                }
                add(Tab.ME.route to BarSlot(MENU_TAB_ME, stringResource(Tab.ME.label), Tab.ME.icon, Tab.ME.selectedIcon, waiting))
            }
            // A module turned off takes its kept page with it.
            val keptRoutes = remember(menuPages.map { it.first }) { setOf<Any>(Feed, Album, Preferences) + menuPages.map { it.first } }
            LaunchedEffect(keptRoutes) { keptTabs.retain(keptRoutes) }
            val currentMenu = menuPages.indexOfFirst { it.first == current }
            // Kept on the phone, so the slot is the same when the app is opened again. While the
            // page kept isn't in the menu, 我 stands in for it.
            val settings = container.settings
            val currentMenuKey = menuPages.getOrNull(currentMenu)?.second?.key
            LaunchedEffect(currentMenuKey) { if (currentMenuKey != null && currentMenuKey != settings.lastMenuTab) settings.lastMenuTab = currentMenuKey }
            val shownMenu = if (currentMenu >= 0) currentMenu else menuPages.indexOfFirst { it.second.key == settings.lastMenuTab }.takeIf { it >= 0 } ?: menuPages.lastIndex
            // Kept as the same lists while they are equal, so the bar skips when the app is composed again.
            val barSlots = rememberStable(
                slotTabs.map { BarSlot(it.name.lowercase(), stringResource(it.label), it.icon, it.selectedIcon) } +
                    menuPages[shownMenu].second.let { BarSlot("menu", it.label, it.icon, it.selectedIcon, waiting.takeIf { current != Preferences }) },
            )
            val menuRows = rememberStable(menuPages.map { it.second })
            val selectedSlot = slotTabs.indexOfFirst { it.route == current }.takeIf { it >= 0 } ?: if (currentMenu >= 0) slotTabs.size else 0
            // The last slot goes to the menu's page it shows.
            val onSlot: (Int) -> Unit = { index -> slideTo(slotTabs.getOrNull(index)?.route ?: menuPages[shownMenu].first) }
            val onReselect: (Int) -> Unit = { index -> slotTabs.getOrNull(index)?.let { tabReselects.tryEmit(it.route) } }
            val onPick: (Int) -> Unit = { row ->
                val (route, slot) = menuPages[row]
                settings.lastMenuTab = slot.key
                if (route == current) tabReselects.tryEmit(route) else slideTo(route)
            }
            glassBar.menuLeft = !railLeft
            val navigation = Modifier.semantics {
                isTraversalGroup = true
                traversalIndex = -1f
            }
            AnimatedVisibility(
                current != null && viewer == null && railed && !onboarding,
                enter = slideInHorizontally(transitions.defaultSpatialSpec()) { if (railLeft) -it else it },
                exit = slideOutHorizontally(transitions.defaultSpatialSpec()) { if (railLeft) -it else it },
                modifier = navigation.align(if (railLeft) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight).fillMaxHeight(),
            ) {
                // The tab bar stood on its end down the side, as the design has it on its side (H00):
                // the same floating capsule, centred in the height, the tab's button under it; no
                // strip behind it, so the page shows round it.
                Column(
                    // Past the system's bars on this side, its own 80 beyond; what the pages keep clear
                    // of is that 80, as they keep clear of the cutout across from it themselves.
                    Modifier.fillMaxHeight()
                        .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Vertical + if (railLeft) WindowInsetsSides.Left else WindowInsetsSides.Right))
                        .width(RAIL_WIDTH)
                        .onSizeChanged { railWidth = with(density) { it.width.toDp() } },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    // The bar takes its hit slop round it, so the button stands that much nearer.
                    verticalArrangement = Arrangement.spacedBy(Space.m - GlassBar.HIT_SLOP.dp, Alignment.CenterVertically),
                ) {
                    GlassTabBar(glassBar, barSlots, selectedSlot, menuRows, vertical = true, pageHaze, onSlot, onReselect)
                    Box(Modifier.elasticPress()) { tabAccessory() }
                }
            }
            AnimatedVisibility(
                current != null && viewer == null && !railed && !tabsHiddenNow && !onboarding,
                enter = slideInVertically(transitions.defaultSpatialSpec()) { it },
                exit = slideOutVertically(transitions.defaultSpatialSpec()) { it },
                modifier = navigation.align(Alignment.BottomCenter).fillMaxWidth(),
            ) {
                // The tabs and 记录 beside them, floating over the page together in the middle, over
                // the scroll edge softening the page that passes under, which comes and goes with them.
                Box(
                    Modifier.fillMaxWidth()
                        .edgeBlur(pageHaze, top = false)
                        .onSizeChanged { barHeight = with(density) { it.height.toDp() } }
                        // As iOS sets its tab bar, 21 from the screen's foot, the system's navigation
                        // included, and never into it: a three-button bar is taller. The bar's hit
                        // slop stands in for the room above and below it.
                        .padding(
                            start = Space.gutter - GlassBar.HIT_SLOP.dp,
                            end = Space.gutter - GlassBar.HIT_SLOP.dp,
                            bottom = maxOf(GlassBar.FOOT.dp, navBottom) - GlassBar.HIT_SLOP.dp,
                            top = Space.s - GlassBar.HIT_SLOP.dp,
                        ),
                ) {
                    // The bar takes what room the button leaves it, overlapping its slots more where
                    // that is little; the same on every tab, so it never moves.
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val barRoom = maxWidth - (56.dp + Space.m - GlassBar.HIT_SLOP.dp)
                        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically) {
                            GlassTabBar(glassBar, barSlots, selectedSlot, menuRows, vertical = false, pageHaze, onSlot, onReselect, maxLength = barRoom)
                            Box(Modifier.padding(start = Space.m - GlassBar.HIT_SLOP.dp).elasticPress()) { tabAccessory() }
                        }
                    }
                }
            }
            // The bar's menu, over everything while it is open, closing with the bar.
            val barShown = current != null && viewer == null && !onboarding && (railed || !tabsHiddenNow)
            // Another layer over the tabs takes the menu away at once, rather than folding it into a bar that is going.
            LaunchedEffect(barShown) { if (!barShown) glassBar.dismissMenu() }
            GlassTabMenu(glassBar, barSlots, selectedSlot, menuRows, currentMenu, pageHaze, onPick)
            // Above the navigation bar and the button over it on a tab, the system's navigation
            // elsewhere, and the keyboard while it is up.
            // Moving with the bar as it comes and goes, on its spring, rather than ahead of it;
            // read as it is placed, so it moves without the app being composed again.
            val snackbarBottom = animateDpAsState(
                if (viewer == null && current != null) clearance else navBottom + if (viewer == null) (activeKept?.snackbarLift ?: snackbarLift).value else 0.dp,
                transitions.defaultSpatialSpec(),
                label = "snackbar",
            )
            SnackbarHost(messages, Modifier.align(Alignment.BottomCenter).imePadding().offset { IntOffset(0, -snackbarBottom.value.roundToPx()) }) { AppSnackbar(it) }
        }
    }
}

// A page pushed on, a Moment, a trip, a place, a day, comes in from the side it goes
// towards and fades in as the one under it moves off a little and fades out, Android
// 14's forward motion, on the transitions' springs: the default spatial
// one for the slide, as a page is the larger thing moving, and the effects ones for the
// fades. Going back plays it the other way. The viewer still fades, as its photo flies to
// and from its tile; between pages only cards move, so a page without one slides.
private fun pageIn(forward: Boolean, motion: MotionScheme): EnterTransition =
    slideInHorizontally(motion.defaultSpatialSpec()) { width -> if (forward) width / 4 else -width / 4 } +
        fadeIn(motion.defaultEffectsSpec())

private fun pageOut(forward: Boolean, motion: MotionScheme): ExitTransition =
    slideOutHorizontally(motion.defaultSpatialSpec()) { width -> if (forward) -width / 8 else width / 4 } +
        fadeOut(motion.fastEffectsSpec())

// While a card grows into its page or the page shrinks back, both pages stay as they are
// for as long as it takes: the card's own bounds do all the moving. Not motion of its own,
// only how long the pages wait, so a duration rather than a spring.
private const val CARD_HOLD_MS = 600
private val CARD_HOLD_IN = fadeIn(tween(CARD_HOLD_MS), initialAlpha = 1f)
private val CARD_HOLD_OUT = fadeOut(tween(CARD_HOLD_MS), targetAlpha = 1f)

/** The page a scene shows: its last, the one on top. */
private val Scene<Page>.page: Page get() = entries.last().metadata.getValue(PAGE) as Page

/**
 * A page coming in: out of its card or, going back, into it, else sliding; across tabs at
 * once, as the iOS tab bar changes them. Going back plays it as the page came.
 */
private fun AnimatedContentTransitionScope<Scene<Page>>.enter(forward: Boolean, motion: MotionScheme, root: Page): EnterTransition =
    if (holdsForCard(forward)) CARD_HOLD_IN
    else if (switchesTab(forward, root)) EnterTransition.None
    else pageIn(forward, motion)

/** The page going out, as [enter] brings the other in. */
private fun AnimatedContentTransitionScope<Scene<Page>>.exit(forward: Boolean, motion: MotionScheme, root: Page): ExitTransition =
    if (holdsForCard(forward)) CARD_HOLD_OUT
    else if (switchesTab(forward, root)) ExitTransition.None
    else pageOut(forward, motion)

/**
 * The pages under a back gesture: as going back has it into a Moment's card or across tabs;
 * else both held where they are while the pages draw themselves, the one going leaving the one
 * coming back, dimmed (BackPreview).
 */
private fun AnimatedContentTransitionScope<Scene<Page>>.backTransform(motion: MotionScheme, root: Page): ContentTransform =
    if (holdsForCard(false) || switchesTab(false, root)) {
        enter(forward = false, motion, root) togetherWith exit(forward = false, motion, root)
    } else {
        BackGesture.HOLD_IN togetherWith BackGesture.HOLD_OUT
    }

/** Whether both pages hold while a Moment's card grows into its page or the page shrinks back. */
private fun AnimatedContentTransitionScope<Scene<Page>>.holdsForCard(forward: Boolean): Boolean =
    if (forward) opens(targetState.page, initialState.page) else opens(initialState.page, targetState.page)

/**
 * Where a page grows out of a card: only a Moment's, from a list of Moments, the calendar,
 * the map's place panel or a trip's playback.
 */
private val CARD_ORIGINS: List<KClass<*>> =
    listOf(Feed::class, Day::class, PlaceMoments::class, Trip::class, TripPlay::class, Atlas::class, Search::class)

/** Whether [page] is a Moment's opening from a card on [from]. */
private fun opens(page: Page, from: Page): Boolean =
    page.route is Moment && CARD_ORIGINS.any { it.isInstance(from.route) }

/** The uid of the Moment whose page opens from, or closes into, a card on the other page in sight. */
private fun openingCard(pages: List<Page>): String? {
    val page = pages.firstOrNull { it.route is Moment } ?: return null
    return if (pages.any { it !== page && opens(page, it) }) (page.route as Moment).uid else null
}

/**
 * Whether the page changes from one tab to another: from one tab's page to another's, or,
 * [forward], from a page pushed on a tab to another tab, as a place's page to the map.
 */
private fun AnimatedContentTransitionScope<Scene<Page>>.switchesTab(forward: Boolean, root: Page): Boolean {
    // The page going was the foot of the stack before the tab took its place.
    val from = tabRouteOf(initialState.page, true)?.takeIf { Tab.entries.any { tab -> tab.route == it } || forward }
    val to = targetState.page.let { tabRouteOf(it, it === root) } ?: return false
    return from != to && (from != null || forward)
}

// From tab to tab the page changes at once, as the iOS tab bar's do: the lens carries the motion,
// and a fade would draw both pages offscreen, the page's blur with them, while the new one is
// still being laid out.

// What a tab's page keeps clear of, the bar, whichever page is shown. Not static: it changes as
// the bar comes and goes, often as a page changes, and only what reads it need be drawn again
// then, not every page under it.
private val LocalTabClearance = compositionLocalOf { 0.dp }

// Made once: a composable lambda that returns a value is not remembered for us, and a new
// one given to its static local each time the app is composed would compose every page again.
private val footprintPlaceName: @Composable (Txn) -> String? = { billSpot(it)?.name }

/**
 * Goes to [route] as a page over the one shown, or, when it is the page just under it, back
 * to that, a Moment's trip from the trip's page closing into its card there rather than
 * opening the trip again on top; and nowhere when it is the page shown, from the viewer over it.
 */
private fun AppNav.goTo(route: Any) {
    when {
        top.isOf(route) -> Unit
        previous?.isOf(route) == true -> pop()
        else -> navigate(route)
    }
}

/** Whether this is the page of [route]: the same Moment, trip, place or day, whatever card a day grew from. */
private fun Page.isOf(route: Any): Boolean = when (route) {
    is Moment, is Trip, is PlaceMoments -> this.route == route
    is Day -> (this.route as? Day)?.date == route.date
    else -> false
}

/**
 * The scheme of the app's links, `moments://moment/{uid}` and the like, opened with
 * `adb shell am start -d` as much as from anywhere else.
 */
const val DEEP_LINK_SCHEME = "moments"


/** A bill's form for [this], as a route. */
private fun LedgerEntryArgs.route() = LedgerEntry(
    edit, kind?.value, related, moment, date, account, amount?.toString(), time?.toString(), note, category, end?.toString(),
)

/**
 * The pages a link or a share opens the app on: the tab [route] is under, then its page over
 * it, so back leads to that tab and the tabs go on from there as they do in the app.
 */
fun pagesOf(route: Any): List<Any> {
    val tab = tabOf(route)
    return if (tab == route) listOf(tab) else listOf(tab, route)
}

/** The tab a page is reached from: the map's trips and places, 我's settings, the ledger and the changes, the Moments' the rest. */
private fun tabOf(route: Any): Any = when (route) {
    Feed, Atlas, Album, Preferences -> route
    is Trip, is TripEdit, is TripPlay, is PlaceMoments -> Atlas
    SyncSettings, BackupSettings, ServiceSettings, UpdateSettings, Imports, Items, Homes, AlignTimes, Changes, is Things -> Preferences
    // The plugins' own pages are 我's.
    else -> if (Plugins.registry.all(Points.pages).any { it.owns(route) }) Preferences else Feed
}

/** The link that opens 初次打开 again. */
private const val ONBOARDING_HOST = "onboarding"

/** The page a link opens, `moments://moment/{uid}` and the rest; null for one the app has no page for. */
fun routeOf(link: Uri): Any? {
    if (link.scheme != DEEP_LINK_SCHEME) return null
    return routeOf(AppLink(link.host ?: return null, link.pathSegments.firstOrNull(), link::getQueryParameter))
}

/** The app's navigation, for a page to tell what it was opened from. */
private val LocalAppNav = staticCompositionLocalOf<AppNav?> { null }

/** The page a [NavEntry] shows, in its metadata, for the transitions to tell the pages apart. */
private const val PAGE = "page"

/** [page] as navigation shows it: a page in its frame, or a dialog over the page under it. */
private fun PageBuilder.entryOf(page: Page): NavEntry<Page> {
    val spec = spec(page.route)
    val dialog = spec?.dialog
    return NavEntry(
        page,
        contentKey = page.id,
        metadata = mapOf(PAGE to page) + (dialog?.let { DialogSceneStrategy.dialog(it) } ?: emptyMap()) +
            (if (spec?.sheet == true) SheetSceneStrategy.sheet() else emptyMap()),
    ) {
        when {
            // A module's page left on a stack after it was turned off.
            spec == null -> Box(Modifier.fillMaxSize())
            dialog != null || spec.sheet -> spec.content(page.route)
            else -> ScreenFrame(page, spec.content)
        }
    }
}

/** A page as navigation draws it: clear of the tabs when it is a tab's, in its navigation's motion. */
@Composable
internal fun ScreenFrame(page: Page, content: @Composable (Any) -> Unit) {
    val scope = LocalNavAnimatedContentScope.current
    val nav = LocalAppNav.current
    // In sight while navigation draws it, the page it opened from or goes back to with it.
    if (nav != null) {
        DisposableEffect(nav, page) {
            nav.visible += page
            onDispose { nav.visible -= page }
        }
    }
    val tabRoute = tabRouteOf(page, nav?.isRoot(page) == true)
    val kept = LocalKeptTabs.current
    if (kept != null && tabRoute != null && tabRoute != Atlas) {
        // A tab's page is drawn by the kept layer behind the pages: its place here hands it
        // what it was opened for, and the motion its cards grow out of while it is in sight.
        DisposableEffect(kept, tabRoute, page, scope) {
            val tab = kept.of(tabRoute)
            tab.page = page
            tab.content = content
            tab.scope = scope
            onDispose { if (tab.scope === scope) tab.scope = null }
        }
        // Its place dims the kept page under it while back is previewed over it.
        val gesture = LocalBackGesture.current
        if (gesture != null) Box(Modifier.fillMaxSize().backPreview(gesture, page.id))
        return
    }
    val tab = tabRoute != null
    val room = LocalTabClearance.current
    val gesture = LocalBackGesture.current
    CompositionLocalProvider(
        LocalNavAnimatedScope provides scope,
        LocalBottomClearance provides if (tab) room else 0.dp,
    ) {
        if (gesture == null) {
            content(page.route)
        } else {
            // A tab's own page has no back of its own to swipe to: back leaves the app.
            val swipe = if (tab) Modifier else LocalBackSwipe.current
            Box(Modifier.fillMaxSize().backPreview(gesture, page.id).then(swipe)) { content(page.route) }
        }
    }
}

/** Back by a swipe across a pushed page, from the app. */
private val LocalBackSwipe = staticCompositionLocalOf<Modifier> { Modifier }

/** The back gesture the pages preview, from the app. */
private val LocalBackGesture = staticCompositionLocalOf<BackGesture?> { null }

/**
 * A tab's page kept composed behind navigation: the page it was last opened as, how it draws,
 * the motion of its place in navigation while that is in sight, and its own tabs-hidden and
 * snackbar lift, which the app takes only while it is the tab shown.
 */
@Stable
private class KeptTab {
    var page by mutableStateOf<Page?>(null)
    var content by mutableStateOf<(@Composable (Any) -> Unit)?>(null)
    var scope by mutableStateOf<AnimatedVisibilityScope?>(null)
    val tabsHidden = mutableStateOf(false)
    val snackbarLift = mutableStateOf(0.dp)
}

/** The kept tabs' pages, in the order they were first opened. */
@Stable
private class KeptTabs {
    val order = mutableStateListOf<Any>()
    val byRoute = mutableStateMapOf<Any, KeptTab>()

    fun of(route: Any): KeptTab = byRoute[route] ?: KeptTab().also {
        byRoute[route] = it
        order += route
    }

    fun retain(routes: Set<Any>) {
        order.retainAll(routes)
        byRoute.keys.retainAll(routes)
    }
}

private val LocalKeptTabs = staticCompositionLocalOf<KeptTabs?> { null }

/**
 * The kept tabs' pages: each composed, only [shown] measured and placed, and while a tapped tab
 * slides in ([slide]) the two moving, so the others draw nothing, take no touch and are not read
 * out. Only [active], the tab on top, has back.
 */
@Composable
private fun AtlasCover(owner: Any, tabSlide: TabSlide) {
    // Isolated in its own scope so tabSlide.from/to updates never recompose the root MomentsApp.
    val besideMap = tabSlide.from.takeIf { tabSlide.to == Atlas } ?: tabSlide.to.takeIf { tabSlide.from == Atlas }
    if (owner != Atlas || besideMap != null) {
        Box(Modifier.fillMaxSize().graphicsLayer { translationX = tabSlide.offset(besideMap, size.width) }.background(AppColors.page))
    }
}

@Composable
private fun rememberTabLifecycleOwner(visible: Boolean): LifecycleOwner {
    val parent = LocalLifecycleOwner.current
    val owner = remember {
        object : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
    }
    fun sync() {
        val parentState = parent.lifecycle.currentState
        val target = when {
            parentState == Lifecycle.State.DESTROYED -> Lifecycle.State.DESTROYED
            // Cap hidden kept tabs at STARTED (not CREATED) so collectAsStateWithLifecycle stays
            // subscribed without teardown/re-subscribe churn while ON_RESUME effects pause.
            !visible -> minOf(parentState, Lifecycle.State.STARTED)
            else -> parentState
        }
        if (owner.registry.currentState != target) {
            owner.registry.currentState = target
        }
    }
    DisposableEffect(parent, visible) {
        sync()
        val observer = LifecycleEventObserver { _, _ -> sync() }
        parent.lifecycle.addObserver(observer)
        onDispose { parent.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(owner) {
        onDispose {
            if (owner.registry.currentState != Lifecycle.State.DESTROYED) {
                owner.registry.currentState = Lifecycle.State.DESTROYED
            }
        }
    }
    return owner
}

@Composable
private fun KeptTabsLayer(kept: KeptTabs, shown: Any?, active: Any?, clearance: Dp, slide: TabSlide) {
    val routes = kept.order.toList()
    Layout(
        content = {
            routes.forEach { route ->
                key(route) {
                    Box(Modifier.fillMaxSize()) {
                        val tab = kept.byRoute[route]
                        val page = tab?.page
                        val content = tab?.content
                        val visible = route == shown || route == slide.from || route == slide.to
                        val tabLifecycle = rememberTabLifecycleOwner(visible)
                        // Back for the tab on top only: the pages out of sight, or under a pushed
                        // page, keep what they would take back for, muted by a dispatcher of their own.
                        val back = rememberNavigationEventDispatcherOwner(enabled = route == active)
                        if (tab != null && page != null && content != null) {
                            CompositionLocalProvider(
                                LocalLifecycleOwner provides tabLifecycle,
                                LocalTabRoot provides route.takeIf { r -> Tab.entries.none { it.route == r } },
                                LocalNavAnimatedScope provides tab.scope,
                                LocalBottomClearance provides clearance,
                                LocalTabsHidden provides tab.tabsHidden,
                                LocalSnackbarLift provides tab.snackbarLift,
                                LocalNavigationEventDispatcherOwner provides back,
                            ) { content(page.route) }
                        }
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        // Keep every kept tab's measure cache warm (O(1) when constraints match) so returning to a
        // tab never triggers a full double-pass lookahead re-measure on Frame 0, while only placing
        // the visible/sliding tabs so hidden tabs draw nothing, take no touches and stay out of a11y.
        val measured = measurables.map { it.measure(constraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            routes.forEachIndexed { index, route ->
                if (route == shown || route == slide.from || route == slide.to) {
                    // Moved as it is drawn, frame by frame, with nothing laid out again.
                    measured[index].placeWithLayer(0, 0) { translationX = slide.offset(route, size.width) }
                }
            }
        }
    }
}
