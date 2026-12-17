package cc.hyoban.moments.ui.trips

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.local.fix
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.trips.Way
import cc.hyoban.moments.data.trips.inferWay
import cc.hyoban.moments.data.trips.isInTrip
import cc.hyoban.moments.footprints.TrackSelection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import cc.hyoban.moments.res.*
import cc.hyoban.moments.ui.design.AppIcons
import cc.hyoban.moments.ui.design.DropdownMenuItem
import cc.hyoban.moments.ui.design.HorizontalDivider
import cc.hyoban.moments.ui.design.Icon
import cc.hyoban.moments.ui.design.Text
import cc.hyoban.moments.ui.feed.RecordLine
import cc.hyoban.moments.ui.feed.WayBubble
import cc.hyoban.moments.ui.feed.WayRow
import cc.hyoban.moments.ui.feed.trackTime
import cc.hyoban.moments.ui.theme.tokens
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.graphics.vector.ImageVector
import cc.hyoban.moments.data.trips.Routers
import cc.hyoban.moments.data.trips.measureWay
import cc.hyoban.moments.footprints.Footprints
import cc.hyoban.moments.plugins.Plugins
import cc.hyoban.moments.plugins.Points
import cc.hyoban.moments.data.spec.Entries
import kotlinx.serialization.json.JsonObject
import cc.hyoban.moments.ui.LocalSettings
import cc.hyoban.moments.ui.compose.formatDistance
import cc.hyoban.moments.ui.compose.keptEntry

// The ways between a timeline's stops, drawn over each as TripLegLine: on a trip's page and on the
// timeline alike, each as its trip notes it, else as its record says, else as the footprints kept
// on this device say, worked out only for the ways in sight and never written down.

/** What the footprints said of a way gone, how and how long and far, by leg and what was kept, bounded in memory. */
private object GoneWays {
    private const val MAX_ENTRIES = 400
    private val cache = object : LinkedHashMap<String, Pair<Way?, Routers.Travel?>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Way?, Routers.Travel?>>?): Boolean =
            size > MAX_ENTRIES
    }

    @Synchronized fun get(key: String): Pair<Way?, Routers.Travel?>? = cache[key]

    @Synchronized fun put(key: String, value: Pair<Way?, Routers.Travel?>) {
        cache[key] = value
    }
}

/**
 * The ways between a timeline's stops, by the feed's key of the stop each leads to: told in the
 * footprints' lines just before that stop ([Track]), else as a bubble of their own ([Alone]).
 */
class LegLines internal constructor(
    private val legs: Map<String, TripLeg>,
    /** Whether [legs] are worked out from the stops there are now, rather than last shown until that is done. */
    val current: Boolean,
    private val line: @Composable (TripLeg, RecordLine.Track?, (() -> Unit)?) -> Unit,
) {
    fun has(key: String): Boolean = key in legs

    /** [track], a footprints' line before the stop [key], as the way to it was gone; [openDay] from its menu. */
    @Composable
    fun Track(key: String, track: RecordLine.Track, openDay: (() -> Unit)?) {
        legs[key]?.let { line(it, track, openDay) }
    }

    /** The way to the stop [key] where no footprints' line tells it: a bubble of one line. */
    @Composable
    fun Alone(key: String) {
        legs[key]?.let { leg -> WayBubble { line(leg, null, null) } }
    }
}

/** A stop of a module's own a way can lead to (a check-in), as `Points.legStops` gives it: its key among the day's items, its own uid. */
class LegStop(val key: String, val uid: String, val at: String, val place: String?, val reachedBy: String?, val parts: JsonObject? = null)

/**
 * A stop of a module's own kept by its place alone (a check-in), as a trip's plan reads it: when,
 * the name it goes by, its place's id, whether its owner settled it, how it is reached, and the
 * word the planner is told its kind by.
 */
class KeptStop(val uid: String, val at: String, val name: String, val place: String?, val locked: Boolean, val reachedBy: String?, val kind: String)

/**
 * The ways between the stops of [moments] and the modules' [stops]; on the timeline only from a stop the same
 * day or the day before ([nextDayOnly]). A way in one of [trips] takes that trip's note of a leg not
 * driven, and changes it.
 */
