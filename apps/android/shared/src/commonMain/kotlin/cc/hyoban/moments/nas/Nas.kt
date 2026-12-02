package cc.hyoban.moments.nas

import androidx.compose.ui.graphics.ImageBitmap
import cc.hyoban.moments.core.Prefs
import cc.hyoban.moments.core.Setting
import cc.hyoban.moments.core.rethrowIfCancellation
import cc.hyoban.moments.core.runSuspendCatching
import cc.hyoban.moments.data.local.PhotoRef
import cc.hyoban.moments.data.spec.NasLink
import cc.hyoban.moments.core.logWarning
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import cc.hyoban.moments.core.Token
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.HttpException
import cc.hyoban.moments.data.media.HeifExif
import cc.hyoban.moments.data.media.MediaCache
import cc.hyoban.moments.nas.NasProtocol.obj
import cc.hyoban.moments.data.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.security.PublicKey
import java.util.concurrent.TimeUnit
import cc.hyoban.moments.data.local.MotionPhotos
import cc.hyoban.moments.data.local.Photos
import java.nio.ByteBuffer

/** Why the NAS couldn't be reached or signed in to, for the words the picker shows. */
enum class NasFailure { NOT_FOUND, UNREACHABLE, SIGN_IN, OTHER }

class NasException(val failure: NasFailure, message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Where the photos of the NAS go when they are kept on the device: the phone's gallery, in its Here
 * album, or a folder of the computer's. One already kept is found again rather than kept twice.
 */
interface NasKeep {
    /** [photo], already kept, or null. */
    fun existing(photo: NasPhoto): PhotoRef?

    /** Keeps [photo] as [write] writes it, and gives where it is; nothing is kept if [write] throws. */
    suspend fun save(photo: NasPhoto, write: suspend (OutputStream) -> Unit): PhotoRef
}

/**
 * The owner's UGREEN NAS, its photo app's photos and albums, for 相册 and 选照片: where it is (its
 * UGREENlink ID, looked up, or an address), who signs in, and the session once signed in. The
 * password is kept beside the WebDAV backup's, out of the device's backups ([password]); what is
 * read off it is kept under [cacheDir], and its originals are kept on the device by [keep].
 */
class Nas(
    private val prefs: Prefs,
    val password: Token,
    cacheDir: File,
    private val keep: NasKeep,
    private val clientId: String,
    private val client: OkHttpClient = Http.client.newBuilder().dns(NasProtocol.homeDns).build(),
) {
    /** The UGREENlink ID, or the NAS's own address. */
    val link = Setting(prefs, "link", "")
    val user = Setting(prefs, "user", "")

    val configured get() = link.isSet && user.isSet && password.isSet

    fun change(link: String, user: String, password: String) {
        this.link.set(link.trim())
        this.user.set(user.trim())
        if (password.isNotEmpty()) this.password.set(password)
        forgetSession()
    }

    fun forget() {
        link.set("")
        user.set("")
        password.set("")
        forgetSession()
    }

    private class Session(val base: String, val uid: String, val token: String, val static: String, val key: PublicKey)

    /**
     * The session, read and written only under its own monitor, so [forgetSession] (not suspending)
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

    private fun forgetSession() {
        session.clear()
        synchronized(thumbs) { thumbs.clear() }
    }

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
    private suspend fun call(path: String, body: JsonObject? = null, query: Map<String, String> = emptyMap()): JsonObject? = lock.withLock {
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

    // The photos ------------------------------------------------------------------------

    /** A page of the photos and videos in the timeline, newest first, and how many there are. */
    suspend fun timeline(offset: Int, limit: Int = PAGE, query: NasQuery = NasQuery()): Pair<List<NasPhoto>, Int?> {
        val data = call("v5/photo/picture/timeline/list", buildJsonObject {
            put("limit", limit)
            put("offset", offset)
            put("sort_order", 0)
            put("sort_by", 0)
            timelineFilters(query)
            put("total", 1)
        })
        return NasProtocol.photos(data) to (data?.get("total") as? JsonPrimitive)?.content?.toIntOrNull()
    }

    /**
     * The timeline's days, newest first, with how many each holds, under the same filters as its
     * list: what the web app lays its timeline out by before reading a photo, and reads from the
     * offset of the day it is taken to.
     */
    suspend fun timelineDays(query: NasQuery = NasQuery()): List<NasDay> = NasProtocol.days(call("v5/photo/picture/timeline/node", buildJsonObject {
        timelineFilters(query)
        put("level", 0)
    }))

    /**
     * The kinds and EXIF conditions of [query], as the web app sends them, with the owner's files and
     * those shared; every EXIF field there, empty where none is chosen.
     */
    private fun JsonObjectBuilder.timelineFilters(query: NasQuery) {
        put("type_option", NasProtocol.typeOption(query.kinds, raw = true))
        rangeOption()
        put("advanced_option", NasProtocol.advancedOption(query.exif))
    }

    private fun JsonObjectBuilder.rangeOption() =
        putJsonObject("range_option") { put("personal", 1); put("share", 1); put("share_manage", 0); put("share_download", 0); put("share_view_only", 0) }

    /**
     * Each EXIF condition's values among the timeline's photos that [query]'s kinds and conditions
     * leave, as the web app's 高级筛选 lists them: those already chosen keep their own field's others.
     */
    suspend fun options(query: NasQuery): Map<String, List<NasOption>> = NasProtocol.options(call("v5/photo/picture/option", buildJsonObject {
        put("type_option", NasProtocol.typeOption(query.kinds, raw = true))
        put("advanced_option", NasProtocol.advancedOption(query.exif))
        put("is_collection", false)
        rangeOption()
    }))

    /** The owner's albums: their own, those kept by a rule, and those shared with them. */
    suspend fun albums(): List<NasAlbum> = NasProtocol.albums(call("v5/photo/album/list", buildJsonObject {
        put("sort_by", 4)
        put("sort_order", 0)
        put("album_select", 1)
        putJsonArray("share_select") { add(JsonPrimitive(1)); add(JsonPrimitive(2)) }
        putJsonArray("album_type") { add(JsonPrimitive(1)); add(JsonPrimitive(2)); add(JsonPrimitive(3)) }
        put("limit", 200)
        put("offset", 0)
        put("get_show_type", 1)
    }))

    /** A page of [album]'s photos and videos, newest first. */
    suspend fun albumPhotos(album: NasAlbum, offset: Int, limit: Int = PAGE, kinds: Set<NasKind> = emptySet()): Pair<List<NasPhoto>, Int?> {
        val data = call("v5/photo/album/picture/list", buildJsonObject {
            put("album_uuid", album.uuid)
            put("album_type", album.type)
            put("limit", limit)
            put("offset", offset)
            put("sort_by", 0)
            put("sort_order", 0)
            put("type_option", NasProtocol.typeOption(kinds, raw = false))
            putJsonObject("provider_option") { put("provider_mine", 1); put("provider_other", 1); put("provider_uids", JsonArray(emptyList())) }
            put("total", 1)
        })
        return NasProtocol.photos(data, album) to (data?.get("total") as? JsonPrimitive)?.content?.toIntOrNull()
    }

    /**
     * Where every photo with a place was taken, as the web app's map reads them: the owner's
     * files and those shared, [SPOTS] at a time until a page comes short.
     */
    suspend fun spots(): List<NasSpot> = buildList {
        while (true) {
            val page = NasProtocol.spots(call("v5/photo/ai/map/gps/list", buildJsonObject {
                put("offset", size)
                put("limit", SPOTS)
                put("total", 0)
                putJsonObject("range_option") { put("personal", 1); put("share", 1); put("share_manage", 0); put("share_download", 0); put("share_view_only", 0) }
            }))
            addAll(page)
            if (page.size < SPOTS) break
        }
    }.also { keepSpots(it) }

    /** A page of the photos with these [ids], a heap of the map's, as the NAS orders them. */
    suspend fun spotPhotos(ids: List<Long>, offset: Int, limit: Int = PAGE): List<NasPhoto> =
        NasProtocol.photos(call("v5/photo/ai/map/gps/photo", buildJsonObject {
            putJsonArray("ids") { ids.forEach { add(JsonPrimitive(it)) } }
            put("limit", limit)
            put("offset", offset)
            put("total", 1)
        }))

    /** The small thumbnail of the photo at [spot]. */
    suspend fun thumbnail(spot: NasSpot): ImageBitmap? =
        thumbnail(NasPhoto(spot.id, "", 0, null, null, video = false, live = false, duration = null, taken = null, uploaded = spot.uploaded))

    /** The stream of [photo] at [size]: a thumbnail, or the original. It wants the session's cookie and static token, no headers. */
    private suspend fun stream(photo: NasPhoto, size: Int): Request {
        val s = lock.withLock { withContext(Dispatchers.IO) { signedIn() } }
        val url: HttpUrl = "${s.base}/ugreen/v5/photo/picture/stream".toHttpUrl().newBuilder()
            .addQueryParameter("id", photo.id.toString())
            .addQueryParameter("size_type", size.toString())
            .apply { photo.album?.let { addQueryParameter("source_album_uuid", it.uuid); addQueryParameter("source_album_type", it.type.toString()) } }
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("upload_time", photo.uploaded.toString())
            .addQueryParameter("ugk", s.static)
            .build()
        return Request.Builder().url(url).header("Cookie", "token_uid=${s.uid}; token=${NasProtocol.encrypt(s.token, s.key)}").build()
    }

    /** [photo]'s original as a player asks for it: its address, and the cookie it wants. */
    suspend fun original(photo: NasPhoto): Pair<String, Map<String, String>> = playable(photo, NasProtocol.ORIGINAL)

    /** A live photo's clip as the NAS gives it apart, as a player asks for it: an iPhone's MOV, kept beside its still. */
    suspend fun liveStream(photo: NasPhoto): Pair<String, Map<String, String>> = playable(photo, NasProtocol.LIVE)

    private suspend fun playable(photo: NasPhoto, size: Int): Pair<String, Map<String, String>> {
        val request = stream(photo, size)
        return request.url.toString() to mapOf("Cookie" to request.header("Cookie").orEmpty())
    }

    /** The thumbnails read lately, the least lately used going first past [THUMBS]. */
    private val thumbs = object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap>) = size > THUMBS
    }

    /** Thumbnails kept on disk, from one visit to the next. */
    private val keptThumbs = MediaCache.nas(cacheDir, originals = false)

    /** The rest read off it that is worth keeping ([MediaCache.nasData]). */
    private val keptData = MediaCache.nasData(cacheDir)

    /** [photo]'s thumbnail at [size] if it is in memory already, without waiting. */
    fun cachedThumbnail(photo: NasPhoto, size: Int = NasProtocol.SMALL): ImageBitmap? =
        synchronized(thumbs) { thumbs["${photo.key}@$size"] }

    /**
     * [photo]'s thumbnail, [size] the stream's, small for the grid and big for the viewer; null when
     * it couldn't be had. Kept in memory, and on disk for the next visit.
     */
    @OptIn(ExperimentalResourceApi::class)
    suspend fun thumbnail(photo: NasPhoto, size: Int = NasProtocol.SMALL): ImageBitmap? {
        val key = "${photo.key}@$size"
        synchronized(thumbs) { thumbs[key] }?.let { return it }
        val kept = "${kept(photo)}@$size"
        return runSuspendCatching {
            withContext(Dispatchers.IO) { keptThumbs.bitmap(kept) } ?: run {
                val request = stream(photo, size)
                withContext(Dispatchers.IO) {
                    client.newCall(request).await().use { response ->
                        if (!response.isSuccessful) return@use null
                        response.body?.bytes()?.let { bytes ->
                            runCatching { bytes.decodeToImageBitmap() }.getOrNull()?.also { keptThumbs.put(kept, bytes) }
                        }
                    }
                }
            }
        }.onFailure { logWarning(TAG, "nas: thumbnail not read", it) }.getOrNull()?.also { synchronized(thumbs) { thumbs[key] = it } }
    }

    /** Originals fetched to be zoomed into, kept for adding and for the next visit. */
    private val originals = MediaCache.nas(cacheDir, originals = true)
    private val fetching = mutableMapOf<String, Mutex>()

    /** [photo] on another visit too: changed on the NAS, it is uploaded again. */
    private fun kept(photo: NasPhoto) = "${photo.id}-${photo.uploaded}"

    /**
     * Where a live photo's clip played from the NAS is kept on disk, the same from one sign-in to the
     * next: in its original ([original]) or apart ([liveStream]).
     */
    fun motionKey(photo: NasPhoto, apart: Boolean) = "nas/${if (apart) "live" else "original"}/${kept(photo)}"

    /** An iPhone live photo's clip if it is already down in the cache ([liveClip]). */
    fun cachedClip(photo: NasPhoto): File? = originals.file("live:${kept(photo)}")

    /** [photo]'s original if it is already down in the cache, whole. */
    fun cached(photo: NasPhoto): File? =
        originals.file(kept(photo))?.takeIf { photo.size <= 0 || it.length() == photo.size }

    /**
     * [photo]'s original in the cache, fetched the first time, for the viewer to read in tiles
     * as it zooms; null when it couldn't be had. Leaving the page stops the fetch. [progress] hears how
     * much of it has come, 0 to 1, where its size is known.
     */
    suspend fun fetchOriginal(photo: NasPhoto, progress: (Float) -> Unit = {}): File? {
        cached(photo)?.let { return it }
        val lock = synchronized(fetching) { fetching.getOrPut(photo.key) { Mutex() } }
        return lock.withLock {
            cached(photo) ?: try {
                val request = stream(photo, NasProtocol.ORIGINAL)
                withContext(Dispatchers.IO) {
                    val job = currentCoroutineContext()
                    client.newCall(request).await().use { response ->
                        if (!response.isSuccessful) throw HttpException(response.code, "original answered ${response.code}")
                        val body = response.body ?: throw IOException("original without a body")
                        val total = body.contentLength().takeIf { it > 0 } ?: photo.size.takeIf { it > 0 }
                        originals.put(kept(photo)) { out ->
                            body.byteStream().use { input ->
                                val buffer = ByteArray(1 shl 16)
                                var read = 0L
                                var told = -1
                                while (true) {
                                    if (!job.isActive) throw CancellationException()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    out.write(buffer, 0, n)
                                    read += n
                                    // In hundredths, so a large original isn't told thousands of times.
                                    val percent = if (total != null) (read * 100 / total).toInt() else -1
                                    if (percent > told) {
                                        told = percent
                                        progress(percent / 100f)
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                logWarning(TAG, "nas: original not read", e)
                null
            }
        }
    }

    /** Waits for [photo]'s original while it is being fetched; at once when it isn't. */
    suspend fun awaitFetch(photo: NasPhoto) {
        synchronized(fetching) { fetching[photo.key] }?.withLock { }
    }

    /** The start of [photo]'s original, enough for its EXIF. */
    suspend fun head(photo: NasPhoto): ByteArray? {
        val key = "head:${kept(photo)}"
        val kept = withContext(Dispatchers.IO) { keptData.bytes(key) }
        val file = if (kept == null) withContext(Dispatchers.IO) { cached(photo) } else null
        val start = kept ?: file?.let { withContext(Dispatchers.IO) { it.inputStream().use { input -> input.readNBytes(HEAD) } } }
            ?: readRange(photo, 0, HEAD.toLong()) ?: return null
        // A HEIF's EXIF is read as one block, and a phone's can run past the start.
        val end = HeifExif.end(start)?.takeIf { it > start.size && it <= MAX_HEAD }
        val whole = when {
            end == null -> start
            file != null -> withContext(Dispatchers.IO) { file.inputStream().use { input -> input.readNBytes(end.toInt()) } }
            else -> readRange(photo, start.size.toLong(), end)?.let { start + it } ?: start
        }
        // An original in the cache is read again from there; a head kept before is kept whole now.
        if (file == null && whole !== kept) withContext(Dispatchers.IO) { keptData.put(key, whole) }
        return whole
    }

    /** The bytes of [photo]'s original from [from] up to [until], or null. */
    private suspend fun readRange(photo: NasPhoto, from: Long, until: Long): ByteArray? = runSuspendCatching {
        val request = stream(photo, NasProtocol.ORIGINAL).newBuilder().header("Range", "bytes=$from-${until - 1}").build()
        withContext(Dispatchers.IO) {
            client.newCall(request).await().use { response ->
                if (!response.isSuccessful) return@use null
                // A server that ignores the range sends it all from the start: only usable from 0.
                if (from > 0 && response.code != 206) return@use null
                response.body?.byteStream()?.use { input -> input.readNBytes((until - from).toInt()) }
            }
        }
    }.getOrNull()

    /**
     * Keeps [photos]' originals on the device ([keep]), one after another, one already there
     * kept rather than saved twice. [progress] is how many are done and how far into
     * the one under way, 0 to 1.
     */
    suspend fun download(photos: List<NasPhoto>, progress: (Int, Float) -> Unit): List<PhotoRef> =
        photos.mapIndexed { index, photo ->
            progress(index, 0f)
            val request = stream(photo, NasProtocol.ORIGINAL)
            withContext(Dispatchers.IO) {
                (keep.existing(photo) ?: cached(photo)?.let { file ->
                    // Already down to be zoomed into: copied, not fetched again.
                    keep.save(photo) { out -> file.inputStream().use { it.copyTo(out) } }.also { progress(index, 1f) }
                } ?: keep.save(photo) { out ->
                    client.newCall(request).await().use { response ->
                        if (!response.isSuccessful) throw HttpException(response.code, "original answered ${response.code}")
                        val body = response.body ?: throw IOException("original without a body")
                        val total = body.contentLength().takeIf { it > 0 } ?: photo.size
                        val job = currentCoroutineContext()
                        body.byteStream().use { input ->
                            val buffer = ByteArray(1 shl 16)
                            var done = 0L
                            while (true) {
                                if (!job.isActive) throw CancellationException()
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                done += n
                                progress(index, if (total > 0) done.toFloat() / total else 0f)
                            }
                        }
                    }
                }).also { remember(it, photo) }
            }.also { ref -> if (photo.live) liveClip(ref) }
        }.also { progress(photos.size, 0f) }

    /**
     * Where a motion photo's clip starts in [photo]'s original, as the XMP at its start says; null for
     * an iPhone's live photo, whose clip the NAS keeps beside it ([liveStream]), or for any other.
     * Throws when the start of the original can't be read, so that isn't taken for an iPhone's.
     */
    suspend fun clipStart(photo: NasPhoto): Long? {
        if (photo.size <= 0) return null
        val head = head(photo) ?: throw IOException("the start of ${photo.name} not read")
        return MotionPhotos.clipStart(head, photo.size)
    }

    /**
     * The clip of the live photo kept at [ref] where the NAS keeps it beside the still (an
     * iPhone's MOV), read into the cache the first time; null for any other photo, a motion
     * photo's being inside its file, or when it couldn't be had.
     */
    suspend fun liveClip(ref: PhotoRef): File? {
        val photo = linkOf(ref)?.takeIf { ref.toString() in liveLinks() }?.let(::photo) ?: return null
        // A motion photo's clip is inside the copy itself; only an iPhone's is fetched.
        val inside = withContext(Dispatchers.IO) {
            runCatching {
                Photos.open(ref)?.use { it.readNBytes(HEAD) }
                    ?.let { MotionPhotos.videoLength(String(it, Charsets.ISO_8859_1)) != null }
            }.getOrNull()
        } ?: return null
        if (inside) return null
        return fetchClip(photo, probing = false)
    }

    /**
     * [link]'s original brought down as [download] brings a picked one, for a photo saved with that
     * link alone, which doesn't say whether it is live. With [live], an iPhone's clip is asked of
     * the NAS too and, if it has one, kept as a picked live photo's is ([liveClip]); a motion
     * photo's is inside its file already.
     */
    suspend fun downloadLinked(link: NasLink, live: Boolean): PhotoRef {
        val photo = photo(link)
        val ref = download(listOf(photo)) { _, _ -> }.single()
        if (!live || Photos.read(ref).motionStart != null) return ref
        if (fetchClip(photo, probing = true) != null) remember(ref, photo.copy(live = true))
        return ref
    }

    /**
     * The photo a Moment's photo linked to [link] is on the NAS, with its original's size, which its
     * clip's start is worked out from ([clipStart]): read by asking for the original's first byte and
     * kept, or the original's own once it is down; null when it couldn't be had.
     */
    suspend fun linkedPhoto(link: NasLink): NasPhoto? {
        val photo = photo(link)
        val key = "size:${kept(photo)}"
        val known = withContext(Dispatchers.IO) {
            keptData.bytes(key)?.takeIf { it.size == 8 }?.let { ByteBuffer.wrap(it).long }
                ?: cached(photo)?.length()?.takeIf { it > 0 }
        }
        val size = known ?: runSuspendCatching {
            val request = stream(photo, NasProtocol.ORIGINAL).newBuilder().header("Range", "bytes=0-0").build()
            withContext(Dispatchers.IO) {
                client.newCall(request).await().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                        ?: response.body?.contentLength()?.takeIf { response.code == 200 && it > 0 }
                }
            }
        }.onFailure { logWarning(TAG, "nas: size not read", it) }.getOrNull()?.also { total ->
            withContext(Dispatchers.IO) { keptData.put(key, ByteBuffer.allocate(8).putLong(total).array()) }
        } ?: return null
        return photo.copy(size = size)
    }

    /**
     * The clip the NAS keeps beside [photo] (an iPhone's MOV), for one not known to be live, read
     * into the cache the first time; null for one it has no clip for, which is kept too, so it isn't
     * asked again, or when the NAS couldn't be asked, which is asked again next time.
     */
    suspend fun probeClip(photo: NasPhoto): File? {
        cachedClip(photo)?.let { return it }
        val none = "still:${kept(photo)}"
        if (withContext(Dispatchers.IO) { keptData.bytes(none) } != null) return null
        return fetchClip(photo, probing = true, onNone = { keptData.put(none, byteArrayOf(1)) })
    }

    /**
     * [photo]'s clip as the NAS keeps it beside the still, read into the cache the first time. [probing]
     * when it isn't known to be live: only a video answered is taken for its clip, and [onNone] told
     * when the NAS answers with something else.
     */
    private suspend fun fetchClip(photo: NasPhoto, probing: Boolean, onNone: () -> Unit = {}): File? {
        val key = "live:${kept(photo)}"
        originals.file(key)?.let { return it }
        val lock = synchronized(fetching) { fetching.getOrPut(key) { Mutex() } }
        return lock.withLock {
            originals.file(key) ?: try {
                val request = stream(photo, NasProtocol.LIVE)
                withContext(Dispatchers.IO) {
                    client.newCall(request).await().use { response ->
                        if (!response.isSuccessful) {
                            if (probing) {
                                if (response.code == 404) onNone()
                                return@withContext null
                            }
                            throw HttpException(response.code, "live clip answered ${response.code}")
                        }
                        val body = response.body ?: throw IOException("live clip without a body")
                        if (probing && body.contentType()?.type != "video") {
                            onNone()
                            return@withContext null
                        }
                        originals.put(key) { out -> body.byteStream().use { it.copyTo(out, 1 shl 16) } }
                    }
                }
            } catch (e: Exception) {
                e.rethrowIfCancellation()
                logWarning(TAG, "nas: live clip not read", e)
                null
            }
        }
    }

    // What matching reads, kept ----------------------------------------------------------------

    /** How [photo] looks ([NasMatch.dHash] of its small thumbnail), kept once worked out; null if its thumbnail couldn't be had. */
    suspend fun look(photo: NasPhoto): Long? = remembered("look:${kept(photo)}") {
        thumbnail(photo, NasProtocol.SMALL)?.let(NasMatch::dHash)
    }

    /** A hash kept under [key], else [make]'s, kept for next time when there is one. */
    suspend fun remembered(key: String, make: suspend () -> Long?): Long? {
        withContext(Dispatchers.IO) { keptData.bytes(key) }?.takeIf { it.size == 8 }?.let { return ByteBuffer.wrap(it).long }
        return make()?.also { hash -> withContext(Dispatchers.IO) { keptData.put(key, ByteBuffer.allocate(8).putLong(hash).array()) } }
    }

    /**
     * The photos of [day] in the timeline, which starts at [start] in it: kept while the day holds
     * as many as it did, read again once it holds more or fewer.
     */
    suspend fun dayPhotos(day: NasDay, start: Int): List<NasPhoto> {
        keptDay(day)?.let { return it }
        val photos = timelineRange(start, day.count)
        if (photos.size == day.count) keepDay(day, photos)
        return photos
    }

    /**
     * Every photo and video of the timeline, newest first, for placing by time those that say
     * nowhere: each day as [dayPhotos] keeps it, the days next to each other not kept yet read
     * together a page at a time and kept each.
     */
    suspend fun everyPhoto(): List<NasPhoto> {
        val days = timelineDays()
        val kept = days.map { keptDay(it) }
        val all = ArrayList<NasPhoto>()
        var start = 0
        var i = 0
        while (i < days.size) {
            kept[i]?.let { all += it; start += days[i].count; i++; continue }
            var end = i
            var count = 0
            while (end < days.size && kept[end] == null && count < RUN) count += days[end++].count
            val read = timelineRange(start, count)
            var at = 0
            for (d in i until end) {
                val part = read.subList(minOf(at, read.size), minOf(at + days[d].count, read.size))
                if (part.size == days[d].count) keepDay(days[d], part.toList())
                all += part
                at += days[d].count
            }
            start += count
            i = end
        }
        return all
    }

    private suspend fun timelineRange(start: Int, count: Int): List<NasPhoto> = buildList {
        while (size < count) {
            val (page, _) = timeline(start + size, minOf(PAGE, count - size))
            if (page.isEmpty()) break
            addAll(page)
        }
    }

    private fun dayKey(day: NasDay) = "day:${day.day}:${day.count}"

    /** [day]'s photos as kept while it holds as many as it did; null when not kept. */
    private suspend fun keptDay(day: NasDay): List<NasPhoto>? = withContext(Dispatchers.IO) { keptData.bytes(dayKey(day)) }
        ?.let { bytes -> runCatching { NasProtocol.photosFrom(bytes.decodeToString()) }.getOrNull() }

    private suspend fun keepDay(day: NasDay, photos: List<NasPhoto>) =
        withContext(Dispatchers.IO) { keptData.put(dayKey(day), NasProtocol.photosText(photos).encodeToByteArray()) }

    /** The map's places as read last time, shown while [spots] reads them again; null before the first. */
    suspend fun keptSpots(): List<NasSpot>? = withContext(Dispatchers.IO) {
        keptData.bytes(SPOTS_KEY)?.let { runCatching { NasProtocol.spotsFrom(it.decodeToString()) }.getOrNull() }
    }

    private suspend fun keepSpots(spots: List<NasSpot>) = withContext(Dispatchers.IO) {
        keptData.put(SPOTS_KEY, NasProtocol.spotsText(spots).encodeToByteArray())
    }

    // Which NAS photo each original kept on the device came from -----------------------------

    /**
     * The NAS photo [ref] was kept from, for a Moment written with it to link it ([NasLink]);
     * null for any other photo. Kept for the last [LINKS] originals kept, from one visit to the next.
     */
    fun linkOf(ref: PhotoRef): NasLink? = links()[ref.toString()]

    private fun remember(ref: PhotoRef, photo: NasPhoto) = synchronized(this) {
        val next = LinkedHashMap(links())
        next.remove(ref.toString())
        next[ref.toString()] = photo.link
        while (next.size > LINKS) next.remove(next.keys.first())
        val live = (liveLinks() - ref.toString()).let { if (photo.live) it + ref.toString() else it }.filter { it in next }
        prefs.edit {
            putString("links", Json.encodeToString(next.mapValues { (_, l) -> listOf(l.id.toString(), l.uploaded.toString(), l.name) }))
            putString("liveLinks", Json.encodeToString(live))
        }
    }

    /** Which of the originals kept were live photos on the NAS. */
    private fun liveLinks(): Set<String> = runCatching {
        Json.decodeFromString<List<String>>(prefs.getString("liveLinks", null) ?: return emptySet()).toSet()
    }.getOrDefault(emptySet())

    private fun links(): Map<String, NasLink> = runCatching {
        Json.decodeFromString<Map<String, List<String>>>(prefs.getString("links", null) ?: return emptyMap())
            .mapValues { (_, v) -> NasLink(v[0].toLong(), v[1].toLong(), v[2]) }
    }.getOrDefault(emptyMap())

    /** The photo [link] names, enough for its stream: its thumbnails, its original and its EXIF. */
    fun photo(link: NasLink) = NasPhoto(
        link.id, link.name, 0, null, null, video = link.name.substringAfterLast('.', "").lowercase() in setOf("mp4", "mov"), live = false,
        duration = null, taken = null, uploaded = link.uploaded,
    )

    private fun deleteBody(photos: List<NasPhoto>) = buildJsonObject {
        putJsonArray("picture_ids") { photos.forEach { add(JsonPrimitive(it.id)) } }
        putJsonArray("folder_ids") {}
        photos.firstOrNull()?.album?.let { put("source_album_type", it.type); put("source_album_uuid", it.uuid) }
    }

    /** Whether deleting [photos] moves them to the NAS's recycle bin or deletes them for good, as the NAS says before. */
    suspend fun deleteKind(photos: List<NasPhoto>): NasDeleteKind =
        NasProtocol.deleteKind(call("v5/photo/picture/file/remove_operability", JsonObject(deleteBody(photos) + ("show_disabled_num" to JsonPrimitive(3)))))

    /** Deletes [photos] on the NAS, a hundred at a time as its web app does; how many it couldn't. */
    suspend fun delete(photos: List<NasPhoto>): Int =
        photos.chunked(100).sumOf { batch -> NasProtocol.deleteMissed(call("v5/photo/picture/file/remove", deleteBody(batch))) }
            .also {
                synchronized(thumbs) { thumbs.clear() }
                photos.forEach { photo ->
                    originals.remove(kept(photo))
                    listOf(NasProtocol.SMALL, NasProtocol.BIG).forEach { keptThumbs.remove("${kept(photo)}@$it") }
                }
            }

    companion object {
        /** How long a home-network address has to answer before the others are tried. */
        private const val NEAR_SECONDS = 2L
        /** How often a session made elsewhere tries the home network again. */
        private const val NEAR_RETRY_MS = 30_000L
        const val PAGE = 200

        /** How many photos of days not kept [everyPhoto] reads before keeping them. */
        private const val RUN = 2_000
        private const val SPOTS = 5000
        private const val HEAD = 256 * 1024

        /** The most of an original read for its EXIF, when a HEIF's runs past [HEAD]. */
        private const val MAX_HEAD = 4L * 1024 * 1024
        private const val THUMBS = 400
        private const val LINKS = 500
        private const val SPOTS_KEY = "spots"
        private const val TAG = "Moments"
    }
}
