package cc.hyoban.moments

import cc.hyoban.moments.data.spec.Entries
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.spec.entryPart
import cc.hyoban.moments.data.things.editedEntry
import cc.hyoban.moments.data.transit.Transit
import cc.hyoban.moments.data.transit.ViaStation
import cc.hyoban.moments.data.transit.ride
import cc.hyoban.moments.data.transit.withRide
import cc.hyoban.moments.data.trips.Routers
import cc.hyoban.moments.data.trips.Way
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The ride a record was reached by: its `transit` part beside its `reachedBy`, and the legs a trip takes from them. */
class TransitTest {
    private val now = "2030-03-01T00:00:00Z"

    @Test
    fun `a ride keeps what it says and nothing for nothing`() {
        val ride = Transit(number = "XX1", operator = "Example Rail", departs = "2030-01-02T08:00:00+08:00", arrives = "2030-01-02T09:30:00+08:00", distanceKm = 150)
        assertEquals(ride, Transit.of(ride.part()))
        assertNull(Transit().part())
        assertNull(Transit.of(buildJsonObject { put("v", 1) }))
    }

    @Test
    fun `a ride keeps the stations it called at, and an edit of the same train keeps them too`() {
        val via = listOf(ViaStation("铜陵", 30.9212, 117.8565), ViaStation("芜湖", 31.3498, 118.386))
        val ride = Transit(number = "G1", departs = "2030-01-02T07:31:00+08:00", arrives = "2030-01-02T09:17:00+08:00", via = via)
        assertEquals(ride, Transit.of(ride.part()))

        val moment = MomentRecord(uid = "01JZ0000000000000000000000", occurredAt = "2030-01-02T09:17:00+08:00", text = "", createdAt = now, updatedAt = now).withRide(ride)
        // An editor that doesn't show them writes the ride without them.
        assertEquals(via, moment.withRide(ride.copy(via = emptyList(), arrives = "2030-01-02T09:20:00+08:00")).ride?.via)
        assertEquals(emptyList(), moment.withRide(ride.copy(number = "G2", via = emptyList())).ride?.via)
    }

    @Test
    fun `times are typed on the record's day, a departure after the arrival the day before`() {
        val at = OffsetDateTime.parse("2030-01-06T01:30:00+08:00")
        assertEquals("2030-01-05T23:10:00+08:00" to "2030-01-06T01:20:00+08:00", Transit.times(at, "23:10", "1:20"))
        assertEquals("2030-01-06T00:10:00+08:00" to null, Transit.times(at, "0:10", ""))
        assertEquals("23:10", Transit.clockOf("2030-01-05T23:10:00+08:00"))
    }

    @Test
    fun `a ride chosen to arrive days after it left leaves that many days before, and says so`() {
        val at = OffsetDateTime.parse("2030-01-06T09:00:00+08:00")
        val (departs, arrives) = Transit.times(at, "8:00", "9:00", days = 1)
        assertEquals("2030-01-05T08:00:00+08:00" to "2030-01-06T09:00:00+08:00", departs to arrives)
        assertEquals(1, Transit(departs = departs, arrives = arrives).daysLater)
        // Leaving after the arrival's time is the day before even when chosen the same day, and +1 says no more.
        assertEquals("2030-01-05T22:00:00+08:00", Transit.times(at, "22:00", "6:00", days = 0).first)
        assertEquals("2030-01-05T22:00:00+08:00", Transit.times(at, "22:00", "6:00", days = 1).first)
        assertEquals("2030-01-04T22:00:00+08:00", Transit.times(at, "22:00", "6:00", days = 2).first)
        assertEquals(0, Transit(departs = "2030-01-06T08:00:00+08:00", arrives = "2030-01-06T09:00:00+08:00").daysLater)
        assertEquals(null, Transit(departs = "2030-01-06T08:00:00+08:00").daysLater)
    }

    @Test
    fun `a check-in edited keeps its ride and its way`() {
        val ride = Transit(number = "XX1").part()!!
        val moment = MomentRecord(
            uid = "01HZ4V2M00AAAAAAAAAAAAAAC1",
            occurredAt = "2030-01-02T09:40:00+08:00",
            places = listOf("p-b"),
            text = "",
            reachedBy = "plane",
            createdAt = now,
            updatedAt = now,
            extra = JsonObject(mapOf(Entries.OTHER_PARTS to JsonObject(mapOf("transit" to ride)))),
        )
        val entry = editedEntry(moment, "Example Airport", placeChanged = false)
        assertEquals(ride, entry.entryPart("transit"))
        assertEquals(JsonPrimitive("Example Airport"), entry.entryPart("checkin")!!["venue"])
        assertEquals(JsonPrimitive("plane"), entry["reachedBy"])
    }

    @Test
    fun `a trip's waypoints say how each was reached, the trip keeping only its own notes`() {
        fun stop(uid: String, at: String, place: String, by: String? = null) = buildJsonObject {
            put("uid", uid)
            put("at", at)
            put("place", place)
            by?.let { put("reachedBy", it) }
            put("parts", buildJsonObject { put("checkin", buildJsonObject { put("v", 1); put("venue", place) }) })
            put("createdAt", now)
            put("updatedAt", now)
        }
        val trip = Entries.toTrip(
            collection(),
            listOf(
                stop("01HZ4V2M00AAAAAAAAAAAAAAS1", "2030-01-02T08:00:00+08:00", "p-a"),
                stop("01HZ4V2M00AAAAAAAAAAAAAAS2", "2030-01-02T11:00:00+08:00", "p-b", "plane"),
                stop("01HZ4V2M00AAAAAAAAAAAAAAS3", "2030-01-02T15:00:00+08:00", "p-c", "walk"),
                stop("01HZ4V2M00AAAAAAAAAAAAAAS4", "2030-01-03T09:00:00+08:00", "p-d", "train"),
            ),
        )
        assertEquals(listOf(null, TravelMode.PLANE, TravelMode.WALK, TravelMode.TRAIN), trip.waypoints.map { it.by })
        assertEquals(emptyList(), trip.straightLegs)
    }

    @Test
    fun `what was recorded between a ride's departure and arrival was on board, given where it left`() {
        val minute = 60_000L
        // Left at 10, arrived at 12: the records at 10:30 and 11:00 were on board, not the one at 9.
        assertEquals(setOf(1, 2), Transit.onBoard(listOf(0L, 90 * minute, 120 * minute, 210 * minute), listOf(null, null, null, 60 * minute to 180 * minute)))
        // Without an arrival the ride lasts until the record it reached; a day alone is never on board.
        assertEquals(setOf(1), Transit.onBoard(listOf(0L, 90 * minute, 150 * minute), listOf(null, null, 60 * minute to null)))
        assertEquals(emptySet(), Transit.onBoard(listOf(0L, null, 150 * minute), listOf(null, null, 60 * minute to null)))
        // Nothing before it to leave from.
        assertEquals(emptySet(), Transit.onBoard(listOf(90 * minute, 150 * minute), listOf(null, 60 * minute to null)))
    }

    @Test
    fun `a bus goes by road and the metro by no router`() {
        assertEquals(Routers.By.DRIVE, Way.of("bus")?.by)
        assertEquals(Way.METRO, Way.of("metro"))
        assertNull(Way.METRO.by)
    }

    private fun collection() = buildJsonObject {
        put("uid", "01HZ4V2M00AAAAAAAAAAAAAAT1")
        put("kind", "trip")
        put("title", "Test")
        put("span", buildJsonObject { put("start", "2030-01-01"); put("end", "2030-01-04") })
        put("createdAt", now)
        put("updatedAt", now)
    }
}
