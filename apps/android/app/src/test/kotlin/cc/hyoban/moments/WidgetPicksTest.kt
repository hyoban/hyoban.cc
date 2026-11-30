package cc.hyoban.moments

import cc.hyoban.moments.data.spec.MediaType
import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.widget.PickHistory
import cc.hyoban.moments.widget.TripPhase
import cc.hyoban.moments.widget.memoryFor
import cc.hyoban.moments.widget.tripFor
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The memory widget picks one earlier Moment with a photo a day, none twice until all have been
 * shown, often one from this day; the trip widget any trip the same way.
 */
class WidgetPicksTest {
    private val today = LocalDate.parse("2026-10-20")
    private val hasStill = { _: MomentMedia -> true }

    @Test
    fun `the same Moment all day, another the next`() {
        val moments = (1..20).map { moment("M$it", "2025-03-%02d".format(it)) }
        val (memory, history) = memoryFor(moments, today, hasStill = hasStill)!!
        assertNull(memory.yearsAgo)
        assertEquals(memory.moment.uid, memoryFor(moments.shuffled(), today, hasStill = hasStill)!!.first.moment.uid)
        assertEquals(memory.moment.uid, memoryFor(moments, today, history, hasStill)!!.first.moment.uid)
        assertNotEquals(memory.moment.uid, memoryFor(moments, today.plusDays(1), history, hasStill)!!.first.moment.uid)
    }

    @Test
    fun `none comes back until every one has been shown`() {
        val moments = (1..20).map { moment("M$it", "2025-03-%02d".format(it)) }
        var history = PickHistory()
        val shown = (0L..20L).map { day ->
            memoryFor(moments, today.plusDays(day), history, hasStill)!!.also { history = it.second }.first.moment.uid
        }
        assertEquals(20, shown.take(20).toSet().size)
        assertNotEquals(shown[19], shown[20])
    }

    @Test
    fun `on a day some fell on in an earlier year, one of those about half the time`() {
        val moments = listOf(moment("LAST", "2025-10-20T09:00:00+08:00")) +
            (1..20).map { moment("M$it", "2025-03-%02d".format(it)) }
        val picks = (0..39).map { today.plusYears(it.toLong()) }.map { day -> day to memoryFor(moments, day, hasStill = hasStill)!!.first }
        val anniversaries = picks.filter { it.second.moment.uid == "LAST" }
        assertTrue(anniversaries.size in 10..30, "${anniversaries.size} of 40")
        anniversaries.forEach { (day, memory) -> assertEquals(day.year - 2025, memory.yearsAgo) }
        picks.filter { it.second.moment.uid != "LAST" }.forEach { assertNull(it.second.yearsAgo) }
    }

    @Test
    fun `nothing without a photo, or with only one kept off covers`() {
        assertNull(memoryFor(listOf(moment("BARE", "2025-10-20", photo = false)), today, hasStill = hasStill))
        val kept = moment("KEPT", "2025-10-20").let { it.copy(media = it.media.map { media -> media.copy(utility = true) }) }
        assertNull(memoryFor(listOf(kept), today, hasStill = hasStill))
    }

    @Test
    fun `any trip, one a day, none again until all have been shown, with where it stands`() {
        val trips = listOf(
            trip("past", "2026-09-01", "2026-09-05"),
            trip("older", "2025-09-01", "2025-09-05"),
            trip("now", "2026-10-18", "2026-10-22"),
            trip("next", "2026-12-01", "2026-12-03"),
        )
        var history = PickHistory()
        val shown = (0L..3L).map { day -> tripFor(trips, today.plusDays(day), history)!!.also { history = it.third }.first.id }
        assertEquals(4, shown.toSet().size)
        val (trip, phase, kept) = tripFor(trips, today)!!
        assertEquals(trip.id, tripFor(trips.shuffled(), today, kept)!!.first.id)
        val expected = mapOf("past" to TripPhase.PAST, "older" to TripPhase.PAST, "now" to TripPhase.ONGOING, "next" to TripPhase.UPCOMING)
        assertEquals(expected.getValue(trip.id), phase)
        assertNull(tripFor(emptyList(), today))
    }

    private fun trip(id: String, start: String, end: String) = TripRecord(id, id, start, end, createdAt = start, updatedAt = start)

    private fun moment(
        uid: String,
        occurredAt: String,
        photo: Boolean = true,
        hidden: Boolean = false,
    ) = MomentRecord(
        uid,
        occurredAt,
        text = "",
        hidden = hidden,
        media = if (photo) listOf(MomentMedia("$uid-1", MediaType.IMAGE)) else emptyList(),
        createdAt = occurredAt,
        updatedAt = occurredAt,
    )
}
