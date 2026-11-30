package cc.hyoban.moments.widget

import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.spec.showcase
import java.time.LocalDate
import kotlin.random.Random

// What the home screen's widgets show on a given day, kept apart from drawing them so the
// choice can be tested. Callers pass only what the public sees.

/**
 * What a widget remembers between days: the id it showed on [day], and the ids shown since
 * every one was last shown ([seen]).
 */
data class PickHistory(val day: String? = null, val id: String? = null, val seen: Set<String> = emptySet())

/**
 * One of [ids] for [today], and the history to keep: the same all day, and each day one at random
 * among those not shown yet, so none comes back until all have been shown. Half the time, one of
 * [favoured] when there are any. Seeded by the day and [salt], so widgets drawn the same day agree.
 */
internal fun pickOfDay(
    ids: List<String>,
    today: LocalDate,
    history: PickHistory,
    salt: Long,
    favoured: List<String> = emptyList(),
): Pair<String, PickHistory>? {
    if (ids.isEmpty()) return null
    val todayKey = today.toString()
    if (history.day == todayKey && history.id in ids) return history.id!! to history

    val all = ids.sorted()
    // Forget ids gone. A finished round starts the next with its last id, so that one doesn't
    // come again the next day.
    val seen = (history.seen intersect all.toSet()).takeIf { it.size < all.size }.orEmpty()
    val random = Random(today.toEpochDay() * 31 + salt)
    val pool = when {
        favoured.isNotEmpty() && random.nextBoolean() -> favoured.sorted().let { f -> f.filter { it !in seen }.ifEmpty { f } }
        else -> all.filter { it !in seen }
    }
    val id = pool[random.nextInt(pool.size)]
    return id to PickHistory(todayKey, id, (seen + id).let { if (it.size >= all.size) setOf(id) else it })
}

/** A Moment from an earlier year, with the photo to show; [yearsAgo] is null unless it fell on this day. */
data class Memory(val moment: MomentRecord, val media: MomentMedia, val yearsAgo: Int?)

/**
 * The Moment to remember [today], one of the earlier [moments] with a photo, by [pickOfDay]:
 * favouring those from this day in an earlier year.
 */
fun memoryFor(
    moments: List<MomentRecord>,
    today: LocalDate,
    history: PickHistory = PickHistory(),
    hasStill: (MomentMedia) -> Boolean,
): Pair<Memory, PickHistory>? {
    val todayKey = today.toString()
    val withPhoto = moments
        .filter { it.dateKey < todayKey }
        .mapNotNull { moment -> moment.media.firstOrNull { it.showcase && hasStill(it) }?.let { moment.uid to (moment to it) } }
        .toMap()
    val monthDay = todayKey.substring(4)
    val onThisDay = withPhoto.filterValues { it.first.dateKey.endsWith(monthDay) }.keys.toList()
    val (uid, next) = pickOfDay(withPhoto.keys.toList(), today, history, salt = 0, favoured = onThisDay) ?: return null
    val (moment, media) = withPhoto.getValue(uid)
    val yearsAgo = if (uid in onThisDay) today.year - moment.dateKey.take(4).toInt() else null
    return Memory(moment, media, yearsAgo) to next
}

/** Where a trip stands on a day: under way, over, or still to come. */
enum class TripPhase { ONGOING, PAST, UPCOMING }

/** The trip to show [today], any of [trips] by [pickOfDay], and where it stands. */
fun tripFor(
    trips: List<TripRecord>,
    today: LocalDate,
    history: PickHistory = PickHistory(),
): Triple<TripRecord, TripPhase, PickHistory>? {
    val byId = trips.associateBy { it.id }
    val (id, next) = pickOfDay(byId.keys.toList(), today, history, salt = 1) ?: return null
    val trip = byId.getValue(id)
    val day = today.toString()
    val phase = when {
        day < trip.start -> TripPhase.UPCOMING
        day > trip.end -> TripPhase.PAST
        else -> TripPhase.ONGOING
    }
    return Triple(trip, phase, next)
}
