package cc.hyoban.moments.ui.map

import cc.hyoban.moments.data.trips.tripOf

import cc.hyoban.moments.data.trips.momentsOf
import cc.hyoban.moments.data.trips.isInTrip
import cc.hyoban.moments.data.trips.epochOf

import androidx.compose.ui.text.withStyle
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.strong
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.picker.PhotoLayerSheet
import cc.hyoban.moments.ui.theme.tokens
import cc.hyoban.moments.ui.design.Spinner
import cc.hyoban.moments.ui.format.daysBetween
import androidx.compose.foundation.lazy.items
import cc.hyoban.moments.data.trips.coversOf
import cc.hyoban.moments.data.trips.TripDiscovery
import cc.hyoban.moments.data.trips.TripSuggestion
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberCoroutineScope
import cc.hyoban.moments.data.spec.Visibility
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import cc.hyoban.moments.ui.LocalSettings
import androidx.compose.foundation.layout.wrapContentHeight
import cc.hyoban.moments.ui.design.BottomSheetScaffold
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.LocalContentColor
import cc.hyoban.moments.ui.design.AppTheme
import cc.hyoban.moments.ui.design.SheetValue
import cc.hyoban.moments.ui.design.Surface
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.design.rememberBottomSheetScaffoldState
import cc.hyoban.moments.ui.design.rememberStandardBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.footprints.TrackPoint
import cc.hyoban.moments.ui.LocalDevice
import cc.hyoban.moments.ui.components.BackHandler
import cc.hyoban.moments.data.media.MediaUrls
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.ui.Atlas
import cc.hyoban.moments.ui.LocalBottomClearance
import cc.hyoban.moments.ui.LocalRailSpace
import cc.hyoban.moments.ui.components.AppColors
import cc.hyoban.moments.ui.components.READABLE_WIDTH
import cc.hyoban.moments.ui.components.Thumbnail
import cc.hyoban.moments.ui.components.Tooltip
import cc.hyoban.moments.ui.components.sharedCard
import cc.hyoban.moments.ui.components.sideInsetsPadding
import cc.hyoban.moments.ui.feed.placeCounts
import cc.hyoban.moments.ui.format.formatDate
import cc.hyoban.moments.ui.format.formatTime
import cc.hyoban.moments.ui.rememberShowMessage
import cc.hyoban.moments.ui.theme.Corners
import cc.hyoban.moments.ui.theme.ShadowElevation
import cc.hyoban.moments.ui.theme.Space
import cc.hyoban.moments.ui.theme.SurfaceLevel
import cc.hyoban.moments.ui.theme.dividerColor
import cc.hyoban.moments.ui.theme.fill
import kotlinx.coroutines.flow.drop
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.ui.design.AssistChip
import cc.hyoban.moments.ui.design.IconButton
import cc.hyoban.moments.ui.design.minimumInteractiveComponentSize
import cc.hyoban.moments.ui.theme.cardBorder
import java.time.LocalDate
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.Points
import cc.hyoban.moments.ui.StayAt
import cc.hyoban.moments.ui.components.isExpandedWidth
import cc.hyoban.moments.ui.components.isLandscape
import cc.hyoban.moments.ui.design.LocalDesktop
import cc.hyoban.moments.ui.picker.rememberPhotoLayer
import androidx.compose.ui.text.buildAnnotatedString

/**
 * The device's footprints as the atlas draws them, from its own store and panel: [drawing] on the
 * map, the part chosen to [frame] once [frameRequested], [open] for its panel, and whether the
 * device is [recording]. A device that records none gives none, and the atlas leaves them out.
 */
data class AtlasFootprintsOnMap(
    val drawing: AtlasFootprints,
    val frame: List<TrackPoint>,
    val frameRequested: Boolean,
    val onFramed: () -> Unit,
    val open: () -> Unit,
    val recording: Boolean,
    /** A stay on the map tapped, by its start. */
    val openStay: (Long) -> Unit = {},
    /** The footprints are being looked at, the routes and places stepping back behind them. */
    val looking: Boolean = false,
    /** Done looking at them: a place, a route or the map itself tapped. */
    val stopLooking: () -> Unit = {},
    /** The days with footprints, and the trips recorded, for their time's sheet. */
    val days: Set<LocalDate> = emptySet(),
    val trips: List<Pair<String, String>> = emptyList(),
)

private val NoFootprints = AtlasFootprints()

/**
 * Where what a module draws over the atlas leads: to a page ([navigate], its settings), to write
 * at a stay tapped ([writeAt]), or to a stop of a module's own kept over it ([openStop]).
 */
class MapOverlayActions(
    val navigate: (Any) -> Unit = {},
    val writeAt: (StayAt) -> Unit = {},
    val openStop: (String) -> Unit = {},
)

/** What another page shows on the map tab: a place, with its panel up, or a trip's route, lifted with its card. */
sealed interface MapFocus {
    data class Place(val id: String) : MapFocus

    data class Trip(val id: String) : MapFocus
}

/**
 * The map tab, as the site's map: every place the Moments name, coloured by the year of
 * its first Moment, and every trip's route. Tap a place for its Moments in a panel, from which a map app shows the way there; tap a
 * route to lift it, its card floating over the panel to open or play it. A place or a trip
 * shown on it from its page, [focus], is chosen and flown to, then let go with [onFocused].
 */
@Composable
fun MapScreen(
    container: AppContainer,
    onMoment: (String) -> Unit,
    onPlace: (String) -> Unit,
    onTrip: (String) -> Unit,
    onPlay: (String) -> Unit = {},
    onSearch: () -> Unit = {},
    focus: MapFocus? = null,
    onFocused: () -> Unit = {},
    overlay: MapOverlayActions = MapOverlayActions(),
    /** 新建旅程 in the trips' heading; null where it floats over the tab instead, as on the phone. */
    onNewTrip: (() -> Unit)? = null,
    onSuggestedTrip: (TripSuggestion) -> Unit = {},
    /** A new Moment with the photos chosen on the map, which the container offers it. */
    onWrite: () -> Unit = {},
    modifier: Modifier = Modifier,
    // Read only where it is needed, so the map covered by another tab is not composed again.
    active: () -> Boolean = { true },
) {
    // What a plugin draws over the atlas and its panel (the phone's footprints), or nothing.
    val content: @Composable (AtlasFootprintsOnMap?) -> Unit = { footprints ->
        MapContent(container, onMoment, onPlace, onTrip, onPlay, onSearch, focus, onFocused, footprints, onNewTrip, onSuggestedTrip, onWrite, modifier, active)
    }
    val drawn = Plugins.registry.all(Points.mapOverlays).firstOrNull()
    if (drawn == null) content(null) else drawn.Overlay(container, overlay, content)
}

