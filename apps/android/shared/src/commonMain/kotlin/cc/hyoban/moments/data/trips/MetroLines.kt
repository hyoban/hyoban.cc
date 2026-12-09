package cc.hyoban.moments.data.trips

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

// A metro ride's way along its tracks, as `@hyoban/trip-map`'s `routeMetro` finds it and on the
// API's own network file (`apps/api/src/metro/metro-lines.json`, written by
// `scripts/generate-metro-lines.mjs` from OpenStreetMap), which the phone and the Mac carry in
// their resources: nothing is asked of anyone. Change both together.

/** One running of a line: its track, and each station's name and place on it. */
class MetroLine(val city: String, val ref: String, val stops: List<Pair<String, Int>>, val line: DoubleArray) {
    fun point(at: Int): LngLat = line[at * 2] to line[at * 2 + 1]
}

object MetroLines {
    /** How far from a station a ride's end may be, in kilometres; further, and it isn't routed. */
    const val STATION_REACH_KM = 1.5

    /** What changing lines costs, in kilometres of track: a longer ride is taken to change less. */
    private const val CHANGE_KM = 4.0

    /** The site's `EARTH_RADIUS_KM`, so both measure a track alike. */
    private const val EARTH_RADIUS_KM = 6371.0

    private class Halt(val line: Int, val index: Int, val station: String, val km: Double)

    private val kept: List<MetroLine> by lazy {
        val text = MetroLines::class.java.getResourceAsStream("/metro-lines.json")?.use { it.reader().readText() }
            ?: error("metro-lines.json is missing from the app's resources")
        parse(text)
    }

    /** The lines of a network file. */
    fun parse(text: String): List<MetroLine> =
        Json.parseToJsonElement(text).jsonObject.getValue("lines").jsonArray.map { element ->
            val line = element.jsonObject
            MetroLine(
                (line.getValue("city") as JsonPrimitive).content,
                (line.getValue("ref") as JsonPrimitive).content,
                line.getValue("stops").jsonArray.map { stop ->
                    stop.jsonArray.let { (it[0] as JsonPrimitive).content to (it[1] as JsonPrimitive).intOrNull!! }
                },
                line.getValue("line").jsonArray.map { (it as JsonPrimitive).doubleOrNull!! }.toDoubleArray(),
            )
        }

    /**
     * The way from the station nearest [from] to the one nearest [to]: the shortest along the
     * tracks, each change of line counted as [CHANGE_KM]. Null when either is further than
     * [STATION_REACH_KM] from every station, when both are at one station, or when the tracks
     * don't join them.
     */
    fun route(from: LngLat, to: LngLat, lines: List<MetroLine> = kept): List<LngLat>? {
        val halts = mutableListOf<Halt>()
        for ((index, line) in lines.withIndex()) {
            var km = 0.0
            var reached = 0
            for ((stopIndex, stop) in line.stops.withIndex()) {
                while (reached < stop.second) {
                    km += kmBetween(line.point(reached), line.point(reached + 1))
                    reached++
                }
                halts += Halt(index, stopIndex, "${line.city}/${stop.first}", km)
            }
        }

        fun stationNear(place: LngLat): String? {
            var nearest: String? = null
            var least = STATION_REACH_KM
            for (halt in halts) {
                val line = lines[halt.line]
                val away = kmBetween(line.point(line.stops[halt.index].second), place)
                if (away < least) {
                    least = away
                    nearest = halt.station
                }
            }
            return nearest
        }

        val start = stationNear(from) ?: return null
        val end = stationNear(to) ?: return null
        if (start == end) return null

        val cost = DoubleArray(halts.size) { if (halts[it].station == start) 0.0 else Double.POSITIVE_INFINITY }
        val before = IntArray(halts.size) { -1 }
        val done = BooleanArray(halts.size)
        val last: Int
        while (true) {
            var next = -1
            for (index in halts.indices) {
                if (!done[index] && cost[index] < Double.POSITIVE_INFINITY && (next < 0 || cost[index] < cost[next])) next = index
            }
            if (next < 0) return null
            if (halts[next].station == end) {
                last = next
                break
            }
            done[next] = true
            val halt = halts[next]

            fun reach(other: Int, km: Double) {
                if (cost[next] + km < cost[other]) {
                    cost[other] = cost[next] + km
                    before[other] = next
                }
            }
            // Along its own line either way, then onto the station's other lines.
            for (other in listOf(next - 1, next + 1)) {
                if (halts.getOrNull(other)?.line == halt.line) reach(other, abs(halts[other].km - halt.km))
            }
            for (other in halts.indices) {
                if (other != next && halts[other].station == halt.station) {
                    reach(other, if (lines[halts[other].line].ref == lines[halt.line].ref) 0.0 else CHANGE_KM)
                }
            }
        }

        val path = generateSequence(last) { before[it].takeIf { index -> index >= 0 } }.toList().reversed()
        val points = mutableListOf<LngLat>()
        for ((previous, halt) in path.map { halts[it] }.zipWithNext()) {
            if (previous.line != halt.line) continue
            val line = lines[halt.line]
            val first = line.stops[previous.index].second
            val final = line.stops[halt.index].second
            for (at in if (final > first) first..final else first downTo final) {
                val point = line.point(at)
                if (points.lastOrNull() != point) points += point
            }
        }
        return points
    }

    private fun kmBetween(a: LngLat, b: LngLat): Double {
        fun radians(degrees: Double) = degrees * Math.PI / 180
        val h = sin(radians(b.second - a.second) / 2).pow(2) +
            cos(radians(a.second)) * cos(radians(b.second)) * sin(radians(b.first - a.first) / 2).pow(2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(h))
    }
}
