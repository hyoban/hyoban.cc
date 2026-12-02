package cc.hyoban.moments.data

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.coroutines.resumeWithException
import java.io.IOException
import java.util.concurrent.TimeUnit

// One HTTP client for the whole app: the API's records and routes, Coil's photos and
// Media3's clips and videos all go through it, so they share its connections (HTTP/2 to
// the same few hosts) and its timeouts.

/** A server answered [code], not 2xx: what the app says of a failure tells these apart. */
open class HttpException(val code: Int, message: String) : IOException(message)

object Http {
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** A GET of [url] for JSON, with [token] as the bearer and [userAgent] when there are. */
    private fun jsonRequest(url: String, token: String?, userAgent: String? = null) = Request.Builder().url(url).header("Accept", "application/json")
        .apply { token?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") } }
        .apply { userAgent?.let { header("User-Agent", it) } }

    /** The body of a GET of [url] as text; an answer other than 2xx is an [HttpException]. */
    suspend fun getText(
        url: String,
        client: OkHttpClient = this.client,
        io: CoroutineDispatcher = Dispatchers.IO,
        token: String? = null,
        userAgent: String? = null,
    ): String =
        withContext(io) {
            client.newCall(jsonRequest(url, token, userAgent).build()).await().use { response ->
                if (!response.isSuccessful) throw HttpException(response.code, "GET $url answered ${response.code}")
                response.body?.string() ?: throw IOException("GET $url answered without a body")
            }
        }

    /** A body and the ETag it came with. */
    data class Tagged(val text: String, val etag: String?)

    /**
     * The body of a GET of [url] with its ETag, or null when the server says the one
     * kept, of [etag], hasn't changed; an answer other than 2xx or 304 is an [HttpException].
     */
    suspend fun getIfChanged(url: String, etag: String?, client: OkHttpClient = this.client, io: CoroutineDispatcher = Dispatchers.IO, token: String? = null): Tagged? =
        withContext(io) {
            val request = jsonRequest(url, token)
                .apply { if (etag != null) header("If-None-Match", etag) }
                .build()
            client.newCall(request).await().use { response ->
                if (response.code == 304) return@use null
                if (!response.isSuccessful) throw HttpException(response.code, "GET $url answered ${response.code}")
                Tagged(response.body?.string() ?: throw IOException("GET $url answered without a body"), response.header("ETag"))
            }
        }
}

/**
 * The answer to this call, cancelled with the coroutine waiting for it: a blocking `execute()`
 * goes on sending however long its link takes after whoever asked for it has stopped, as
 * publishing's uploads did once cancelled. The caller closes the response.
 */
suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) {
                // One answered as the caller stopped is closed, not left holding its connection.
                continuation.resume(response) { _, value, _ -> value.close() }
            }

            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
        },
    )
}
