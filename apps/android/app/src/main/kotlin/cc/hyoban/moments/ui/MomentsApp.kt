package cc.hyoban.moments.ui

import cc.hyoban.moments.res.*
import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.ui.design.edgeBlur
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import android.annotation.SuppressLint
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
import androidx.compose.runtime.collectAsState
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import kotlinx.coroutines.flow.StateFlow
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.dialog
import androidx.navigation.compose.rememberNavController
import androidx.navigation.createGraph
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.toRoute
import cc.hyoban.moments.PhoneContainer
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

/** Keeps the open viewer across a rotation, as its Moment and index. */
private val ViewerSaver = listSaver<Viewer?, Any>(
    save = { it?.let { viewer -> listOf(viewer.uid, viewer.index) }.orEmpty() },
    restore = { if (it.isEmpty()) null else Viewer(it[0] as String, it[1] as Int) },
)

/** How wide the tabs stand down the side of a wide window or a phone on its side: the capsule and 12 either side. */
private val RAIL_WIDTH = 80.dp

/** The tabs; everything else opens over them. Moments, map and album have a slot of their own, 我 a row of the bar's menu. */
private enum class Tab(val route: Any, val type: KClass<*>, val label: StringResource, val icon: ImageVector, val selectedIcon: ImageVector) {
    MOMENTS(Feed, Feed::class, Res.string.tab_moments, AppIcons.Timeline, AppIcons.TimelineFill),
    MAP(Atlas, Atlas::class, Res.string.tab_map, AppIcons.Map, AppIcons.MapFill),
    ALBUM(Album, Album::class, Res.string.tab_album, AppIcons.Photos, AppIcons.PhotosFill),
    ME(Preferences, Preferences::class, Res.string.tab_me, AppIcons.Me, AppIcons.MeFill),
}

/** The tabs with a slot of their own on the bar. */
private val slotTabs = listOf(Tab.MOMENTS, Tab.MAP, Tab.ALBUM)

/** The modules' pages the bar's menu opens as tabs, whatever is on. */
private val menuTabs: List<cc.hyoban.moments.plugins.MenuTabItem>
    get() = Plugins.registry.all(cc.hyoban.moments.plugins.PhonePoints.menuTabs)

/**
 * The tab [entry] is the page of, by its route: a tab's own page, or a module's page from the
 * menu when it is the page at the foot of the stack, [root], rather than one pushed over a page.
 */
private fun tabRouteOf(entry: NavBackStackEntry, root: String?): Any? {
    Tab.entries.firstOrNull { entry.destination.hasRoute(it.type) }?.let { return it.route }
    if (entry.id != root) return null
    return menuTabs.firstOrNull { entry.destination.hasRoute(it.type) }?.route
}

/** The id of the page at the foot of the stack, which a menu page is a tab's when it is. */
private val NavController.rootId: String?
    get() = backStack.value.firstOrNull { it.destination !is NavGraph }?.id


