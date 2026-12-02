package cc.hyoban.moments.data.ai

import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.HttpException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit

// The owner's model, as every AI feature asks it: any service that speaks OpenAI's chat
// completions, at the address and with the key set in 服务, asked straight from the device. What
// each feature sends is its own to say (and the guide's to list); this only carries it.

/** A model's answer that couldn't be read. */
class ChatAnswerException(message: String) : IOException(message)

/** A function the model called: its call's [id], the function's [name] and its [arguments] as written. */
data class ChatCall(val id: String, val name: String, val arguments: String)

/**
 * An answer streaming in as OpenAI's chat completions stream one: each event's `data` taken in
 * order, its words, thoughts and tool calls' pieces put together, and the message they make at the end.
 */
class ChatStream {
    private val saying = StringBuilder()
    private val thinking = StringBuilder()
    private val calling = sortedMapOf<Int, Call>()

    private class Call(var id: String = "", var name: String = "", val arguments: StringBuilder = StringBuilder())

    /** What one event added: words, thoughts, or neither (only pieces of calls, or nothing). */
    data class Took(val said: Boolean = false, val thought: Boolean = false)

    /** What it has said so far. */
    val said: String get() = saying.toString()

    /** What it has thought so far. */
    val thought: String get() = thinking.toString()

    /** Its calls so far, in order, their arguments as far as they have come. */
    val calls: List<ChatCall> get() = calling.values.map { ChatCall(it.id, it.name, it.arguments.toString()) }

