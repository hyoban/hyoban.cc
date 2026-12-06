package cc.hyoban.moments.data.ai

import cc.hyoban.moments.core.LenientJson
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.data.trips.Way
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import java.io.IOException
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Base64

// 从截图识别 by the owner's model: screenshots of past flights and trains (a travel app's list of
// trips, or one trip's page), picked by the owner and sent with today's date, and nothing else, to
// the same OpenAI-compatible service as 和 AI 规划, asked of 识图模型 (else its model). Nothing is
// written until the owner saves the rides it read.

/** A screenshot as the model is sent it: its bytes and their type, like `image/jpeg`. */
class ModelImage(val bytes: ByteArray, val type: String)

/**
 * A ride read off a screenshot: a flight or a train, its number and who runs it, the day it left
 * (null where the screenshot doesn't show it), when it was due to leave and arrive and how many days
 * later it arrived, and where from and to, by the names to look them up on a map by, with an
 * airport's terminal there (like `T2`) where the screenshot shows one.
 */
data class ReadRide(
    val way: Way,
    val number: String?,
    val operator: String?,
    val date: LocalDate?,
    val departs: LocalTime?,
    val arrives: LocalTime?,
    val daysLater: Int,
    val from: String,
    val to: String,
    val fromTerminal: String? = null,
    val toTerminal: String? = null,
)

/** A model's answer that couldn't be read as rides. */
class RideAnswerException(message: String) : IOException(message)

