package cc.hyoban.moments

import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.StraightLeg
import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.transit.ViaStation
import cc.hyoban.moments.data.trips.LegRequest
import cc.hyoban.moments.data.trips.LegWay
import cc.hyoban.moments.data.trips.PhoneRoutes
import cc.hyoban.moments.data.trips.RouteSegment
import cc.hyoban.moments.data.trips.Routers
import cc.hyoban.moments.data.trips.Stop
import cc.hyoban.moments.data.trips.greatCircle
import cc.hyoban.moments.data.trips.legKey
import cc.hyoban.moments.data.trips.legsOf
import cc.hyoban.moments.data.trips.requestOf
import cc.hyoban.moments.data.trips.segmentsOf
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The phone routes a trip the API hasn't as the API would, and draws it as the site does. */
class PhoneRoutesTest {
    private val a = Stop("a", Place("甲", 30.0, 120.0), 0)
    private val b = Stop("b", Place("乙", 30.02, 120.01), 1)
    private val c = Stop("c", Place("丙", 30.5, 121.0), 2)
    private val d = Stop("d", Place("丁", 31.0, 121.5), 3)

    private fun trip(vararg straight: StraightLeg) =
        TripRecord("t", "测试", "2026-10-01", "2026-10-03", straightLegs = straight.toList(), createdAt = "2026-10-01T00:00:00Z", updatedAt = "2026-10-01T00:00:00Z")

    @Test
    fun `a train that called on the way is asked for through its stations, keyed as the API keys it`() {
        val via = listOf(ViaStation("铜陵", 30.92, 120.005), ViaStation("芜湖", 30.01, 120.008))
        val legs = legsOf(listOf(a, b.copy(by = TravelMode.TRAIN, via = via)))
        assertEquals(
            LegRequest(
                "train:120.00000,30.00000;120.00500,30.92000;120.00800,30.01000;120.01000,30.02000",
                LegWay.RAIL,
                120.0 to 30.0,
                120.01 to 30.02,
                listOf(120.005 to 30.92, 120.008 to 30.01),
            ),
            requestOf(legs.single()),
        )
        assertEquals("train:${legKey(a.place, b.place)}", requestOf(legsOf(listOf(a, b.copy(by = TravelMode.TRAIN))).single())?.key)
    }

    @Test
    fun `a Valhalla shape decodes as the API decodes it`() {
        assertEquals(listOf(120.0 to 30.0, 120.01 to 30.02), Routers.decodePolyline("_w`fx@__f{cF_af@_pR"))
    }

    @Test
    fun `a leg's key is the API's`() {
        assertEquals("120.00000,30.00000;120.01000,30.02000", legKey(a.place, b.place))
    }

    @Test
    fun `drives join into one stretch, a ferry is a dashed one of its own, and taken back it is drawn once`() {
        val legs = legsOf(trip(StraightLeg("b", "c", TravelMode.FERRY)), listOf(a, b, c, b, d))
        assertEquals(listOf(null, TravelMode.FERRY, TravelMode.FERRY, null), legs.map { it.by })
        assertEquals(null, requestOf(legs[1]), "a ferry is never asked for")

        val road = listOf(120.0 to 30.0, 120.005 to 30.01, 120.01 to 30.02)
        val segments = segmentsOf(legs, mapOf(legKey(a.place, b.place) to road))
        assertEquals(
            listOf(
                RouteSegment(road, straight = false),
                RouteSegment(listOf(120.01 to 30.02, 121.0 to 30.5), straight = true),
                // The ferry back is left out, and the drive after it starts anew, straight with no route kept.
                RouteSegment(listOf(120.01 to 30.02, 121.5 to 31.0), straight = false),
            ),
            segments,
        )
    }

    @Test
    fun `a stop's own way wins over the trip's note, a bus asked for by road and the metro along its tracks`() {
        val legs = legsOf(
            trip(StraightLeg("a", "b", TravelMode.TRAIN), StraightLeg("b", "c", TravelMode.FERRY)),
            listOf(a, b.copy(by = TravelMode.BUS), c.copy(by = TravelMode.METRO), d.copy(by = TravelMode.DRIVE)),
        )
        assertEquals(listOf(TravelMode.BUS, TravelMode.METRO, null), legs.map { it.by })
        assertEquals(legKey(a.place, b.place), requestOf(legs[0])?.key)
        assertEquals(LegRequest("metro:${legKey(b.place, c.place)}", LegWay.METRO, 120.01 to 30.02, 121.0 to 30.5), requestOf(legs[1]))
        assertEquals(listOf(false, true, false), segmentsOf(legs, emptyMap()).map { it.straight })
    }

