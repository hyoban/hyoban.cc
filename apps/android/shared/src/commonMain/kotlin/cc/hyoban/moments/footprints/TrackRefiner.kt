package cc.hyoban.moments.footprints

import kotlin.math.max
import kotlin.math.sqrt

/**
 * A bounded, deterministic view over the original observations. Nothing rewrites the source.
 * Keep up to 30 seconds of candidates and require a following fix before drawing them. This
 * retains small, consistent walking steps (including corners) without accepting every jitter.
 * A poor fix or an unobserved interval breaks the route; no road snapping or invented positions.
 */
fun refinedTrack(samples: Sequence<TrackPoint>): Sequence<TrackPoint> = replayTrack(samples)

/** The refined track and its [TrackRefiner.tail], the unconfirmed end, after the last sample. */
fun refinedTrackWithTail(samples: Sequence<TrackPoint>): Pair<List<TrackPoint>, List<TrackPoint>> {
    val refiner = TrackRefiner()
    val points = buildList { for (sample in samples) addAll(refiner.add(sample)) }
    return points to refiner.tail()
}

/** Only scalar evidence leaves the filter; never coordinates, altitude or a Location/TrackPoint. */
data class TrackDecision(val reason: String, val fields: Map<String, Any?>)

fun replayTrack(samples: Sequence<TrackPoint>, trace: ((TrackDecision) -> Unit)? = null): Sequence<TrackPoint> = sequence {
    val refiner = TrackRefiner(trace)
    for (sample in samples) yieldAll(refiner.add(sample))
    // The unconfirmed tail intentionally stays in raw storage, not in the displayed route.
    refiner.finish()
}

class TrackRefiner(private val trace: ((TrackDecision) -> Unit)? = null) {
    companion object {
        const val VERSION = "window-v1"
        const val WINDOW_MS = 30_000L
        const val MAX_PENDING = 32
        const val MIN_DISPLACEMENT_M = 6.0
        const val UNCERTAINTY_SCALE = 0.5
        const val MIN_PATH_CONSISTENCY = 0.55
    }
    private var anchor: TrackPoint? = null
    private var previous: TrackPoint? = null
    private val pending = ArrayDeque<TrackPoint>(MAX_PENDING + 2)
    private var part = 0L

    private fun report(reason: String, point: TrackPoint, vararg fields: Pair<String, Any?>) {
        val observer = trace ?: return
        observer(TrackDecision(reason, mapOf(
            "fix_time_ms" to point.time, "decided_at_fix_ms" to previous?.time,
            "accuracy_m" to point.accuracy, "speed_mps" to point.speed,
            "speed_accuracy_mps" to point.speedAccuracy,
        ) + fields.toMap()))
    }

    private fun discarded(reason: String) {
        if (trace != null) pending.forEach { report("pending_discarded", it, "cause" to reason) }
    }

    fun finish() {
        if (trace != null) pending.forEach { report("unconfirmed_tail", it) }
    }

    /**
     * The last drawn point and the newest fix still waiting to confirm it, when that one has
     * moved past the fixes' uncertainty: what the map shows pale while recording. Never stored,
     * measured or exported; the next confirmation draws it as part of the line.
     */
    fun tail(): List<TrackPoint> {
        val start = anchor ?: return emptyList()
        val last = pending.lastOrNull() ?: return emptyList()
        val threshold = max(MIN_DISPLACEMENT_M, UNCERTAINTY_SCALE * sqrt(start.accuracy * start.accuracy + last.accuracy * last.accuracy))
        if (distanceMetres(start, last) < threshold) return emptyList()
        return listOf(displayed(start), displayed(last))
    }

    private fun displayed(point: TrackPoint) = point.copy(segment = "${point.segment}:refined:$part")

    private fun restart(point: TrackPoint, reason: String): List<TrackPoint> {
        part++
        // A relocated candidate becomes the new anchor, rather than being discarded with the rest.
        if (trace != null) pending.filter { it.time != point.time }.forEach { report("pending_discarded", it, "cause" to reason) }
        pending.clear()
        anchor = point
        report("anchor", point, "cause" to reason)
        return listOf(displayed(point)) // An isolated position until movement is confirmed.
    }

