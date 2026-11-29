package cc.hyoban.moments.data.ai

import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.ledger.CategoryType
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Payment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

// 自动记账 by the owner's model: the words of the page in front, in any app, read when the side
// key asks, sent with the app's name, the names of the ledger's books, expense categories and open
// accounts (no balances, no bills), the device's time and zone, and 记账说明 after the app's own
// instructions, to the same OpenAI-compatible service as 和 AI 规划. Nothing is written until the
// bill's form it opens is saved.

/** What the model made of a page: a payment made, or nothing to write. */
sealed interface BillReading {
    data class Paid(val payment: Payment) : BillReading
    data object NotPaid : BillReading
}

class BillAnswerException(message: String) : IOException(message)

/**
 * How long a reading took and what it cost, as the service reports it (null where it doesn't):
 * for the log, to tell whether the model thought. Numbers only, never the page.
 */
data class BillUsage(
    val millis: Long,
    val promptTokens: Int?,
    val completionTokens: Int?,
    val reasoningTokens: Int?,
    /** How much the model thought aloud in `reasoning_content`, in characters. */
    val reasoningChars: Int,
    /** Whether the request asked the model not to think, or the service had refused that before. */
    val thinkingOff: Boolean,
)

class BillAssistant(
    private val url: String,
    private val key: String,
    private val model: String,
    client: OkHttpClient = Http.client,
) {
    private val client = client.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    /**
     * Asks the model what [words], the page of the app called [app] in reading order, shows,
     * telling [onUsage] how long it took. The model is asked not to think, as reading a page wants
     * no more than an answer; a service that refuses the asking is asked again without it, and not
     * asked so again while the app runs.
     */
    suspend fun read(
        app: String,
        words: List<String>,
        ledger: Ledger,
        notes: String,
        zone: ZoneId = ZoneId.systemDefault(),
        now: ZonedDateTime = ZonedDateTime.now(zone),
        onUsage: (BillUsage) -> Unit = {},
    ): BillReading = withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        val quiet = !thinkingRefused
        val reply = try {
            post(request(model, app, words, ledger, notes, now, quiet))
        } catch (error: HttpException) {
            if (!quiet || error.code !in REFUSED) throw error
            thinkingRefused = true
            post(request(model, app, words, ledger, notes, now, quiet = false))
        }
        val message = runCatching { PlanAssistant.messageOf(reply) }.getOrNull()
        onUsage(usageOf(reply, message, (System.nanoTime() - started) / 1_000_000, !thinkingRefused))
        val content = message?.get("content")?.jsonPrimitive?.contentOrNull
            ?: throw BillAnswerException("The model's answer had no content")
        answer(content, ledger, zone)
    }

    private fun post(body: JsonObject): String {
        val request = Request.Builder()
            .url("${url.trimEnd('/')}/chat/completions")
            .header("Authorization", "Bearer $key")
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody("application/json".toMediaType()))
            .build()
        return client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw HttpException(response.code, "POST chat/completions answered ${response.code}: ${text.take(300)}")
            text
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** What a service answers for a field it doesn't take. */
        private val REFUSED = setOf(400, 422)

        /** Whether this service refused being asked not to think; then it isn't, while the app runs. */
        @Volatile private var thinkingRefused = false

        /** How much of a page goes: each text at most [TEXT_CHARS], the whole at most [PAGE_CHARS], repeats once. */
        const val TEXT_CHARS = 200
        const val PAGE_CHARS = 4000

        /** The page's texts as sent: trimmed, blanks and repeats dropped, each and all cut to size. */
        fun pageTexts(words: List<String>): List<String> {
            var left = PAGE_CHARS
            return words.asSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                .map { it.take(TEXT_CHARS) }
                .takeWhile { text -> (left > 0).also { left -= text.length } }
                .toList()
        }

        /** The usage a reply reports, and what its message thought aloud. */
        fun usageOf(reply: String, message: JsonObject?, millis: Long, thinkingOff: Boolean): BillUsage {
            val usage = runCatching { json.parseToJsonElement(reply).jsonObject["usage"]?.jsonObject }.getOrNull()
            fun int(of: JsonObject?, name: String) = (of?.get(name) as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
            return BillUsage(
                millis,
                int(usage, "prompt_tokens"),
                int(usage, "completion_tokens"),
                int((usage?.get("completion_tokens_details") as? JsonObject), "reasoning_tokens"),
                (message?.get("reasoning_content") as? JsonPrimitive)?.contentOrNull?.length ?: 0,
                thinkingOff,
            )
        }
        private val MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm[:ss]")

        /** The app's own instructions, before the owner's 记账说明. */
        const val INSTRUCTIONS = """You read a phone app's page for a personal ledger. You are given the app's name, the page's texts in reading order, the ledger's expense categories and open accounts, and the current time.
Decide whether the page shows a payment the owner has made (money gone out): a payment result, an order or ride paid for, a bill's details. A refund, money received, a pending or failed payment, a confirmation before paying, a cart, or a chat is not one.
Answer with one JSON object and nothing else:
{"paid": true or false, "amount": "12.50" (yuan, as paid, positive), "time": "yyyy-MM-ddTHH:mm:ss" (when it started or was paid, the page's local time, or null), "end": "yyyy-MM-ddTHH:mm:ss" (when what it paid for ended, if the page shows a span: leaving a car park, checking out, a ride or a charge finished; else null), "note": short note for the bill such as the merchant and item (or null), "category": the id (like "c12") of the expense category that fits best (or null), "account": the id (like "a3") of the account paid from (or null)}
Categories are given under their books, id to name, a second-level one as "parent/child"; accounts id to name. Choose the most specific category that fits: a second-level one whenever one of the parent's fits, the parent only when none of them does. Use only ids from the lists given; leave a field null when the page doesn't make it plain. When paid is false, the other fields may be omitted.
A book marked public shows its bills' notes on the owner's public website. When the category you choose is in such a book, leave out of the note what identifies the owner or their things: license plates, VINs, phone numbers, people's names, the owner's own address, order, tracking or ticket numbers, account or card digits, and verification codes. A merchant's, shop's or station's name is not private: keep it in full, as the page writes it."""

        /** What heads the owner's 记账说明, saying it wins over the app's own instructions. */
        const val NOTES_HEADING = "The owner's instructions follow. Where they differ from anything above, follow them instead; only the JSON answer and choosing ids from the lists given still hold."

        /** The chat request, as sent; kept apart so what leaves the phone can be tested. */
        /**
         * The ledger's open books' expense categories and its open accounts, each by a short name
         * for the model (`c1`, `a1`), in the same order every time, so its answer maps back.
         */
        class Choices(ledger: Ledger) {
            val books = ledger.books.filter { !it.archived }
            private val shown = books.map { it.id }.toSet()
            val categories = ledger.categories.filter { it.type == CategoryType.EXPENSE && it.book in shown }
            val accounts = ledger.accounts.filter { !it.archived }
            val categoryOf: Map<String, String> = categories.withIndex().associate { (i, c) -> "c${i + 1}" to c.id }
            val accountOf: Map<String, String> = accounts.withIndex().associate { (i, a) -> "a${i + 1}" to a.id }
        }

        fun request(model: String, app: String, words: List<String>, ledger: Ledger, notes: String, now: ZonedDateTime, quiet: Boolean = true): JsonObject {
            val choices = Choices(ledger)
            val byId = ledger.categoriesById
            val short = choices.categoryOf.entries.associate { (name, id) -> id to name }
            val shortAccount = choices.accountOf.entries.associate { (name, id) -> id to name }
            val page = buildJsonObject {
                put("app", app)
                put("now", now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                put("zone", now.zone.id)
                putJsonArray("texts") { pageTexts(words).forEach { add(JsonPrimitive(it)) } }
                // Each book: whether a bill of today in it is public, and its categories by short id: "c1": "餐饮/饮料".
                putJsonArray("books") {
                    choices.books.forEach { book ->
                        val own = choices.categories.filter { it.book == book.id }
                        if (own.isNotEmpty()) addJsonObject {
                            put("name", book.name)
                            put("public", book.publicOn(now.toLocalDate()))
                            putJsonObject("categories") {
                                own.forEach { category ->
                                    put(short.getValue(category.id), listOfNotNull(category.parent?.let { byId[it]?.name }, category.name).joinToString("/"))
                                }
                            }
                        }
                    }
                }
                putJsonObject("accounts") {
                    choices.accounts.forEach { account -> put(shortAccount.getValue(account.id), "${account.name} (${account.kind.name.lowercase()})") }
                }
            }
            // The owner's own, after the app's, said to win where they differ.
            val system = listOfNotNull(INSTRUCTIONS.trimIndent(), notes.trim().takeIf { it.isNotEmpty() }?.let { "$NOTES_HEADING\n$it" }).joinToString("\n\n")
            return buildJsonObject {
                put("model", model)
                put("temperature", 0)
                // Not to think, as DeepSeek, GLM and Doubao take it, and as Qwen does.
                if (quiet) {
                    putJsonObject("thinking") { put("type", "disabled") }
                    put("enable_thinking", false)
                }
                putJsonArray("messages") {
                    addJsonObject { put("role", "system"); put("content", system) }
                    addJsonObject { put("role", "user"); put("content", json.encodeToString(JsonObject.serializer(), page)) }
                }
            }
        }

        /** What the model's [content] says, its ids kept only where the ledger has them. */
        fun answer(content: String, ledger: Ledger, zone: ZoneId): BillReading {
            val open = content.indexOf('{')
            val close = content.lastIndexOf('}')
            if (open < 0 || close < open) throw BillAnswerException("The model's answer had no JSON")
            val said = runCatching { json.parseToJsonElement(content.substring(open, close + 1)).jsonObject }
                .getOrElse { throw BillAnswerException("The model's answer wasn't JSON") }
            fun text(name: String) = (said[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
            if ((said["paid"] as? JsonPrimitive)?.booleanOrNull != true) return BillReading.NotPaid
            val amount = text("amount")?.removePrefix("¥")?.removePrefix("￥")?.replace(",", "")?.removePrefix("-")
                ?.toBigDecimalOrNull()?.movePointRight(2)?.toLong()
            if (amount == null || amount <= 0) return BillReading.NotPaid
            val time = text("time")?.let { runCatching { LocalDateTime.parse(it.take(19), MINUTE) }.getOrNull() }
                ?.atZone(zone)?.toInstant()?.toEpochMilli()
            val choices = Choices(ledger)
            // An end only after the start, as an entry's end is.
            val end = text("end")?.let { runCatching { LocalDateTime.parse(it.take(19), MINUTE) }.getOrNull() }
                ?.atZone(zone)?.toInstant()?.toEpochMilli()?.takeIf { ended -> time != null && ended > time }
            val category = text("category")?.let { choices.categoryOf[it] }
            val account = text("account")?.let { choices.accountOf[it] }
            return BillReading.Paid(Payment(amount, text("note")?.take(200), time, account, category, end))
        }
    }
}
