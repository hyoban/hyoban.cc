package cc.hyoban.moments

import cc.hyoban.moments.data.transit.RailStation
import cc.hyoban.moments.data.transit.TrainRun
import cc.hyoban.moments.data.transit.TrainSearch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 12306's station list and ticket answer, read from made-up copies of their shapes. */
class TrainSearchTest {
    private val stations = TrainSearch.stationsIn(
        "var station_names ='@jia|甲城南|JNA|jiachengnan|jcn|0|0001|甲城|||@jia|甲城|JCA|jiacheng|jc|1|0001|甲城|||@yic|乙城|YCA|yicheng|yc|2|0002|乙城|||@jix|甲西|JXA|jiaxi|jx|3|0003|丙城|||';",
    )

    @Test
    fun `the station list reads each station's name, code, pinyin, initials and city`() {
        assertEquals(4, stations.size)
        assertEquals(RailStation("甲城南", "JNA", "jiachengnan", "jcn", "甲城"), stations.first())
    }

    @Test
    fun `a station is found by its name, pinyin or initials, the exact one first`() {
        // Begun by what is typed, the shorter name first.
        assertEquals(listOf("甲城", "甲西", "甲城南"), TrainSearch.find(stations, "甲").map { it.name })
        assertEquals("甲城", TrainSearch.find(stations, "甲城").first().name)
        assertEquals("甲城", TrainSearch.find(stations, "jc").first().name)
        assertEquals(listOf("甲城南"), TrainSearch.find(stations, "jiachengn").map { it.name })
        assertEquals("乙城", TrainSearch.find(stations, "乙城站").single().name)
        assertEquals(emptyList(), TrainSearch.find(stations, " "))
        assertEquals("JCA", TrainSearch.named(stations, "甲城站")?.code)
        assertNull(TrainSearch.named(stations, "丁"))
    }

    @Test
    fun `the ticket answer gives each train's number, own id, stations, times and the day it set out`() {
        fun row(no: String, number: String, from: String, to: String, departs: String, arrives: String, takes: String, start: String) =
            "\"x|预订|$no|$number|JCA|YCA|$from|$to|$departs|$arrives|$takes|Y|x|$start\""
        val answer = Json.parseToJsonElement(
            """{"data":{"map":{"JCA":"甲城","JNA":"甲城南","YCA":"乙城"},"result":[
            ${row("00000G200", "G2", "JNA", "YCA", "23:40", "01:10", "01:30", "20300301")},
            ${row("00000G100", "G1", "JCA", "YCA", "07:31", "09:17", "01:46", "20300301")},
            "too|short"]}}""",
        ).jsonObject
        assertEquals(
            listOf(
                TrainRun("G1", "00000G100", "甲城", "乙城", "07:31", "09:17", 106, LocalDate.of(2030, 3, 1)),
                TrainRun("G2", "00000G200", "甲城南", "乙城", "23:40", "01:10", 90, LocalDate.of(2030, 3, 1)),
            ),
            TrainSearch.trainsIn(answer),
        )
        assertNull(TrainSearch.trainsIn(Json.parseToJsonElement("""{"status":false}""").jsonObject))
    }
}
