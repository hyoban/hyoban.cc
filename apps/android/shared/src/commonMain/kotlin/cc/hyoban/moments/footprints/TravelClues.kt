package cc.hyoban.moments.footprints

import cc.hyoban.moments.AppContainer
import cc.hyoban.moments.data.trips.Way

/**
 * What says how a time was travelled beside the track's own speeds, read once for that time: the
 * activities the device recognised, the steps counted. Each is asked in its order and the first
 * to say wins; one that can't say answers null, and the speeds say where none can.
 */
interface TravelClue {
    /** How the minute or so from [from] to [to] of a move went, its speeds saying [pace]. */
    fun mode(from: Long, to: Long, pace: Pace): TravelMode? = null

    /** How a way between two stops, slower than a vehicle's, was [gone]. */
    fun way(gone: WayGone): Way? = null
}

/**
 * A plugin's clue to how the time from [read]'s second argument to its third was travelled, read
 * off the main thread while its module is on; null when it kept nothing of that time. The clues
 * are asked lowest [order] first.
 */
class TravelClues(val order: Int, val read: (AppContainer, Long, Long) -> TravelClue?)

/** A stretch's speeds: the mode they say alone, and its average in metres a second. */
class Pace(val bySpeed: TravelMode, val average: Double)

/**
 * A way as it moved: the speed most of it went at, whether that is a walk's, its length in
 * metres and the times of each stretch it moved in.
 */
class WayGone(val typical: Double, val atAWalk: Boolean, val metres: Double, val moving: List<LongRange>)

/** What activity recognition kept: believed unless the speeds rule it out. */
class ActivityClue(private val changes: List<ActivityChange>) : TravelClue {
    private val spans = activityModes(changes)

    // A car may crawl and a run may pass a ride's pace, but no walk or ride goes at a drive's.
    override fun mode(from: Long, to: Long, pace: Pace): TravelMode? {
        val middle = (from + to) / 2
        return when (spans.lastOrNull { middle in it.start until it.end }?.mode) {
            TravelMode.DRIVE -> TravelMode.DRIVE
            TravelMode.CYCLE -> if (pace.average >= RIDE_LIMIT) TravelMode.DRIVE else TravelMode.CYCLE
            TravelMode.WALK -> if (pace.bySpeed == TravelMode.DRIVE) TravelMode.DRIVE else TravelMode.WALK
            null -> null
        }
    }

    // At a walk's pace the speed says it; faster, whichever of a ride, a vehicle or going on foot was entered.
    override fun way(gone: WayGone): Way? {
        if (gone.atAWalk) return null
        val entered = changes.filter { it.entering }.map { it.activity }
        return when {
            ON_BICYCLE in entered -> Way.BIKE
            IN_VEHICLE in entered -> Way.DRIVE
            entered.any { it == ON_FOOT || it == WALKING || it == RUNNING } -> Way.WALK
            else -> null
        }
    }
}

/** How long Play services' word holds when nothing follows it. */
private const val ACTIVITY_HOLD_MS = 30 * 60_000L

private data class ActivitySpan(val start: Long, val end: Long, val mode: TravelMode)

/** From each activity entered until it is left, another is entered, or the hold runs out; STILL says nothing of a mode. */
private fun activityModes(changes: List<ActivityChange>): List<ActivitySpan> {
    val sorted = changes.sortedBy { it.time }
    return sorted.withIndex().mapNotNull { (index, change) ->
        val mode = when (change.activity) {
            IN_VEHICLE -> TravelMode.DRIVE
            ON_BICYCLE -> TravelMode.CYCLE
            ON_FOOT, WALKING, RUNNING -> TravelMode.WALK
            else -> null
        }
        if (!change.entering || mode == null) return@mapNotNull null
        val ends = sorted.drop(index + 1).firstOrNull { it.activity == change.activity && !it.entering || it.entering && it.activity != change.activity }
        ActivitySpan(change.time, minOf(ends?.time ?: Long.MAX_VALUE, change.time + ACTIVITY_HOLD_MS), mode)
    }
}

// Play services' DetectedActivity types, kept here so the reading needs no Google library.
private const val IN_VEHICLE = 0
private const val ON_BICYCLE = 1
private const val ON_FOOT = 2
private const val WALKING = 7
private const val RUNNING = 8