@Composable
fun rememberLegLines(
    container: AppContainer,
    moments: List<MomentRecord>,
    stops: List<LegStop>,
    trips: List<TripRecord>,
    nextDayOnly: Boolean = false,
    /** Whether the stops have all been read; many are worked out only once they have. */
    ready: Boolean = true,
): LegLines {
    val places by container.repository.places.collectAsStateWithLifecycle()
    val small = moments.size + stops.size <= 60
    val syncLegs = remember(moments, stops, places, nextDayOnly, small) {
        if (!small) emptyMap() else computeTripLegs(moments, stops, places, nextDayOnly)
    }
    val worked = remember(moments, stops, places, nextDayOnly, small) { mutableStateOf(small) }
    val asyncLegs by produceState(syncLegs, moments, stops, places, nextDayOnly, small, ready) {
        if (!ready) return@produceState
        if (small) {
            value = syncLegs
        } else {
            value = withContext(Dispatchers.Default) { computeTripLegs(moments, stops, places, nextDayOnly) }
        }
        worked.value = true
    }
    val legs = if (small) syncLegs else asyncLegs
    // The footprints only while their module is on: off, a way gone is by road, as with none recorded.
    val settings = LocalSettings.current
    val footprints = Plugins.dayTracks(container) { settings.isOn(it) }
    val scope = rememberCoroutineScope()
    val current = worked.value
    return remember(legs, current, trips, footprints) {
        LegLines(legs, current) { leg, track, openDay -> LegRow(container, footprints, leg, track, openDay, trips, scope) }
    }
}

private fun computeTripLegs(
    moments: List<MomentRecord>,
    stops: List<LegStop>,
    places: Map<String, Place>,
    nextDayOnly: Boolean,
): Map<String, TripLeg> {
    val placeOf = { id: String? -> id?.let(places::get)?.fix() }
    val all = ArrayList<PlanStop>(moments.size + stops.size)
    for (it in moments) {
        all.add(PlanStop(it.uid, it.occurredAt, placeOf(it.places.firstOrNull()), it.reachedBy, place = it.places.firstOrNull(), planned = it.planned == true, parts = it.extra[Entries.OTHER_PARTS] as? JsonObject))
    }
    for (it in stops) {
        all.add(PlanStop(it.key, it.at, placeOf(it.place), it.reachedBy, uid = it.uid, place = it.place, stop = true, parts = it.parts))
    }
    return tripLegs(all, nextDayOnly)
}

/**
 * One way's line: its record's, else its trip's note, else what the footprints say, else by road;
 * as [track] measured it where it is one, else, planned, as the routers work it out, else as the
 * footprints between its stops measure it.
 */