@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun MomentsApp(container: PhoneContainer, pages: List<Any> = listOf(Feed)) {
    val navController = rememberNavController()
    val activity = LocalActivity.current as? MainActivity
    // 初次打开 (34), over everything until it is through: once, on a phone with nothing set up,
    // or again from moments://onboarding.
    var onboarding by rememberSaveable { mutableStateOf(!container.settings.onboarded || activity?.intent?.data?.host == ONBOARDING_HOST) }
    // The page shown, under a dialog over it, as the editor is on a wide window: the tabs stay
    // with that page rather than going as the dialog opens.
    val stack by navController.backStack.collectAsStateWithLifecycle()
    val entry = stack.lastOrNull { it.destination !is NavGraph && it.destination.navigatorName != DIALOG_NAVIGATOR }
    val rootId = stack.firstOrNull { it.destination !is NavGraph }?.id
    // The tab whose page is shown, by its route: one of Tab's, or a menu page's.
    val current: Any? = entry?.let { tabRouteOf(it, rootId) }
    // Writing or changing a Moment: a page on a compact window, a dialog from the medium breakpoint on;
    // a page again on a phone on its side, too short for a dialog to hold the keyboard and the words (H07).
    val wide by rememberUpdatedState(isMediumWidth() && !cc.hyoban.moments.ui.components.isPhoneLandscape())
    val opened: (Any) -> Any = { route ->
        when {
            !wide -> route
            route is NewMoment -> EditorDialog(bill = route.bill, stay = route.stay, plan = route.plan)
            route is EditMoment -> EditorDialog(route.uid)
            else -> route
        }
    }
    val openEditor: (String?, Boolean) -> Unit = { uid, bill ->
        navController.navigate(opened(if (uid != null) EditMoment(uid) else NewMoment(bill)))
    }
    // Back from a page with none under it, the one a widget opened over the app, closes it as
    // the system's back does, rather than leaving nothing on screen.
    val back: () -> Unit = {
        if (navController.previousBackStackEntry == null) activity?.finish() else navController.popBackStack()
    }
    // A Moment deleted from its edit page leaves its own page too, when it is there.
    val leaveMoment: () -> Unit = {
        val pages = navController.backStack.value.filter { it.destination !is NavGraph }
        when (pages.indexOfLast { it.destination.hasRoute(Moment::class) }) {
            -1 -> back()
            0 -> activity?.finish()
            else -> navController.popBackStack<Moment>(inclusive = true)
        }
    }
    val openMoment: (String) -> Unit = { navController.goTo(Moment(it)) }
    // The viewer opens over the page it was opened from rather than as a page of its own,
    // so the page stays under it: a drag down to close shows it through the thinning black.
    var viewer by rememberSaveable(stateSaver = ViewerSaver) { mutableStateOf<Viewer?>(null) }
    val openMedia: (String, Int) -> Unit = { uid, index -> viewer = Viewer(uid, index) }
    val closeViewer = { viewer = null }
    val openTrip: (String) -> Unit = { navController.goTo(Trip(it)) }
    // Editing from a card's menu, where its page would offer it: the phone's own Moments, the
    // site's with the API's token, and none while publishing;
    // and where it leads, its places, its trip and its day, from any card's menu.
    val momentActions = remember(container, navController) {
        MomentActions(
            canEdit = { uid -> container.publishing.value == null && (container.repository.isLocal(uid) || container.canPublish) },
            onEdit = { openEditor(it, false) },
            places = { container.repository.places.value },
            tripOf = { tripOf(it, container.repository.trips.value) },
            onPlace = { navController.goTo(PlaceMoments(it)) },
            onTrip = { navController.goTo(Trip(it)) },
            onDay = { navController.goTo(Day(it)) },
            isHere = { route -> navController.currentBackStackEntry?.isOf(route) == true },
        )
    }
    val openPlace: (String) -> Unit = { navController.goTo(PlaceMoments(it)) }
    val openDay: (String) -> Unit = { navController.goTo(Day(it)) }

    // Where the ledger's pages lead, to each other and to the Moments' own.
    // A device's or a subscription's record on the timeline opens its sheet on its page.
    val thingNav: (String) -> Unit = remember(navController) {
        { uid ->
            val parts = container.repository.entries.value[uid]?.get("parts") as? kotlinx.serialization.json.JsonObject
            when {
                parts?.containsKey("device") == true -> navController.navigate(Things(ThingKind.DEVICES.key, open = uid))
                parts?.containsKey("subscription") == true -> navController.navigate(Things(ThingKind.SUBSCRIPTIONS.key, open = uid))
            }
        }
    }
    // A check-in's record, on the timeline, a day or a place, opens it in the editor, as a Moment with nothing but its place.
    val checkinNav: (String) -> Unit = { uid -> openEditor(uid, false) }
    val ledgerNav = remember(navController) {
        LedgerNav(
            bill = { navController.goTo(LedgerBill(it)) },
            entry = { args ->
                // A bill of its own is written where a Moment can be written with it.
                if (args == LedgerEntryArgs()) openEditor(null, true) else navController.navigate(args.route())
            },
            account = { navController.goTo(LedgerAccount(it)) },
            editAccount = { navController.navigate(LedgerAccountEdit(it)) },
            list = { f -> navController.navigate(LedgerList(f.title, f.book, f.account, f.category, f.categoryName, f.trip, f.place, f.day, f.period, f.search)) },
            moment = { navController.goTo(Moment(it)) },
            place = { navController.goTo(PlaceMoments(it)) },
            trip = { navController.goTo(Trip(it)) },
            day = { navController.goTo(Day(it)) },
            settings = { navController.navigate(LedgerSettings()) },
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
        navController.navigate(route) {
            // The tab takes the place of the one before rather than going on top of it; each
            // keeps its state.
            val bottom = navController.backStack.value.firstOrNull { it.destination !is NavGraph }?.destination
            popUpTo((bottom ?: navController.graph.findStartDestination()).id) {
                inclusive = true
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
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
        val bottom = navController.backStack.value.firstOrNull { it.destination !is NavGraph }
        if (bottom?.destination?.hasRoute(Atlas::class) == true) {
            navController.popBackStack<Atlas>(inclusive = false)
        } else {
            selectTab(Tab.MAP.ordinal)
        }
    }
    // The navigation bar's height and the rail's width, as they lay themselves out, and the
    // tab's floating action button's height above the bar, for the pages to keep clear of.
    val density = LocalDensity.current
    var barHeight by remember { mutableStateOf(0.dp) }
    var railWidth by remember { mutableStateOf(0.dp) }
    var fabHeight by remember { mutableStateOf(0.dp) }
    // From Material 3's medium breakpoint, a phone on its side, a tablet or an unfolded
    // foldable, the tabs stand down a side instead, as a navigation rail; a narrower window,
    // turned or not, keeps the navigation bar.
    val landscape = isLandscape()
    // The tabs stand down a rail from the expanded breakpoint on, as the design has it (L01), and
    // on a phone on its side, too short for the floating bar; otherwise they float at the foot.
    val railed = isExpandedWidth() || cc.hyoban.moments.ui.components.isLandscape()
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // What a tab's page keeps clear of: the system's navigation beside a rail, else the
    // navigation bar, the system's navigation under it included. A page keeps its own while it
    // comes and goes, so a tab's list doesn't shift under a card growing out of it.
    val tabClearance = if (railed) navBottom else barHeight
    val clearance = if (current == null) 0.dp else tabClearance
    // Down the side away from the camera's cutout, so either way the phone is turned the tabs
    // and the camera stand apart; the leading side on a screen without one.
    val railLeft = cc.hyoban.moments.ui.components.railOnLeft()
    val rail = when {
        current == null || !railed -> RailSpace(0.dp, 0.dp)
        railLeft -> RailSpace(left = railWidth, right = 0.dp)
        else -> RailSpace(left = 0.dp, right = railWidth)
    }
    // A tab tapped twice, told to its page: back to its top, or the map to every place.
    val tabReselects = remember { MutableSharedFlow<Any>(extraBufferCapacity = 1) }
    // 记录, the one button beside the tabs, on every tab alike, as iOS 27 keeps its prominent tab
    // beside its tab bar: the bar keeps its length and place whichever tab is shown. Beside the
    // floating bar, or under it down the rail.
    val currentOpenEditor by rememberUpdatedState(openEditor)
    val railedNow by rememberUpdatedState(railed)
    val tabAccessory: @Composable () -> Unit = remember {
        { NewMomentButton(onClick = { currentOpenEditor(null, false) }, inRail = railedNow) }
    }
    // The tabs' pages, kept composed behind navigation once opened, as the map is.
    val keptTabs = remember { KeptTabs() }
    // The kept page shown as the tab, whose tabs and snackbar lift are the app's while it is.
    val activeKept = current?.let { keptTabs.byRoute[it] }
    // Brief messages from any page, one at a time, at the foot of the screen above the tabs.
    val messages = remember { SnackbarHostState() }
    // How much a page's own controls at its foot, a floating toolbar, lift the snackbar above them.
    val snackbarLift = remember { mutableStateOf(0.dp) }
    // The theme's springs for what moves on a page; the pages themselves change on the standard ones.
    val motion = AppTheme.motionScheme
    val transitions = TransitionMotion
    // Back for the pages, the system's gesture or a swipe across the page, as Telegram has it
    // (BackPreview): navigation hears of back only from it, on a dispatcher of its own.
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
    val backGesture = remember(density) { BackGesture(backScope, backInput, width = { windowWidth }, density = density.density) }
    // The system's gesture, while a page is pushed: registered first, so the pages' others above
    // it (the viewer, the tab menu, a kept tab's own) still come first.
    val appEvents = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    DisposableEffect(appEvents, backGesture) {
        appEvents?.addHandler(backGesture.handler)
        onDispose { backGesture.handler.remove() }
    }
    val pushed = stack.count { it.destination !is NavGraph } > 1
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
    // themselves: over the whole NavHost it would take every touch from the tabs' kept pages under it.
    // Read as the swipe starts, so the remembered modifier keeps up with them.
    val edgesNow by rememberUpdatedState(gestureEdges)
    val densityNow by rememberUpdatedState(density)
    val directionNow by rememberUpdatedState(layoutDirection)
    val pushedNow by rememberUpdatedState(pushed)
    val backSwipe = remember(backGesture, navController) {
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
    // The tab's button's room above the bar. Not animated: the pages lay their lists out with
    // it, and a value changing every frame would lay out every list on the tab every frame; the
    // snackbar, which moves with it, eases on its own.
    val tabFab = if (!railed) fabHeight else 0.dp
    val tabsHidden = remember { mutableStateOf(false) }
    val tabsHiddenNow = if (activeKept != null) activeKept.tabsHidden.value else tabsHidden.value

    // The Moment whose card grows into its page, or its page shrinks back, while that page and
    // the one its card is on are both in sight; none between any other two pages.
    val visibleEntries = navController.visibleEntries.collectAsState()
    val cardOpening = remember { derivedStateOf { openingCard(visibleEntries.value) } }

    AdaptiveStatusBarIcons()
    LandscapeSystemBars()
    val inPictureInPicture = rememberInPictureInPicture()

    // A link opened while the app is already open, `adb shell am start -d moments://…` among
    // them, goes to its page over the one shown, so back leads to that one; the viewer, if
    // open, closes first. The app's links are all read by [routeOf], none by the navigation.
    LaunchedEffect(activity, navController) {
        activity?.newIntents?.receiveAsFlow()?.collect { intent ->
            if (intent.action == MainActivity.ACTION_NEW_MOMENT) {
                // A place shared in goes to the Moment being written, or a new one.
                viewer = null
                val writing = navController.currentBackStackEntry?.let { shown ->
                    shown.destination.hasRoute(NewMoment::class) || (shown.destination.hasRoute(EditorDialog::class) && shown.toRoute<EditorDialog>().uid == null)
                } == true
                if (!writing) openEditor(null, false)
            } else if (intent.action == MainActivity.ACTION_LEDGER_IMPORT) {
                // An iCost export shared in, imported from the ledger's settings, which take it from the container.
                viewer = null
                if (navController.currentBackStackEntry?.destination?.hasRoute(LedgerSettings::class) != true) navController.navigate(LedgerSettings())
            } else if (intent.data?.host == ONBOARDING_HOST) {
                onboarding = true
            } else {
                val route = intent.data?.let(::routeOf)?.let { Plugins.allowedRoute(it, container.settings::isOn) } ?: return@collect
                viewer = null
                val tab = Tab.entries.indexOfFirst { it.route == route }
                if (tab >= 0) selectTab(tab) else navController.goTo(opened(route))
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
                LocalFabClearance provides if (current != null) tabFab else 0.dp,
                LocalTabClearance provides TabClearance(tabClearance, tabFab),
                LocalRailSpace provides rail,
                LocalTabsHidden provides tabsHidden,
                LocalMessages provides messages,
                LocalSnackbarLift provides snackbarLift,
                LocalReducedMotion provides rememberReducedMotion(),
                LocalMediaMaxHeight provides if (landscape) windowHeight * 0.6f else Dp.Infinity,
            ) {
                // The activity, which the way to a place and the sharing start from.
                val deviceContext = androidx.compose.ui.platform.LocalContext.current
                val device = remember(deviceContext) { PhoneDevice(deviceContext) }
                DisposableEffect(device) { onDispose(device::close) }
                SharedTransitionLayout(Modifier.fillMaxSize().hazeSource(pageHaze).background(AppColors.page)) {
                    CompositionLocalProvider(
                        LocalSharedTransitionScope provides this,
                        LocalCardOpening provides cardOpening,
                        LocalSettings provides container.settings,
                        cc.hyoban.moments.footprints.LocalBillPlaces provides container.billPlaces,
                        cc.hyoban.moments.footprints.LocalFootprintPlace provides footprintPlaceName,
                        LocalDevice provides device,
                        LocalTabReselects provides tabReselects,
                        LocalInPictureInPicture provides inPictureInPicture,
                        LocalMomentActions provides momentActions,
                        LocalNavController provides navController,
                        LocalKeptTabs provides keptTabs,
                        LocalBackGesture provides backGesture,
                        LocalBackSwipe provides backSwipe,
                        LocalLedgerNav provides ledgerNav,
                        cc.hyoban.moments.ui.ledger.LocalLedgerDevice provides cc.hyoban.moments.plugins.PhoneLedgerDevice,
                        cc.hyoban.moments.ui.feed.LocalThingNav provides thingNav,
                        cc.hyoban.moments.ui.feed.LocalCheckinNav provides checkinNav,
                    ) {
                        var atlasAnimatedScope by remember { mutableStateOf<AnimatedVisibilityScope?>(null) }
                        val atlasShown = current == Atlas
                        // Made once: a new one each time the app is composed again would differ from
                        // the last, and the map, covered on another tab, would be composed again with it.
                        val atlasHidden = remember { Modifier.fillMaxSize().clearAndSetSemantics {} }
                        // Read by the map only where it needs it: a tab change composes none of it again.
                        val atlasActive by rememberUpdatedState(atlasShown)
                        if (atlasMounted) {
                            // What the tabs cover of it, as a tab's page in the NavHost below keeps, with a
                            // page over it too: the map is the map tab's page. With what it is given the
                            // same as pages come and go, the map, covered, is left as it is rather than
                            // composed again under locals that changed.
                            CompositionLocalProvider(
                                LocalNavAnimatedScope provides atlasAnimatedScope,
                                LocalBottomClearance provides tabClearance,
                                LocalFabClearance provides tabFab,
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
                                        onPlay = { navController.navigate(TripPlay(it)) },
                                        onSearch = { navController.navigate(Search) },
                                        focus = mapFocus,
                                        onFocused = { mapFocus = null },
                                        overlay = cc.hyoban.moments.ui.map.MapOverlayActions(
                                            navigate = { navController.navigate(it) },
                                            writeAt = { navController.navigate(opened(NewMoment(stay = it.encoded))) },
                                            openStop = checkinNav,
                                        ),
                                        onWrite = { navController.navigate(opened(NewMoment())) },
                                        onNewTrip = { navController.navigate(TripEdit()) },
                                        onSuggestedTrip = { navController.navigate(TripEdit(start = it.startAt, end = it.endAt, title = it.name, from = it.from, to = it.to)) },
                                        active = { atlasActive },
                                    )
                                }
                            }
                        }
                        // Another tab, and every page pushed on it, covers the retained Surface, so
                        // the map never shows through while such a page slides in or out. Pages
                        // pushed on the atlas do not: they need it underneath their shared-card transition.
                        val owner = stack.asReversed().firstNotNullOfOrNull { e -> tabRouteOf(e, rootId) }
                        // While the map slides in or out beside another tab's page, the cover goes with that page.
                        val besideMap = tabSlide.from.takeIf { tabSlide.to == Atlas } ?: tabSlide.to.takeIf { tabSlide.from == Atlas }
                        if (atlasMounted && owner != null && (owner != Atlas || besideMap != null)) {
                            Box(Modifier.fillMaxSize().graphicsLayer { translationX = tabSlide.offset(besideMap, size.width) }.background(AppColors.page))
                        }
                        // The other tabs' pages, kept composed once opened: a tab change shows one
                        // rather than building it again. The NavHost holds only their places.
                        KeptTabsLayer(keptTabs, shown = owner.takeIf { it != Atlas }, active = current, clearance = TabClearance(tabClearance, tabFab), tabSlide)
                        // The pages, made once, and a link's page put over its tab before the first
                        // frame, as the NavHost below would set them up: the app opens on it
                        // rather than sliding it in, and back, the top bar's and the system's, and
                        // the tabs lead on from there as they would had it been opened in the app.
                        val graph = remember(navController) {
                            navController.createGraph(startDestination = pages.first()) {
                                screen<Feed> {
                                    FeedScreen(
                                        container,
                                        onMoment = openMoment,
                                        onDay = openDay,
                                        onChanges = { navController.navigate(Changes) },
                                        onSearch = { navController.navigate(Search) },
                                        onMedia = openMedia,
                                        onPlace = openPlace,
                                        onTrip = openTrip,
                                        onEdit = { openEditor(it, false) },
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
                                screen<Moment> { entry ->
                                    MomentScreen(
                                        container,
                                        entry.toRoute<Moment>().uid,
                                        onMedia = openMedia,
                                        onPlace = openPlace,
                                        onTrip = openTrip,
                                        onBack = back,
                                        onEdit = { openEditor(it, false) },
                                        onDay = openDay,
                                        onChanges = { navController.navigate(Changes) },
                                    )
                                }
                                screen<Trip> { entry ->
                                    TripScreen(
                                        container,
                                        entry.toRoute<Trip>().id,
                                        onMoment = openMoment,
                                        onPlay = { navController.navigate(TripPlay(it)) },
                                        onBack = back,
                                        onDay = openDay,
                                        onMap = { showOnMap(MapFocus.Trip(it)) },
                                        onEdit = { navController.navigate(TripEdit(it)) },
                                        onWritePlan = { navController.navigate(opened(NewMoment(plan = it))) },
                                        onPlanChat = { navController.navigate(TripPlanChat(it)) },
                                    )
                                }
                                screen<TripPlanChat> { entry ->
                                    cc.hyoban.moments.ui.trips.PlanChatScreen(container, entry.toRoute<TripPlanChat>().id, onBack = back, onMoment = openMoment)
                                }
                                screen<TripEdit> { entry ->
                                    val edit = entry.toRoute<TripEdit>()
                                    cc.hyoban.moments.ui.trips.TripEditScreen(
                                        container,
                                        edit.id,
                                        startDay = edit.start,
                                        endDay = edit.end,
                                        name = edit.title,
                                        fromRecord = edit.from,
                                        toRecord = edit.to,
                                        onBack = back,
                                        // A trip made opens in place of the page that made it.
                                        onMade = { id -> navController.popBackStack(); openTrip(id) },
                                        // Its own page goes with it, when it was opened from there.
                                        onDeleted = { if (!navController.popBackStack<Trip>(inclusive = true)) navController.popBackStack() },
                                    )
                                }
                                screen<TripPlay> { entry ->
                                    TripPlayerScreen(container, entry.toRoute<TripPlay>().id, onMoment = openMoment, onBack = back)
                                }
                                screen<Day> { entry ->
                                    val day = entry.toRoute<Day>()
                                    DayScreen(container, day.date, onMoment = openMoment, onBack = back, onTrip = openTrip)
                                }
                                screen<PlaceMoments> { entry ->
                                    PlaceScreen(
                                        container,
                                        entry.toRoute<PlaceMoments>().id,
                                        onMoment = openMoment,
                                        onBack = back,
                                        onDay = openDay,
                                        onMap = { showOnMap(MapFocus.Place(it)) },
                                    )
                                }
                                screen<Album> {
                                    cc.hyoban.moments.ui.picker.AlbumScreen(
                                        container,
                                        onWrite = { navController.navigate(opened(NewMoment())) },
                                        onMoment = openMoment,
                                        onEdit = { openEditor(it, false) },
                                    )
                                }
                                screen<Preferences> {
                                    MeScreen(
                                        container,
                                        MeRoutes(
                                            changes = { navController.navigate(Changes) },
                                            modules = cc.hyoban.moments.plugins.MeNav(
                                                navigate = { navController.navigate(it) },
                                                goTo = { navController.goTo(it) },
                                                showOverlay = { showOnMap(MapFocus.Overlay) },
                                            ),
                                            items = { navController.navigate(Items) },
                                            homes = { navController.navigate(Homes) },
                                            alignTimes = { navController.navigate(AlignTimes) },
                                            sync = { navController.navigate(SyncSettings) },
                                            services = { navController.navigate(ServiceSettings) },
                                            imports = { navController.navigate(Imports) },
                                        ),
                                    )
                                }
                                screen<SyncSettings> {
                                    SyncScreen(container, onBack = back)
                                }
                                screen<ServiceSettings> {
                                    cc.hyoban.moments.ui.settings.GroupsScreen(container, cc.hyoban.moments.plugins.SettingsPage.SERVICES, onBack = back, navigate = { navController.navigate(it) })
                                }
                                screen<Imports> {
                                    cc.hyoban.moments.ui.settings.ImportScreen(container, onBack = back)
                                }
                                screen<Items> {
                                    cc.hyoban.moments.ui.settings.ItemsScreen(container, onBack = back)
                                }
                                screen<Homes> {
                                    cc.hyoban.moments.ui.settings.HomesScreen(container, onBack = back)
                                }
                                screen<AlignTimes> {
                                    cc.hyoban.moments.ui.settings.AlignTimesScreen(container, onBack = back)
                                }
                                screen<Things> { entry ->
                                    val route = entry.toRoute<Things>()
                                    cc.hyoban.moments.ui.things.ThingsScreen(container, onBack = back, onDay = openDay, kind = ThingKind.of(route.kind), open = route.open)
                                }
                                screen<NewMoment> { entry ->
                                    val route = entry.toRoute<NewMoment>()
                                    NewMomentScreen(container, onBack = back, onSaved = back, alone = cc.hyoban.moments.plugins.LedgerPlugin.BILL_PART.takeIf { route.bill }, stay = StayAt.of(route.stay), plan = route.plan)
                                }
                                screen<EditMoment> { entry ->
                                    NewMomentScreen(
                                        container,
                                        onBack = back,
                                        onSaved = back,
                                        edit = entry.toRoute<EditMoment>().uid,
                                        // Deleted, the Moment's page under the edit page goes too, when it is there.
                                        onDeleted = leaveMoment,
                                    )
                                }
                                dialog<EditorDialog>(
                                    // Its window edge to edge, as the pages are; a tap on the scrim doesn't throw away
                                    // what is written, which only its X or back, with their question, do.
                                    dialogProperties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
                                ) { entry ->
                                    val route = entry.toRoute<EditorDialog>()
                                    val edit = route.uid
                                    CompositionLocalProvider(LocalRailSpace provides RailSpace(0.dp, 0.dp, clearOfInsets = isMediumWidth())) {
                                        DialogPane {
                                            NewMomentScreen(
                                                container,
                                                onBack = back,
                                                onSaved = back,
                                                edit = edit,
                                                onDeleted = leaveMoment,
                                                alone = cc.hyoban.moments.plugins.LedgerPlugin.BILL_PART.takeIf { route.bill },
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
                                val modulePages = cc.hyoban.moments.plugins.PhonePages(container, back, ledgerNav, openDay)
                                cc.hyoban.moments.plugins.Plugins.registry.all(cc.hyoban.moments.plugins.PhonePoints.pages).forEach { set -> with(set) { pages(modulePages) } }
                            }
                        }
                        val viewModelStore = checkNotNull(LocalViewModelStoreOwner.current).viewModelStore
                        remember(graph) {
                            navController.setViewModelStore(viewModelStore)
                            navController.graph = graph
                            pages.drop(1).forEach { navController.navigate(opened(it)) }
                        }
                        // Navigation's back only from BackGesture, on a dispatcher of its own.
                        CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides navEvents) {
                            NavHost(
                                navController = navController,
                                graph = graph,
                                // A back gesture previews going back under the finger: a Moment shrinks
                                // into its card; a pushed page moves as Telegram's (BackPreview), the
                                // pages' own transitions only holding meanwhile.
                                predictivePopEnterTransition = { _ -> backEnter(transitions, navController.rootId, backGesture) },
                                predictivePopExitTransition = { _ -> backExit(transitions, navController.rootId) },
                                // From tab to tab the pages fade through; anything else as [enter] and [exit] say.
                                enterTransition = { backGesture.clear(); enter(forward = true, transitions, navController.rootId) },
                                exitTransition = { exit(forward = true, transitions, navController.rootId) },
                                popEnterTransition = { backGesture.clear(); enter(forward = false, transitions, navController.rootId) },
                                popExitTransition = { exit(forward = false, transitions, navController.rootId) },
                            )
                        }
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
                                    onDay = { closeViewer(); navController.goTo(Day(it)) },
                                    onBack = closeViewer,
                                )
                            }
                        }
                        if (onboarding) cc.hyoban.moments.ui.onboarding.OnboardingScreen(container) {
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
                    if (item.shown(container)) add(item.route to BarSlot(item.type.simpleName.orEmpty().lowercase(), stringResource(item.label), item.icon, item.icon))
                }
                add(Tab.ME.route to BarSlot("me", stringResource(Tab.ME.label), Tab.ME.icon, Tab.ME.selectedIcon, waiting))
            }
            // A module turned off takes its kept page with it.
            val keptRoutes = remember(menuPages.map { it.first }) { setOf<Any>(Feed, Album, Preferences) + menuPages.map { it.first } }
            LaunchedEffect(keptRoutes) { keptTabs.retain(keptRoutes) }
            val currentMenu = menuPages.indexOfFirst { it.first == current }
            var lastMenu by rememberSaveable { mutableStateOf("me") }
            LaunchedEffect(currentMenu) { if (currentMenu >= 0) lastMenu = menuPages[currentMenu].second.key }
            val shownMenu = if (currentMenu >= 0) currentMenu else menuPages.indexOfFirst { it.second.key == lastMenu }.takeIf { it >= 0 } ?: menuPages.lastIndex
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
                lastMenu = slot.key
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
                // The tabs and the tab's button beside them, floating over the page together in the
                // middle, over the scroll edge softening the page that passes under, which comes and
                // goes with them.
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
                if (viewer == null && current != null) clearance + tabFab else navBottom + if (viewer == null) (activeKept?.snackbarLift ?: snackbarLift).value else 0.dp,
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

/**
 * A page coming in: out of its card or, going back, into it, else sliding; across tabs at
 * once, as the iOS tab bar changes them. Going back plays it as the page came.
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.enter(forward: Boolean, motion: MotionScheme, root: String?): EnterTransition =
    if (holdsForCard(forward)) CARD_HOLD_IN
    else if (switchesTab(forward, root)) EnterTransition.None
    else pageIn(forward, motion)

/** The page going out, as [enter] brings the other in. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.exit(forward: Boolean, motion: MotionScheme, root: String?): ExitTransition =
    if (holdsForCard(forward)) CARD_HOLD_OUT
    else if (switchesTab(forward, root)) ExitTransition.None
    else pageOut(forward, motion)

/**
 * A page coming back under a back gesture: as [enter] has it into a Moment's card or across
 * tabs; else held where it is, dimmed, while the page going leaves it (BackPreview).
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.backEnter(motion: MotionScheme, root: String?, gesture: BackGesture): EnterTransition =
    if (holdsForCard(false) || switchesTab(false, root)) {
        gesture.clear()
        enter(forward = false, motion, root)
    } else {
        gesture.leaving = initialState.id
        gesture.arriving = targetState.id
        BackGesture.HOLD_IN
    }

/** The page going under a back gesture, as [backEnter] brings the other back: it draws itself (BackPreview). */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.backExit(motion: MotionScheme, root: String?): ExitTransition =
    if (holdsForCard(false) || switchesTab(false, root)) exit(forward = false, motion, root) else BackGesture.HOLD_OUT

/** Whether both pages hold while a Moment's card grows into its page or the page shrinks back. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.holdsForCard(forward: Boolean): Boolean =
    if (forward) opensCard() else closesCard()

/**
 * Where a page grows out of a card: only a Moment's, from a list of Moments, the calendar,
 * the map's place panel or a trip's playback.
 */
private val CARD_ORIGINS: List<KClass<*>> =
    listOf(Feed::class, Day::class, PlaceMoments::class, Trip::class, TripPlay::class, Atlas::class, Search::class)

private fun opens(page: NavBackStackEntry, from: NavBackStackEntry): Boolean =
    page.destination.hasRoute(Moment::class) && CARD_ORIGINS.any { from.destination.hasRoute(it) }

/** The uid of the Moment whose page opens from, or closes into, a card on the other page in sight. */
private fun openingCard(entries: List<NavBackStackEntry>): String? {
    val page = entries.firstOrNull { it.destination.hasRoute(Moment::class) } ?: return null
    return if (entries.any { it !== page && opens(page, it) }) page.toRoute<Moment>().uid else null
}

/** Whether a page opens from a card on the one before: the card grows into it while that page stays put. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.opensCard(): Boolean = opens(targetState, initialState)

/** Whether a page closes back into its card on the page under it. */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.closesCard(): Boolean = opens(initialState, targetState)

/**
 * Whether the page changes from one tab to another: from one tab's page to another's, or,
 * [forward], from a page pushed on a tab to another tab, as a place's page to the map.
 */
private fun AnimatedContentTransitionScope<NavBackStackEntry>.switchesTab(forward: Boolean, root: String?): Boolean {
    // The page going was the foot of the stack before the tab took its place.
    val from = tabRouteOf(initialState, initialState.id)?.takeIf { Tab.entries.any { tab -> tab.route == it } || forward }
    val to = tabRouteOf(targetState, root) ?: return false
    return from != to && (from != null || forward)
}

// From tab to tab the page changes at once, as the iOS tab bar's do: the lens carries the motion,
// and a fade would draw both pages offscreen, the page's blur with them, while the new one is
// still being laid out.

/** What a tab's page keeps clear of, the bar and the button over it, whichever page is shown. */
data class TabClearance(val bottom: Dp, val fab: Dp)

// Not static: they change as the bar and the button come and go, often as a page changes,
// and only what reads them need be drawn again then, not every page under them.
private val LocalTabClearance = compositionLocalOf { TabClearance(0.dp, 0.dp) }

// Made once: a composable lambda that returns a value is not remembered for us, and a new
// one given to its static local each time the app is composed would compose every page again.
private val footprintPlaceName: @Composable (cc.hyoban.moments.ledger.Txn) -> String? = { cc.hyoban.moments.footprints.billSpot(it)?.name }

/**
 * Goes to [route] as a page over the one shown, or, when it is the page just under it, back
 * to that, a Moment's trip from the trip's page closing into its card there rather than
 * opening the trip again on top; and nowhere when it is the page shown, from the viewer over it.
 */
private fun NavController.goTo(route: Any) {
    when {
        currentBackStackEntry?.isOf(route) == true -> Unit
        previousBackStackEntry?.isOf(route) == true -> popBackStack()
        else -> navigate(route)
    }
}

/** Whether this is the page of [route]: the same Moment, trip, place or day, whatever card a day grew from. */
private fun NavBackStackEntry.isOf(route: Any): Boolean = when (route) {
    is Moment -> destination.hasRoute(Moment::class) && toRoute<Moment>() == route
    is Trip -> destination.hasRoute(Trip::class) && toRoute<Trip>() == route
    is PlaceMoments -> destination.hasRoute(PlaceMoments::class) && toRoute<PlaceMoments>() == route
    is Day -> destination.hasRoute(Day::class) && toRoute<Day>().date == route.date
    else -> false
}

/** The navigator name of a dialog destination, which shows over the page under it rather than in its place. */
private const val DIALOG_NAVIGATOR = "dialog"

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
    SyncSettings, BackupSettings, ServiceSettings, UpdateSettings, Imports, SideKeySettings, CameraSettings, GalleryAlbums, Items, Homes, AlignTimes, Changes, is Things -> Preferences
    // The plugins' own pages are 我's.
    else -> if (cc.hyoban.moments.plugins.Plugins.registry.all(cc.hyoban.moments.plugins.Points.pages).any { it.owns(route) }) Preferences else Feed
}

/** The link that opens 初次打开 again. */
private const val ONBOARDING_HOST = "onboarding"

/** The page a link opens, `moments://moment/{uid}` and the rest; null for one the app has no page for. */

fun routeOf(link: Uri): Any? {
    if (link.scheme != DEEP_LINK_SCHEME) return null
    val id = link.pathSegments.firstOrNull()
    return when (link.host) {
        "moments" -> Feed
        "map" -> Atlas
        "album" -> Album
        // The trips are listed in the map's sheet.
        "trips" -> Atlas
        "settings" -> Preferences
        "sync" -> SyncSettings
        "backup" -> BackupSettings
        "services" -> ServiceSettings
        "updates" -> UpdateSettings
        "import" -> Imports
        "items" -> Items
        "homes" -> Homes
        "align-times" -> AlignTimes
        "side-key" -> SideKeySettings
        "camera" -> CameraSettings
        "albums" -> GalleryAlbums
        "new" -> NewMoment()
        "edit" -> id?.let(::EditMoment)
        "changes" -> Changes
        "search" -> Search
        "moment" -> id?.let(::Moment)
        "trip" -> id?.let(::Trip)
        "play" -> id?.let(::TripPlay)
        "trip-edit" -> TripEdit(id)
        "day" -> id?.let(::Day)
        "place" -> id?.let(::PlaceMoments)
        // The modules' own pages, while they are on (Plugins.allowedRoute).
        else -> Plugins.routeOf(AppLink(link.host ?: return null, id, link::getQueryParameter))
    }
}

/** The app's navigation, for a page to tell what it was opened from. */
private val LocalNavController = staticCompositionLocalOf<NavController?> { null }

/** The whole back stack, which navigation keeps to itself: no public API lists the entries under the one shown. */
private val NavController.backStack: StateFlow<List<NavBackStackEntry>>
    @SuppressLint("RestrictedApi") get() = currentBackStack

/** A page, with what the tabs cover of it when it is a tab's. */
internal inline fun <reified T : Any> NavGraphBuilder.screen(noinline content: @Composable (NavBackStackEntry) -> Unit) {
    composable<T> { entry -> ScreenFrame(this, entry, content) }
}

/** A page as [screen] draws it: clear of the tabs when it is a tab's, in its navigation's motion. */
@Composable
internal fun ScreenFrame(scope: androidx.compose.animation.AnimatedContentScope, entry: NavBackStackEntry, content: @Composable (NavBackStackEntry) -> Unit) {
    // The foot of the stack as navigation holds it now: the stack the app collects catches up a
    // frame later, and a menu page just chosen would be drawn for that frame as a pushed one.
    val tabRoute = tabRouteOf(entry, LocalNavController.current?.rootId)
    val kept = LocalKeptTabs.current
    if (kept != null && tabRoute != null && tabRoute != Atlas) {
        // A tab's page is drawn by the kept layer behind the NavHost: its place here hands it
        // what it was opened for, and the motion its cards grow out of while it is in sight.
        DisposableEffect(kept, tabRoute, entry, scope) {
            val tab = kept.of(tabRoute)
            tab.entry = entry
            tab.content = content
            tab.scope = scope
            onDispose { if (tab.scope === scope) tab.scope = null }
        }
        // Its place dims the kept page under it while back is previewed over it.
        val gesture = LocalBackGesture.current
        if (gesture != null) Box(Modifier.fillMaxSize().backPreview(gesture, entry.id))
        return
    }
    val tab = tabRoute != null
    val room = LocalTabClearance.current
    val gesture = LocalBackGesture.current
    CompositionLocalProvider(
        LocalNavAnimatedScope provides scope,
        LocalBottomClearance provides if (tab) room.bottom else 0.dp,
        LocalFabClearance provides if (tab) room.fab else 0.dp,
    ) {
        if (gesture == null) {
            content(entry)
        } else {
            // A tab's own page has no back of its own to swipe to: back leaves the app.
            val swipe = if (tab) Modifier else LocalBackSwipe.current
            Box(Modifier.fillMaxSize().backPreview(gesture, entry.id).then(swipe)) { content(entry) }
        }
    }
}

/** Back by a swipe across a pushed page, from the app. */
private val LocalBackSwipe = staticCompositionLocalOf<Modifier> { Modifier }

/** The back gesture the pages preview, from the app. */
private val LocalBackGesture = staticCompositionLocalOf<BackGesture?> { null }

/**
 * A tab's page kept composed behind navigation: the entry it was last opened for, how it draws,
 * the motion of its place in the NavHost while that is in sight, and its own tabs-hidden and
 * snackbar lift, which the app takes only while it is the tab shown.
 */
@Stable
private class KeptTab {
    var entry by mutableStateOf<NavBackStackEntry?>(null)
    var content by mutableStateOf<(@Composable (NavBackStackEntry) -> Unit)?>(null)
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
private fun KeptTabsLayer(kept: KeptTabs, shown: Any?, active: Any?, clearance: TabClearance, slide: TabSlide) {
    val routes = kept.order.toList()
    Layout(
        content = {
            routes.forEach { route ->
                key(route) {
                    Box(Modifier.fillMaxSize()) {
                        val tab = kept.byRoute[route]
                        val entry = tab?.entry
                        val content = tab?.content
                        // Back for the tab on top only: the pages out of sight, or under a pushed
                        // page, keep what they would take back for, muted by a dispatcher of their own.
                        val back = rememberNavigationEventDispatcherOwner(enabled = route == active)
                        if (tab != null && entry != null && content != null) {
                            CompositionLocalProvider(
                                cc.hyoban.moments.ui.components.LocalTabRoot provides route.takeIf { r -> Tab.entries.none { it.route == r } },
                                LocalNavAnimatedScope provides tab.scope,
                                LocalBottomClearance provides clearance.bottom,
                                LocalFabClearance provides clearance.fab,
                                LocalTabsHidden provides tab.tabsHidden,
                                LocalSnackbarLift provides tab.snackbarLift,
                                LocalNavigationEventDispatcherOwner provides back,
                            ) { content(entry) }
                        }
                    }
                }
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        // The tab shown, and while the tabs slide, the pages moving, each where the slide has it.
        val placed = routes.indices.filter { routes[it] == shown || routes[it] == slide.from || routes[it] == slide.to }
            .map { it to measurables[it].measure(constraints) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placed.forEach { (index, placeable) ->
                // Moved as it is drawn, frame by frame, with nothing laid out again.
                placeable.placeWithLayer(0, 0) { translationX = slide.offset(routes[index], size.width) }
            }
        }
    }
}
