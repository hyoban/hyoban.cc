package cc.hyoban.moments

import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.transit.TimetableStop
import cc.hyoban.moments.data.transit.TrainStops
import cc.hyoban.moments.data.transit.Transit
import cc.hyoban.moments.data.transit.ViaStation
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The stations a train ride called at, read from a made-up timetable as 12306 answers. */
class TrainStopsTest {
    private val timetable = Json.parseToJsonElement(
        """
        {"status":true,"data":{"data":[
          {"station_name":"甲","arrive_time":"----","start_time":"07:00"},
          {"station_name":"乙","arrive_time":"07:30","start_time":"07:32"},
          {"station_name":"丙","arrive_time":"08:00","start_time":"08:02"},
          {"station_name":"丁","arrive_time":"08:40","start_time":"08:43"},
          {"station_name":"戊","arrive_time":"09:10","start_time":"09:10"}
        ]}}
        """,
    ).jsonObject

    @Test
    fun `the calls between where the ride left and arrived, matched to the minute`() {
        val stops = TrainStops.timetableIn(timetable)!!
        assertEquals(TimetableStop("甲", null, "07:00"), stops.first())
        assertEquals(TimetableStop("戊", "09:10", null), stops.last())
        assertEquals(listOf("丙", "丁"), TrainStops.between(stops, "07:32", "09:10")?.map { it.name })
        assertEquals(emptyList(), TrainStops.between(stops, "07:32", "08:00"))
        // A minute off either end is another train, or this one on another timetable.
        assertNull(TrainStops.between(stops, "07:31", "09:10"))
        assertNull(TrainStops.between(stops, "07:32", "09:11"))
        assertNull(TrainStops.timetableIn(Json.parseToJsonElement("""{"data":{"data":[]}}""").jsonObject))
        // Times read as the timetable writes them, on the ride's own clock.
        assertEquals("07:32", TrainStops.clockOf("2030-03-01T07:32:00+08:00"))
    }

    @Test
    fun `an overnight train's calls fall on the days 12306 says, leaving past midnight a day on`() {
        val night = Json.parseToJsonElement(
            """
            {"data":{"data":[
              {"station_name":"甲","arrive_time":"----","start_time":"22:00","arrive_day_diff":"0"},
              {"station_name":"乙","arrive_time":"23:58","start_time":"00:04","arrive_day_diff":"0"},
              {"station_name":"丙","arrive_time":"06:30","start_time":"----","arrive_day_diff":"1"}
            ]}}
            """,
        ).jsonObject
        val stops = TrainStops.timetableIn(night)!!
        val start = LocalDate.of(2030, 3, 1)
        val zone = ZoneOffset.ofHours(8)
        assertEquals("2030-03-01T22:00+08:00", stops[0].departsOn(start, zone).toString())
        assertNull(stops[0].arrivesOn(start, zone))
        assertEquals("2030-03-01T23:58+08:00", stops[1].arrivesOn(start, zone).toString())
        assertEquals("2030-03-02T00:04+08:00", stops[1].departsOn(start, zone).toString())
        assertEquals("2030-03-02T06:30+08:00", stops[2].arrivesOn(start, zone).toString())
        assertEquals("p1", TrainStops.knownStation("丙", mapOf("p0" to Place("丙", 1.0, 1.0, kind = "food"), "p1" to Place("丙站", 31.0, 118.0, kind = "station"))))
    }

    @Test
    fun `only a train with its number and both times and no stations yet is asked about`() {
        val ride = Transit(number = "G1", departs = "2030-03-01T07:32:00+08:00", arrives = "2030-03-01T09:10:00+08:00")
        assertTrue(TrainStops.wanted("train", ride))
        assertFalse(TrainStops.wanted("plane", ride))
        assertFalse(TrainStops.wanted("train", ride.copy(arrives = null)))
        assertFalse(TrainStops.wanted("train", ride.copy(number = " ")))
        assertFalse(TrainStops.wanted("train", ride.copy(via = listOf(ViaStation("丙", 31.0, 118.0)))))
    }

    @Test
    fun `a station is a known one of its name, else OpenStreetMap's in China`() {
        val known = Place("丙站", 31.5, 118.5, kind = "station")
        assertEquals(ViaStation("丙", 31.5, 118.5), runBlocking { TrainStops.station("丙", listOf(known, Place("丙站", 1.0, 1.0, kind = "food"))) })
        val answer = Json.parseToJsonElement(
            """
            {"features":[
              {"geometry":{"coordinates":[10.0,50.0]},"properties":{"name":"丁","countrycode":"JP"}},
              {"geometry":{"coordinates":[118.1,31.2]},"properties":{"name":"丁东","countrycode":"CN"}},
              {"geometry":{"coordinates":[118.2,31.3]},"properties":{"name":"丁","countrycode":"CN"}}
            ]}
            """,
        ).jsonObject
        assertEquals(ViaStation("丁", 31.3, 118.2), TrainStops.stationIn(answer, "丁"))
        assertNull(TrainStops.stationIn(answer, "戊"))
    }
}