class RideReader(
    url: String,
    key: String,
    private val model: String,
    client: OkHttpClient = Http.client,
) {
    private val chat = ChatClient(url, key, client, readSeconds = 180)

    /**
     * The rides [images] show, in their order, read on [today] (for a year a screenshot leaves out),
     * telling [onRides] how many it has read as the answer streams in: streamed, a long answer keeps
     * the connection busy, which a gateway would otherwise give up on. A service that won't stream
     * answers whole. The model is asked not to think; a service that refuses the asking is asked again
     * without it.
     */
    suspend fun read(images: List<ModelImage>, today: LocalDate = LocalDate.now(), onRides: (Int) -> Unit = {}): List<ReadRide> = withContext(Dispatchers.IO) {
        val content = try {
            ask(request(model, images, today, quiet = true), onRides)
        } catch (error: HttpException) {
            if (error.code !in REFUSED) throw error
            ask(request(model, images, today, quiet = false), onRides)
        }
        answer(content ?: throw RideAnswerException("The model's answer had no content"))
    }

    /** What the model says to [body], streamed while the service will, else whole. */
    private suspend fun ask(body: JsonObject, onRides: (Int) -> Unit): String? {
        val stream = ChatStream()
        var counted = 0
        val message = try {
            chat.stream(body) { event ->
                if (!stream.take(event).said) return@stream
                val rides = ridesSoFar(stream.said)
                if (rides != counted) onRides(rides.also { counted = it })
            } ?: stream.message()
        } catch (refused: HttpException) {
            // Streaming refused as asked for: the whole answer at once instead.
            if (refused.code !in ChatClient.STREAM_REFUSED) throw refused
            ChatClient.messageOf(chat.whole(body))
        }
        return (message["content"] as? JsonPrimitive)?.contentOrNull
    }

    companion object {
        private val json = LenientJson

        /** What a service answers for a field it doesn't take. */
        private val REFUSED = setOf(400, 422)

        /** How many rides an answer coming in has begun, by their modes. */
        fun ridesSoFar(said: String): Int = MODE.findAll(said).count()

        private val MODE = Regex(""""mode"\s*:""")

        const val INSTRUCTIONS = """You read screenshots of a travel app for a personal travel log. They show past flights or trains: a list of trips, or one trip's page. Read every ride shown whole, in order, top to bottom and screenshot by screenshot. A long screenshot comes in pieces, each showing the foot of the one before again: a ride shown twice is listed once.
A list shows a day (like "08-04" with its year under it) beside the first ride of that day; the rides after it, until the next day shown, are on that day too. A ride above the first day a screenshot shows belongs to a day off the screenshot: give its date as null, unless an earlier screenshot shows it. A year left out is the latest one up to today's date.
Answer with one JSON object and nothing else:
{"rides": [{"mode": "plane" or "train", "number": like "MU5101" or "G7" (or null), "operator": the airline as shown, like "东方航空" (null for trains and when not shown), "date": "yyyy-MM-dd" (the day it left, or null), "departs": "HH:mm" (due to leave, or null), "arrives": "HH:mm" (due to arrive, or null), "daysLater": 0, or 1 or 2 when it arrives days after it left (as shown, like "+1"), "from": where it left, "to": where it arrived, "fromTerminal" and "toTerminal": an airport's terminal as shown, like "T2" (or null)}]}
Give "from" and "to" as names to find them on a map by: a station with 站, like "杭州东站" or "北京南站"; an airport by its full name without the terminal (given apart), like "上海浦东国际机场"; a place outside China in its own language or English. Leave out what you can't read rather than guess; a ride without both ends is left out."""

        /** The request: the instructions, today's date and the screenshots, in order. */
        fun request(model: String, images: List<ModelImage>, today: LocalDate, quiet: Boolean = true): JsonObject = buildJsonObject {
            put("model", model)
            put("temperature", 0)
            // Not to think, as DeepSeek, GLM and Doubao take it, and as Qwen does.
            if (quiet) {
                putJsonObject("thinking") { put("type", "disabled") }
                put("enable_thinking", false)
            }
            putJsonArray("messages") {
                addJsonObject { put("role", "system"); put("content", INSTRUCTIONS.trimIndent()) }
                addJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        addJsonObject { put("type", "text"); put("text", "Today is ${today.format(DateTimeFormatter.ISO_LOCAL_DATE)}.") }
                        images.forEach { image ->
                            addJsonObject {
                                put("type", "image_url")
                                putJsonObject("image_url") {
                                    put("url", "data:${image.type};base64," + Base64.getEncoder().encodeToString(image.bytes))
                                }
                            }
                        }
                    }
                }
            }
        }

        /** The rides the model's [content] lists, those without both ends or a known mode left out. */
        fun answer(content: String): List<ReadRide> {
            val open = content.indexOf('{')
            val close = content.lastIndexOf('}')
            if (open < 0 || close < open) throw RideAnswerException("The model's answer had no JSON")
            val said = runCatching { json.parseToJsonElement(content.substring(open, close + 1)).jsonObject }
                .getOrElse { throw RideAnswerException("The model's answer wasn't JSON") }
            val rides = said["rides"] as? JsonArray ?: throw RideAnswerException("The model's answer had no rides")
            return rides.mapNotNull { item ->
                val ride = item as? JsonObject ?: return@mapNotNull null
                fun text(name: String) = (ride[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
                val way = when (text("mode")?.lowercase()) {
                    "plane", "flight" -> Way.PLANE
                    "train" -> Way.TRAIN
                    else -> return@mapNotNull null
                }
                val from = text("from") ?: return@mapNotNull null
                val to = text("to") ?: return@mapNotNull null
                ReadRide(
                    way = way,
                    number = text("number")?.replace(" ", "")?.uppercase(),
                    operator = text("operator"),
                    date = text("date")?.let { runCatching { LocalDate.parse(it.take(10)) }.getOrNull() },
                    departs = text("departs")?.let(::clock),
                    arrives = text("arrives")?.let(::clock),
                    daysLater = ((ride["daysLater"] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(0, 2),
                    from = from,
                    to = to,
                    fromTerminal = text("fromTerminal")?.uppercase(),
                    toTerminal = text("toTerminal")?.uppercase(),
                )
            }.let(::once)
        }

        /** How many rides back a ride read again is looked for: about as many as two pieces' overlap shows. */
        private const val AGAIN_WITHIN = 4

        /**
         * [rides] with each read twice kept once: where pieces of a screenshot overlap, a ride the model
         * lists at the foot of one and the head of the next, the same in all but its day, which the
         * second may lack. The copy with the day stays, in the first one's place.
         */
        fun once(rides: List<ReadRide>): List<ReadRide> {
            val kept = mutableListOf<ReadRide>()
            rides.forEach { ride ->
                val same = kept.indices.reversed().take(AGAIN_WITHIN).firstOrNull { kept[it].sameRideAs(ride) }
                when {
                    same == null -> kept += ride
                    kept[same].date == null -> kept[same] = kept[same].copy(date = ride.date)
                }
            }
            return kept
        }

        private fun ReadRide.sameRideAs(other: ReadRide) =
            way == other.way && number == other.number && departs == other.departs && arrives == other.arrives &&
                from == other.from && to == other.to && (date == null || other.date == null || date == other.date)

        private fun clock(text: String): LocalTime? = runCatching { LocalTime.parse(text.take(5).padStart(5, '0'), CLOCK) }.getOrNull()

        private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")
    }
}