@Composable
private fun MapContent(
    container: AppContainer,
    onMoment: (String) -> Unit,
    onPlace: (String) -> Unit,
    onTrip: (String) -> Unit,
    onPlay: (String) -> Unit,
    onSearch: () -> Unit,
    focus: MapFocus?,
    onFocused: () -> Unit,
    footprints: AtlasFootprintsOnMap?,
    onNewTrip: (() -> Unit)?,
    onSuggestedTrip: (TripSuggestion) -> Unit,
    onWrite: () -> Unit,
    modifier: Modifier,
    active: () -> Boolean,
) {
    val moments by container.shownMoments.collectAsStateWithLifecycle()
    val places by container.repository.places.collectAsStateWithLifecycle()
    val trips by container.shownTrips.collectAsStateWithLifecycle()
    val routes by container.tripRoutes.collectAsStateWithLifecycle()
    val rides by container.rideRoutes.collectAsStateWithLifecycle()
    // The check-ins alone at each place, an import's waiting to be published among them.
    val stops by mapStops(container).collectAsStateWithLifecycle()
    val prepared by container.atlasPrepared.value.collectAsStateWithLifecycle()
    val inputs = remember(moments, places, stops, trips, routes, rides) { AtlasInputs(moments, places, stops, trips, routes, rides) }
    val atlas = rememberAtlas(prepared, inputs)
    val settings = LocalSettings.current
    // The check-ins' places among the places while 签到 is on and the layers menu keeps them.
    val stopsOn = Plugins.hasLayer(settings, TimedLayer.STOPS, shown = true)
    val byPlace = atlas.byPlace
    val stopsByPlace = if (stopsOn) atlas.stopsByPlace else emptyMap()
    val footprintsOn = footprints != null && Plugins.dayTracks(container) { settings.isOn(it) } != null
    // 地图's photos (09 地图的照片): the gallery's and the NAS's that know where they were taken,
    // read only while they are shown.
    val photoLayer = if (settings.mapPhotos) rememberPhotoLayer(container, onWrite) else null
    val mapPlaces = if (stopsOn) atlas.placesWithStops else atlas.placesWithoutStops
    val colors = if (stopsOn) atlas.colorsWithStops else atlas.colorsWithoutStops
    val mapRoutes = atlas.routes
    val kilometres = atlas.kilometres
    val mapData = if (stopsOn) atlas.mapDataWithStops else atlas.mapDataWithoutStops
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var highlighted by rememberSaveable { mutableStateOf<String?>(null) }
    // Each layer's time (09 地图的时间), and what it keeps on the map: the places, the trips and
    // their list, the photos, the cities the fog lights.
    val times = remember(settings) { MapTimes(settings) }
    val sharedTime = times.shared
    val kept = remember(mapPlaces, trips, rides, stopsOn, sharedTime, TimedLayer.entries.map { times.own(it) }) {
        keptIn(times::of, mapPlaces, trips, stopsOn, moments = settings.mapPlaces, rides = rides)
    }
    val recordDays = remember(mapPlaces) { mapPlaces.flatMapTo(HashSet()) { it.momentDays + it.stopDays } }
    val inTime: (String) -> Boolean = { id -> kept.trips == null || id in kept.trips }
    // What the time leaves off the map lets go: a place open, a route lifted.
    LaunchedEffect(kept) {
        if (selected != null && kept.places?.contains(selected) == false) selected = null
        if (highlighted != null && !inTime(highlighted!!)) highlighted = null
    }

    // The fog of war: the cities read from the app's assets the first time it's turned on or a
    // 可能的旅程 is named, and those a Moment was written in, the phone's own among them, lit.
    val device = LocalDevice.current
    var fogRegions by remember { mutableStateOf<List<FogRegion>?>(null) }
    val readRegions = suspend { container.cityRegions().also { fogRegions = it } }
    // 可能的旅程: worked out off the main thread as the records change, between the check-ins at
    // the places chosen as home, each named after the cities the fog's regions find it went to,
    // the dismissed left out.
    val entries by container.repository.entries.collectAsStateWithLifecycle()
    val homes = settings.homes
    val discovered by produceState(emptyList<TripSuggestion>(), moments, entries, places, trips, homes) {
        val sightings = withContext(Dispatchers.Default) { TripDiscovery.sightingsOf(moments, entries.values, places) }
        if (sightings.isEmpty() || homes.isEmpty()) {
            value = emptyList()
            return@produceState
        }
        val regions = readRegions()
        value = withContext(Dispatchers.Default) {
            TripDiscovery.discover(
                sightings,
                trips,
                homes = homes.mapNotNull { id -> places[id]?.let { id to it } }.toMap(),
                cityAt = { lat, lng -> regionAt(regions, lng, lat)?.name },
            )
        }
    }
    // Those added gone at once, and any a trip now holds, before the next working out catches up.
    var added by remember { mutableStateOf(emptySet<String>()) }
    var addedAt by remember { mutableLongStateOf(0L) }
    val suggestions = remember(discovered, settings.dismissedTrips, added, trips) {
        discovered.filter { suggestion ->
            suggestion.key !in settings.dismissedTrips && suggestion.key !in added &&
                trips.none { it.start <= suggestion.end && it.end >= suggestion.start }
        }
    }
    // What the map is asked: to locate, to turn to north, and each fog toggle swept rather than
    // set; a toggle while one sweeps turns it around.
    val commands = remember { AtlasMapCommands() }
    LaunchedEffect(settings.mapFog) {
        if (settings.mapFog) readRegions()
    }
    val fog by produceState<FogOfWar?>(null, fogRegions, kept.fogPlaces, settings.mapFog) {
        if (!settings.mapFog) return@produceState
        val regions = fogRegions ?: return@produceState
        value = withContext(Dispatchers.Default) {
            buildFogOfWar(regions, kept.fogPlaces.map { it.place.longitude to it.place.latitude }, kept.fogPlaces.map { it.count })
        }
    }

    // A trip shown from its page is lifted from the map's first frame, its card already up for
    // the page to shrink into, as going back from the trip into its card does.
    val lifted = (focus as? MapFocus.Trip)?.id ?: highlighted
    // A trip lifted keeps only its own places beside its route, as the site's does: those of its
    // Moments, and of the modules' stops (its check-ins) while their layer is on.
    val tripPlaces = remember(lifted, trips, moments, stops, stopsOn) {
        trips.firstOrNull { it.id == lifted }?.let { trip ->
            val fromMoments = momentsOf(trip, moments, trips).flatMap { it.places }
            // A stop is the trip's as a Moment with no trip named is: the first whose time it falls in.
            val fromStops = if (stopsOn) stops.filter { it.at.take(10) in trip.start..trip.end }
                .filter { stop -> trips.firstOrNull { isInTrip(it, stop.at) }?.id == trip.id }.mapNotNull { it.place } else emptyList()
            (fromMoments + fromStops).toSet()
        }
    }
    MapBack({ active() && lifted != null }) { highlighted = null }
    LaunchedEffect(focus) {
        when (focus) {
            // Shown from its page, a place or trip its layer's time leaves off brings every time back.
            is MapFocus.Place -> {
                highlighted = null
                selected = focus.id
                if (kept.places?.contains(focus.id) == false) {
                    times.setShared(MapTime.All)
                    times.setOwn(TimedLayer.PLACES, null)
                    times.setOwn(TimedLayer.STOPS, null)
                }
            }
            is MapFocus.Trip -> {
                selected = null
                highlighted = focus.id
                if (!inTime(focus.id)) {
                    times.setShared(MapTime.All)
                    times.setOwn(TimedLayer.ROUTES, null)
                }
            }
            null -> Unit
        }
    }

    // Locating: each request asks for the place once more; a ring turns while it waits.
    val show = rememberShowMessage()
    val scope = rememberCoroutineScope()
    // Which way the map is turned.
    var bearing by remember { mutableDoubleStateOf(0.0) }
    var locating by remember { mutableStateOf(false) }
    val startLocating: () -> Unit = {
        locating = true
        commands.locate()
    }
    // The phone asks with the sheet first (PermissionSheet), as it does everywhere it locates.
    val permission = device.rememberLocationAsk { granted ->
        if (granted) startLocating() else show(textOf(Res.string.error_location_permission))
    }
    val requestLocate: () -> Unit = { permission() }

    // On a wide window the panel is a column standing at the start, the map beside it (L01); on a
    // phone on its side, a card floating beside the tabs instead, the map round it (H09).
    val expanded = isExpandedWidth()
    val wide = expanded || isLandscape()
    val floatingPanel = !expanded
    // A desktop's trips column is the design's 300 (D09).
    val panelWidth = if (floatingPanel) FLOATING_PANEL else if (LocalDesktop.current) DESKTOP_PANEL else WIDE_PANEL
    // On a phone on its side the card can shrink to a round button at its corner, the map round
    // it; a place opened brings the card back while it's open.
    val collapsed = floatingPanel && settings.mapTripsFolded && selected == null
    // How much of the map's start the panel takes.
    val panelSpace = if (collapsed) PANEL_BUTTON else panelWidth
    val railed = wide
    val rail = LocalRailSpace.current
    val clearance = LocalBottomClearance.current
    val toggleFog: () -> Unit = {
        commands.sweepFog()
        settings.mapFog = !settings.mapFog
    }
    val openFootprints: () -> Unit = { selected = null; highlighted = null; footprints?.open?.invoke() }
    val shownFog = fog.takeIf { settings.mapFog }
    val footprintsShown = footprintsOn && settings.mapFootprints
    val atlasFootprints = footprints?.drawing?.takeIf { footprintsShown } ?: NoFootprints
    val layers = atlasLayers(settings, footprints = footprintsOn, toggleFog = toggleFog)

    // With 地点 off, only the check-ins' places, and the one open; with 地点照片 off, balloons.
    // In a time, each place as the time sees it: coloured and counted by its records there alone.
    val timedPlaces = remember(mapPlaces, kept) { kept.placesIn(mapPlaces) }
    val drawnPlaces = remember(timedPlaces, settings.mapPlaces, settings.mapPlacePhotos, stopsOn, selected) {
        layerPlaces(timedPlaces, settings.mapPlaces, stopsOn, selected, settings.mapPlacePhotos)
    }
    val sheetState = rememberStandardBottomSheetState(initialValue = SheetValue.PartiallyExpanded, skipHiddenState = false)
    var screenHeight by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.getTop(density)
    Box(modifier.fillMaxSize().onSizeChanged { screenHeight = it.height }) {
        SharedAtlasMap(
            drawnPlaces ?: timedPlaces,
            colors,
            mapRoutes,
            selected,
            lifted,
            onPlace = { selected = it; footprints?.stopLooking?.invoke() },
            onRoute = { highlighted = it; footprints?.stopLooking?.invoke() },
            // A tap on nothing closes the place panel, and lets the footprints go back among the rest.
            onEmptyTap = { selected = null; footprints?.stopLooking?.invoke() },
            onTrip = onTrip,
            prepared = mapData.takeIf { drawnPlaces == null },
            mediaUrls = container.mediaUrls,
            balloons = !settings.mapPlacePhotos,
            modifier = Modifier.fillMaxSize(),
            commands = commands,
            onBearing = { bearing = it },
            footprints = atlasFootprints,
            footprintFrame = footprints?.frame.orEmpty(),
            frameFootprints = footprints?.frameRequested == true,
            onFootprintsFramed = { footprints?.onFramed?.invoke() },
            onFootprint = openFootprints,
            onFootprintStay = { start -> selected = null; highlighted = null; footprints?.openStay?.invoke(start) },
            tab = Atlas,
            focusedPlace = (focus as? MapFocus.Place)?.id,
            focusedTrip = (focus as? MapFocus.Trip)?.id,
            onFocused = onFocused,
            fog = shownFog,
            fogRegions = fogRegions.orEmpty(),
            showRoutes = settings.mapRoutes,
            onlyPlaces = tripPlaces,
            recede = footprintsShown && footprints?.looking == true && lifted == null && selected == null,
            onLocated = { found ->
                locating = false
                if (!found) show(textOf(Res.string.error_location))
            },
            panel = if (wide) panelSpace + Space.m else 0.dp,
            time = sharedTime.takeUnless { it == MapTime.All }?.encode(),
            keptPlaces = kept.places,
            keptTrips = kept.trips,
            photoDays = kept.photoDays,
            photos = photoLayer?.places,
        )
        // At the top: the search and the layers' button on one line, the legend under them and,
        // while the fog is on, how much of it is lit. On a wide window the search is the panel's
        // and the rest stands over the map beside it; on a phone on its side, at the top of the
        // side away from the tabs.
        Column(
            Modifier
                .align(
                    when {
                        else -> Alignment.TopStart
                    },
                )
                .statusBarsPadding().sideInsetsPadding()
                .padding(top = Space.s, start = if (wide) rail.left + panelSpace + MAP_EDGE else MAP_EDGE, end = rail.right + MAP_EDGE),
            verticalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                if (wide) {
                    Box(Modifier.weight(1f)) { TimePills(times, layers) }
                } else {
                    SearchPill(onSearch, Modifier.weight(1f), floating = true)
                }
                LayersButton(layers, times, recordDays, footprints?.days.orEmpty(), footprints?.trips.orEmpty())
            }
            if (!wide) TimePills(times, layers)
            AnimatedVisibility(
                shownFog != null,
                enter = expandVertically(AppTheme.motionScheme.fastSpatialSpec()) + fadeIn(AppTheme.motionScheme.fastEffectsSpec()),
                exit = shrinkVertically(AppTheme.motionScheme.fastSpatialSpec()) + fadeOut(AppTheme.motionScheme.fastEffectsSpec()),
            ) {
                var counted by remember { mutableStateOf(shownFog) }
                if (shownFog != null) counted = shownFog
                counted?.let { FogCount(it) }
            }
        }

        val trip = trips.firstOrNull { it.id == lifted }
        // Turned some way from north, by more than a nudge.
        val turned = bearing.let { minOf(it, 360 - it) } > 0.5
        // On a wide window, how far the buttons and the card stand from the foot of the map.
        val foot = Space.l
        // The buttons down the side: the compass while the map is turned, the footprints and
        // where the phone is, 12 above the panel's top as it rises and falls, and over the lifted
        // trip's card while it shows; past the place's half of the screen they fade away. Read as
        // they are placed, so the map's screen isn't composed again every frame they move.
        var card by remember { mutableStateOf(ROUTE_CARD) }
        val lift = animateDpAsState(if (trip != null) card + Space.m - FLOATING_INSET else 0.dp, AppTheme.motionScheme.defaultSpatialSpec(), label = "map buttons")
        val sheetTop: () -> Float? = { sheetState.top.takeUnless { wide || it.isNaN() || screenHeight == 0 }?.plus(statusTop) }
        // Above the resting trips' line on a phone held upright; on a wide window the panel stands
        // beside the map, so only [foot] keeps them off its foot.
        val restingLift: Density.() -> Int = { if (wide) 0 else -(clearance + TRIPS_PEEK).roundToPx() }
        Column(
            Modifier.align(Alignment.BottomEnd).then(if (wide) Modifier.navigationBarsPadding() else Modifier).sideInsetsPadding()
                .padding(end = MAP_EDGE - FLOATING_INSET, bottom = if (wide) foot else Space.m - FLOATING_INSET)
                .offset {
                    val above = sheetTop()?.let { (it - screenHeight).roundToInt() } ?: restingLift()
                    IntOffset(0, above - lift.value.roundToPx())
                }
                .graphicsLayer {
                    val top = sheetTop() ?: return@graphicsLayer
                    // Whole down to the place's panel, gone by the time the panel is a fifth higher.
                    val rest = screenHeight * (1f - PLACE_SHEET_SHARE)
                    alpha = ((top - rest * 0.8f) / (rest * 0.2f)).coerceIn(0f, 1f)
                },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CompassButton(turned, bearing, onClick = commands::turnNorth)
            if (footprintsOn) FootprintsButton(footprints?.recording == true, onClick = openFootprints)
            if (device.hasLocation) LocateButton(locating, onClick = requestLocate)
        }
        // Kept while the card leaves, after the route is let go.
        var shown by remember { mutableStateOf(trip) }
        if (trip != null) shown = trip
        val motion = AppTheme.motionScheme
        AnimatedVisibility(
            trip != null,
            enter = fadeIn(motion.defaultEffectsSpec()) + slideInVertically(motion.defaultSpatialSpec()) { it / 2 },
            exit = fadeOut(motion.defaultEffectsSpec()) + slideOutVertically(motion.defaultSpatialSpec()) { it / 2 },
            // 12 above the panel's top, as the buttons are.
            modifier = Modifier.align(Alignment.BottomCenter).then(if (wide) Modifier.navigationBarsPadding() else Modifier).sideInsetsPadding()
                .padding(start = if (wide) rail.left + panelSpace + MAP_EDGE else MAP_EDGE, end = rail.right + MAP_EDGE, bottom = if (wide) foot else Space.m)
                .offset { IntOffset(0, sheetTop()?.let { (it - screenHeight).roundToInt() } ?: restingLift()) }
                .widthIn(max = READABLE_WIDTH)
                .onSizeChanged { card = with(density) { it.height.toDp() } },
        ) {
            // One route's card giving way to another's as another is lifted.
            Crossfade(shown, animationSpec = motion.fastEffectsSpec(), label = "route card") { card ->
                card?.let {
                    val covers = remember(it, moments) { coversOf(it, moments, trips, limit = 1) }
                    RouteCard(it, covers.firstOrNull(), tripColor(it, colors), kilometres[it.id], container.mediaUrls, onOpen = { onTrip(it.id) }, onPlay = { onPlay(it.id) })
                }
            }
        }
    }

    // The panel at the map's foot: the trips, resting as a line of how many and how far and
    // dragged up to their list; a place chosen, its Moments in it instead, half the screen,
    // dragged up to all of it or down and away, back to the trips. Its handle is the panel's own,
    // tapped or focused as well as dragged. In the app's own window, so a trip or a Moment opened
    // from it grows out of its row.
    MapBack({ active() && selected != null }) { selected = null }
    val scaffold = rememberBottomSheetScaffoldState(bottomSheetState = sheetState)
    LaunchedEffect(selected) { sheetState.partialExpand() }
    // Swiped away, a place is let go and the trips come back; the trips themselves stay resting.
    LaunchedEffect(sheetState) {
        snapshotFlow { sheetState.currentValue }.drop(1).collect {
            if (it == SheetValue.Hidden) {
                if (selected != null) selected = null else sheetState.partialExpand()
            }
        }
    }
    val sheetContent: @Composable () -> Unit = {
        val id = selected
        val place = id?.let { places[it] }
        if (id == null || place == null) {
            TripsSheet(
                trips.filter { inTime(it.id) }, moments, colors, kilometres, container.mediaUrls, bottom = if (wide) Space.l else clearance,
                inCard = wide && floatingPanel,
                onCollapse = if (wide && floatingPanel) ({ settings.mapTripsFolded = true }) else null,
                // Resting, only its title line shows above the tabs; its rows come in as it's drawn up.
                shown = { if (wide) 1f else (sheetState.raised * TRIPS_REVEAL).coerceAtMost(1f) },
                onTrip = onTrip,
                onNew = onNewTrip,
                suggestions = suggestions.filter { kept.routeDays?.let { days -> dayOf(it.start) <= days.endInclusive && dayOf(it.end) >= days.start } != false },
                onSuggestion = onSuggestedTrip,
                onDismiss = { settings.dismissTrip(it.key) },
                // Added in one tap, private, its page there to change it.
                onAdd = { suggestion ->
                    // Once each, however many times it's tapped before it goes, and not the next
                    // one that moves up under the finger as it goes.
                    val now = System.nanoTime() / 1_000_000
                    if (suggestion.key !in added && now - addedAt > ADD_PAUSE_MS) {
                        added = added + suggestion.key
                        addedAt = now
                        scope.launch {
                            container.repository.createTrip(
                                suggestion.name, suggestion.startAt, suggestion.endAt, Visibility.PRIVATE,
                                from = suggestion.from, to = suggestion.to,
                            )
                            show(textOf(Res.string.message_trip_added, suggestion.name))
                        }
                    }
                },
            )
        } else {
            // Only the records in the time, as the map counts them.
            val here = remember(byPlace, id, kept.placeDays) {
                byPlace[id].orEmpty().filter { moment -> kept.placeDays?.let { dayOf(moment.occurredAt) in it } != false }
            }
            val visits = remember(stopsByPlace, id, kept.stopDays) {
                stopsByPlace[id].orEmpty().filter { stop -> kept.stopDays?.let { dayOf(stop.at) in it } != false }
            }
            val years = remember(here, visits) { (here.map { yearOf(it.occurredAt) } + visits.map { yearOf(it.at) }).distinct().sortedDescending() }
            PlaceSheet(
                place, id, here, visits, years, colors, places, container.mediaUrls,
                bottom = if (wide) Space.l else clearance,
                onNavigate = { if (!device.navigateTo(place)) show(textOf(Res.string.no_map_app)) },
                onAll = { selected = null; onPlace(id) },
                onMoment = onMoment,
            )
        }
    }
    if (wide) {
        val panel: @Composable () -> Unit = {
            Column(Modifier.fillMaxHeight().statusBarsPadding().padding(top = if (floatingPanel) Space.m else Space.l)) {
                SearchPill(onSearch, Modifier.padding(horizontal = if (floatingPanel) Space.m else MAP_EDGE).fillMaxWidth(), floating = false)
                Spacer(Modifier.height(if (floatingPanel) Space.m else Space.l))
                sheetContent()
            }
        }
        if (floatingPanel) {
            val motion = AppTheme.motionScheme
            AnimatedContent(
                collapsed,
                Modifier.fillMaxHeight().sideInsetsPadding(WindowInsetsSides.Start).navigationBarsPadding()
                    .padding(start = rail.left, top = Space.m, bottom = Space.m),
                transitionSpec = {
                    (fadeIn(motion.fastEffectsSpec()) + scaleIn(motion.defaultSpatialSpec(), initialScale = 0.6f, transformOrigin = TransformOrigin(0f, 0f)))
                        .togetherWith(fadeOut(motion.fastEffectsSpec()) + scaleOut(motion.defaultSpatialSpec(), targetScale = 0.6f, transformOrigin = TransformOrigin(0f, 0f)))
                },
                contentAlignment = Alignment.TopStart,
                label = "trips card",
            ) { small ->
                if (small) {
                    // Where the card's corner was, under the status bar as the card's top is.
                    MapButton(stringResource(Res.string.trips_unfold), { settings.mapTripsFolded = false }, "trips_unfold", Modifier.statusBarsPadding().offset((-4).dp, (-4).dp)) {
                        Icon(AppIcons.Route, contentDescription = null)
                    }
                } else {
                    Surface(
                        Modifier.fillMaxHeight().width(panelWidth).testTag("map_panel"),
                        shape = AppTheme.shapes.large,
                        color = AppColors.sheet,
                        border = cardBorder(),
                        shadowElevation = ShadowElevation,
                    ) { panel() }
                }
            }
        } else {
            // The column's colour runs to the screen's edge, under the rail and the camera's cutout;
            // its content stands clear of both, as the map's controls beside it do.
            Box(
                Modifier.fillMaxHeight().background(AppColors.sheet).sideInsetsPadding(WindowInsetsSides.Start)
                    .padding(start = rail.left).width(panelWidth).testTag("map_panel"),
            ) { panel() }
        }
        photoLayer?.let { layer -> Box(Modifier.fillMaxSize()) { PhotoLayerSheet(container, layer, onMoment, active) } }
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        BottomSheetScaffold(
            scaffoldState = scaffold,
            // Drawn up to the status bar at most, so the whole sheet's top stays clear of it.
            modifier = Modifier.statusBarsPadding(),
            sheetPeekHeight = if (selected != null) maxHeight * PLACE_SHEET_SHARE else TRIPS_PEEK + clearance,
            sheetContainerColor = AppColors.sheet,
            containerColor = Color.Transparent,
            sheetContent = { sheetContent() },
        ) { }
    }
    photoLayer?.let { layer -> Box(Modifier.fillMaxSize()) { PhotoLayerSheet(container, layer, onMoment, active) } }
}

