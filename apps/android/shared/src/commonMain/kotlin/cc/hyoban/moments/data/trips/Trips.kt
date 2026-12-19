package cc.hyoban.moments.data.trips

import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.transit.Transit
import cc.hyoban.moments.data.transit.ViaStation
import cc.hyoban.moments.data.transit.ride
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.spec.showcase
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

// Trips as the site reads them: a Moment belongs to the trip it names, or else to the
// trip whose days include it; the trip's stops are its Moments' places and its
// waypoints, in the order they happened.

/**
 * Whether a Moment happened: not written into a plan, nor in a planned trip. The map and trips'
 * own pages show plans too; the timeline, days, search and widgets only what happened.
 */
fun isLived(moment: MomentRecord, trips: List<TripRecord>): Boolean =
    moment.planned != true && trips.none { it.planned == true && (if (moment.trip != null) it.id == moment.trip else isInTrip(it, moment.occurredAt)) }

/** Whether a check-in at [at], [planned] or not, happened, as [isLived] says of a Moment. */
fun isLived(at: String, planned: Boolean, trips: List<TripRecord>): Boolean =
    !planned && trips.none { it.planned == true && isInTrip(it, at) }

/** The trip a Moment belongs to, if any. */
fun tripOf(moment: MomentRecord, trips: List<TripRecord>): TripRecord? =
    if (moment.trip != null) {
        trips.firstOrNull { it.id == moment.trip }
    } else {
        trips.firstOrNull { isInTrip(it, moment.occurredAt) }
    }

/**
 * Whether a record at [at], a day or a time, falls in [trip]: on its days, and not before it
 * began on its first nor after it ended on its last, where those are known to the minute, as
 * trip-map's `isInTrip`.
 */
fun isInTrip(trip: TripRecord, at: String): Boolean {
    val day = at.take(10)
    if (day < trip.start || day > trip.end) return false
    if (at.length <= 10) return true
    val checkStart = day == trip.start && trip.startAt != null
    val checkEnd = day == trip.end && trip.endAt != null
    if (!checkStart && !checkEnd) return true
    val time = runCatching { OffsetDateTime.parse(at).toInstant() }.getOrNull() ?: return true
    if (checkStart) {
        val start = runCatching { OffsetDateTime.parse(trip.startAt!!).toInstant() }.getOrNull()
        if (start != null && time < start) return false
    }
    if (checkEnd) {
        val end = runCatching { OffsetDateTime.parse(trip.endAt!!).toInstant() }.getOrNull()
        if (end != null && time > end) return false
    }
    return true
}

/** A trip's Moments, oldest first, each one's time read once rather than at every comparison. */
fun momentsOf(trip: TripRecord, moments: List<MomentRecord>, trips: List<TripRecord>): List<MomentRecord> =
    moments.filter { tripOf(it, trips)?.id == trip.id }
        .map { it to epochOf(it.occurredAt) }
        .sortedWith(compareBy({ it.second }, { it.first.uid }))
        .map { it.first }

/** How many Moments a trip has, without putting them in order. */
fun countOf(trip: TripRecord, moments: List<MomentRecord>, trips: List<TripRecord>): Int =
    moments.count { tripOf(it, trips)?.id == trip.id }

/** A trip's Moments by day, `YYYY-MM-DD`, in order. */
fun daysOf(trip: TripRecord, moments: List<MomentRecord>, trips: List<TripRecord>): List<Pair<String, List<MomentRecord>>> =
    momentsOf(trip, moments, trips).groupBy { it.dateKey }.toList()

/**
 * One stop on a trip's map: a place, when the trip reached it, how when its record says, whether it
 * was recorded on board a ride ([onBoard], `Transit.onBoard`), which the line passes by, and the
 * stations the ride that reached it called at on the way ([via]), which a train's line runs through.
 */
data class Stop(
    val placeId: String,
    val place: Place,
    val at: Long,
    val by: TravelMode? = null,
    val onBoard: Boolean = false,
    val via: List<ViaStation> = emptyList(),
)

/**
 * The places a trip passes, in order: each Moment's places and each waypoint, by when
 * they happened. A waypoint without a time follows the one before it; the same place
 * twice in a row is one stop.
 */
fun stopsOf(trip: TripRecord, moments: List<MomentRecord>, trips: List<TripRecord>, places: Map<String, Place>): List<Stop> {
    data class Event(val at: Long, val order: Int, val place: String, val by: TravelMode?, val exact: Long?, val ride: Pair<Long, Long?>?, val via: List<ViaStation>)
    val events = mutableListOf<Event>()
    var order = 0

    for (moment in momentsOf(trip, moments, trips)) {
        val at = epochOf(moment.occurredAt)
        val by = TravelMode.of(moment.reachedBy)
        val transit = moment.ride
        moment.places.forEachIndexed { index, place ->
            val first = index == 0
            events += Event(at, order++, place, by.takeIf { first }, Transit.millisOf(moment.occurredAt), transit?.window.takeIf { first }, if (first) transit?.via.orEmpty() else emptyList())
        }
    }

    var previous = epochOf(trip.start)
    for (waypoint in trip.waypoints) {
        val at = waypoint.at?.let(::epochOf) ?: previous
        previous = at
        val ride = Transit.of(waypoint.ride)
        events += Event(at, order++, waypoint.place, waypoint.by, Transit.millisOf(waypoint.at), ride?.window, ride?.via.orEmpty())
    }

    val known = events.sortedWith(compareBy({ it.at }, { it.order })).filter { it.place in places }
    val board = Transit.onBoard(known.map { it.exact }, known.map { it.ride })
    return known.mapIndexed { index, event -> Stop(event.place, places.getValue(event.place), event.at, event.by, index in board, event.via) }
        .fold(emptyList()) { stops, stop -> if (stops.lastOrNull()?.placeId == stop.placeId) stops else stops + stop }
}

/** The photos to show for a trip: its chosen covers, else its Moments' first showcase media. */
fun coversOf(trip: TripRecord, moments: List<MomentRecord>, trips: List<TripRecord>, limit: Int = 3): List<MomentMedia> {
    val chosen = if (trip.covers.isEmpty()) {
        emptyList()
    } else {
        val byUid = moments.associateBy { it.uid }
        trip.covers.mapNotNull { cover -> byUid[cover.moment]?.media?.firstOrNull { it.uid == cover.media } }
    }

    return chosen.ifEmpty { momentsOf(trip, moments, trips).mapNotNull { moment -> moment.media.firstOrNull { it.showcase } } }.take(limit)
}

/** Milliseconds since the epoch of a timestamp or, for a day, its start in UTC+8, where the site keeps its days. */
fun epochOf(occurredAt: String): Long =
    if (occurredAt.length > 10) {
        OffsetDateTime.parse(occurredAt).toInstant().toEpochMilli()
    } else {
        LocalDate.parse(occurredAt).atStartOfDay(ZoneOffset.ofHours(8)).toInstant().toEpochMilli()
    }
