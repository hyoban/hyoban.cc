package cc.hyoban.moments

import cc.hyoban.moments.data.local.Masking
import cc.hyoban.moments.data.local.NoMasking
import cc.hyoban.moments.core.logWarning
import cc.hyoban.moments.core.runSuspendCatching
import cc.hyoban.moments.data.await
import cc.hyoban.moments.res.*
import androidx.compose.runtime.snapshotFlow
import androidx.sqlite.SQLiteDriver
import org.jetbrains.compose.resources.StringResource
import cc.hyoban.moments.data.api.MomentsApi
import cc.hyoban.moments.data.copy.CopyStore
import cc.hyoban.moments.data.media.MediaUrls
import cc.hyoban.moments.data.spec.MomentRecord
import cc.hyoban.moments.nas.matchMoments
import cc.hyoban.moments.plugins.footprints
import cc.hyoban.moments.plugins.nas
import cc.hyoban.moments.plugins.shownCheckins
import org.jetbrains.compose.resources.decodeToImageBitmap
import cc.hyoban.moments.data.spec.Place
import cc.hyoban.moments.data.store.BillChange
import cc.hyoban.moments.data.store.DataStore
import cc.hyoban.moments.data.store.MomentsRepository
import cc.hyoban.moments.data.store.OutsideChanges
import cc.hyoban.moments.data.store.PublishProgress
import cc.hyoban.moments.data.store.Shown
import cc.hyoban.moments.data.store.shown
import cc.hyoban.moments.data.trips.TripRoutes
import cc.hyoban.moments.ui.format.failureReason
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.ImageBitmap
import cc.hyoban.moments.data.Http
import cc.hyoban.moments.data.local.Fix
import cc.hyoban.moments.data.local.PhotoRef
import cc.hyoban.moments.data.local.PlaceSearch
import cc.hyoban.moments.data.spec.Module
import cc.hyoban.moments.data.spec.MomentMedia
import cc.hyoban.moments.data.spec.TripRecord
import cc.hyoban.moments.data.trips.FootprintRoutes
import cc.hyoban.moments.data.trips.LooseRide
import cc.hyoban.moments.data.trips.PhoneRoutes
import cc.hyoban.moments.data.trips.RideRecord
import cc.hyoban.moments.data.trips.RideRoute
import cc.hyoban.moments.data.trips.isLived
import cc.hyoban.moments.data.trips.Ride
import cc.hyoban.moments.data.trips.looseRides
import cc.hyoban.moments.data.trips.rides
import cc.hyoban.moments.data.transit.ride
import cc.hyoban.moments.data.spec.TravelMode
import cc.hyoban.moments.data.trips.RouteSegment
import cc.hyoban.moments.data.trips.TravelCache
import cc.hyoban.moments.data.trips.TripLeg
import cc.hyoban.moments.data.trips.legsOf
import cc.hyoban.moments.data.trips.requestOf
import cc.hyoban.moments.data.trips.segmentsOf
import cc.hyoban.moments.data.trips.stopsOf
import cc.hyoban.moments.nas.NasMatch
import cc.hyoban.moments.plugins.Service
import cc.hyoban.moments.ui.feed.readTimelineTracks
import cc.hyoban.moments.ui.map.AtlasPreparedStore
import cc.hyoban.moments.ui.map.FogRegion
import cc.hyoban.moments.ui.map.ensureMapRuntimeConfigured
import cc.hyoban.moments.ui.map.mapStops
import cc.hyoban.moments.ui.map.readBundledFogRegions
import cc.hyoban.moments.ui.trips.PlanChats
import cc.hyoban.moments.ui.viewer.MediaDetails
import java.io.InputStream
import java.net.URI
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.jetbrains.compose.resources.ExperimentalResourceApi

/**
 * What the app shares on every device: built once when it starts, handed to the screens. The
 * records, their copy and their publishing are here; a module's stores and clients (the ledger,
 * the footprints, the NAS) are services its plugins give, kept here once made; what only a phone
 * has besides (the widgets, the work it leaves running) is its own container's, over this.
 *
 * [files] holds what the device keeps, [private] what must not leave it nor be backed up, and
 * [outside] what publishes beside the Moments. [originals] is where sharing keeps published
 * originals, for a device that does.
 */