@Composable
private fun LegRow(container: AppContainer, footprints: Footprints?, leg: TripLeg, track: RecordLine.Track?, openDay: (() -> Unit)?, trips: List<TripRecord>, scope: CoroutineScope) {
    val trip = remember(trips, leg.fromAt, leg.stop.at) {
        trips.firstOrNull { leg.fromAt.isNotEmpty() && isInTrip(it, leg.fromAt) && isInTrip(it, leg.stop.at) }
    }
    // The trip's own note for the leg, either way round, as the maps read it.
    val noted = trip?.straightLegs?.firstOrNull {
        (it.from == leg.fromPlace && it.to == leg.stop.place) || (it.from == leg.stop.place && it.to == leg.fromPlace)
    }?.let { Way.of(it.by.value) }
    val said = Way.of(leg.stop.reachedBy)
    val span = leg.span
    // A planned way, or one still to come, is worked out by the routers; one gone, by the footprints alone.
    val planned = leg.stop.planned || trip?.planned == true || isAhead(leg.stop.at)
    val reading = !planned && span != null && footprints != null
    // Only legs ending within the last day can still gain footprints from live recording.
    val recent = reading && span.last >= System.currentTimeMillis() - 86_400_000L
    val kept = if (recent) footprints!!.revision.collectAsStateWithLifecycle().value else 0L
    val asked = if (recent) "${leg.stop.key}@${span!!.first}-${span.last}@$kept" else "${leg.stop.key}@${span?.first}-${span?.last}"
    val settings = LocalSettings.current
    val read by produceState<Pair<Way?, Routers.Travel?>?>(
        initialValue = if (reading) GoneWays.get(asked) else null,
        key1 = asked,
        key2 = reading,
    ) {
        if (!reading || footprints == null || span == null) {
            value = null
            return@produceState
        }
        val cached = GoneWays.get(asked)
        if (cached != null) {
            value = cached
            return@produceState
        }
        val computed = withContext(Dispatchers.IO) {
            val points = footprints.points(TrackSelection(from = span.first, to = span.last))
            inferWay(points, leg.from, leg.to, Plugins.travelClues(container, settings::isOn, span.first, span.last)) to measureWay(points)
        }
        GoneWays.put(asked, computed)
        value = computed
    }
    val guess = read?.first.takeIf { noted == null && said == null && !planned }
    val way = said ?: noted ?: guess ?: Way.DRIVE
    // How long and far: the footprints' line's own, else the routers' for a planned one, else the footprints' between the stops.
    val by = way.by
    if (planned && track == null && by != null) LaunchedEffect(leg.from, leg.to, by) { Legs.work(Triple(leg.from, leg.to, by), container.placeSearch) }
    val routed = if (planned && track == null && by != null) Legs.known[Triple(leg.from, leg.to, by)] else null
    // How far at the edge, as a footprints' line has it; how long faint after the way's name.
    val travel = when {
        track != null -> null
        planned -> (routed as? Legs.Leg.Done)?.travel
        else -> read?.second
    }
    val distance = formatDistance(
        travel?.metres?.toDouble() ?: track?.piece?.metres ?: if (planned && by == null) cc.hyoban.moments.data.local.distance(leg.from, leg.to) else 0.0,
    )
    val end = when {
        track != null -> stringResource(Res.string.distance_kilometres, decimals(track.piece.metres / 1000, 1))
        planned && by == null -> stringResource(Res.string.leg_straight, distance)
        travel != null -> distance
        planned && routed is Legs.Leg.Done -> stringResource(Res.string.plan_lookup_no_way)
        planned && routed == Legs.Leg.Failed -> stringResource(Res.string.plan_leg_failed)
        else -> ""
    }
    val note = listOfNotNull(stringResource(Res.string.leg_inferred).takeIf { guess != null }, travel?.let { duration(it.seconds) }).joinToString(" ").ifEmpty { null }
    val busy = (planned && track == null && by != null && (routed == null || routed == Legs.Leg.Working)) || (reading && read == null && track == null)
    val editable = container.canPublish || container.repository.isLocal(leg.stop.uid)
    // What the record says of the ride, while its module is on: a flight's number, operator and times.
    val ride = leg.stop.parts?.let { parts -> Plugins.registry.all(Points.wayDetails).firstNotNullOfOrNull { it.details(parts) } }
    WayRow(
        icon = wayIcon(way),
        title = listOfNotNull(wayName(way), ride?.title).joinToString(" "),
        note = listOfNotNull(ride?.note, note).joinToString(" ").ifEmpty { null },
        time = track?.let { trackTime(it.piece) },
        end = end.ifEmpty { ride?.end.orEmpty() },
        timed = track != null,
        tag = "leg_${leg.stop.key}",
        busy = busy,
        menu = if (!editable && openDay == null) null else { dismiss ->
            if (editable) Way.entries.forEach { choice ->
                val chosen = choice == way && guess == null
                DropdownMenuItem(
                    text = { Text(wayName(choice)) },
                    leadingIcon = { Icon(wayIcon(choice), contentDescription = null, tint = if (chosen) tokens.accent else tokens.tx2) },
                    modifier = if (chosen) Modifier.background(tokens.accentSoft) else Modifier,
                    trailingIcon = if (chosen) {
                        { Icon(AppIcons.Check, contentDescription = null, tint = tokens.accent) }
                    } else {
                        null
                    },
                    onClick = {
                        dismiss()
                        scope.launch { chooseWay(container, leg, choice, noted) }
                    },
                )
            }
            if (openDay != null) {
                if (editable) HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.leg_open_day)) },
                    leadingIcon = { Icon(AppIcons.Calendar, contentDescription = null, tint = tokens.tx2) },
                    onClick = {
                        dismiss()
                        openDay()
                    },
                )
            }
        },
    )
}

/** A way's name, as the menu and the line say it. */
@Composable
internal fun wayName(way: Way): String = stringResource(
    when (way) {
        Way.DRIVE -> Res.string.plan_by_drive
        Way.WALK -> Res.string.plan_by_walk
        Way.BIKE -> Res.string.plan_by_bike
        Way.BUS -> Res.string.plan_by_bus
        Way.METRO -> Res.string.plan_by_metro
        Way.TRAIN -> Res.string.plan_by_train
        Way.PLANE -> Res.string.plan_by_plane
        Way.FERRY -> Res.string.plan_by_ferry
    },
)

/** A way's icon. */
internal fun wayIcon(way: Way): ImageVector = when (way) {
    Way.BUS -> AppIcons.Bus
    Way.METRO -> AppIcons.Metro
    Way.PLANE -> AppIcons.Plane
    Way.FERRY -> AppIcons.Boat
    else -> modeOf(way.by ?: Routers.By.DRIVE).first
}

/**
 * Notes how [leg] was gone, as the owner chose, on the stop it leads to (`reachedBy`, by road unless
 * it says), which every map and playback takes over [trip]'s own note for the leg ([noted]): driving
 * is said outright where that note says otherwise.
 */
private suspend fun chooseWay(container: AppContainer, leg: TripLeg, way: Way, noted: Way?) {
    val reachedBy = way.value.takeUnless { way == Way.DRIVE && (noted == null || noted == Way.DRIVE) }
    if (reachedBy == leg.stop.reachedBy) return
    if (leg.stop.stop) {
        val opened = Plugins.stopAsMoment(container, leg.stop.uid)
        if (opened != null) container.saveEntry(keptEntry(opened.copy(reachedBy = reachedBy), null, placeChanged = false), null)
    } else {
        container.repository.moments.value.firstOrNull { it.uid == leg.stop.uid }?.let { container.updateLocal(it.copy(reachedBy = reachedBy), null) }
    }
}
