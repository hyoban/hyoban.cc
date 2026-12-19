package cc.hyoban.moments.data.transit

import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.await
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** A station as 12306 lists it: its name (without 站), telegraph code, pinyin, initials and city. */
data class RailStation(val name: String, val code: String, val pinyin: String, val initials: String, val city: String)

/** A train 12306 runs between two stations on a day: its number and own id, where and when it leaves and arrives, and the day it set out. */
data class TrainRun(
    val number: String,
    val trainNo: String,
    val from: String,
    val to: String,
    val departs: String,
    val arrives: String,
    val minutes: Int,
    val start: LocalDate,
)

/**
 * 12306's search for the trains between two stations on a day, as its own site does: its station
 * list, then its ticket query, asked with the two stations' codes and the date alone. The query
 * wants the cookies its search page hands out, so they are fetched first and kept only in memory.
 */
object TrainSearch {
    private const val ORIGIN = "https://kyfw.12306.cn/otn/"
    private const val USER_AGENT = "Mozilla/5.0 (Linux; Android) hyoban.cc Moments"
    private val json = Json { ignoreUnknownKeys = true }
    private val DAY = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val lock = Mutex()
    private var stations: List<RailStation>? = null
    private var session = false
    private var queryPath = "leftTicket/queryG"

    private val cookies = object : CookieJar {
        private val kept = mutableMapOf<String, Cookie>()
        @Synchronized override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) { cookies.forEach { kept[it.name] = it } }
        @Synchronized override fun loadForRequest(url: HttpUrl): List<Cookie> = kept.values.filter { it.matches(url) }
    }
    private val client: OkHttpClient by lazy { Http.client.newBuilder().cookieJar(cookies).build() }

    /** Every station 12306 lists, read once a run; null when it can't be reached. */
    suspend fun stations(): List<RailStation>? = lock.withLock {
        stations ?: get("${ORIGIN}resources/js/framework/station_name.js")?.let(::stationsIn)?.takeIf { it.isNotEmpty() }?.also { stations = it }
    }

    /** The stations in 12306's list (`@bjn|北京南|VNP|beijingnan|bjn|3|0357|北京|||`). */
    fun stationsIn(text: String): List<RailStation> =
        text.substringAfter('\'').substringBeforeLast('\'').split('@').mapNotNull { entry ->
            val parts = entry.split('|')
            if (parts.size < 5 || parts[1].isBlank() || parts[2].isBlank()) null
            else RailStation(parts[1], parts[2], parts[3], parts[4], parts.getOrNull(7).orEmpty())
        }

    /**
     * The stations [typed] names, best first: by name, else pinyin or initials (`nj`, `nanjing`);
     * the one of exactly that name first, then those it begins, then the rest.
     */
    fun find(stations: List<RailStation>, typed: String, limit: Int = 30): List<RailStation> {
        val query = typed.trim().removeSuffix("站").lowercase()
        if (query.isEmpty()) return emptyList()
        fun rank(station: RailStation): Int? = when {
            station.name == query -> 0
            station.name.startsWith(query) -> 1
            station.pinyin == query || station.initials == query -> 2
            station.pinyin.startsWith(query) || station.initials.startsWith(query) -> 3
            station.name.contains(query) -> 4
            else -> null
        }
        return stations.mapNotNull { station -> rank(station)?.let { it to station } }
            .sortedWith(compareBy({ it.first }, { it.second.name.length }))
            .take(limit).map { it.second }
    }

    /** The station named [name] (with or without 站) in [stations]. */
    fun named(stations: List<RailStation>, name: String): RailStation? = name.trim().removeSuffix("站").let { bare -> stations.firstOrNull { it.name == bare } }

    /** The trains from [from] to [to] leaving on [date] (any of their cities' stations, as 12306 gives); null when it can't be asked. */
    suspend fun trains(from: RailStation, to: RailStation, date: LocalDate): List<TrainRun>? {
        if (!session) {
            get("${ORIGIN}leftTicket/init") ?: return null
            session = true
        }
        // Where the query lives moves now and then; 12306 says where in `c_url` when asked at the old place.
        repeat(2) {
            val url = (ORIGIN + queryPath).toHttpUrl().newBuilder()
                .addQueryParameter("leftTicketDTO.train_date", date.toString())
                .addQueryParameter("leftTicketDTO.from_station", from.code)
                .addQueryParameter("leftTicketDTO.to_station", to.code)
                .addQueryParameter("purpose_codes", "ADULT")
                .build().toString()
            val answer = get(url)?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: run {
                session = false
                return null
            }
            val moved = (answer["c_url"] as? JsonPrimitive)?.contentOrNull
            if (moved != null && moved != queryPath) {
                queryPath = moved
                return@repeat
            }
            return trainsIn(answer)
        }
        return null
    }

    /** The trains in 12306's ticket answer, earliest first. */
    fun trainsIn(answer: JsonObject): List<TrainRun>? {
        val data = answer["data"] as? JsonObject ?: return null
        val names = (data["map"] as? JsonObject).orEmpty().mapValues { (_, name) -> (name as? JsonPrimitive)?.contentOrNull.orEmpty() }
        val rows = data["result"] as? JsonArray ?: return null
        return rows.mapNotNull { row ->
            val fields = (row as? JsonPrimitive)?.contentOrNull?.split('|') ?: return@mapNotNull null
            if (fields.size < 14) return@mapNotNull null
            val (hours, minutes) = fields[10].split(':').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return@mapNotNull null
            TrainRun(
                number = fields[3],
                trainNo = fields[2],
                from = names[fields[6]] ?: fields[6],
                to = names[fields[7]] ?: fields[7],
                departs = fields[8],
                arrives = fields[9],
                minutes = hours * 60 + minutes,
                start = runCatching { LocalDate.parse(fields[13], DAY) }.getOrNull() ?: return@mapNotNull null,
            )
        }.sortedBy { it.departs }
    }

    private suspend fun get(url: String): String? = try {
        withContext(Dispatchers.IO) {
            val request = Request.Builder().url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", "${ORIGIN}leftTicket/init")
                .build()
            client.newCall(request).await().use { response ->
                // 12306 sends a page that isn't ours to an error page.
                if (!response.isSuccessful || response.request.url.host != "kyfw.12306.cn") null else response.body?.string()
            }
        }
    } catch (error: Exception) {
        error.rethrowIfCancellation()
        null
    }
}
