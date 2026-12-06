package cc.hyoban.moments

import cc.hyoban.moments.data.ai.ModelImage
import cc.hyoban.moments.data.ai.ReadRide
import cc.hyoban.moments.data.ai.RideAnswerException
import cc.hyoban.moments.data.ai.RideReader
import cc.hyoban.moments.data.local.modelSlices
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.transit.Transit
import cc.hyoban.moments.data.transit.RecordedRide
import cc.hyoban.moments.data.transit.knownPlaceNamed
import cc.hyoban.moments.data.transit.recordedRide
import cc.hyoban.moments.data.transit.rideTimes
import cc.hyoban.moments.data.transit.servesRide
import cc.hyoban.moments.data.local.Fix
import cc.hyoban.moments.data.local.Found
import cc.hyoban.moments.data.spec.PlaceKind
import cc.hyoban.moments.data.trips.Ride
import cc.hyoban.moments.data.trips.RideRecord
import cc.hyoban.moments.data.trips.Way
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId

// Made-up rides; no screenshot or record of the owner's.
class RideImportTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")

    private fun read(date: LocalDate?, departs: String?, arrives: String?, days: Int = 0) = ReadRide(
        Way.TRAIN, "G1234", null, date, departs?.let(LocalTime::parse), arrives?.let(LocalTime::parse), days, "甲站", "乙站",
    )

    @Test fun answerReadsRidesAndLeavesOutWhatItCant() {
        val rides = RideReader.answer(
            """Here: {"rides": [
              {"mode": "train", "number": "g 1234", "operator": null, "date": "2024-03-02", "departs": "8:05", "arrives": "09:40", "daysLater": 0, "from": "甲站", "to": "乙站"},
              {"mode": "plane", "number": "XX123", "operator": "某航空", "date": null, "departs": "23:10", "arrives": "01:20", "daysLater": 1, "from": "丙国际机场", "to": "丁国际机场", "fromTerminal": "t2", "toTerminal": null},
              {"mode": "bus", "from": "a", "to": "b"},
              {"mode": "train", "from": "甲站"}
            ]}""",
        )
        assertEquals(2, rides.size)
        assertEquals(ReadRide(Way.TRAIN, "G1234", null, LocalDate.of(2024, 3, 2), LocalTime.of(8, 5), LocalTime.of(9, 40), 0, "甲站", "乙站"), rides[0])
        assertEquals(Way.PLANE, rides[1].way)
        assertEquals("某航空", rides[1].operator)
        assertNull(rides[1].date)
        assertEquals(1, rides[1].daysLater)
        assertEquals("T2", rides[1].fromTerminal)
        assertNull(rides[1].toTerminal)
    }

    @Test(expected = RideAnswerException::class)
    fun answerWithoutJsonFails() {
        RideReader.answer("I can't read these.")
    }

    @Test fun requestSendsTheScreenshotsAfterTheDate() {
        val body = RideReader.request("m", listOf(ModelImage(byteArrayOf(1, 2, 3), "image/jpeg")), LocalDate.of(2024, 3, 2))
        val user = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray
        assertEquals("Today is 2024-03-02.", user[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals("data:image/jpeg;base64,AQID", user[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content)
    }

    @Test fun timesArriveTheDayAfterWhenTheClockSaysSo() {
        val (leaves, arrives) = rideTimes(read(LocalDate.of(2024, 3, 2), "23:10", "01:20"), shanghai)
        assertEquals("2024-03-02T23:10+08:00", leaves.toString())
        assertEquals("2024-03-03T01:20+08:00", arrives.toString())
        val (_, later) = rideTimes(read(LocalDate.of(2024, 3, 2), "20:00", "07:00", days = 1), shanghai)
        assertEquals("2024-03-03T07:00+08:00", later.toString())
        assertEquals(null to null, rideTimes(read(null, "08:00", "09:00"), shanghai))
    }

    private val recorded = listOf(
        Ride(
            TravelMode.TRAIN,
            RideRecord("a", "2024-03-02T07:50+08:00", "p1", null),
            RideRecord("b", "2024-03-02T09:45+08:00", "p2", TravelMode.TRAIN, Transit(number = "G1234", departs = "2024-03-02T08:05+08:00", arrives = "2024-03-02T09:40+08:00")),
            emptyList(),
        ),
    )

    private fun at(text: String) = OffsetDateTime.parse(text)

    @Test fun aRideOfTheSameNumberAndDayIsRecorded() {
        assertEquals(RecordedRide("G1234"), recordedRide("g1234", at("2024-03-02T10:00+08:00"), null, recorded))
        assertNull(recordedRide("G1234", at("2024-03-03T08:05+08:00"), at("2024-03-03T09:40+08:00"), recorded))
        assertNull(recordedRide(null, at("2024-03-02T10:00+08:00"), at("2024-03-02T11:00+08:00"), recorded))
    }

    @Test fun aRideAtTheSameMinutesIsRecordedWhateverItsNumber() {
        // Typed wrong when it was recorded, it is still the ride, and says under which number.
        assertEquals(RecordedRide("G1234"), recordedRide("G1243", at("2024-03-02T08:05+08:00"), at("2024-03-02T09:40+08:00"), recorded))
        // The same minute in another zone is the same minute.
        assertEquals(RecordedRide("G1234"), recordedRide(null, at("2024-03-02T01:05+01:00"), at("2024-03-02T02:40+01:00"), recorded))
        assertNull(recordedRide("G9999", at("2024-03-02T08:05+08:00"), at("2024-03-02T09:41+08:00"), recorded))
    }

    @Test fun aKnownPlaceIsFoundByItsNameWithOrWithoutStation() {
        val places = mapOf("p1" to Place("甲", 30.0, 120.0), "p2" to Place("乙站", 31.0, 121.0), "p3" to Place("丙", 32.0, 122.0), "p4" to Place("丙站", 32.0, 122.1))
        assertEquals("p1", knownPlaceNamed("甲站", places))
        assertEquals("p2", knownPlaceNamed("乙站", places))
        // Two places answer to 丙: the one by that very name.
        assertEquals("p4", knownPlaceNamed("丙站", places))
        assertNull(knownPlaceNamed("丁站", places))
    }

    @Test fun aKnownAirportIsFoundWithOrWithoutItsTerminal() {
        val places = mapOf(
            "a" to Place("甲国际机场T2航站楼", 30.0, 120.0),
            "b1" to Place("乙国际机场T1航站楼", 31.0, 121.0),
            "b2" to Place("乙国际机场2号航站楼", 31.0, 121.01),
            "c" to Place("丙国际机场T1", 32.0, 122.0),
        )
        assertEquals("a", knownPlaceNamed("甲国际机场", places))
        assertEquals("a", knownPlaceNamed("甲国际机场", places, "T1"))
        assertEquals("c", knownPlaceNamed("丙国际机场", places))
        // Two of its terminals known: the one it left from, else neither.
        assertEquals("b2", knownPlaceNamed("乙国际机场", places, "T2"))
        assertEquals("b1", knownPlaceNamed("乙国际机场", places, "T1"))
        assertNull(knownPlaceNamed("乙国际机场", places))
        assertNull(knownPlaceNamed("乙国际机场", places, "T3"))
    }

    @Test fun aScreenFitsOnePieceAndALongScreenshotOverlappingOnes() {
        assertEquals(listOf(0 to 2772), modelSlices(1272, 2772))
        val pieces = modelSlices(1272, 15640)
        // Each 2.5 widths tall once scaled, each showing half a width of the one before, the last at the foot.
        val tall = (1080 * 2.5 * 1272 / 1080).toInt()
        assertTrue(pieces.all { (top, bottom) -> bottom - top in tall - 1..tall + 1 })
        assertEquals(0, pieces.first().first)
        assertEquals(15640, pieces.last().second)
        pieces.zipWithNext().forEach { (a, b) -> assertTrue(a.second - b.first >= 1272 / 2 - 1) }
        assertEquals(listOf(0 to 500), modelSlices(400, 500))
    }

    @Test fun aRideReadAgainWhereThePiecesOverlapIsKeptOnceWithItsDay() {
        val day = LocalDate.of(2024, 3, 2)
        val first = read(day, "08:05", "09:40")
        val again = read(null, "08:05", "09:40")
        val next = read(null, "11:00", "12:00")
        assertEquals(listOf(first, next), RideReader.once(listOf(first, again, next)))
        // The dated copy second: its day kept in the first one's place.
        assertEquals(listOf(first, next), RideReader.once(listOf(again, first, next)))
        // The same train another day is another ride.
        val later = read(day.plusDays(7), "08:05", "09:40")
        assertEquals(listOf(first, later), RideReader.once(listOf(first, later)))
    }

    @Test fun ridesAreCountedAsTheAnswerComesIn() {
        assertEquals(0, RideReader.ridesSoFar("""{"rides": ["""))
        assertEquals(2, RideReader.ridesSoFar("""{"rides": [{"mode": "train", "number": "G1"}, {"mode" : "pl"""))
    }

    @Test fun onlyAStationOrAnAirportIsTakenFromTheSearch() {
        val at = Fix(30.0, 120.0)
        // By the kind a Chinese map service gives.
        assertTrue(servesRide(Found("甲站", at, placeKind = PlaceKind.STATION), Way.TRAIN))
        assertFalse(servesRide(Found("甲站", at, placeKind = PlaceKind.METRO), Way.TRAIN))
        assertFalse(servesRide(Found("甲站", at, placeKind = PlaceKind.FOOD), Way.TRAIN))
        assertTrue(servesRide(Found("乙国际机场", at, placeKind = PlaceKind.AIRPORT), Way.PLANE))
        assertFalse(servesRide(Found("乙国际机场", at, placeKind = PlaceKind.STATION), Way.PLANE))
        // By OpenStreetMap's tags.
        assertTrue(servesRide(Found("甲站", at, kind = "railway", type = "station"), Way.TRAIN))
        assertFalse(servesRide(Found("甲站", at, kind = "highway", type = "bus_stop"), Way.TRAIN))
        assertTrue(servesRide(Found("Somewhere Airport", at, kind = "aeroway", type = "aerodrome"), Way.PLANE))
        assertFalse(servesRide(Found("机场路", at, kind = "highway", type = "primary"), Way.PLANE))
        // With neither, by its name.
        assertTrue(servesRide(Found("甲站", at), Way.TRAIN))
        assertFalse(servesRide(Found("甲站地铁站", at), Way.TRAIN))
        assertFalse(servesRide(Found("甲", at), Way.TRAIN))
        assertTrue(servesRide(Found("乙国际机场", at), Way.PLANE))
    }
}
