package cc.hyoban.moments.ui.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.trips.RideRoute
import cc.hyoban.moments.data.trips.RouteSegment
import cc.hyoban.moments.ui.trips.haversineKm
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AtlasInputs(
    val moments: List<MomentRecord>,
    val places: Map<String, Place>,
    /** The modules' stops at places (the check-ins), as [mapStops] gives them. */
    val stops: List<MapStop>,
    val trips: List<TripRecord>,
    val routes: Map<String, List<RouteSegment>>,
    /** The rides no trip draws, under the trips' routes. */
    val rides: List<RideRoute> = emptyList(),
)

/** Everything the atlas can derive before its first composition. */
data class AtlasPrepared(
    private val inputs: AtlasInputs,
    val byPlace: Map<String, List<MomentRecord>>,
    val stopsByPlace: Map<String, List<MapStop>>,
    val placesWithStops: List<MapPlace>,
    val placesWithoutStops: List<MapPlace>,
    val colorsWithStops: Map<Int, Color>,
    val colorsWithoutStops: Map<Int, Color>,
    val routes: List<MapRoute>,
    val kilometres: Map<String, Double>,
    val mapDataWithStops: AtlasMapData,
    val mapDataWithoutStops: AtlasMapData,
) {
    fun matches(other: AtlasInputs): Boolean =
        inputs.moments === other.moments &&
            inputs.places === other.places &&
            inputs.stops === other.stops &&
            inputs.trips === other.trips &&
            inputs.routes === other.routes &&
            inputs.rides === other.rides
}

/**
 * Starts with the application container, before the atlas is visited, and keeps only the latest
 * complete snapshot. The composable checks source identities before using it, so a late result can
 * never show stale records while a newer snapshot is being prepared.
 */
class AtlasPreparedStore(container: AppContainer, scope: CoroutineScope) {
    private val _value = MutableStateFlow<AtlasPrepared?>(null)
    val value: StateFlow<AtlasPrepared?> = _value.asStateFlow()

    init {
        scope.launch {
            container.repository.loaded.first { it }
            @OptIn(FlowPreview::class)
            combine(
                container.shownMoments,
                container.repository.places,
                mapStops(container),
                container.shownTrips,
                combine(container.tripRoutes, container.rideRoutes, ::Pair),
            ) { moments, places, stops, trips, (routes, rides) -> AtlasInputs(moments, places, stops, trips, routes, rides) }
                .debounce(150L)
                .collectLatest { inputs ->
                    _value.value = withContext(Dispatchers.Default) { prepareAtlas(inputs) }
                }
        }
    }
}

/**
 * The atlas for [inputs]: the store's [prepared] once it is for them. While the store is still
 * working them out the atlas last shown stays, so a change never prepares one on the main thread;
 * only the first, with nothing shown yet and the store not ready, is prepared in its frame.
 */
@Composable
fun rememberAtlas(prepared: AtlasPrepared?, inputs: AtlasInputs): AtlasPrepared {
    var shown by remember { mutableStateOf(prepared?.takeIf { it.matches(inputs) } ?: prepareAtlas(inputs)) }
    val ready = prepared?.takeIf { it.matches(inputs) }
    if (ready != null && ready !== shown) SideEffect { shown = ready }
    return ready ?: shown
}

fun prepareAtlas(inputs: AtlasInputs): AtlasPrepared {
    val byPlace = inputs.moments
        .flatMap { moment -> moment.places.distinct().map { it to moment } }
        .groupBy({ it.first }, { it.second })
    val stopsByPlace = inputs.stops.filter { it.place != null }.groupBy { it.place!! }
    val placesWithStops = mapPlaces(byPlace, stopsByPlace, inputs.places)
    val placesWithoutStops = mapPlaces(byPlace, emptyMap(), inputs.places)
    val routes = inputs.trips
        .sortedByDescending { it.start }
        .mapNotNull { trip -> inputs.routes[trip.id]?.let { MapRoute(trip.id, it, yearOf(trip.start), yearOf(trip.end)) } } +
        // In the year each arrived in.
        inputs.rides.sortedByDescending { it.end }.map { MapRoute(it.id, it.segments, yearOf(it.end), ride = true) }
    val kilometres = routes.filterNot { it.ride }.associate { route ->
        route.id to route.segments.sumOf { segment ->
            segment.line.zipWithNext { (lng1, lat1), (lng2, lat2) ->
                haversineKm(lat1, lng1, lat2, lng2)
            }.sum()
        }
    }
    val colorsWithStops = yearColors(placesWithStops.map(MapPlace::firstYear))
    val colorsWithoutStops = yearColors(placesWithoutStops.map(MapPlace::firstYear))
    val routeGeo = routeData(routes)
    return AtlasPrepared(
        inputs = inputs,
        byPlace = byPlace,
        stopsByPlace = stopsByPlace,
        placesWithStops = placesWithStops,
        placesWithoutStops = placesWithoutStops,
        colorsWithStops = colorsWithStops,
        colorsWithoutStops = colorsWithoutStops,
        routes = routes,
        kilometres = kilometres,
        mapDataWithStops = prepareAtlasMapData(placesWithStops, routes, colorsWithStops, routeGeo),
        mapDataWithoutStops = prepareAtlasMapData(placesWithoutStops, routes, colorsWithoutStops, routeGeo),
    )
}

private fun mapPlaces(
    moments: Map<String, List<MomentRecord>>,
    stops: Map<String, List<MapStop>>,
    places: Map<String, Place>,
): List<MapPlace> = (moments.keys + stops.keys).mapNotNull { id ->
    val here = moments[id].orEmpty()
    val visits = stops[id].orEmpty()
    val years = here.map { yearOf(it.occurredAt) } + visits.map { yearOf(it.at) }
    places[id]?.let {
        MapPlace(
            id, it, here.size + visits.size, years.min(), newestPhoto(here), years.toSet(),
            momentDays = here.map { moment -> dayOf(moment.occurredAt) },
            stopDays = visits.map { visit -> dayOf(visit.at) },
        )
    }
}

/**
 * The newest still taken at a place, as the site draws it: the first photo or video of its
 * newest Moment that has one, leaving out those kept for the record rather than to be shown.
 */
private fun newestPhoto(moments: List<MomentRecord>): MomentMedia? = moments
    .sortedByDescending { it.occurredAt }
    .firstNotNullOfOrNull { moment -> moment.media.firstOrNull { it.utility != true } }
