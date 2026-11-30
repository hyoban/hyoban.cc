package cc.hyoban.moments.ui

import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cc.hyoban.moments.Settings
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.trips.tripOf
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

// What the app's shell hands down to its pages, on every device.

/** Where the app reads from, for what draws without the container at hand, as the map. */
val LocalSettings = staticCompositionLocalOf<Settings> { error("No settings provided") }

/**
 * What a Moment's card offers from its menu beyond what it holds itself: editing, when the
 * Moment can be, and going to its places, its trip and its day, read from the app's [places]
 * and [tripOf].
 */
class MomentActions(
    val canEdit: (String) -> Boolean,
    val onEdit: (String) -> Unit,
    val places: () -> Map<String, Place>,
    val tripOf: (MomentRecord) -> TripRecord?,
    val onPlace: (String) -> Unit,
    val onTrip: (String) -> Unit,
    val onDay: (String) -> Unit,
    /** Whether a route is the page shown, which the menu needn't lead to. */
    val isHere: (Any) -> Boolean,
)

/** The app's [MomentActions], for the cards of any list; none where the app doesn't give them. */
val LocalMomentActions = staticCompositionLocalOf<MomentActions?> { null }

/** The tabs tapped again while chosen, each as its route: [Feed], [Atlas] or [Preferences]. */
val LocalTabReselects = staticCompositionLocalOf<SharedFlow<Any>> { MutableSharedFlow() }

/** Runs [action] each time the tab of [route] is tapped again while its page is shown; nothing without a [route]. */
@Composable
fun OnTabReselect(route: Any?, action: suspend () -> Unit) {
    val taps = LocalTabReselects.current
    val current by rememberUpdatedState(action)
    LaunchedEffect(taps, route) {
        if (route != null) taps.collect { if (it == route) current() }
    }
}

/** How much of the bottom the navigation bar covers on a tab screen, to leave clear under a list's last item. */
val LocalBottomClearance = compositionLocalOf { 0.dp }

/** How much more the tab's floating action button covers above the bar, for a list or a card to keep clear of. */
val LocalFabClearance = compositionLocalOf { 0.dp }

/**
 * How far a page's own controls at its foot lift the snackbar, which a page sets while it is
 * shown, as Material 3 nudges a snackbar above a toolbar rather than over it.
 */
val LocalSnackbarLift = staticCompositionLocalOf<MutableState<Dp>> { mutableStateOf(0.dp) }

/** Material 3's snackbars for the whole app, rather than toasts: one host, above the tabs. */
val LocalMessages = staticCompositionLocalOf { SnackbarHostState() }

/** Shows a message as a snackbar from a tap or a callback, the one before it making way. */
@Composable
fun rememberShowMessage(): (String) -> Unit {
    val host = LocalMessages.current
    val scope = rememberCoroutineScope()
    return remember(host, scope) {
        { text ->
            scope.launch {
                host.currentSnackbarData?.dismiss()
                host.showSnackbar(text)
            }
        }
    }
}

/** Whether a tab's page has folded the floating tabs away as it scrolls on; the app brings them back as the page is left. */
val LocalTabsHidden = staticCompositionLocalOf { mutableStateOf(false) }

/** A tab screen's floating action button, which that screen fills in and clears, and the app places. */
val LocalNavAccessory = staticCompositionLocalOf<MutableState<(@Composable () -> Unit)?>> { mutableStateOf(null) }