/** The colour of a trip's year on the map, when a place first visited that year has one. */
private fun tripColor(trip: TripRecord, colors: Map<Int, Color>): Color? = colors[LocalDate.parse(trip.start).year]

/**
 * A place in the map's panel: its pin in its year's colour, its name, how many Moments and in
 * which years, the way there; then its Moments, each its first photo, when and its words, and
 * all of the place at the list's foot, kept clear of the tabs by [bottom].
 */
@Composable
private fun PlaceSheet(
    place: Place,
    id: String,
    here: List<MomentRecord>,
    stops: List<MapStop>,
    years: List<Int>,
    colors: Map<Int, Color>,
    places: Map<String, Place>,
    urls: MediaUrls,
    bottom: Dp,
    onNavigate: () -> Unit,
    onAll: () -> Unit,
    onMoment: (String) -> Unit,
) {
    Column(Modifier.fillMaxHeight()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Space.gutter),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.m),
        ) {
            Icon(AppIcons.Pin, contentDescription = null, tint = colors[years.minOrNull()] ?: tokens.accent)
            Column(Modifier.weight(1f)) {
                Text(place.name, style = AppTheme.typography.title, modifier = Modifier.semantics { heading() })
                Text(
                    (placeCounts(here.size + stops.size) + years.joinToString(textOf(Res.string.separator_list)) { textOf(Res.string.year_item, it) }).joinToString(" "),
                    style = AppTheme.typography.caption,
                    color = tokens.tx2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // The way there beside the name, an action chip handing it to a map app.
            AssistChip(
                onClick = onNavigate,
                label = { Text(stringResource(Res.string.action_navigate_short)) },
                leadingIcon = { Icon(AppIcons.Directions, contentDescription = null, modifier = Modifier.size(18.dp)) },
                modifier = Modifier.testTag("navigate"),
            )
        }
        // Its Moments and the modules' stops (its check-ins) as one, newest first, each its own row.
        val records = remember(here, stops) {
            (here.map { epochOf(it.occurredAt) to (it as Any) } + stops.map { epochOf(it.at) to (it as Any) })
                .sortedByDescending { it.first }.map { it.second }
        }
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(top = Space.l, bottom = Space.l + bottom),
        ) {
            items(records, key = { (it as? MomentRecord)?.uid ?: (it as MapStop).key }, contentType = { it::class }) { record ->
                if (record is MapStop) {
                    record.Row(Modifier.padding(horizontal = Space.gutter))
                    return@items
                }
                val moment = record as MomentRecord
                // It grows into the Moment's page when opened, as a card on a list does.
                Row(
                    Modifier.fillMaxWidth().sharedCard(moment.uid).clickable { onMoment(moment.uid) }
                        .padding(horizontal = Space.gutter, vertical = Space.xs).heightIn(min = 64.dp)
                        .testTag("moment_${moment.uid}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.m),
                ) {
                    val media = moment.media.firstOrNull()
                    if (media != null) {
                        Thumbnail(media, urls, size = 56)
                    } else {
                        Box(Modifier.size(56.dp).background(tokens.fill, AppTheme.shapes.medium))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            listOfNotNull(formatDate(moment.occurredAt), formatTime(moment.occurredAt)).joinToString(" "),
                            style = AppTheme.typography.caption,
                            color = tokens.tx3,
                        )
                        Text(
                            moment.text.ifBlank { moment.places.joinToString(stringResource(Res.string.separator_list)) { places[it]?.name ?: it } },
                            style = AppTheme.typography.body,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            // The place's own page, read on to after its Moments.
            item(key = "all") {
                Row(
                    Modifier.fillMaxWidth().clickable(onClick = onAll).padding(horizontal = Space.gutter).heightIn(min = 56.dp)
                        .testTag("place_$id"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(Res.string.action_see_moments), style = AppTheme.typography.body, modifier = Modifier.weight(1f))
                    Icon(AppIcons.ChevronRight, contentDescription = null, tint = tokens.tx2, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

/** How much of the map's start the trips card's round button takes, shrunk. */
private val PANEL_BUTTON = 44.dp

/** How wide the trips' column is on a wide window. */
private val WIDE_PANEL = 360.dp

/** How quickly the trips' rows come in as the panel is drawn up: whole by a quarter of the way. */
private const val TRIPS_REVEAL = 4f

/** How much of the panel of trips shows while it rests, above the tabs: its handle and its title line. */
private val TRIPS_PEEK = 68.dp

/** How wide the trips' card is on a phone on its side, floating beside the tabs. */
private val FLOATING_PANEL = 320.dp

/** How far the map's controls stand from the screen's edges. */
internal val MAP_EDGE = 16.dp

/** How far a 40 button's 48 target reaches past it on each side. */
private val FLOATING_INSET = 4.dp

/** How much of a portrait map the selected place's sheet keeps. */
private const val PLACE_SHEET_SHARE = 0.55f

/** How long after adding a 可能的旅程 the others' + is still, as the rows move up into its place. */
private const val ADD_PAUSE_MS = 800L

/** How tall the lifted trip's card stands at least, its words on one line. */
private val ROUTE_CARD = 88.dp

/**
 * The trips in the map's panel: a line of how many and how far, which is all that shows while it
 * rests, then a row for each trip, newest first, growing into its page when tapped, and under them
 * the 可能的旅程 the records suggest, each opening a new trip of its days, added or dismissed.
 */
@Composable
private fun TripsSheet(
    trips: List<TripRecord>,
    moments: List<MomentRecord>,
    colors: Map<Int, Color>,
    kilometres: Map<String, Double>,
    urls: MediaUrls,
    bottom: Dp,
    shown: () -> Float,
    onTrip: (String) -> Unit,
    onNew: (() -> Unit)?,
    suggestions: List<TripSuggestion> = emptyList(),
    onSuggestion: (TripSuggestion) -> Unit = {},
    onDismiss: (TripSuggestion) -> Unit = {},
    onAdd: (TripSuggestion) -> Unit = {},
    /** In the card floating beside the tabs on a phone on its side (H09): its title 16 in, its rows 12, their covers 56. */
    inCard: Boolean = false,
    /** Shrinks the card to its round button, where it can. */
    onCollapse: (() -> Unit)? = null,
) {
    val total = remember(kilometres) { kilometres.values.sum() }
    // Hidden while the panel rests, its rows take no taps.
    val open by remember { derivedStateOf { shown() > 0.5f } }
    Column(Modifier.fillMaxHeight()) {
        Row(
            Modifier.fillMaxWidth()
                .padding(horizontal = if (inCard) Space.l else Space.gutter).padding(bottom = if (inCard) Space.xs else Space.s),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Text(stringResource(Res.string.title_trips), style = AppTheme.typography.title, modifier = Modifier.semantics { heading() })
            Text(
                if (trips.isEmpty()) {
                    stringResource(Res.string.trips_none)
                } else {
                    listOfNotNull(
                        pluralStringResource(Res.plurals.count_trips, trips.size, trips.size),
                        total.takeIf { it >= 1 }?.let { stringResource(Res.string.map_km, "%,d".format(it.roundToInt())) },
                    ).joinToString(" ")
                },
                style = AppTheme.typography.caption,
                color = tokens.tx2,
                modifier = Modifier.padding(bottom = 3.dp).weight(1f),
            )
            // Making a trip, there whether or not any are, where it doesn't float over the tab.
            if (onNew != null) IconButton(onClick = onNew, modifier = Modifier.align(Alignment.CenterVertically).testTag("trip_new")) {
                Icon(AppIcons.Plus, contentDescription = stringResource(Res.string.trip_new_title))
            }
            // Shrinking the card to a button toward its corner.
            if (onCollapse != null) {
                IconButton(onClick = onCollapse, modifier = Modifier.align(Alignment.CenterVertically).testTag("trips_fold")) {
                    Icon(AppIcons.Minus, contentDescription = stringResource(Res.string.trips_fold))
                }
            }
        }
        val sortedTrips = remember(trips) { trips.sortedByDescending { it.start } }
        val tripCovers = remember(sortedTrips, moments) {
            val byUid = moments.associateBy { it.uid }
            val byTrip = HashMap<String, MomentMedia>(sortedTrips.size)
            for (trip in sortedTrips) {
                val explicit = trip.covers.firstNotNullOfOrNull { cover ->
                    byUid[cover.moment]?.media?.firstOrNull { it.uid == cover.media }
                }
                if (explicit != null) byTrip[trip.id] = explicit
            }
            if (byTrip.size < sortedTrips.size) {
                for (moment in moments) {
                    val media = moment.media.firstOrNull { it.utility != true } ?: continue
                    val tid = tripOf(moment, sortedTrips)?.id ?: continue
                    if (tid !in byTrip) byTrip[tid] = media
                }
            }
            byTrip
        }
        LazyColumn(
            Modifier.weight(1f).graphicsLayer { alpha = shown() },
            contentPadding = PaddingValues(top = Space.xs, bottom = Space.l + bottom),
        ) {
            items(sortedTrips, key = { it.id }, contentType = { "trip" }) { trip ->
                TripRow(
                    trip, tripCovers[trip.id], tripColor(trip, colors), kilometres[trip.id], urls,
                    coverSize = if (inCard) 56 else 64,
                    modifier = Modifier.fillMaxWidth().clickable(enabled = open) { onTrip(trip.id) }
                        .padding(horizontal = if (inCard) Space.m else Space.gutter, vertical = Space.s).testTag("trip_${trip.id}"),
                ) { Icon(AppIcons.ChevronRight, contentDescription = null, tint = tokens.tx2, modifier = Modifier.size(20.dp)) }
            }
            // Below the trips, after a hairline when there are any; added below them as they're
            // worked out, so the list keeps its place.
            if (suggestions.isNotEmpty()) {
                if (trips.isNotEmpty()) item(key = "suggested_rule", contentType = "divider") {
                    Box(Modifier.padding(horizontal = if (inCard) Space.m else Space.gutter, vertical = Space.s).fillMaxWidth().height(1.dp).background(dividerColor()))
                }
                item(key = "suggested", contentType = "header") {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = if (inCard) Space.l else Space.gutter).padding(top = Space.s, bottom = Space.xs),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(stringResource(Res.string.trips_suggested), style = AppTheme.typography.label, color = tokens.tx2, modifier = Modifier.semantics { heading() })
                    }
                }
                items(suggestions, key = { "suggested_${it.key}" }, contentType = { "suggestion" }) { suggestion ->
                    SuggestionRow(
                        suggestion,
                        coverSize = if (inCard) 56 else 64,
                        modifier = Modifier.fillMaxWidth().clickable(enabled = open) { onSuggestion(suggestion) }
                            .padding(start = if (inCard) Space.m else Space.gutter, end = Space.s).padding(vertical = Space.s).testTag("suggested_${suggestion.start}"),
                        onDismiss = { onDismiss(suggestion) },
                        onAdd = { onAdd(suggestion) },
                    )
                }
            }
        }
    }
}

/**
 * A trip the records suggest, as a trip's row: a suitcase where the cover would be, its name, and
 * when it began, how many days and how many photos (or records, without any), then adding it as
 * it is and dismissing it.
 */
/**
 * Back on the map while its tab is shown, as a lifted route's letting go: the map stays composed
 * behind the pages, where a back of its own would take theirs. [enabled] is read on its own so
 * the tab shown and hidden composes nothing else.
 */
@Composable
internal fun MapBack(enabled: () -> Boolean, onBack: () -> Unit) {
    BackHandler(enabled = enabled(), onBack = onBack)
}

@Composable
private fun SuggestionRow(suggestion: TripSuggestion, coverSize: Int, onDismiss: () -> Unit, onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val days = daysBetween(suggestion.start, suggestion.end)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        Box(Modifier.size(coverSize.dp).background(tokens.fill, AppTheme.shapes.medium), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Luggage, contentDescription = null, tint = tokens.tx2)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(suggestion.name, style = AppTheme.typography.body.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val ongoing = if (suggestion.ongoing) stringResource(Res.string.trip_suggestion_ongoing) else null
            val accent = tokens.accent
            val about = listOf(
                    formatDate(suggestion.start),
                    pluralStringResource(Res.plurals.count_days, days, days),
                    if (suggestion.photos > 0) {
                        pluralStringResource(Res.plurals.count_photos, suggestion.photos, suggestion.photos)
                    } else {
                        pluralStringResource(Res.plurals.count_records, suggestion.records, suggestion.records)
                    },
                ).joinToString(" ")
            // Under way, said first in the accent.
            Text(
                buildAnnotatedString {
                    if (ongoing != null) {
                        withStyle(SpanStyle(color = accent)) { append(ongoing) }
                        append(" ")
                    }
                    append(about)
                },
                style = AppTheme.typography.caption,
                color = tokens.tx2,
            )
        }
        // Under way, it is added once back home and checked in there.
        if (!suggestion.ongoing) IconButton(onClick = onAdd, modifier = Modifier.testTag("add_${suggestion.start}")) {
            Icon(AppIcons.Plus, contentDescription = stringResource(Res.string.trip_suggestion_add, suggestion.name), tint = tokens.tx, modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = onDismiss, modifier = Modifier.testTag("dismiss_${suggestion.start}")) {
            Icon(AppIcons.Close, contentDescription = stringResource(Res.string.trip_suggestion_dismiss, suggestion.name), tint = tokens.tx2, modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * A trip as a row: its cover with its year's dot, its name, and when it began, how many days and
 * how far, then [trailing].
 */
@Composable
private fun TripRow(
    trip: TripRecord,
    cover: MomentMedia?,
    year: Color?,
    km: Double?,
    urls: MediaUrls,
    modifier: Modifier = Modifier,
    coverSize: Int = 64,
    trailing: @Composable RowScope.() -> Unit,
) {
    val days = daysBetween(trip.start, trip.end)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.m)) {
        Box(Modifier.size(coverSize.dp).background(tokens.fill, AppTheme.shapes.medium)) {
            if (cover != null) Thumbnail(cover, urls, size = coverSize)
            if (year != null) {
                Box(
                    Modifier.padding(6.dp).size(10.dp).border(1.5.dp, Color.White, CircleShape).padding(1.5.dp).background(year, CircleShape),
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(trip.title, style = AppTheme.typography.body.strong, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    formatDate(trip.start),
                    pluralStringResource(Res.plurals.count_days, days, days),
                    km?.takeIf { it >= 1 }?.let { stringResource(Res.string.map_km, "%,d".format(it.roundToInt())) },
                ).joinToString(" "),
                style = AppTheme.typography.caption,
                color = tokens.tx2,
            )
        }
        trailing()
    }
}

/** Opens the search: a pill floating over the map, or set into the panel on a wide window. */
@Composable
private fun SearchPill(onClick: () -> Unit, modifier: Modifier = Modifier, floating: Boolean) {
    Surface(
        onClick = onClick,
        shape = Corners.full,
        color = SurfaceLevel.Floating.fill(),
        contentColor = tokens.tx3,
        border = cardBorder(),
        shadowElevation = if (floating) ShadowElevation else 0.dp,
        modifier = modifier.height(44.dp).testTag("map_search"),
    ) {
        Row(
            Modifier.padding(start = Space.m, end = Space.l),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            Icon(AppIcons.Search, contentDescription = null)
            Text(stringResource(Res.string.map_search_hint), style = AppTheme.typography.body, color = tokens.tx3, maxLines = 1)
        }
    }
}

/** A round button floating over the map: a 40 circle on the floating surface with its hairline and shadow, its touch target still 48. */
@Composable
private fun MapButton(
    label: String,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier,
    tint: Color = tokens.tx,
    content: @Composable () -> Unit,
) {
    Tooltip(label) {
        Box(modifier.minimumInteractiveComponentSize().size(48.dp), contentAlignment = Alignment.Center) {
            Surface(
                onClick = onClick, shape = Corners.full, color = SurfaceLevel.Floating.fill(), contentColor = tint,
                border = cardBorder(), shadowElevation = ShadowElevation,
                modifier = Modifier.size(40.dp).semantics { contentDescription = label }.testTag(tag),
            ) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
            }
        }
    }
}

/** Which way north is, shown while the map is [turned]; tapped, the map turns back to it. */
@Composable
private fun CompassButton(turned: Boolean, bearing: Double, onClick: () -> Unit) {
    // Growing along one axis rather than scaling, from the buttons below it.
    val motion = AppTheme.motionScheme
    AnimatedVisibility(
        turned,
        enter = expandVertically(motion.fastSpatialSpec(), expandFrom = Alignment.Bottom) + fadeIn(motion.fastEffectsSpec()),
        exit = shrinkVertically(motion.fastSpatialSpec(), shrinkTowards = Alignment.Bottom) + fadeOut(motion.fastEffectsSpec()),
    ) {
        MapButton(stringResource(Res.string.action_north), onClick, tag = "north", tint = tokens.accent) {
            Icon(AppIcons.Navigation, contentDescription = null, modifier = Modifier.rotate(-bearing.toFloat()))
        }
    }
}

/** Brings the map to where the phone is; a loading indicator while it finds out. */
@Composable
private fun LocateButton(locating: Boolean, onClick: () -> Unit) {
    // Named on the button, so it keeps its name while the indicator stands in for the icon.
    MapButton(stringResource(Res.string.action_locate), onClick = { if (!locating) onClick() }, tag = "locate") {
        Crossfade(locating, animationSpec = AppTheme.motionScheme.fastEffectsSpec(), label = "locating") { busy ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (busy) {
                    Spinner(Modifier.size(24.dp), color = LocalContentColor.current)
                } else {
                    Icon(AppIcons.Locate, contentDescription = null)
                }
            }
        }
    }
}

/** Opens the phone's own footprints; a dot in the accent while it's recording. */
@Composable
private fun FootprintsButton(recording: Boolean, onClick: () -> Unit) {
    val label = if (recording) stringResource(Res.string.footprints_map_recording) else stringResource(Res.string.footprints_title)
    MapButton(label, onClick, tag = "footprints") {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(AppIcons.Footprints, contentDescription = null)
            if (recording) {
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = (-5).dp, y = 5.dp).size(10.dp)
                        .background(SurfaceLevel.Floating.fill(), CircleShape).padding(1.dp).background(tokens.accent, CircleShape),
                )
            }
        }
    }
}

/** Opens the layers menu, where every layer the map draws is switched on and off. */
@Composable
private fun LayersButton(layers: List<MapLayer>, times: MapTimes, days: Set<LocalDate>, footprintDays: Set<LocalDate>, footprintTrips: List<Pair<String, String>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        MapButton(stringResource(Res.string.map_layers), { open = true }, tag = "map_layers") {
            Icon(AppIcons.Layers, contentDescription = null)
        }
        MapLayersMenu(open, { open = false }, layers, times, days, footprintDays, footprintTrips)
    }
}

/** How many cities and provinces the fog leaves lit. */
@Composable
private fun FogCount(fog: FogOfWar) {
    FloatingPill {
        Text(
            stringResource(Res.string.fog_lit, fog.cities, fog.provinces),
            style = AppTheme.typography.caption,
            color = tokens.tx2,
            modifier = Modifier.height(LEGEND_HEIGHT).padding(horizontal = Space.m).wrapContentHeight(),
        )
    }
}

/** How tall the year's pill and the fog's count stand. */
private val LEGEND_HEIGHT = 28.dp

/** A bar floating over the map, at the floating level with its hairline and shadow. */
@Composable
private fun FloatingPill(content: @Composable () -> Unit) {
    Surface(
        shape = Corners.full,
        color = SurfaceLevel.Floating.fill(),
        contentColor = tokens.tx,
        border = cardBorder(),
        shadowElevation = ShadowElevation,
        content = content,
    )
}

/**
 * The times chosen, a pill each under the search while any is: every layer's, and each layer's
 * own with its icon; a pill's close brings every time back, or has its layer follow every layer's.
 * They scroll sideways when they don't fit.
 */
@Composable
internal fun TimePills(times: MapTimes, layers: List<MapLayer>) {
    val shared = times.shared
    val own = layers.mapNotNull { layer -> layer.timed?.let { timed -> times.own(timed)?.let { Triple(layer, timed, it) } } }
    val motion = AppTheme.motionScheme
    AnimatedVisibility(
        shared != MapTime.All || own.isNotEmpty(),
        enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
        exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
    ) {
        // The sideways scroll cuts what it holds off at its sides, so it reaches past them by the
        // pills' shadow, the pills kept where they were.
        Row(
            Modifier
                .layout { measurable, constraints ->
                    val room = (ShadowElevation * 6).roundToPx()
                    val row = measurable.measure(constraints.offset(horizontal = room * 2))
                    layout((row.width - room * 2).coerceAtLeast(0), row.height) { row.place(-room, 0) }
                }
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = ShadowElevation * 6),
            horizontalArrangement = Arrangement.spacedBy(Space.s),
        ) {
            if (shared != MapTime.All) TimePill(null, timeWords(shared), stringResource(Res.string.map_time_all), "time_pill_all") { times.setShared(MapTime.All) }
            own.forEach { (layer, timed, time) ->
                TimePill(layer.icon, timeWords(time), stringResource(Res.string.map_time_clear), "time_pill_${timed.key}") { times.reset(timed) }
            }
        }
    }
}

@Composable
private fun TimePill(icon: ImageVector?, words: String, clear: String, tag: String, onClear: () -> Unit) {
    FloatingPill {
        Row(
            Modifier.height(LEGEND_HEIGHT).padding(start = Space.m).testTag(tag),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (icon != null) Icon(icon, contentDescription = null, tint = tokens.tx2, modifier = Modifier.size(14.dp))
            Text(words, style = AppTheme.typography.caption.strong, color = tokens.tx, maxLines = 1, softWrap = false)
            Box(
                Modifier.fillMaxHeight().clickable(role = Role.Button, onClick = onClear)
                    .semantics { contentDescription = clear }.padding(start = 2.dp, end = Space.m - 2.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(AppIcons.Close, contentDescription = null, tint = tokens.tx2, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** The lifted route's trip, a card floating over the panel: opened by a tap, played by its button. */
@Composable
private fun RouteCard(trip: TripRecord, cover: MomentMedia?, year: Color?, km: Double?, urls: MediaUrls, onOpen: () -> Unit, onPlay: () -> Unit) {
    Surface(
        onClick = onOpen,
        shape = AppTheme.shapes.large,
        color = SurfaceLevel.Floating.fill(),
        border = cardBorder(),
        shadowElevation = ShadowElevation,
        modifier = Modifier.fillMaxWidth().heightIn(min = ROUTE_CARD).testTag("trip_${trip.id}"),
    ) {
        TripRow(trip, cover, year, km, urls, Modifier.fillMaxWidth().padding(start = Space.m, end = Space.xs, top = Space.m, bottom = Space.m)) {
            val label = stringResource(Res.string.action_play_trip)
            IconButton(onClick = onPlay, modifier = Modifier.semantics { contentDescription = label }.testTag("play_${trip.id}")) {
                Icon(AppIcons.Play, contentDescription = null, tint = tokens.tx, modifier = Modifier.size(20.dp))
            }
        }
    }
}

/** The map's trips column on a desktop (D09). */
private val DESKTOP_PANEL = 300.dp
