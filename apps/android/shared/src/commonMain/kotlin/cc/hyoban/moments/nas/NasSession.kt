package cc.hyoban.moments.nas

import cc.hyoban.moments.core.Prefs
import cc.hyoban.moments.core.Setting
import cc.hyoban.moments.core.Token
import cc.hyoban.moments.core.runSuspendCatching
import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.data.await
import cc.hyoban.moments.core.logWarning
import cc.hyoban.moments.nas.NasProtocol.obj
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.PublicKey
import java.util.concurrent.TimeUnit

/**
 * Reaching the [Nas] and being signed in to it: the home network tried first, the address it
 * answered at last, the session, and the signed-in [call] its photo app's API is read with.
 */
internal class NasSession(
    private val prefs: Prefs,
    private val link: Setting,
    private val user: Setting,
    private val password: Token,
    private val clientId: String,
    private val client: OkHttpClient,
) {
    class Session(val base: String, val uid: String, val token: String, val static: String, val key: PublicKey)

    /**
     * The session, read and written only under its own monitor, so [forget] (not suspending)
     * and the calls under [lock] see the same one. A sign-in begun before it was forgotten doesn't
     * keep what it made: the account may have changed meanwhile.
     */
    private class SessionHolder {
        private var session: Session? = null
        private var generation = 0

        @Synchronized fun get(): Session? = session

        @Synchronized fun generation(): Int = generation

        @Synchronized fun clear() {
            session = null
            generation++
        }

        @Synchronized fun keep(s: Session, since: Int) {
            if (generation == since) session = s
        }
    }

    /** Lets one call sign in at a time. */
    private val lock = Mutex()
    private val session = SessionHolder()

    /** The address it answered at last, tried first next time, so a lookup is needed only when that fails. */
    private var lastBase: String?
        get() = prefs.getString("base", null)
        set(value) = prefs.edit { if (value == null) remove("base") else putString("base", value) }

    /**
     * Its addresses on the home network, as UGREENlink last gave them: tried first every time, so at
     * home the photos come straight from it rather than round UGREENlink's relay.
     */
    private var near: List<String>
        get() = prefs.getString("near", null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()
        set(value) = prefs.edit { if (value.isEmpty()) remove("near") else putString("near", value.joinToString("\n")) }

    /** When the home network was last tried while signed in elsewhere. */
    private var nearTriedAt = 0L

    /** Whether that try found the home network answering, so the next call signs in there. */
    @Volatile private var homeAnswered = false

    /** Where the home network is tried while signed in elsewhere, so no call waits on it. */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()

    // Reaching the NAS ------------------------------------------------------------------

    /**
     * An address that answers the NAS's heartbeat: the home network's first, then the last one, else
     * by the link. Each address is tried once a time, so one that didn't answer isn't waited on again.
     */
    private suspend fun reach(): String = withContext(Dispatchers.IO) {
        val value = link.value
        val byId = !(value.contains("://") || value.contains('.') || value.contains(':'))
        // None known yet (a link set up before they were kept): asked for once.
        if (byId && near.isEmpty()) runSuspendCatching { lookup(value) }
        val tried = mutableSetOf<String>()
        suspend fun answering(bases: List<String>, seconds: Long): String? =
            firstAlive(bases.filter { tried.add(it) }, seconds)
        val base = answering(near, NEAR_SECONDS)
            ?: lastBase?.let { answering(listOf(it), 3) }
            ?: run {
                val candidates = if (!byId) listOf(if (value.contains("://")) value.trimEnd('/') else "https://$value") else lookup(value)
                if (candidates.isEmpty()) throw NasException(NasFailure.NOT_FOUND, "UGREENlink knows no $value")
                // The home network's first, together, then the rest: the relay is the slowest.
                val (home, far) = candidates.partition { it in near }
                answering(home, 3) ?: answering(far, 8)
            }
            ?: throw NasException(NasFailure.UNREACHABLE, "no address answered")
        lastBase = base
        base
    }

    /** The first of [bases] to answer, the others stopped then rather than waited for; null when none does. */
    private suspend fun firstAlive(bases: List<String>, seconds: Long): String? {
        if (bases.isEmpty()) return null
        val quick = client.newBuilder().connectTimeout(seconds, TimeUnit.SECONDS).readTimeout(seconds, TimeUnit.SECONDS).build()
        return channelFlow { bases.forEach { base -> launch { if (alive(quick, base)) send(base) } } }.firstOrNull()
    }

    private suspend fun alive(quick: OkHttpClient, base: String): Boolean = try {
        quick.newCall(Request.Builder().url("$base/ugreen/v1/verify/heartbeat").build()).await().use { response ->
            response.isSuccessful && response.body?.string()?.let { json.parseToJsonElement(it) as? JsonObject }?.get("code")?.jsonPrimitive?.int == 200
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    /** Where UGREENlink says the NAS of [id] is, its home-network addresses kept as [near]. */
    private suspend fun lookup(id: String): List<String> {
        val body = buildJsonObject { put("alias", id) }.toString().toRequestBody(jsonType)
        val request = Request.Builder().url(NasProtocol.LOOKUP).post(body).header("lang", "zh-CN").build()
        val text = try {
            client.newCall(request).await().use { it.body?.string().orEmpty() }
        } catch (e: IOException) {
            throw NasException(NasFailure.UNREACHABLE, "UGREENlink not reached", e)
        }
        val answer = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        if (answer?.get("code")?.jsonPrimitive?.content != "200") throw NasException(NasFailure.NOT_FOUND, "UGREENlink: $text")
        near = NasProtocol.near(answer)
        return NasProtocol.candidates(answer)
    }

    // Signing in ------------------------------------------------------------------------

    /**
     * The session, signed in again at home when it was made elsewhere (the relay, DDNS) and the home
     * network has answered since, so coming home speeds it up. The home network is tried in the
     * background, no more than every [NEAR_RETRY_MS], so away from home no call waits on it.
     */
    private suspend fun signedIn(): Session {
        val s = session.get() ?: return signIn()
        val home = near
        if (home.isEmpty() || s.base in home) return s
        if (homeAnswered) {
            session.clear()
            return signIn()
        }
        val now = System.currentTimeMillis()
        if (now - nearTriedAt > NEAR_RETRY_MS) {
            nearTriedAt = now
            background.launch { if (firstAlive(home, NEAR_SECONDS) != null) homeAnswered = true }
        }
        return s
    }

    /** Signs in as the web app does: the password under the key /verify/check gives, then /verify/login. */
    private suspend fun signIn(): Session = withContext(Dispatchers.IO) {
        homeAnswered = false
        val since = session.generation()
        val base = reach()
        val check = Request.Builder().url("$base/ugreen/v1/verify/check")
            .post(buildJsonObject { put("username", user.value) }.toString().toRequestBody(jsonType)).build()
        val checkKey = client.newCall(check).await().use { it.header("x-rsa-token") }
            ?: throw NasException(NasFailure.OTHER, "no key to sign in with")
        val login = buildJsonObject {
            put("username", user.value)
            put("password", NasProtocol.encrypt(password.value, NasProtocol.publicKey(checkKey)))
            put("keepalive", true)
            put("otp", true)
            put("is_simple", true)
        }
        val answer = client.newCall(Request.Builder().url("$base/ugreen/v1/verify/login").post(login.toString().toRequestBody(jsonType)).build())
            .await().use { parse(it.body?.string()) }
        val data = answer.obj("data")
        val token = data?.text("token")
        val key = data?.text("public_key")
        if (answer.code() != 200 || token == null || key == null) {
            logWarning(TAG, "nas: sign-in refused (${answer.code()}) ${answer.text("msg")}")
            throw NasException(NasFailure.SIGN_IN, answer.text("msg") ?: "sign-in refused")
        }
        Session(base, data.text("uid").orEmpty(), token, data.text("static_token") ?: token, NasProtocol.publicKey(key)).also { session.keep(it, since) }
    }

    private fun parse(text: String?): JsonObject =
        runCatching { json.parseToJsonElement(text.orEmpty()) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())

    private fun JsonObject.code() = (get("code") as? JsonPrimitive)?.content?.toIntOrNull()
    private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() && it != "null" }

    /** The headers and cookie every signed-in request carries; the token is encrypted afresh each time. */
    private fun Request.Builder.signed(s: Session): Request.Builder {
        val token = NasProtocol.encrypt(s.token, s.key)
        return header("x-ugreen-token", token)
            .header("x-ugreen-security-key", NasProtocol.md5(s.token))
            .header("client-id", clientId)
            // The photo app's API version the web app asks for; its lists' shapes follow it.
            .header("Album-Api-Version", "6")
            .header("Cookie", "token_uid=${s.uid}; token=$token")
    }

    /** A signed-in call of [path] with [body] (a POST) or none (a GET with [query]); signed in again once when the session has gone. */
    suspend fun call(path: String, body: JsonObject? = null, query: Map<String, String> = emptyMap()): JsonObject? = lock.withLock {
        withContext(Dispatchers.IO) {
            repeat(2) { attempt ->
                val s = signedIn()
                val url = "${s.base}/ugreen/$path".toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
                val request = Request.Builder().url(url).signed(s)
                    .apply { if (body != null) post(body.toString().toRequestBody(jsonType)) }.build()
                val answer = try {
                    client.newCall(request).await().use { response ->
                        if (!response.isSuccessful) throw HttpException(response.code, "$path answered ${response.code}")
                        parse(response.body?.string())
                    }
                } catch (e: HttpException) {
                    // Reached, but refused: a session gone is signed in again; anything else is said as it is.
                    session.clear()
                    if (e.code != 401 && e.code != 403) throw NasException(NasFailure.OTHER, e.message ?: "$path refused", e)
                    if (attempt == 1) throw NasException(NasFailure.SIGN_IN, "$path refused the session", e)
                    return@repeat
                } catch (e: IOException) {
                    // The address may have changed (left home): look again next time.
                    session.clear()
                    lastBase = null
                    if (attempt == 1) throw NasException(NasFailure.UNREACHABLE, "$path not reached", e)
                    return@repeat
                }
                if (answer.code() == 200) return@withContext answer.obj("data")
                logWarning(TAG, "nas: $path answered ${answer.code()} ${answer.text("msg")}")
                session.clear()
                if (attempt == 1) throw NasException(NasFailure.OTHER, answer.text("msg") ?: "$path refused")
            }
            null
        }
    }

    /** The session a stream's address is signed with, signed in first when there is none. */
    suspend fun current(): Session = lock.withLock { withContext(Dispatchers.IO) { signedIn() } }

    /** Forgets the session, so the next call signs in again (as someone else, maybe). */
    fun forget() = session.clear()

    companion object {
        /** How long a home-network address has to answer before the others are tried. */
        private const val NEAR_SECONDS = 2L
        /** How often a session made elsewhere tries the home network again. */
        private const val NEAR_RETRY_MS = 30_000L
        private const val TAG = "Moments"
    }
}