    @Test
    fun `a flight is drawn along its great circle, across the antimeridian without a jump`() {
        val tokyo = 139.78 to 35.55
        val seattle = -122.31 to 47.45
        val arc = greatCircle(tokyo, seattle)
        assertEquals(tokyo, arc.first())
        assertEquals(237.69, arc.last().first, 1e-9)
        assertTrue(arc.zipWithNext().all { (a, b) -> b.first > a.first })
        assertTrue(arc.maxOf { it.second } > 50)
        assertEquals(listOf(117.0 to 31.0, 117.5 to 31.2), greatCircle(117.0 to 31.0, 117.5 to 31.2))

        val legs = legsOf(trip(), listOf(a, c.copy(by = TravelMode.PLANE)))
        assertEquals(greatCircle(a.place.longitude to a.place.latitude, c.place.longitude to c.place.latitude), segmentsOf(legs, emptyMap()).single().line)
    }

    @Test
    fun `a ride is drawn whole past what was recorded on board`() {
        val legs = legsOf(trip(), listOf(a, b.copy(onBoard = true), c.copy(by = TravelMode.PLANE)))
        assertEquals(listOf("a" to "c"), legs.map { it.from.placeId to it.to.placeId })
        assertEquals(TravelMode.PLANE, legs.single().by)
    }

    @Test
    fun `each leg is asked for once, a line kept, no way kept as none, and a failure asked again`() = runTest {
        val file = File(Files.createTempDirectory("routes").toFile(), "phone-routes.json")
        val asked = mutableListOf<String>()
        var failing = true
        val routes = PhoneRoutes(file, Dispatchers.Unconfined, pause = 0, route = { leg ->
            asked += leg.key
            when (leg.key) {
                "road" -> listOf(1.0 to 2.0, 3.0 to 4.0)
                "sea" -> null
                else -> if (failing) throw IOException("dropped") else listOf(5.0 to 6.0, 7.0 to 8.0)
            }
        })
        fun leg(key: String) = LegRequest(key, LegWay.ROAD, 0.0 to 0.0, 1.0 to 1.0)

        routes.fill(listOf(leg("road"), leg("sea"), leg("flaky"), leg("road")))
        assertEquals(mapOf("road" to listOf(1.0 to 2.0, 3.0 to 4.0), "sea" to emptyList()), routes.lines.value)

        failing = false
        asked.clear()
        routes.fill(listOf(leg("road"), leg("sea"), leg("flaky")))
        assertEquals(listOf("flaky"), asked)

        val again = PhoneRoutes(file, Dispatchers.Unconfined)
        again.load()
        assertEquals(routes.lines.value, again.lines.value, "kept past a restart")
    }

    @Test
    fun `lines kept coarser are drawn until each is asked for again, across a restart`() = runTest {
        val file = File(Files.createTempDirectory("routes").toFile(), "phone-routes.json")
        file.writeText("""{"first":[[1.0,2.0],[3.0,4.0]],"second":[[5.0,6.0],[7.0,8.0]]}""")
        fun leg(key: String) = LegRequest(key, LegWay.ROAD, 0.0 to 0.0, 1.0 to 1.0)
        val asked = mutableListOf<String>()
        val finer = listOf(1.0 to 2.0, 2.0 to 3.1, 3.0 to 4.0)
        fun routes() = PhoneRoutes(file, Dispatchers.Unconfined, pause = 0, route = { asked += it.key; finer })

        val before = routes()
        before.load()
        assertEquals(listOf(1.0 to 2.0, 3.0 to 4.0), before.lines.value["first"])
        before.fill(listOf(leg("first")))
        assertEquals(mapOf("first" to finer, "second" to listOf(5.0 to 6.0, 7.0 to 8.0)), before.lines.value)

        val after = routes()
        after.load()
        asked.clear()
        after.fill(listOf(leg("first"), leg("second")))
        assertEquals(listOf("second"), asked)
    }

    @Test
    fun `train lines kept before trains ran nothing out and back are asked for again`() = runTest {
        val file = File(Files.createTempDirectory("routes").toFile(), "phone-routes.json")
        file.writeText("""{"lines":{"train:a;b":[[1.0,2.0],[3.0,4.0]],"a;b":[[1.0,2.0],[3.0,4.0]]},"coarse":[]}""")
        val asked = mutableListOf<String>()
        fun routes() = PhoneRoutes(file, Dispatchers.Unconfined, pause = 0, route = { asked += it.key; listOf(1.0 to 2.0, 2.0 to 3.1, 3.0 to 4.0) })
        val legs = listOf(LegRequest("train:a;b", LegWay.RAIL, 0.0 to 0.0, 1.0 to 1.0), LegRequest("a;b", LegWay.ROAD, 0.0 to 0.0, 1.0 to 1.0))

        val before = routes()
        before.load()
        before.fill(legs)
        assertEquals(listOf("train:a;b"), asked)

        val after = routes()
        after.load()
        asked.clear()
        after.fill(legs)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `a line is simplified to about 5 m`() {
        val line = listOf(120.0 to 30.0, 120.01 to 30.0002, 120.02 to 30.0, 120.03 to 30.00002, 120.04 to 30.0)
        assertEquals(listOf(120.0 to 30.0, 120.01 to 30.0002, 120.02 to 30.0, 120.04 to 30.0), Routers.simplify(line))
    }
}
