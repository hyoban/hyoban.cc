package cc.hyoban.moments

import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.transit.Transit
import cc.hyoban.moments.data.trips.RideRecord
import cc.hyoban.moments.data.trips.looseRides
import cc.hyoban.moments.data.trips.rides
import kotlin.test.Test
import kotlin.test.assertEquals

/** A ride no trip holds is drawn on its own, as `@hyoban/trip-map`'s `getLooseRides` finds it. */
class LooseRidesTest {
    private val places = mapOf(
        "a" to Place("A", 30.0, 120.0),
        "b" to Place("B", 31.0, 121.0),
        "c" to Place("C", 35.0, 125.0),
    )

    private fun record(uid: String, place: String, at: String, by: TravelMode? = null, departs: String? = null, arrives: String? = null) =
        RideRecord(uid, at, place, by, departs?.let { Transit(departs = it, arrives = arrives) })

    @Test
    fun `a ride leaves from the record before it, past what was on board, and one a trip holds is the trip's`() {
        val records = listOf(
            record("A", "a", "2026-05-01T08:00:00Z"),
            // Driven: not a ride.
            record("B", "b", "2026-05-01T09:00:00Z", TravelMode.DRIVE),
            // At the gate when it left: where the flight left from.
            record("G", "b", "2026-05-01T10:00:00Z"),
            record("M", "a", "2026-05-01T10:30:00Z"),
            record("D", "c", "2026-05-01T12:30:00Z", TravelMode.PLANE, "2026-05-01T10:00:00Z", "2026-05-01T12:00:00Z"),
            record("E", "b", "2026-05-03T09:00:00Z", TravelMode.TRAIN),
            record("F", "a", "2026-05-03T12:00:00Z", TravelMode.TRAIN),
        )
        val trip = TripRecord("t", "T", "2026-05-03", "2026-05-03", createdAt = "2026-05-01", updatedAt = "2026-05-01")
        val rides = looseRides(rides(records, places), listOf(trip), places)

        assertEquals(listOf("ride-d", "ride-e"), rides.map { it.id })
        assertEquals(listOf("b" to false, "a" to true, "c" to false), rides[0].stops.map { it.placeId to it.onBoard })
        // What was on board is passed by: one flight, from the gate to where it landed.
        assertEquals(listOf(Triple("b", "c", TravelMode.PLANE)), rides[0].legs.map { Triple(it.from.placeId, it.to.placeId, it.by) })
        assertEquals("2026-05-01" to "2026-05-03", rides[1].start to rides[1].end)
    }

    @Test
    fun `every ride is listed, one a trip holds too, driving not`() {
        val records = listOf(
            record("A", "a", "2026-05-01T08:00:00Z"),
            record("B", "b", "2026-05-01T09:00:00Z", TravelMode.DRIVE),
            record("E", "c", "2026-05-03T09:00:00Z", TravelMode.TRAIN, "2026-05-03T07:00:00Z", "2026-05-03T08:50:00Z"),
            record("F", "a", "2026-05-03T12:00:00Z", TravelMode.PLANE),
        )
        val all = rides(records, places)
        assertEquals(listOf("E", "F"), all.map { it.to.uid })
        assertEquals(listOf("b", "c"), all.map { it.from.place })
        assertEquals("XX1", rides(listOf(records[0], record("G", "b", "2026-05-02T08:00:00Z", TravelMode.BUS).copy(transit = Transit(number = "XX1"))), places).single().to.transit?.number)
    }
}
