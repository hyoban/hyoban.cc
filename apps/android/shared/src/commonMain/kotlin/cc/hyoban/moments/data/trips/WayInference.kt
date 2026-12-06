package cc.hyoban.moments.data.trips

import cc.hyoban.moments.data.local.Fix
import cc.hyoban.moments.data.local.distance
import cc.hyoban.moments.footprints.TrackPoint
import cc.hyoban.moments.footprints.TravelClue
import cc.hyoban.moments.footprints.WayGone

// How a way between two stops of a trip was gone, worked out on the device from the footprints
// kept between them: never written anywhere, and so never published, until the owner says it.

/** How a way between two stops is gone: by road, on foot, by bike, by bus, on the metro, by train, by air or by water. */
enum class Way {
    DRIVE, WALK, BIKE, BUS, METRO, TRAIN, PLANE, FERRY;

    /** The router that works out its time and length: a bus's the roads'; none for the metro, a flight or a crossing. */
    val by: Routers.By?
        get() = when (this) {
            DRIVE -> Routers.By.DRIVE
            WALK -> Routers.By.WALK
            BIKE -> Routers.By.BIKE
            BUS -> Routers.By.DRIVE
            TRAIN -> Routers.By.TRAIN
            METRO, PLANE, FERRY -> null
        }

    /** As a record says how it is reached (`reachedBy`), or a trip a leg not driven (`straightLegs`). */
    val value: String get() = name.lowercase()

    companion object {
        fun of(value: String?): Way? = entries.firstOrNull { it.value == value }
    }
}

/** Speeds in metres a second: walking under this, and a vehicle's ways above the next. */
private const val WALKING = 2.2
private const val VEHICLE = 9.0

/** A train's: the most of a way above this is a train's, highways stopping short of it. */
private const val TRAIN_SPEED = 41.7

/** A flight: a jump this far with nothing between, as fast as nothing on the ground goes. */
private const val FLIGHT_METRES = 200_000.0
private const val FLIGHT_SPEED = 70.0

/**
 * How the way from [from] to [to] was gone, by the footprints [points] kept between the two stops
 * and the [clues] kept of that time: a long jump with nothing between, a flight; else by how fast
 * most of the way was gone, the first clue to say settling a way slower than a vehicle's, and its
 * pace where none does; null when too little of the way was kept to say.
 */
fun inferWay(points: List<TrackPoint>, from: Fix, to: Fix, clues: List<TravelClue> = emptyList()): Way? {
    val track = points.sortedBy { it.time }
    if (track.size < 4) return null
    val straight = distance(from, to)
    class Leg(val times: LongRange, val metres: Double, val speed: Double)
    val legs = track.zipWithNext().mapNotNull { (a, b) ->
        val seconds = (b.time - a.time) / 1000.0
        if (seconds <= 0) null else distance(Fix(a.latitude, a.longitude), Fix(b.latitude, b.longitude)).let { metres -> Leg(a.time..b.time, metres, metres / seconds) }
    }
    // A flight: most of the way in one jump, faster than the ground goes.
    if (straight > FLIGHT_METRES && legs.any { it.metres > straight * 0.6 && it.speed > FLIGHT_SPEED }) return Way.PLANE
    // The way gone, moving and on the ground, weighed by how far each stretch went.
    val moving = legs.filter { it.metres > 10 && it.speed > 0.8 && it.speed < FLIGHT_SPEED }
    val gone = moving.sumOf { it.metres }
    if (gone < maxOf(straight * 0.5, 200.0)) return null
    val bySpeed = moving.sortedBy { it.speed }
    fun speedAt(share: Double): Double {
        var walked = 0.0
        for (leg in bySpeed) {
            walked += leg.metres
            if (walked >= gone * share) return leg.speed
        }
        return bySpeed.last().speed
    }
    val typical = speedAt(0.5)
    val fast = speedAt(0.8)
    if (fast > VEHICLE) return if (moving.filter { it.speed > TRAIN_SPEED }.sumOf { it.metres } >= gone * 0.4) Way.TRAIN else Way.DRIVE
    val way = WayGone(typical, typical <= WALKING, gone, moving.map { it.times })
    return clues.firstNotNullOfOrNull { it.way(way) } ?: if (way.atAWalk) Way.WALK else Way.BIKE
}

/**
 * How long and how far a way gone took, by the footprints [points] kept between its two stops: the
 * track's length as it moved, and the time from when it began to move to when it stopped; null when
 * too little of it was kept to say.
 */
fun measureWay(points: List<TrackPoint>): Routers.Travel? {
    val track = points.sortedBy { it.time }
    val moving = track.zipWithNext().filter { (a, b) ->
        val seconds = (b.time - a.time) / 1000.0
        val metres = distance(Fix(a.latitude, a.longitude), Fix(b.latitude, b.longitude))
        seconds > 0 && metres > 10 && metres / seconds > 0.8
    }
    if (moving.size < 2) return null
    val metres = moving.sumOf { (a, b) -> distance(Fix(a.latitude, a.longitude), Fix(b.latitude, b.longitude)) }
    if (metres < 100) return null
    return Routers.Travel((moving.last().second.time - moving.first().first.time) / 1000, metres.toLong())
}
