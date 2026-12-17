package cc.hyoban.moments.steps

import cc.hyoban.moments.data.trips.Way
import cc.hyoban.moments.footprints.Pace
import cc.hyoban.moments.footprints.TravelClue
import cc.hyoban.moments.footprints.TravelMode
import cc.hyoban.moments.footprints.WayGone
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The steps' database, in the phone's private folder and its backup, which the Mac reads. */
const val STEPS_DATABASE = "steps.sqlite"

/**
 * The steps walked each day as the pages read them, which never leave the phone: the phone's
 * store keeps what it read from Health Connect, and a device with none reads the phone's backup.
 */
interface Steps {
    /** How many steps each day had, by its `YYYY-MM-DD`; a day with none is left out. */
    val days: StateFlow<Map<String, Long>>

    /** Whether [days] has been read since the app started. */
    val loaded: StateFlow<Boolean> get() = ALWAYS_LOADED

    /**
     * The steps as they were written, a span at a time (a minute, from the phone's health app),
     * those touching [from]..[to] in epoch milliseconds, oldest first; called off the main thread.
     */
    fun spans(from: Long, to: Long): List<StepSpan> = emptyList()
}

private val ALWAYS_LOADED: StateFlow<Boolean> = MutableStateFlow(true)

/** Steps counted from [start] to [end], in epoch milliseconds. */
data class StepSpan(val start: Long, val end: Long, val steps: Long)

/**
 * How fast the steps came over a time, from spans sorted by their start: what tells a walk from a
 * ride or a crawling car where the speed alone can't.
 */
class StepRates(spans: List<StepSpan>) {
    private val spans = spans.sortedBy { it.start }
    private val longest = spans.maxOfOrNull { it.end - it.start } ?: 0L

    val isEmpty get() = spans.isEmpty()

    /** Steps a minute from [from] to [to], each span's steps spread evenly over its own time. */
    fun perMinute(from: Long, to: Long): Double {
        if (to <= from || spans.isEmpty()) return 0.0
        // The first span that could reach [from]: none starting before `from - longest` does.
        var low = 0
        var high = spans.size
        while (low < high) {
            val middle = (low + high) / 2
            if (spans[middle].start < from - longest) low = middle + 1 else high = middle
        }
        var steps = 0.0
        var index = low
        while (index < spans.size && spans[index].start < to) {
            val span = spans[index++]
            val length = span.end - span.start
            val shared = minOf(span.end, to) - maxOf(span.start, from)
            if (length > 0 && shared > 0) steps += span.steps * shared.toDouble() / length
        }
        return steps / ((to - from) / 60_000.0)
    }

    companion object {
        /** A walk's steps a minute at the least, well under a stroll's 90 and over what a seated ride shakes out. */
        const val WALK = 60.0

        /** A run's: more than pedalling counts, so at a ride's pace it is still on foot. */
        const val RUN = 140.0

        /** Steps to a metre gone on foot at the least: a walk's are about 1.4 and a run's 1, pedalling's well under half. */
        const val STRIDES = 0.7
    }
}

/**
 * The steps counted in a time as a clue to how it was travelled. They only ever say on foot:
 * none counted (the phone left behind, not read yet) says nothing.
 */
class StepClue(spans: List<StepSpan>) : TravelClue {
    private val rates = StepRates(spans)

    // A walk's rate at a walk's pace is a walk, and a run's at a ride's pace a run, whatever
    // activity was recognised: its word can be stale, and pedalling counts fewer.
    override fun mode(from: Long, to: Long, pace: Pace): TravelMode? {
        if (pace.bySpeed == TravelMode.DRIVE) return null
        val perMinute = rates.perMinute(from, to)
        return TravelMode.WALK.takeIf { perMinute >= if (pace.bySpeed == TravelMode.WALK) StepRates.WALK else StepRates.RUN }
    }

    // A stride's worth to each metre gone while it moved is on foot, at a walk or a run; a ride
    // or a crawling car counts next to none.
    override fun way(gone: WayGone): Way? {
        if (rates.isEmpty) return null
        val stepped = gone.moving.sumOf { rates.perMinute(it.first, it.last) * (it.last - it.first) / 60_000.0 }
        return Way.WALK.takeIf { stepped >= gone.metres * StepRates.STRIDES }
    }
}
