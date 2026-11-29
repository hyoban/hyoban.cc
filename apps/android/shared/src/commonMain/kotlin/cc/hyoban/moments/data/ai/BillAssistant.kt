package cc.hyoban.moments.data.ai

import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.ledger.CategoryType
import cc.hyoban.moments.ledger.Ledger
import cc.hyoban.moments.ledger.Payment
import cc.hyoban.moments.ledger.PaymentApp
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

// 自动记账 by the owner's model: the words of the page in front of WeChat Pay or Alipay, read when
// the side key asks, sent with the names of the ledger's books, expense categories and open
// accounts (no balances, no bills), the device's time and zone, and 记账说明 after the app's own
// instructions, to the same OpenAI-compatible service as 和 AI 规划. Nothing is written until the
// bill's form it opens is saved.

/** What the model made of a page: a payment made, or nothing to write. */
sealed interface BillReading {
    data class Paid(val payment: Payment) : BillReading
    data object NotPaid : BillReading
}

class BillAnswerException(message: String) : IOException(message)

class BillAssistant(
    private val url: String,
    private val key: String,
    private val model: String,
    client: OkHttpClient = Http.client,
) {
    private val client = client.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    /** Asks the model what [words], [app]'s page in reading order, shows. */
    suspend fun read(
        app: PaymentApp,
        words: List<String>,
        ledger: Ledger,
        notes: String,
        zone: ZoneId = ZoneId.systemDefault(),
        now: ZonedDateTime = ZonedDateTime.now(zone),
    ): BillReading = withContext(Dispatchers.IO) {
        val body = request(model, app, words, ledger, notes, now)
        val request = Request.Builder()
            .url("${url.trimEnd('/')}/chat/completions")
            .header("Authorization", "Bearer $key")
            .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody("application/json".toMediaType()))
            .build()
        val reply = client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw HttpException(response.code, "POST chat/completions answered ${response.code}: ${text.take(300)}")
            text
        }
        val content = runCatching {
            PlanAssistant.messageOf(reply)["content"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: throw BillAnswerException("The model's answer had no content")
        answer(app, content, ledger, zone)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private val MINUTE = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm[:ss]")

        /** The app's own instructions, before the owner's 记账说明. */
        const val INSTRUCTIONS = """You read a payment app's page for a personal ledger. You are given the page's texts in reading order, the ledger's expense categories and open accounts, and the current time.
Decide whether the page shows a payment the owner has made (money gone out). A refund, money received, a pending or failed payment, a confirmation before paying, or a chat is not one.
Answer with one JSON object and nothing else:
{"paid": true or false, "amount": "12.50" (yuan, as paid, positive), "time": "yyyy-MM-ddTHH:mm:ss" (the payment's local time as the page says, or null), "note": short note for the bill such as the merchant and item (or null), "category": the id of the expense category that fits best (or null), "account": the id of the account paid from (or null)}
Use only ids from the lists given; leave a field null when the page doesn't make it plain. When paid is false, the other fields may be omitted."""

        /** The chat request, as sent; kept apart so what leaves the phone can be tested. */
        fun request(model: String, app: PaymentApp, words: List<String>, ledger: Ledger, notes: String, now: ZonedDateTime): JsonObject {
            val books = ledger.books.filter { !it.archived }
            val shown = books.map { it.id }.toSet()
            val categories = ledger.categories.filter { it.type == CategoryType.EXPENSE && it.book in shown }
            val byId = ledger.categoriesById
            val page = buildJsonObject {
                put("app", if (app == PaymentApp.WECHAT) "WeChat Pay" else "Alipay")
                put("now", now.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME))
                put("zone", now.zone.id)
                putJsonArray("texts") { words.map { it.trim() }.filter { it.isNotEmpty() }.forEach { add(JsonPrimitive(it)) } }
                putJsonArray("categories") {
                    categories.forEach { category ->
                        addJsonObject {
                            put("id", category.id)
                            put("name", listOfNotNull(category.parent?.let { byId[it]?.name }, category.name).joinToString(" / "))
                            put("book", books.firstOrNull { it.id == category.book }?.name)
                        }
                    }
                }
                putJsonArray("accounts") {
                    ledger.accounts.filter { !it.archived }.forEach { account ->
                        addJsonObject {
                            put("id", account.id)
                            put("name", account.name)
                            put("kind", account.kind.name.lowercase())
                        }
                    }
                }
            }
            val system = listOf(INSTRUCTIONS.trimIndent(), notes.trim()).filter { it.isNotEmpty() }.joinToString("\n\n")
            return buildJsonObject {
                put("model", model)
                putJsonArray("messages") {
                    addJsonObject { put("role", "system"); put("content", system) }
                    addJsonObject { put("role", "user"); put("content", json.encodeToString(JsonObject.serializer(), page)) }
                }
            }
        }

        /** What the model's [content] says, its ids kept only where the ledger has them. */
        fun answer(app: PaymentApp, content: String, ledger: Ledger, zone: ZoneId): BillReading {
            val start = content.indexOf('{')
            val end = content.lastIndexOf('}')
            if (start < 0 || end < start) throw BillAnswerException("The model's answer had no JSON")
            val said = runCatching { json.parseToJsonElement(content.substring(start, end + 1)).jsonObject }
                .getOrElse { throw BillAnswerException("The model's answer wasn't JSON") }
            fun text(name: String) = (said[name] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
            if ((said["paid"] as? JsonPrimitive)?.booleanOrNull != true) return BillReading.NotPaid
            val amount = text("amount")?.removePrefix("¥")?.removePrefix("￥")?.replace(",", "")?.removePrefix("-")
                ?.toBigDecimalOrNull()?.movePointRight(2)?.toLong()
            if (amount == null || amount <= 0) return BillReading.NotPaid
            val time = text("time")?.let { runCatching { LocalDateTime.parse(it.take(19), MINUTE) }.getOrNull() }
                ?.atZone(zone)?.toInstant()?.toEpochMilli()
            val category = text("category")?.takeIf { id -> ledger.categoriesById[id]?.type == CategoryType.EXPENSE }
            val account = text("account")?.takeIf { id -> ledger.accountsById[id]?.archived == false }
            return BillReading.Paid(Payment(app, amount, text("note")?.take(200), time, account, category))
        }
    }
}