abstract class AppContainer(
    val settings: Settings,
    files: File,
    private: File,
    driver: SQLiteDriver,
    outside: OutsideChanges,
    originals: File? = null,
) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val services = HashMap<Service<*>, Any>()

    /**
     * The plugins' [service] as this container keeps it, [make] building it the first time it is
     * asked for: one of each for as long as the container lives ([cc.hyoban.moments.plugins.Registry.own]).
     */
    @Suppress("UNCHECKED_CAST")
    internal fun <T : Any> kept(service: Service<T>, make: () -> Any): T = synchronized(services) {
        // A service made from others asks for them as it is made, under the same lock.
        (services[service] ?: make().also { services[service] = it }) as T
    }

    private val _sharedPhotos = MutableStateFlow<List<PhotoRef>>(emptyList())

    /** Photos shared into the app from elsewhere, or chosen in 相册 to write with, until a new Moment takes them. */
    val sharedPhotos: StateFlow<List<PhotoRef>> = _sharedPhotos

    /** Photos for a new Moment to take, as those shared in: from another app, or chosen in 相册. */
    fun offerPhotos(refs: List<PhotoRef>) {
        _sharedPhotos.update { it + refs }
    }

    /** The photos shared into the app, taken so they are used once. */
    fun takeSharedPhotos(): List<PhotoRef> = _sharedPhotos.getAndUpdate { emptyList() }

    /** Where the device's own records put a bill paid at [time], or null where it keeps none. */
    open suspend fun billPointAt(time: Long): Fix? = null

    /** Places by name and around a point, for a new Moment's place. */
    abstract val placeSearch: PlaceSearch

    /** 打码: the faces and plates the device finds in a photo, and covers; none where it can't. */
    open val masking: Masking get() = NoMasking

    private var cities: List<FogRegion>? = null

    /** The fog's cities, read the first time they're asked for and kept: the map's fog, and where the homes set by hand are. */
    suspend fun cityRegions(): List<FogRegion> = cities ?: withContext(Dispatchers.Default) {
        readBundledFogRegions()
    }.also { cities = it }

    // Each its own: `copy.db` the copy of what the API serves, row for row as D1 keeps it,
    // out of the backup since a sync brings it again; `local/` the Moments written on this
    // phone, their photos and places, which no sync touches. `api/` may still hold the copy
    // as it was kept before, as JSON files, and `data/` what the app recorded before it only
    // showed the site's records; both are left as they were.
    val localStore = DataStore(File(files, "local"))

    /** The plans' conversations with the model, kept beside what must not leave the device but goes in its backup. */
    val planChats by lazy { PlanChats(File(private, PLAN_CHATS_FILE), scope) }

    init {
        ensureMapRuntimeConfigured()
        // The routers' answers, kept past a restart so a way is asked once; worked out again, so not backed up.
        TravelCache.open(File(private, TRAVEL_CACHE_FILE))
    }
    protected val api = MomentsApi(baseUrl = { settings.apiUrl.value }, token = { settings.apiToken.value })
    val repository = MomentsRepository(CopyStore(File(private, COPY_DATABASE), driver), api, local = localStore, writer = api, outside = outside, originals = originals)

    /** Opens what the device's file picker chose: a file's path or `file:` URI here, the phone's content address there. */
    open fun openSource(source: String): InputStream =
        (if (source.startsWith("file:")) File(URI(source)) else File(source)).inputStream()
    val mediaUrls = MediaUrls { settings.assetOrigin.value }

    /** What the Moments' photos say of themselves, read once for the viewers' info panels. */
    val mediaDetails by lazy { MediaDetails(this) }
    /** The trips' routes along the roads, from the API. */
    val routes = TripRoutes({ settings.apiUrl.value }, File(files, "routes.json"), token = { settings.apiToken.value })

    /** The routes of the trips the API hasn't routed, as one made on the phone, worked out here the same way. */
    val phoneRoutes = PhoneRoutes(File(files, "phone-routes.json"))

    /** The Moments and trips the screens show: all of them, or in demo mode only the public's. */
    val shown: StateFlow<Shown> =
        combine(repository.moments, repository.trips, snapshotFlow { settings.demo }) { moments, trips, demo ->
            shown(moments, trips, demo, repository::isTripPrivate)
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, shown(repository.moments.value, repository.trips.value, settings.demo, repository::isTripPrivate))
    val shownMoments: StateFlow<List<MomentRecord>> = shown.map { it.moments }.stateIn(scope, SharingStarted.Eagerly, shown.value.moments)
    /** Of [shownMoments], those that happened (`Shown.lived`): the map and trips' pages show plans too, nothing else does. */
    val livedMoments: StateFlow<List<MomentRecord>> = shown.map { it.lived }.stateIn(scope, SharingStarted.Eagerly, shown.value.lived)
    val shownTrips: StateFlow<List<TripRecord>> = shown.map { it.trips }.stateIn(scope, SharingStarted.Eagerly, shown.value.trips)

    /**
     * The legs of each trip the API won't route, by trip id: with an API, only one made on the
     * phone and not yet published, so the site's are never asked for while their routes load.
     */
    private val phoneLegs: StateFlow<Map<String, List<TripLeg>>> =
        combine(repository.trips, repository.moments, repository.places, routes.routes) { trips, moments, places, roads ->
            trips.filter { it.id !in roads && (!settings.connected || repository.isTripNew(it.id)) }.associate { trip ->
                trip.id to legsOf(trip, stopsOf(trip, moments, trips, places))
            }
        // Every trip's stops, its Moments sought among all of them: off the main thread, which many trips would stall.
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /**
     * The routes of the trips the device kept footprints over, drawn from them: filled once
     * [start] runs, as the footprints are the device's.
     */
    private val footprintRoutes = MutableStateFlow<Map<String, List<RouteSegment>>>(emptyMap())

    /**
     * Each trip's route as the screens draw and play it: its footprints where the device kept
     * any over its time, else the route along the roads, the API's or, for a trip it hasn't
     * routed, the phone's.
     */
    val tripRoutes: StateFlow<Map<String, List<RouteSegment>>> =
        combine(routes.routes, phoneLegs, phoneRoutes.lines, footprintRoutes) { roads, legs, lines, tracks ->
            val own = legs.mapValues { (_, tripLegs) -> segmentsOf(tripLegs, lines) }.filterValues { it.isNotEmpty() }
            roads + own + tracks
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /**
     * Every ride (`rides`), from the Moments shown and the modules' stops at places that happened,
     * earliest first: what 出行 lists.
     */
    val rides: StateFlow<List<Ride>> by lazy {
        combine(livedMoments, mapStops(this), repository.trips, repository.places) { moments, stops, trips, places ->
            val records = moments.mapNotNull { moment ->
                moment.places.firstOrNull()?.let { RideRecord(moment.uid, moment.occurredAt, it, TravelMode.of(moment.reachedBy), moment.ride, moment.hidden) }
            } + stops.filter { isLived(it.at, it.planned, trips) }.mapNotNull { stop ->
                stop.place?.let { RideRecord(stop.uid, stop.at, it, TravelMode.of(stop.reachedBy), stop.transit, stop.private) }
            }
            rides(records, places)
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /**
     * The rides no trip holds both ends of (`looseRides`), each routed on the device as a trip the
     * API hasn't routed is.
     */
    val looseRides: StateFlow<List<LooseRide>> by lazy {
        combine(rides, repository.trips, repository.places) { rides, trips, places -> looseRides(rides, trips, places) }
            .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /** Each of [looseRides]'s lines, as [tripRoutes] has a trip's. */
    val rideRoutes: StateFlow<List<RideRoute>> by lazy {
        combine(looseRides, phoneRoutes.lines) { rides, lines ->
            rides.map { RideRoute(it.id, it.start, it.end, segmentsOf(it.legs, lines)) }.filter { it.segments.isNotEmpty() }
        }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())
    }

    /** The atlas's record grouping and GeoJSON, prepared before its page is first visited. */
    val atlasPrepared = AtlasPreparedStore(this, scope)

    /** What the device draws from the records beside its pages (a phone's widgets), drawn again once they change. */
    protected open suspend fun recordsChanged() {}

    /** Starts publishing as the device runs work that outlasts its pages, which then calls [runPublish]. */
    protected abstract fun enqueuePublish()

    /** Stops the publishing [enqueuePublish] started, and any try of it still to come. */
    protected abstract fun cancelPublishWork()

    /**
     * Whether the device's publishing work waits to run again, as after a dropped link, read
     * from the work itself so it holds after the app was stopped; a device whose publishing
     * runs only while it is open has none.
     */
    protected open fun publishWorkWaiting(): Flow<Boolean> = flowOf(false)

    /** Puts back each of [bills] going public or private, which the device's own ledger keeps. */
    protected open suspend fun revertOutside(bills: List<BillChange>) {}

    /** Takes back one bill's change, as the changes' page does a swipe at a time. */
    fun revertBill(change: BillChange) {
        scope.launch { revertOutside(listOf(change)) }
    }

    private val _settled = MutableStateFlow(false)

    /**
     * Whether all the device keeps that the timeline opens with has been read and reached the flows
     * the screens read: the records, and what else the device has ([readBeside]). Until then the
     * timeline waits, as its rows would move as each part came.
     */
    val settled: StateFlow<Boolean> = _settled.asStateFlow()

    /** Waits for what the device reads beside the records that the timeline shows among them. */
    protected open suspend fun readBeside() {}

    /** Waits until [shown] and the check-ins shown, each worked out off the main thread, are the records' as read. */
    private suspend fun awaitShown() = withContext(Dispatchers.Default) {
        shown.first { it == shown(repository.moments.value, repository.trips.value, settings.demo, repository::isTripPrivate) }
        combine(repository.checkins, shownCheckins, snapshotFlow { settings.demo }) { all, shown, demo ->
            if (demo) shown.all.size == all.all.count { !it.private } else shown === all
        }.first { it }
    }

    /**
     * Reads what the device kept and then the API, and routes the trips the API hasn't: called by
     * the device's container once it is built, so nothing here runs before it is.
     */
    protected fun start() {
        // The timeline's footprints read beside the records, so it opens with both.
        readTimelineTracks(this, scope)
        scope.launch {
            repository.loaded.first { it }
            readBeside()
            awaitShown()
            _settled.value = true
        }
        // The trips' footprints, read again as they change, while the module is on: at most
        // every few seconds, as a recording adds to them that often. Wait for the local copy to
        // load first so this doesn't contend with the timeline's splash track read.
        scope.launch {
            repository.loaded.first { it }
            val reader = FootprintRoutes(footprints)
            var lastRevision = -1L
            @OptIn(FlowPreview::class)
            combine(
                repository.trips,
                footprints.revision.sample(ROUTE_SETTLE_MS),
                snapshotFlow { settings.isOn(Module.FOOTPRINTS) },
            ) { trips, rev, on -> if (on) trips to rev else null }
                .map { input ->
                    if (input == null) emptyMap()
                    else {
                        val (trips, rev) = input
                        val footprintsChanged = lastRevision != -1L && rev != lastRevision
                        lastRevision = rev
                        // Only wipe historical trip cache when footprints changed while not recording (import/delete).
                        reader.routes(trips, fresh = footprintsChanged && !footprints.state().recording)
                    }
                }
                .flowOn(Dispatchers.IO)
                .collect { footprintRoutes.value = it }
        }
        // The legs of the trips the API hasn't routed are routed here, once they settle, and the rides no trip draws.
        scope.launch {
            repository.loaded.first { it }
            @OptIn(FlowPreview::class)
            phoneLegs.debounce(ROUTE_SETTLE_MS).collectLatest { legs ->
                phoneRoutes.fill(legs.values.flatten().mapNotNull { requestOf(it) })
            }
        }
        scope.launch {
            repository.loaded.first { it }
            @OptIn(FlowPreview::class)
            looseRides.debounce(ROUTE_SETTLE_MS).collectLatest { rides ->
                phoneRoutes.fill(rides.flatMap { it.legs }.mapNotNull { requestOf(it) })
            }
        }
        scope.launch {
            // Prioritize repository.load() alone so cold-start timeline gets uncontended SQLite + CPU.
            withContext(Dispatchers.IO) { repository.load() }
            val routesJob = async(Dispatchers.IO) { routes.load() }
            val phoneRoutesJob = async(Dispatchers.IO) { phoneRoutes.load() }
            routesJob.await()
            phoneRoutesJob.await()
            refreshAll()
        }
    }

    fun refresh() {
        scope.launch { refreshAll() }
    }

    /**
     * Reads from another API: the copy of the one before is dropped rather than brought up
     * to a revision it never had, and everything is read again from the new one.
     */
    fun changeApi(url: String) {
        val before = settings.apiUrl.value
        settings.apiUrl.set(url)
        if (settings.apiUrl.value == before) return
        settings.assetOrigin.set("")
        scope.launch {
            repository.clear()
            routes.clear()
            refreshAll()
        }
    }

    /**
     * 初次打开's 连接网站: keeps the API and its token and reads everything from it, in the app's
     * own scope, so leaving the page leaves the reading going. One that can't be read is
     * forgotten again, the phone left its own.
     */
    fun connect(url: String, token: String): Deferred<Result<Long>> {
        val before = settings.apiUrl.value to settings.apiToken.value
        settings.apiToken.set(token)
        settings.apiUrl.set(url)
        return scope.async {
            repository.clear()
            routes.clear()
            repository.refresh()
                .onSuccess { revision ->
                    readAssetOrigin()
                    routes.refresh(revision)
                }
                .onFailure {
                    settings.apiUrl.set(before.first)
                    settings.apiToken.set(before.second)
                    repository.clear()
                }
        }
    }

    /** Something to say in a snackbar, and what its one action, if any, does; [onDismiss] when it goes without it. */
    class Message(val text: String, val action: String? = null, val onAction: () -> Unit = {}, val onDismiss: () -> Unit = {})

    protected val _messages = Channel<Message>(Channel.BUFFERED)

    /**
     * What the app has to say while it is open, shown as snackbars in the order said; kept
     * until the app's page is up to show them, as when a share opens it.
     */
    val messages: Flow<Message> = _messages.receiveAsFlow()

    protected fun say(text: String) {
        _messages.trySend(Message(text))
    }

    /** Keeps a Moment written on the phone, and draws the widgets again with it. */
    suspend fun addLocal(moment: MomentRecord, place: Pair<String, Place>?) {
        repository.addLocal(moment, place)
        recordsChanged()
    }

    /**
     * Keeps a Moment as changed on the phone, one written here or one of the site's until the
     * changes are published, and draws the widgets again with it.
     */
    suspend fun updateLocal(moment: MomentRecord, place: Pair<String, Place>?) {
        repository.updateLocal(moment, place)
        recordsChanged()
    }

    /** [media]'s published still at a thumbnail's size, to compare how it looks; null for one not published or not read. */
    @OptIn(ExperimentalResourceApi::class)
    suspend fun smallStill(media: MomentMedia): ImageBitmap? {
        val url = mediaUrls.still(media, 320)?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return null
        return runSuspendCatching {
            withContext(Dispatchers.IO) {
                Http.client.newCall(okhttp3.Request.Builder().url(url).build()).await().use { response ->
                    if (!response.isSuccessful) null
                    else response.body?.bytes()?.decodeToImageBitmap()
                }
            }
        }.onFailure { logWarning("Moments", "nas: a still not read to compare", it) }.getOrNull()
    }

    /**
     * Links the Moments' photos and videos written before they were linked as they were picked to
     * the same ones on the NAS ([cc.hyoban.moments.nas.NasMatch]), each Moment so changed kept to
     * be reviewed and published; [progress] says how far it is ([cc.hyoban.moments.nas.NasMatch.Stage]),
     * of how many. How many it linked.
     */
    suspend fun linkNas(progress: (NasMatch.Stage, Int, Int) -> Unit): Int {
        val found = nas.matchMoments(repository.moments.value, ::smallStill, progress)
        progress(NasMatch.Stage.SAVING, 0, found.size)
        var linked = 0
        found.forEach { (uid, photos) ->
            val moment = repository.moment(uid) ?: return@forEach
            val media = moment.media.map { media -> photos[media.uid]?.takeIf { media.nas == null }?.let { media.copy(nas = it.link) } ?: media }
            if (media == moment.media) return@forEach
            repository.updateLocal(moment.copy(media = media), null)
            linked += photos.size
        }
        if (linked > 0) recordsChanged()
        return linked
    }

    /**
     * Keeps an entry written or changed on the phone, a Moment or a check-in as the editor made
     * it, with the place it made if it made one, and draws the widgets again with it.
     */
    suspend fun saveEntry(entry: JsonObject, place: Pair<String, Place>?) {
        repository.saveEntry(entry, place)
        recordsChanged()
    }

    /** Keeps [entries] together as [saveEntry] keeps each (对齐时间), the widgets drawn again once. */
    suspend fun saveEntries(entries: Collection<JsonObject>) {
        repository.saveEntries(entries)
        recordsChanged()
    }

    /**
     * Offers [place], a check-in's just kept from a stay, to the bills paid in that stay from
     * [start] to [end] with no place of their own; a device whose ledger is only read offers nothing.
     */
    open fun offerPlaceToBills(place: String, start: Long, end: Long) {}

    /** Whether the app may write to the API: it has one, and the owner's token. */
    val canPublish get() = settings.connected

    /** How far the run publishing now has got; only that run writes it ([publishRun]). */
    private val _publishing = MutableStateFlow<PublishProgress?>(null)

    /**
     * The publishing run that may say how far it has got: a run cancelled, whose last bytes
     * may still be on their way, says nothing more, so the pages and the notification never
     * show two runs' figures.
     */
    private var publishRun = 0
    private val publishState = Any()

    /** Held by the run publishing, so one started again waits for a cancelled one to stop. */
    private val publishLock = Mutex()

    /**
     * How far publishing the changes has got, while it runs or its work waits to run again,
     * so the pages say so whenever they're opened. The one source of publishing's progress:
     * the changes' page, the timeline's card and the phone's notification all read it.
     */
    val publishing: StateFlow<PublishProgress?> by lazy {
        combine(_publishing, publishWorkWaiting()) { running, waiting ->
            running ?: if (waiting) PublishProgress(0, repository.pending.value.size) else null
        }.stateIn(scope, SharingStarted.Eagerly, _publishing.value)
    }

    /** Says how far [run] has got, unless it was cancelled or another run took over. */
    private fun showPublishing(run: Int, progress: PublishProgress?) = synchronized(publishState) {
        if (publishRun == run) _publishing.value = progress
    }

    /**
     * Publishes every change kept on the phone, as the device's work does it, past the page
     * that asked and the app being left; the only way the app changes the site.
     */
    fun publishPending() {
        if (_publishing.value != null || publishing.value != null) return
        showPublishing(synchronized(publishState) { ++publishRun }, PublishProgress(0, repository.pending.value.size))
        enqueuePublish()
    }

    /**
     * Publishing itself, for the device's work: the changes once the phone's copy is read. A
     * run started while a cancelled one still stops waits for it, then sends only what is
     * left: originals the API already has are not uploaded again. When it fails with an error
     * [retried] says the work will try again for, the page goes on saying it publishes.
     */
    suspend fun runPublish(retried: (Exception) -> Boolean = { false }) = publishLock.withLock {
        repository.loaded.first { it }
        val run = synchronized(publishState) { ++publishRun }
        showPublishing(run, PublishProgress(0, repository.pending.value.size))
        var waits = false
        try {
            repository.publishPending { showPublishing(run, it) }
            // The copy takes what was published from the rows, as D1 now has it.
            refreshAll()
        } catch (error: Exception) {
            waits = error !is CancellationException && retried(error)
            throw error
        } finally {
            if (!waits) showPublishing(run, null)
            recordsChanged()
        }
    }

    /** Stops publishing, running or waiting for the network; the changes not yet sent stay on the phone. */
    fun cancelPublish() {
        val running = publishing.value != null
        synchronized(publishState) {
            publishRun++
            _publishing.value = null
        }
        // Always, so a try still to come is dropped even when nothing says it publishes.
        cancelPublishWork()
        if (running) say(textOf(Res.string.message_publish_cancelled))
    }

    /**
     * Takes back every change waiting to publish: the Moments written on the phone deleted, the
     * site's records as the site has them, and each bill as the site has it (`reverted`).
     */
    fun clearChanges() {
        if (publishing.value != null) return
        scope.launch {
            repository.clearChanges()
            revertOutside(repository.pending.value.outside.bills)
            recordsChanged()
            say(textOf(Res.string.message_changes_cleared))
        }
    }

    /** Says publishing went through, on the page open when the app is next on screen. */
    fun reportPublished() = say(textOf(Res.string.message_published))

    /** Says publishing stopped, and why. */
    fun reportPublishFailed(error: Exception) {
        logWarning("Moments", "Publishing failed", error)
        say(textOf(Res.string.error_publish, failureReason(error)))
    }

    /**
     * Deletes a Moment, or a check-in, saying so with [said], as Material 3 has a deletion undone from its snackbar rather than
     * confirmed first: it goes from sight at once, and is deleted only once the snackbar
     * saying so goes without its undo, one of the phone's then for good, one of the site's
     * when the changes are published.
     */
    fun delete(uid: String, said: StringResource = Res.string.message_moment_deleted) {
        scope.launch {
            repository.setAside(uid)
            _messages.send(
                Message(
                    textOf(said),
                    action = textOf(Res.string.action_undo),
                    onAction = { scope.launch { repository.bringBack(uid) } },
                    onDismiss = {
                        scope.launch {
                            repository.delete(uid)
                            recordsChanged()
                        }
                    },
                ),
            )
        }
    }

    /**
     * Deletes [uids] together as [delete] deletes one, under one snackbar and one undo, and then
     * runs [after] (a change that goes with the deletion) once it is for good, never if undone.
     */
    fun deleteTogether(uids: Collection<String>, said: StringResource, after: suspend () -> Unit = {}) {
        scope.launch {
            uids.forEach { repository.setAside(it) }
            _messages.send(
                Message(
                    textOf(said),
                    action = textOf(Res.string.action_undo),
                    onAction = { scope.launch { uids.forEach { repository.bringBack(it) } } },
                    onDismiss = {
                        scope.launch {
                            uids.forEach { repository.delete(it) }
                            after()
                            recordsChanged()
                        }
                    },
                ),
            )
        }
    }

    /**
     * Takes back a change or a deletion of one of the site's Moments, not yet published, as
     * a deletion is: gone from the changes at once, taken back only once the snackbar saying
     * so goes without its undo.
     */
    fun revert(uid: String) {
        scope.launch {
            repository.holdRevert(uid)
            _messages.send(
                Message(
                    textOf(Res.string.message_change_reverted),
                    action = textOf(Res.string.action_undo),
                    onAction = { scope.launch { repository.keepChange(uid) } },
                    onDismiss = {
                        scope.launch {
                            repository.revert(uid)
                            recordsChanged()
                        }
                    },
                ),
            )
        }
    }

    /** Takes back a change to one of the site's places, not yet published. */
    fun revertPlace(id: String) {
        scope.launch { repository.revertPlace(id) }
    }

    /** Where the API says its photos and videos are served from; kept as it was when it can't be asked or doesn't say. */
    private suspend fun readAssetOrigin() {
        runSuspendCatching { api.site() }
            .onSuccess { site -> site.assets?.let(settings.assetOrigin::set) }
            .onFailure { logWarning("Moments", "Couldn't read where the photos are served from", it) }
    }

    /** What the widgets were last drawn from, and on which day, so a refresh that brought nothing new leaves them be. */
    private var widgetsDrawn: Triple<Any, Any, LocalDate>? = null

    private suspend fun refreshAll() {
        // Without an API and its token the app is the phone's alone, and asks nothing of the network.
        if (settings.connected) {
            repository.refresh().onSuccess { revision ->
                readAssetOrigin()
                routes.refresh(revision)
            }
        }
        // The widgets show what the sync brought, or what was on the phone if it failed; the
        // same Moments and trips on the same day draw them the same, so they aren't again.
        val drawn = Triple(repository.moments.value, repository.trips.value, LocalDate.now())
        val last = widgetsDrawn
        if (last != null && last.first === drawn.first && last.second === drawn.second && last.third == drawn.third) return
        widgetsDrawn = drawn
        recordsChanged()
    }
}

/** How long a trip's legs stay put before the phone routes them, so an edit in progress asks nothing. */
/** Where the plans' conversations are kept, in the device's private folder, and named so in its backup. */
const val PLAN_CHATS_FILE = "plan-chats.json"

/** The copy of the API's records, row for row, in the device's private folder and the phone's backup: the host's own. */
const val COPY_DATABASE = "copy.db"

/** The routers' answers of how long and far a way is, kept on the device. */
const val TRAVEL_CACHE_FILE = "travel-times.json"

private const val ROUTE_SETTLE_MS = 2_000L
