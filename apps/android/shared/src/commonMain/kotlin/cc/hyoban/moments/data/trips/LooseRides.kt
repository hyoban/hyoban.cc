package cc.hyoban.moments.data.trips

import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.transit.Transit

// The rides no trip draws, as `@hyoban/trip-map`'s `getLooseRides` finds them. A record reached
// other than by car, from the record before it, is a ride. When no one trip holds both records,
// the ride is drawn on its own: from the record it left from, past what was recorded on board,
// to the record it reached.

/**
 * A record the map places that happened, as a ride reaches it: when, at which place, how it was
 * reached, and when the ride that reached it left and arrived ([Transit.window]).
 */
data class RideRecord(val uid: String, val at: String, val place: String, val by: TravelMode?, val ride: Pair<Long, Long?>?)

/** A ride no trip draws, named `ride-<uid>` after the record it reached, between the days it spans. */
data class LooseRide(val id: String, val start: String, val end: String, val stops: List<Stop>) {
    /** Its legs: from where it left to where it arrived, what was on board passed by. */
    val legs: List<TripLeg> get() = legsOf(stops)
}

/** A loose ride's line as the map draws it: the stretches [segmentsOf] gives its legs. */
data class RideRoute(val id: String, val start: String, val end: String, val segments: List<RouteSegment>)

/** The rides among [records] that no one of [trips] holds both ends of. */
fun looseRides(records: List<RideRecord>, trips: List<TripRecord>, places: Map<String, Place>): List<LooseRide> {
    val placed = records.filter { it.place in places }.sortedWith(compareBy({ epochOf(it.at) }, { it.uid }))
    return placed.indices.mapNotNull { index ->
        val reached = placed[index]
        val by = reached.by?.takeUnless { it == TravelMode.DRIVE } ?: return@mapNotNull null
        val start = reached.ride?.first
        val end = reached.ride?.second ?: Transit.millisOf(reached.at)
        var from = index - 1
        // Back over what was recorded during the ride, to where it left; at the gate is not on board.
        while (from >= 0 && start != null && end != null && end > start) {
            val time = Transit.millisOf(placed[from].at) ?: break
            if (time <= start || time >= end) break
            from--
        }
        val left = placed.getOrNull(from) ?: return@mapNotNull null
        if (trips.any { isInTrip(it, left.at) && isInTrip(it, reached.at) }) return@mapNotNull null
        val stop = { record: RideRecord, way: TravelMode?, onBoard: Boolean ->
            Stop(record.place, places.getValue(record.place), epochOf(record.at), way, onBoard)
        }
        LooseRide(
            id = "ride-${reached.uid.lowercase()}",
            start = left.at.take(10),
            end = reached.at.take(10),
            stops = listOf(stop(left, null, false)) +
                placed.subList(from + 1, index).map { stop(it, it.by, true) } +
                stop(reached, by, false),
        )
    }
}
