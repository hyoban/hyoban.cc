package cc.hyoban.moments

import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.transit.RideDeletion
import cc.hyoban.moments.data.trips.Ride
import cc.hyoban.moments.data.trips.RideRecord
import kotlin.test.Test
import kotlin.test.assertEquals

/** What deleting a ride takes with it: the check-ins nothing else needs, never another ride's end. */
class RideDeletionTest {
    private fun record(uid: String) = RideRecord(uid, "2030-03-01T08:00:00+08:00", "p-$uid", TravelMode.TRAIN)
    private fun ride(from: String, to: String) = Ride(TravelMode.TRAIN, record(from), record(to), emptyList())

    @Test
    fun `a ride alone goes with both its bare check-ins`() {
        val rides = listOf(ride("a", "b"))
        assertEquals(RideDeletion(listOf("a", "b"), null), RideDeletion.of("a", "b", rides) { true })
    }

    @Test
    fun `an end another ride leaves from or reaches stays, the arrival without the ride`() {
        // a → b → c: b is where the first arrived and the second left.
        val rides = listOf(ride("a", "b"), ride("b", "c"))
        assertEquals(RideDeletion(listOf("a"), "b"), RideDeletion.of("a", "b", rides) { true })
        assertEquals(RideDeletion(listOf("c"), null), RideDeletion.of("b", "c", rides) { true })
    }

    @Test
    fun `a Moment or a check-in holding something stays, the arrival without the ride`() {
        val rides = listOf(ride("a", "b"))
        assertEquals(RideDeletion(emptyList(), "b"), RideDeletion.of("a", "b", rides) { false })
        assertEquals(RideDeletion(listOf("b"), null), RideDeletion.of("a", "b", rides) { it == "b" })
    }
}
