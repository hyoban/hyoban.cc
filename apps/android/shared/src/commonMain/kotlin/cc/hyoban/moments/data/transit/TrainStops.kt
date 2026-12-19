package cc.hyoban.moments.data.transit

import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.local.PHOTON_URL
import cc.hyoban.moments.data.await
import cc.hyoban.moments.data.spec.Place
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * A train's call at a station in its timetable: `HH:mm` when it arrives and leaves, either null at
 * its ends, and how many days after the train set out from its first station it arrives there.
 */
data class TimetableStop(val name: String, val arrives: String?, val departs: String?, val day: Int = 0) {
    /** How many days after the train set out it leaves: a day more than it arrived when it leaves past midnight. */
    val departsDay: Int get() = if (arrives != null && departs != null && departs < arrives) day + 1 else day

    /** When it arrives, the train having set out on [start]; null at the first station. */
    fun arrivesOn(start: LocalDate, zone: ZoneId): OffsetDateTime? = at(start.plusDays(day.toLong()), arrives, zone)

    /** When it leaves, the train having set out on [start]; null at the last station. */
    fun departsOn(start: LocalDate, zone: ZoneId): OffsetDateTime? = at(start.plusDays(departsDay.toLong()), departs, zone)

    private fun at(date: LocalDate, clock: String?, zone: ZoneId): OffsetDateTime? =
        clock?.let { runCatching { date.atTime(LocalTime.parse(it)).atZone(zone).toOffsetDateTime() }.getOrNull() }
}

/** A train's timetable on the day it sets out: its number, that day and its calls in order. */
data class Timetable(val number: String, val start: LocalDate, val stops: List<TimetableStop>)

/**
 * The stations a train ride called at on the way (the `transit` part's `via`), from 12306's
 * timetable, asked with the train's number and a date alone. 12306 keeps only the last days'
 * and the coming days' timetables, so the ride's own day is asked first, then today's and the
 * next few; a timetable counts only where it leaves at the ride's departure and arrives at its
 * arrival to the minute. Each station is a known station of that name, else OpenStreetMap's by
 * Photon, asked with its name alone.
 */
object TrainStops {
    private val json = Json { ignoreUnknownKeys = true }
    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
    private const val USER_AGENT = "hyoban.cc Moments for Android"

    /** How many days after today are asked when the ride's own day has no timetable. */
    private const val DAYS_AHEAD = 3

    /** Whether [ride], reached by train, is one to ask about: a number, both times and no stations yet. */
    fun wanted(reachedBy: String?, ride: Transit?): Boolean =
        reachedBy == "train" && ride != null && !ride.number.isNullOrBlank() && ride.departs != null && ride.arrives != null && ride.via.isEmpty()

    /**
     * The stations [ride] called at strictly between where it left and arrived, located; null when
     * no timetable matches its times or a station can't be found, empty when it called nowhere.
     */
    suspend fun of(ride: Transit, places: Collection<Place>, today: LocalDate = LocalDate.now()): List<ViaStation>? {
        val number = ride.number?.trim()?.uppercase() ?: return null
        val departs = clockOf(ride.departs) ?: return null
        val arrives = clockOf(ride.arrives) ?: return null
        val day = runCatching { OffsetDateTime.parse(ride.departs).toLocalDate() }.getOrNull() ?: return null
        val days = (listOf(day) + (0..DAYS_AHEAD).map { today.plusDays(it.toLong()) }).distinct()
        for (date in days) {
            val between = stopsOf(number, date)?.let { between(it, departs, arrives) } ?: continue
            val located = between.map { stop -> station(stop.name, places) ?: return null }
            return located
        }
        return null
    }

    /** A ride's time of day as the timetable writes it, `07:31`, on its own clock. */
    fun clockOf(stamp: String?): String? =
        stamp?.let { runCatching { OffsetDateTime.parse(it).toLocalTime().format(CLOCK) }.getOrNull() }

    /** The calls strictly between the one leaving at [departs] and the next arriving at [arrives]; null when either is missing. */
    fun between(stops: List<TimetableStop>, departs: String, arrives: String): List<TimetableStop>? {
        val from = stops.indexOfFirst { it.departs == departs }
        if (from < 0) return null
        val to = stops.withIndex().firstOrNull { (index, stop) -> index > from && stop.arrives == arrives }?.index ?: return null
        return stops.subList(from + 1, to)
    }

    /** A station as a known place has it (`芜湖站` for `芜湖`), else as OpenStreetMap does. */
    suspend fun station(name: String, places: Collection<Place>): ViaStation? {
        val known = places.firstOrNull { isStation(it, name) }
        if (known != null) return ViaStation(name, known.latitude, known.longitude)
        val url = "$PHOTON_URL/api/".toHttpUrl().newBuilder()
            .addQueryParameter("q", "${name}站")
            .addQueryParameter("osm_tag", "railway:station")
            .addQueryParameter("limit", "10")
            .build().toString()
        val found = get(url) ?: return null
        return stationIn(found, name)
    }

