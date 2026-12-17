package cc.hyoban.moments.data.trips

import cc.hyoban.moments.core.Lzma
import cc.hyoban.moments.core.VarintReader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.util.PriorityQueue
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

    private class Graph(val lines: List<MetroLine>) {
        val size: Int
        val haltLine: IntArray
        val haltStop: IntArray
        val haltKm: DoubleArray
        val haltLon: DoubleArray
        val haltLat: DoubleArray
        val haltStation: Array<String>
        val stationHalts: Map<String, IntArray>

        init {
            val total = lines.sumOf { it.stops.size }
            size = total
            haltLine = IntArray(total)
            haltStop = IntArray(total)
            haltKm = DoubleArray(total)
            haltLon = DoubleArray(total)
            haltLat = DoubleArray(total)
            haltStation = Array(total) { "" }
            val byStation = HashMap<String, MutableList<Int>>(total)
            var h = 0
            for ((lineIndex, line) in lines.withIndex()) {
                var km = 0.0
                var reached = 0
                for ((stopIndex, stop) in line.stops.withIndex()) {
                    while (reached < stop.second) {
                        km += kmBetween(line.point(reached), line.point(reached + 1))
                        reached++
                    }
                    val pt = line.point(stop.second)
                    val station = "${line.city}/${stop.first}"
                    haltLine[h] = lineIndex
                    haltStop[h] = stopIndex
                    haltKm[h] = km
                    haltLon[h] = pt.first
                    haltLat[h] = pt.second
                    haltStation[h] = station
                    byStation.getOrPut(station) { ArrayList(2) }.add(h)
                    h++
                }
            }
            stationHalts = byStation.mapValues { (_, indices) -> indices.toIntArray() }
        }

        fun stationNear(place: LngLat): String? {
            var nearest: String? = null
            var least = STATION_REACH_KM
            val latTol = STATION_REACH_KM / 110.5 + 0.001
            val lonTol = STATION_REACH_KM / (111.0 * cos(Math.toRadians(place.second)).coerceAtLeast(0.1)) + 0.001
            for (i in 0 until size) {
                if (abs(haltLat[i] - place.second) > latTol || abs(haltLon[i] - place.first) > lonTol) continue
                val away = kmBetween(haltLon[i] to haltLat[i], place)
                if (away < least) {
                    least = away
                    nearest = haltStation[i]
                }
            }
            return nearest
        }
    }

    private val kept: List<MetroLine> by lazy {
        val bytes = Lzma.readResource(MetroLines::class.java, "/metro-lines.bin")
            ?: error("metro-lines.bin is missing from the app's resources")
        val input = VarintReader(bytes)
        val strings = Array(input.uvar()) { input.utf8() }
        var px = 0
        var py = 0
        List(input.uvar()) {
            val city = strings[input.uvar()]
            val ref = strings[input.uvar()]
            val stops = List(input.uvar()) { strings[input.uvar()] to input.uvar() }
            val pointCount = input.uvar()
            val coords = DoubleArray(pointCount * 2)
            for (i in 0 until pointCount) {
                px += input.svar()
                py += input.svar()
                coords[i * 2] = px / 100_000.0
                coords[i * 2 + 1] = py / 100_000.0
            }
            MetroLine(city, ref, stops, coords)
        }
    }

    private val keptGraph: Graph by lazy { Graph(kept) }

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
        val graph = if (lines === kept) keptGraph else Graph(lines)
        val start = graph.stationNear(from) ?: return null
        val end = graph.stationNear(to) ?: return null
        if (start == end) return null

        val n = graph.size
        val cost = DoubleArray(n) { Double.POSITIVE_INFINITY }
        val before = IntArray(n) { -1 }
        val done = BooleanArray(n)
        val heap = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        val startHalts = graph.stationHalts[start] ?: return null
        for (h in startHalts) {
            cost[h] = 0.0
            heap.add(0.0 to h)
        }

        var last = -1
        while (heap.isNotEmpty()) {
            val (curCost, next) = heap.poll()!!
            if (done[next]) continue
            if (graph.haltStation[next] == end) {
                last = next
                break
            }
            done[next] = true
            val lineIdx = graph.haltLine[next]
            val lineRef = lines[lineIdx].ref
            val kmHere = graph.haltKm[next]

            fun relax(other: Int, km: Double) {
                val cand = curCost + km
                if (cand < cost[other]) {
                    cost[other] = cand
                    before[other] = next
                    heap.add(cand to other)
                }
            }
            // Along its own line either way, then onto the station's other lines.
            if (next - 1 >= 0 && graph.haltLine[next - 1] == lineIdx) {
                relax(next - 1, abs(graph.haltKm[next - 1] - kmHere))
            }
            if (next + 1 < n && graph.haltLine[next + 1] == lineIdx) {
                relax(next + 1, abs(graph.haltKm[next + 1] - kmHere))
            }
            val transfers = graph.stationHalts[graph.haltStation[next]]
            if (transfers != null) {
                for (other in transfers) {
                    if (other != next) {
                        relax(other, if (lines[graph.haltLine[other]].ref == lineRef) 0.0 else CHANGE_KM)
                    }
                }
            }
        }
        if (last < 0) return null

        val path = ArrayList<Int>()
        var cursor = last
        while (cursor >= 0) {
            path.add(cursor)
            cursor = before[cursor]
        }
        path.reverse()
        val points = mutableListOf<LngLat>()
        for (i in 0 until path.size - 1) {
            val prev = path[i]
            val curr = path[i + 1]
            val lineIdx = graph.haltLine[curr]
            if (graph.haltLine[prev] != lineIdx) continue
            val line = lines[lineIdx]
            val first = line.stops[graph.haltStop[prev]].second
            val final = line.stops[graph.haltStop[curr]].second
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
