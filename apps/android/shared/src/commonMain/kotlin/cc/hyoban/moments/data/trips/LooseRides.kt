package cc.hyoban.moments.data.trips

import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.transit.Transit

// The rides, as `@hyoban/trip-map`'s `getLooseRides` finds them. A record reached other than by
// car, from the record before it, is a ride: from the record it left from, past what was recorded
// on board, to the record it reached. 出行 lists them all; the map draws on its own each one no
// trip holds both records of.

/**
 * A record the map places that happened, as a ride reaches it: when, at which place, how it was
 * reached, the ride that reached it (its times by [Transit.window]), and whether it is kept off the site.
 */
data class RideRecord(val uid: String, val at: String, val place: String, val by: TravelMode?, val transit: Transit? = null, val private: Boolean = false)

/** A ride: [by] from [from] to [to], [onBoard] what was recorded on the way. */
data class Ride(val by: TravelMode, val from: RideRecord, val to: RideRecord, val onBoard: List<RideRecord>)

/** A ride no trip draws, named `ride-<uid>` after the record it reached, between the days it spans. */
data class LooseRide(val id: String, val start: String, val end: String, val stops: List<Stop>) {
    /** Its legs: from where it left to where it arrived, what was on board passed by. */
    val legs: List<TripLeg> get() = legsOf(stops)
}

/** A loose ride's line as the map draws it: the stretches [segmentsOf] gives its legs. */
data class RideRoute(val id: String, val start: String, val end: String, val segments: List<RouteSegment>)

/** Every ride among [records] at [places], earliest first. */
fun rides(records: List<RideRecord>, places: Map<String, Place>): List<Ride> {
    val placed = records.filter { it.place in places }
        .map { it to epochOf(it.at) }
        .sortedWith(compareBy({ it.second }, { it.first.uid }))
        .map { it.first }
    return placed.indices.mapNotNull { index ->
        val reached = placed[index]
        val by = reached.by?.takeUnless { it == TravelMode.DRIVE } ?: return@mapNotNull null
        val window = reached.transit?.window
        val start = window?.first
        val end = window?.second ?: Transit.millisOf(reached.at)
        var from = index - 1
        // Back over what was recorded during the ride, to where it left; at the gate is not on board.
        while (from >= 0 && start != null && end != null && end > start) {
            val time = Transit.millisOf(placed[from].at) ?: break
            if (time <= start || time >= end) break
            from--
        }
        val left = placed.getOrNull(from) ?: return@mapNotNull null
        Ride(by, left, reached, placed.subList(from + 1, index).toList())
    }
}

/** Of [rides], those no one of [trips] holds both ends of. */
fun looseRides(rides: List<Ride>, trips: List<TripRecord>, places: Map<String, Place>): List<LooseRide> =
    rides.filterNot { ride -> trips.any { isInTrip(it, ride.from.at) && isInTrip(it, ride.to.at) } }.map { ride ->
        val stop = { record: RideRecord, way: TravelMode?, onBoard: Boolean ->
            Stop(record.place, places.getValue(record.place), epochOf(record.at), way, onBoard, record.transit?.via.orEmpty())
        }
        LooseRide(
            id = "ride-${ride.to.uid.lowercase()}",
            start = ride.from.at.take(10),
            end = ride.to.at.take(10),
            stops = listOf(stop(ride.from, null, false)) + ride.onBoard.map { stop(it, it.by, true) } + stop(ride.to, ride.by, false),
        )
    }