    /** Takes [data], one event's; a stream that reports an error fails. */
    fun take(data: String): Took {
        val event = runCatching { Json.parseToJsonElement(data).jsonObject }.getOrNull() ?: return Took()
        (event["error"] as? JsonObject)?.let { error ->
            throw ChatAnswerException((error["message"] as? JsonPrimitive)?.contentOrNull ?: "The model's stream failed")
        }
        val delta = ((event["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("delta") as? JsonObject ?: return Took()
        val thought = ChatClient.thoughtOf(delta)?.also { thinking.append(it) } != null
        val said = (delta["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.also { saying.append(it) } != null
        (delta["tool_calls"] as? JsonArray).orEmpty().forEach { piece ->
            val part = piece as? JsonObject ?: return@forEach
            val index = (part["index"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: 0
            val call = calling.getOrPut(index) { Call() }
            (part["id"] as? JsonPrimitive)?.contentOrNull?.let { call.id = it }
            val function = part["function"] as? JsonObject
            (function?.get("name") as? JsonPrimitive)?.contentOrNull?.let { call.name += it }
            (function?.get("arguments") as? JsonPrimitive)?.contentOrNull?.let { call.arguments.append(it) }
        }
        return Took(said, thought)
    }

    /** The message the stream made, in the shape a whole answer's message has. */
    fun message(): JsonObject = buildJsonObject {
        put("role", "assistant")
        put("content", saying.toString())
        if (thinking.isNotEmpty()) put("reasoning_content", thinking.toString())
        if (calling.isNotEmpty()) {
            put(
                "tool_calls",
                JsonArray(
                    calling.values.map { call ->
                        buildJsonObject {
                            put("id", call.id)
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", call.name)
                                put("arguments", call.arguments.toString())
                            }
                        }
                    },
                ),
            )
        }
    }
}

/**
 * Asks the service at [url] (an OpenAI-compatible API's base, its `/chat/completions` beside
 * it) with [key], waiting up to [readSeconds] between bytes. Requests are cancelled with the
 * coroutine that made them.
 */
class ChatClient(
    url: String,
    private val key: String,
    client: OkHttpClient = Http.client,
    readSeconds: Long,
) {
    private val base = url.trimEnd('/')
    private val client = client.newBuilder().readTimeout(readSeconds, TimeUnit.SECONDS).build()

    /** The whole answer to [body], as the service wrote it. */
    suspend fun whole(body: JsonObject): String = withContext(Dispatchers.IO) {
        execute(request(body, stream = false)) { response -> response.body?.string().orEmpty() }
    }

    /**
     * Asks [body] streamed, giving [onEvent] each server-sent event's data as it comes; or, when
     * the service answers with JSON instead, the whole answer's message.
     */
    suspend fun stream(body: JsonObject, onEvent: suspend (String) -> Unit): JsonObject? = withContext(Dispatchers.IO) {
        var whole: JsonObject? = null
        execute(request(JsonObject(body + ("stream" to JsonPrimitive(true))), stream = true)) { response ->
            val source = response.body?.source() ?: throw ChatAnswerException("The model answered without a body")
            val type = response.body?.contentType()?.toString() ?: response.header("Content-Type").orEmpty()
            if (type.contains("json")) {
                whole = messageOf(source.readUtf8())
                return@execute
            }
            // An event is its data lines up to a blank one, joined by newlines (the SSE format's own rule);
            // comments and its other fields say nothing here.
            val data = StringBuilder()
            var lines = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line()
                if (line.isNullOrEmpty()) {
                    val event = data.toString().trim()
                    data.setLength(0)
                    lines = 0
                    if (event == "[DONE]") break
                    if (event.isNotEmpty()) onEvent(event)
                    if (line == null) break
                    continue
                }
                if (!line.startsWith("data:")) continue
                if (lines++ > 0) data.append('\n')
                data.append(line.removePrefix("data:").removePrefix(" "))
            }
        }
        whole
    }

    private fun request(body: JsonObject, stream: Boolean): Request = Request.Builder()
        .url("$base/chat/completions")
        .header("Authorization", "Bearer $key")
        .header("Accept", if (stream) "text/event-stream" else "application/json")
        .post(json.encodeToString(JsonObject.serializer(), body).toRequestBody("application/json".toMediaType()))
        .build()

    /** Runs [request], cancelled with the coroutine, and gives what [read] makes of a 2xx answer. */
    private suspend fun <T> execute(request: Request, read: suspend (Response) -> T): T {
        val call = client.newCall(request)
        val cancelling = currentCoroutineContext()[Job]?.invokeOnCompletion { if (it != null) call.cancel() }
        try {
            return call.execute().use { response ->
                if (!response.isSuccessful) {
                    val said = response.body?.string().orEmpty()
                    throw HttpException(response.code, "POST chat/completions answered ${response.code}: ${said.take(300)}")
                }
                read(response)
            }
        } finally {
            cancelling?.dispose()
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** What a service answers when it won't stream as asked. */
        val STREAM_REFUSED = setOf(400, 404, 405, 415, 422, 501)

        /**
         * What a model thought before answering, as the services that show it put it beside the words:
         * `reasoning_content` (DeepSeek, Qwen and most) or `reasoning` (OpenRouter).
         */
        fun thoughtOf(message: JsonObject): String? =
            listOf("reasoning_content", "reasoning").firstNotNullOfOrNull { (message[it] as? JsonPrimitive)?.contentOrNull?.takeIf { text -> text.isNotEmpty() } }

        /** The message of a whole answer, `{"choices":[{"message":…}]}`. */
        fun messageOf(reply: String): JsonObject = runCatching {
            (json.parseToJsonElement(reply).jsonObject["choices"] as JsonArray).first().jsonObject["message"]!!.jsonObject
        }.getOrElse { throw ChatAnswerException("The model's answer had no message") }

        /** The models the service at [url] offers with [key] (`GET /models`), by their ids, in order. */
        suspend fun models(url: String, key: String, client: OkHttpClient = Http.client): List<String> = withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("$url/models")
                .header("Authorization", "Bearer $key")
                .header("Accept", "application/json")
                .build()
            val answer = client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw HttpException(response.code, "GET models answered ${response.code}: ${body.take(300)}")
                body
            }
            modelsOf(answer)
        }

        /** The ids in a `/models` answer, `{"data":[{"id":…}]}`, without repeats, sorted. */
        fun modelsOf(answer: String): List<String> {
            val data = runCatching { json.parseToJsonElement(answer).jsonObject["data"] as? JsonArray }.getOrNull()
                ?: throw ChatAnswerException("The service's model list had no data")
            return data.mapNotNull { (it as? JsonObject)?.let { model -> PlanArgs.text(model["id"]) } }.distinct().sorted()
        }
    }
}