    /** The id of the known station 12306 calls [name] (`芜湖站` or `芜湖` for `芜湖`), if there is one. */
    fun knownStation(name: String, places: Map<String, Place>): String? =
        places.entries.firstOrNull { (_, place) -> isStation(place, name) }?.key

    private fun isStation(place: Place, name: String) = place.kind == "station" && (place.name == "${name}站" || place.name == name)

    /** The Chinese station called [name] (with or without 站) among Photon's [answer]. */
    fun stationIn(answer: JsonObject, name: String): ViaStation? =
        (answer["features"] as? JsonArray).orEmpty().firstNotNullOfOrNull { feature ->
            val properties = (feature as? JsonObject)?.get("properties") as? JsonObject ?: return@firstNotNullOfOrNull null
            val called = (properties["name"] as? JsonPrimitive)?.contentOrNull
            val country = (properties["countrycode"] as? JsonPrimitive)?.contentOrNull
            if (country != "CN" || (called != name && called != "${name}站")) return@firstNotNullOfOrNull null
            val point = ((feature["geometry"] as? JsonObject)?.get("coordinates") as? JsonArray) ?: return@firstNotNullOfOrNull null
            val longitude = (point.getOrNull(0) as? JsonPrimitive)?.doubleOrNull ?: return@firstNotNullOfOrNull null
            val latitude = (point.getOrNull(1) as? JsonPrimitive)?.doubleOrNull ?: return@firstNotNullOfOrNull null
            ViaStation(name, latitude, longitude)
        }

    /** The train [number]'s timetable setting out on [date], or null when 12306 has none for that day. */
    suspend fun timetable(number: String, date: LocalDate): Timetable? {
        val code = number.trim().uppercase().ifEmpty { return null }
        return stopsOf(code, date)?.let { Timetable(code, date, it) }
    }

    /** The train [number]'s calls on [date], or null when 12306 has none for that day. */
    private suspend fun stopsOf(number: String, date: LocalDate): List<TimetableStop>? {
        val search = "https://search.12306.cn/search/v1/train/search".toHttpUrl().newBuilder()
            .addQueryParameter("keyword", number)
            .addQueryParameter("date", date.format(DAY))
            .build().toString()
        val trainNo = (get(search)?.get("data") as? JsonArray).orEmpty().firstNotNullOfOrNull { found ->
            val code = ((found as? JsonObject)?.get("station_train_code") as? JsonPrimitive)?.contentOrNull
            if (code == number) (found["train_no"] as? JsonPrimitive)?.contentOrNull else null
        } ?: return null
        return stopsByTrainNo(trainNo, date)
    }

    /** The timetable of [run], one of 12306's own answers, which names the train by its own id. */
    suspend fun timetable(run: TrainRun): Timetable? = stopsByTrainNo(run.trainNo, run.start)?.let { Timetable(run.number, run.start, it) }

    private suspend fun stopsByTrainNo(trainNo: String, date: LocalDate): List<TimetableStop>? {
        val query = "https://kyfw.12306.cn/otn/queryTrainInfo/query".toHttpUrl().newBuilder()
            .addQueryParameter("leftTicketDTO.train_no", trainNo)
            .addQueryParameter("leftTicketDTO.train_date", date.toString())
            .addQueryParameter("rand_code", "")
            .build().toString()
        return timetableIn(get(query) ?: return null)
    }

    /** The calls in 12306's answer, `----` read as none, and none leaving its last station or reaching its first. */
    fun timetableIn(answer: JsonObject): List<TimetableStop>? {
        val rows = ((answer["data"] as? JsonObject)?.get("data") as? JsonArray)?.takeIf { it.isNotEmpty() } ?: return null
        fun JsonObject.clock(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.matches(Regex("\\d{2}:\\d{2}")) }
        val stops = rows.mapNotNull { row ->
            val stop = row as? JsonObject ?: return@mapNotNull null
            val name = (stop["station_name"] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } ?: return@mapNotNull null
            val day = (stop["arrive_day_diff"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
            TimetableStop(name, stop.clock("arrive_time"), stop.clock("start_time"), day)
        }
        return stops.mapIndexed { index, stop ->
            when (index) {
                0 -> stop.copy(arrives = null)
                stops.lastIndex -> stop.copy(departs = null)
                else -> stop
            }
        }.takeIf { it.size >= 2 }
    }

    private suspend fun get(url: String): JsonObject? = try {
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url).header("Accept", "application/json").header("User-Agent", USER_AGENT).build()
            Http.client.newCall(request).await().use { response ->
                if (!response.isSuccessful) null else json.parseToJsonElement(response.body?.string().orEmpty()) as? JsonObject
            }
        }
    } catch (error: Exception) {
        error.rethrowIfCancellation()
        null
    }
}