    fun add(point: TrackPoint): List<TrackPoint> {
        val last = previous
        if (last != null && point.time <= last.time) {
            report("out_of_order", point, "previous_fix_ms" to last.time)
            return emptyList()
        }
        previous = point
        val validity = evaluateRawFix(point, point.time)
        if (validity != FixDecision.ACCEPT || point.accuracy > MAX_TRACK_ACCURACY) {
            report(if (validity == FixDecision.ACCEPT) "poor_accuracy" else "invalid_fix", point,
                "validity" to validity.name, "accuracy_limit_m" to MAX_TRACK_ACCURACY)
            anchor = null
            discarded("quality_gap")
            pending.clear()
            part++
            return emptyList()
        }
        val start = anchor
        if (start == null || last == null || last.segment != point.segment || point.time - last.time > TRACK_GAP_MS) {
            val reason = when {
                last == null -> "first_sample"
                last.segment != point.segment -> "recording_segment_change"
                point.time - last.time > TRACK_GAP_MS -> "sample_gap"
                else -> "after_quality_gap"
            }
            if (last != null) report("continuity_reset", point, "cause" to reason,
                "previous_fix_ms" to last.time, "gap_ms" to point.time - last.time)
            return restart(point, reason)
        }

        val candidate = pending.lastOrNull()
        if (candidate != null) {
            val before = if (pending.size >= 2) pending[pending.size - 2] else start
            val direct = distanceMetres(before, point)
            val via = distanceMetres(before, candidate) + distanceMetres(candidate, point)
            // A sharp return through an uncertain point is a spike, unless measured speed supports it.
            val supported = candidate.speed?.let { speed ->
                val error = candidate.speedAccuracy
                error != null && error in 0.0..2.5 && speed - error > 2
            } == true
            val excursion = candidate.accuracy > 15 && !supported &&
                via > max(60.0, direct * 3) && distanceMetres(before, candidate) > 2 * candidate.accuracy
            if (!plausibleMovement(before, candidate) || excursion) {
                if (trace != null) report("suspect_candidate", candidate, "previous_fix_ms" to before.time,
                    "distance_m" to distanceMetres(before, candidate), "allowed_distance_m" to movementAllowanceMetres(before, candidate),
                    "return_distance_m" to direct, "via_distance_m" to via, "excursion" to excursion)
                val returned = direct <= max(10.0, before.accuracy + point.accuracy)
                if (plausibleMovement(before, point) && (excursion || returned)) {
                    if (trace != null) report("spike_rejected", candidate, "confirmation_fix_ms" to point.time)
                    pending.removeLast()
                } else if (plausibleMovement(candidate, point)) {
                    // Sustained relocation is a new segment, never a line across the missing path.
                    val output = restart(candidate, "confirmed_relocation")
                    pending.addLast(point)
                    if (trace != null) report("pending", point, "cause" to "after_relocation")
                    return output
                } else {
                    return restart(point, "unresolved_jump")
                }
            }
        }
        pending.addLast(point)
        val distance = distanceMetres(start, point)
        var travelled = 0.0
        var prevPt: TrackPoint = start
        for (i in 0 until pending.size) {
            val cur = pending[i]
            travelled += distanceMetres(prevPt, cur)
            prevPt = cur
        }
        val threshold = max(MIN_DISPLACEMENT_M, UNCERTAINTY_SCALE * sqrt(start.accuracy * start.accuracy + point.accuracy * point.accuracy))
        val moving = distance >= threshold && distance >= travelled * MIN_PATH_CONSISTENCY
        val plausible = if (pending.size >= 2 && moving) {
            var ok = true
            var p: TrackPoint = start
            for (i in 0 until pending.size) {
                val cur = pending[i]
                if (!plausibleMovement(p, cur)) {
                    ok = false
                    break
                }
                p = cur
            }
            ok
        } else {
            null
        }
        if (trace != null) report("window", point, "anchor_fix_ms" to start.time, "displacement_m" to distance,
            "threshold_m" to threshold, "path_m" to travelled, "moving" to moving,
            "plausible" to plausible, "pending_count" to pending.size)
        if (pending.size >= 2 && moving && plausible == true) {
            val confirmedCount = pending.size - 1
            val confirmed = ArrayList<TrackPoint>(confirmedCount)
            for (i in 0 until confirmedCount) {
                val item = pending[i]
                if (trace != null) report("confirmed", item, "confirmation_fix_ms" to point.time)
                confirmed.add(displayed(item))
            }
            anchor = pending[confirmedCount - 1]
            pending.clear()
            pending.addLast(point)
            return confirmed
        }
        // Bound both time and memory even when providers deliver bursts. The anchor stays put while still.
        while (pending.size > MAX_PENDING || (pending.size > 1 && point.time - pending.first().time > WINDOW_MS)) {
            if (trace != null) report("pending_discarded", pending.first(), "cause" to if (pending.size > MAX_PENDING) "window_capacity" else "window_expired")
            pending.removeFirst()
        }
        return emptyList()
    }
}
